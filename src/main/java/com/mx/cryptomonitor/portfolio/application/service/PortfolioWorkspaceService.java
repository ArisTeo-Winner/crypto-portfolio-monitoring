package com.mx.cryptomonitor.portfolio.application.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.mx.cryptomonitor.portfolio.application.dto.request.CreatePortfolioRequest;
import com.mx.cryptomonitor.portfolio.application.dto.request.UpdatePortfolioRequest;
import com.mx.cryptomonitor.portfolio.application.dto.response.DeletePortfolioResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.MoneyPresentation;
import com.mx.cryptomonitor.portfolio.application.dto.response.OverviewSummaryResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioEntryResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioListResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioSummarySnapshot;
import com.mx.cryptomonitor.portfolio.application.port.in.GetDailySummaryUseCase;
import com.mx.cryptomonitor.portfolio.application.port.in.PortfolioEntryPort;
import com.mx.cryptomonitor.portfolio.application.port.in.PortfolioWorkspaceUseCase;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioTransactionLifecyclePort;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioIdempotencyConflictException;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioInvalidRequestException;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioLastOneException;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioLimitReachedException;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioNameTakenException;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioNotFoundException;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioScopeInvalidException;
import com.mx.cryptomonitor.portfolio.domain.model.Portfolio;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioEntry;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioIcon;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioIdempotencyRecord;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioIdempotencyStatus;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioScope;
import com.mx.cryptomonitor.portfolio.domain.model.PresentationCurrency;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioEntryRepository;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioIdempotencyRepository;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioRepository;
import com.mx.cryptomonitor.user.application.port.in.UserLastActivePortfolioPort;
import com.mx.cryptomonitor.user.application.service.AuditLogService;
import com.mx.cryptomonitor.user.domain.model.AuditEventType;

import lombok.RequiredArgsConstructor;

/**
 * Casos de uso del gestor de espacios de trabajo (ADR-0052). Aplica R1–R4, R8, R10–R12. El nombre
 * es dato del usuario: nunca se interpreta ni se traduce.
 */
@Service
@RequiredArgsConstructor
public class PortfolioWorkspaceService implements PortfolioWorkspaceUseCase {

  private static final String CREATE_SCOPE = "portfolios:create";
  private static final int MAX_KEY_LENGTH = 200;
  private static final String DEFAULT_INDEX = "uq_portfolios_active_user_default";

  private final PortfolioRepository portfolioRepository;
  private final PortfolioEntryRepository portfolioEntryRepository;
  private final PortfolioIdempotencyRepository idempotencyRepository;
  private final PortfolioTransactionLifecyclePort transactionLifecycle;
  private final PortfolioEntryPort portfolioEntryPort;
  private final UserLastActivePortfolioPort lastActivePort;
  private final AuditLogService auditLogService;
  private final PortfolioEntryPresentationService entryPresentationService;
  private final MoneyPresentationConverter moneyPresentationConverter;
  private final GetDailySummaryUseCase dailySummaryUseCase;
  private final TransactionTemplate transactionTemplate;

  @Override
  @Transactional
  public PortfolioListResponse list(UUID userId, PresentationCurrency displayCurrency) {
    // R3b: una cuenta nueva arranca sin portafolios; el frontend muestra el onboarding.
    List<Portfolio> active = portfolioRepository.findActiveByUser(userId);
    var ctx = moneyPresentationConverter.resolve(displayCurrency);
    MoneyPresentation presentation = moneyPresentationConverter.toEnvelope(ctx);
    String currencyCode = ctx.currency().name();

    List<PortfolioResponse> items =
        active.stream()
            .map(p -> toResponseWithSummary(userId, p, displayCurrency, currencyCode))
            .toList();

    BigDecimal overviewValue = BigDecimal.ZERO;
    int includedCount = 0;
    for (PortfolioResponse item : items) {
      if (item.includeInOverview()) {
        includedCount++;
        if (item.summary() != null && item.summary().marketValue() != null) {
          overviewValue = overviewValue.add(item.summary().marketValue());
        }
      }
    }
    OverviewSummaryResponse overview =
        new OverviewSummaryResponse(
            overviewValue.setScale(2, RoundingMode.HALF_UP),
            currencyCode,
            includedCount,
            items.size());
    return new PortfolioListResponse(
        items, items.size(), Portfolio.MAX_PORTFOLIOS_PER_USER, overview, presentation);
  }

  @Override
  @Transactional(readOnly = true)
  public PortfolioResponse get(UUID userId, UUID portfolioId) {
    return toResponse(userId, requireActive(userId, portfolioId));
  }

  @Override
  public PortfolioResponse create(
      UUID userId, String idempotencyKey, CreatePortfolioRequest request) {
    try {
      return transactionTemplate.execute(
          status -> createInTransaction(userId, idempotencyKey, request));
    } catch (DefaultPortfolioRaceException race) {
      // R3b/R4: una creación simultánea para una cuenta sin portafolios ya tomó la estrella. La
      // transacción fallida quedó marcada para rollback, así que se reintenta completa: ahora el
      // usuario ya tiene un portafolio y este se crea sin estrella.
      return transactionTemplate.execute(
          status -> createInTransaction(userId, idempotencyKey, request));
    }
  }

  private PortfolioResponse createInTransaction(
      UUID userId, String idempotencyKey, CreatePortfolioRequest request) {
    String key = normalizeKey(idempotencyKey);
    String hash = hash(request);
    var existing =
        idempotencyRepository.findByUserIdAndOperationScopeAndIdempotencyKey(
            userId, CREATE_SCOPE, key);
    if (existing.isPresent()) {
      return replay(userId, existing.get(), hash);
    }

    String name = Portfolio.validateAndNormalizeName(request.name());
    PortfolioIcon icon = PortfolioIcon.validated(request.icon().type(), request.icon().emoji());
    int color = Portfolio.validateColorToken(request.colorToken());
    assertCapacity(userId);
    assertNameFree(userId, name, null);

    List<Portfolio> current = portfolioRepository.findActiveByUser(userId);
    Portfolio portfolio =
        Portfolio.builder()
            .userId(userId)
            .name(name)
            .colorToken(color)
            .isDefault(current.isEmpty())
            .includeInOverview(true)
            .sortOrder(current.size())
            .build();
    portfolio.applyIcon(icon);
    Portfolio saved = saveOrNameTaken(portfolio);

    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    idempotencyRepository.save(
        PortfolioIdempotencyRecord.builder()
            .userId(userId)
            .operationScope(CREATE_SCOPE)
            .idempotencyKey(key)
            .requestHash(hash)
            .status(PortfolioIdempotencyStatus.COMPLETED)
            .resultPortfolioId(saved.getPortfolioId())
            .createdAt(now)
            .completedAt(now)
            .expiresAt(now.plusDays(7))
            .build());
    auditLogService.log(AuditEventType.PORTFOLIO_CREATED, "Portfolio created", userId);
    return toResponse(userId, saved);
  }

  @Override
  @Transactional
  public PortfolioResponse update(UUID userId, UUID portfolioId, UpdatePortfolioRequest request) {
    Portfolio portfolio = requireActive(userId, portfolioId);
    if (request.name() != null) {
      String name = Portfolio.validateAndNormalizeName(request.name());
      assertNameFree(userId, name, portfolioId);
      portfolio.setName(name);
    }
    if (request.icon() != null) {
      portfolio.applyIcon(PortfolioIcon.validated(request.icon().type(), request.icon().emoji()));
    }
    if (request.colorToken() != null) {
      portfolio.setColorToken(Portfolio.validateColorToken(request.colorToken()));
    }
    if (request.includeInOverview() != null) {
      portfolio.setIncludeInOverview(request.includeInOverview());
    }
    portfolio.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
    Portfolio saved = saveOrNameTaken(portfolio);
    auditLogService.log(AuditEventType.PORTFOLIO_UPDATED, "Portfolio updated", userId);
    return toResponse(userId, saved);
  }

  @Override
  @Transactional
  public void reorder(UUID userId, List<UUID> orderedIds) {
    List<Portfolio> active = portfolioRepository.findActiveByUser(userId);
    Map<UUID, Portfolio> byId =
        active.stream().collect(Collectors.toMap(Portfolio::getPortfolioId, Function.identity()));
    boolean sameSet =
        orderedIds.size() == active.size()
            && orderedIds.stream().distinct().count() == orderedIds.size()
            && byId.keySet().containsAll(orderedIds);
    if (!sameSet) {
      throw new PortfolioInvalidRequestException(
          "El orden debe incluir exactamente los portafolios activos, sin repetir");
    }
    for (int i = 0; i < orderedIds.size(); i++) {
      byId.get(orderedIds.get(i)).setSortOrder(i);
    }
    portfolioRepository.saveAll(active);
  }

  @Override
  @Transactional
  public void setDefault(UUID userId, UUID portfolioId) {
    Portfolio target = requireActive(userId, portfolioId);
    makeSoleDefault(userId, target);
  }

  @Override
  @Transactional
  public DeletePortfolioResponse delete(UUID userId, UUID portfolioId) {
    Portfolio portfolio = requireActive(userId, portfolioId);
    List<Portfolio> active = portfolioRepository.findActiveByUser(userId);
    if (active.size() <= 1) {
      throw new PortfolioLastOneException("Necesitas al menos un portafolio");
    }
    OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
    boolean wasDefault = portfolio.isDefault();
    portfolio.softDelete(now);
    portfolioRepository.saveAndFlush(portfolio);
    transactionLifecycle.softDeleteTransactions(userId, portfolioId, now);
    portfolioEntryRepository.deleteByPortfolioId(portfolioId);

    List<Portfolio> remaining = new ArrayList<>(active);
    remaining.removeIf(p -> p.getPortfolioId().equals(portfolioId));
    for (int i = 0; i < remaining.size(); i++) {
      remaining.get(i).setSortOrder(i);
    }
    if (wasDefault) {
      remaining.getFirst().setDefault(true);
    }
    portfolioRepository.saveAll(remaining);
    lastActivePort.clearLastActivePortfolioIdIfMatches(userId, portfolioId);
    auditLogService.log(AuditEventType.PORTFOLIO_DELETED, "Portfolio deleted", userId);
    return new DeletePortfolioResponse(portfolioId, now);
  }

  @Override
  @Transactional
  public PortfolioResponse restore(UUID userId, UUID portfolioId) {
    Portfolio portfolio =
        portfolioRepository
            .findDeletedByIdAndUser(portfolioId, userId)
            .orElseThrow(() -> new PortfolioNotFoundException("Portafolio no encontrado"));
    assertCapacity(userId);
    assertNameFree(userId, portfolio.getName(), portfolioId);

    List<Portfolio> active = new ArrayList<>(portfolioRepository.findActiveByUser(userId));
    int position = Math.min(Math.max(portfolio.getSortOrder(), 0), active.size());
    boolean restoreDefault = portfolio.restore(OffsetDateTime.now(ZoneOffset.UTC));
    active.add(position, portfolio);
    for (int i = 0; i < active.size(); i++) {
      active.get(i).setSortOrder(i);
    }
    portfolioRepository.saveAllAndFlush(active);
    transactionLifecycle.restoreTransactions(userId, portfolioId);
    if (restoreDefault) {
      makeSoleDefault(userId, portfolio);
    }
    portfolioEntryPort.reconcilePortfolio(userId);
    auditLogService.log(AuditEventType.PORTFOLIO_RESTORED, "Portfolio restored", userId);
    return toResponse(userId, portfolio);
  }

  @Override
  @Transactional
  public void setLastActive(UUID userId, String scope) {
    String normalized = scope == null ? "" : scope.trim();
    if (PortfolioScope.OVERVIEW_LITERAL.equalsIgnoreCase(normalized)) {
      lastActivePort.setLastActivePortfolioId(userId, PortfolioScope.OVERVIEW_LITERAL);
      return;
    }
    UUID id;
    try {
      id = UUID.fromString(normalized);
    } catch (IllegalArgumentException ex) {
      throw new PortfolioScopeInvalidException("El alcance debe ser 'overview' o un UUID");
    }
    requireActive(userId, id);
    lastActivePort.setLastActivePortfolioId(userId, id.toString());
  }

  // ── helpers ──────────────────────────────────────────────────────────────

  private Portfolio requireActive(UUID userId, UUID portfolioId) {
    // R10: ajeno, inexistente o borrado → el mismo 404.
    return portfolioRepository
        .findActiveByIdAndUser(portfolioId, userId)
        .orElseThrow(() -> new PortfolioNotFoundException("Portafolio no encontrado"));
  }

  private void assertCapacity(UUID userId) {
    if (portfolioRepository.countActiveByUser(userId) >= Portfolio.MAX_PORTFOLIOS_PER_USER) {
      throw new PortfolioLimitReachedException("Alcanzaste el máximo de 50 portafolios");
    }
  }

  private void assertNameFree(UUID userId, String name, UUID excludeId) {
    if (portfolioRepository.existsActiveName(userId, name, excludeId)) {
      throw new PortfolioNameTakenException("Ya existe un portafolio con ese nombre");
    }
  }

  private Portfolio saveOrNameTaken(Portfolio portfolio) {
    try {
      return portfolioRepository.saveAndFlush(portfolio);
    } catch (DataIntegrityViolationException ex) {
      // Carrera contra un índice único parcial: R4 (predeterminado) o R1 (nombre).
      if (portfolio.isDefault() && violates(ex, DEFAULT_INDEX)) {
        throw new DefaultPortfolioRaceException(ex);
      }
      throw new PortfolioNameTakenException("Ya existe un portafolio con ese nombre");
    }
  }

  private static boolean violates(Throwable ex, String constraintName) {
    for (Throwable t = ex; t != null; t = t.getCause()) {
      String message = t.getMessage();
      if (message != null && message.contains(constraintName)) {
        return true;
      }
      if (t.getCause() == t) {
        break;
      }
    }
    return false;
  }

  /** Señal interna para reintentar la creación cuando otra petición tomó la estrella (R4). */
  private static final class DefaultPortfolioRaceException extends RuntimeException {
    DefaultPortfolioRaceException(Throwable cause) {
      super(cause);
    }
  }

  private void makeSoleDefault(UUID userId, Portfolio target) {
    List<Portfolio> active = portfolioRepository.findActiveByUser(userId);
    for (Portfolio p : active) {
      if (p.isDefault() && !p.getPortfolioId().equals(target.getPortfolioId())) {
        p.setDefault(false);
      }
    }
    // Primero se libera el índice único parcial y luego se marca el nuevo.
    portfolioRepository.saveAllAndFlush(active);
    target.setDefault(true);
    portfolioRepository.saveAndFlush(target);
  }

  private PortfolioResponse replay(
      UUID userId, PortfolioIdempotencyRecord record, String requestHash) {
    if (!record.getRequestHash().equals(requestHash)) {
      throw new PortfolioIdempotencyConflictException(
          "La Idempotency-Key ya se usó con otra solicitud");
    }
    return portfolioRepository
        .findActiveByIdAndUser(record.getResultPortfolioId(), userId)
        .map(p -> toResponse(userId, p))
        .orElseThrow(() -> new PortfolioNotFoundException("Portafolio no encontrado"));
  }

  private PortfolioResponse toResponseWithSummary(
      UUID userId, Portfolio p, PresentationCurrency displayCurrency, String currencyCode) {
    List<PortfolioEntry> entries = portfolioEntryRepository.findByPortfolioId(p.getPortfolioId());
    PortfolioSummarySnapshot summary =
        computeSummary(userId, p, entries, displayCurrency, currencyCode);
    PortfolioIcon icon = p.toIcon();
    return new PortfolioResponse(
        p.getPortfolioId(),
        p.getName(),
        new PortfolioResponse.IconView(icon.type(), icon.emoji()),
        p.getColorToken(),
        p.isDefault(),
        p.isIncludeInOverview(),
        p.getSortOrder(),
        p.getCreatedAt(),
        transactionLifecycle.countTransactions(userId, p.getPortfolioId()),
        entries.size(),
        summary);
  }

  private PortfolioSummarySnapshot computeSummary(
      UUID userId,
      Portfolio p,
      List<PortfolioEntry> entries,
      PresentationCurrency displayCurrency,
      String currencyCode) {
    if (entries.isEmpty()) {
      return new PortfolioSummarySnapshot(
          BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), currencyCode, null, null);
    }
    List<PortfolioEntryResponse> presented =
        entryPresentationService.present(entries, displayCurrency);
    BigDecimal marketValue = BigDecimal.ZERO;
    BigDecimal invested = BigDecimal.ZERO;
    BigDecimal unrealized = BigDecimal.ZERO;
    for (PortfolioEntryResponse row : presented) {
      if (row.currentValue() != null) {
        marketValue = marketValue.add(row.currentValue());
      }
      if (row.totalInvested() != null) {
        invested = invested.add(row.totalInvested());
      }
      if (row.totalProfitLoss() != null) {
        unrealized = unrealized.add(row.totalProfitLoss());
      }
    }
    BigDecimal unrealizedPct =
        invested.compareTo(BigDecimal.ZERO) > 0
            ? unrealized.multiply(BigDecimal.valueOf(100)).divide(invested, 2, RoundingMode.HALF_UP)
            : null;
    BigDecimal change24hPct = resolveChange24hPercent(userId, p.getPortfolioId(), displayCurrency);
    return new PortfolioSummarySnapshot(
        marketValue.setScale(2, RoundingMode.HALF_UP), currencyCode, change24hPct, unrealizedPct);
  }

  private BigDecimal resolveChange24hPercent(
      UUID userId, UUID portfolioId, PresentationCurrency displayCurrency) {
    try {
      var daily =
          dailySummaryUseCase.getDailySummary(
              userId, PortfolioScope.workspace(portfolioId), null, displayCurrency);
      if (daily != null && daily.totals() != null) {
        return daily.totals().dayReturnPercent();
      }
    } catch (RuntimeException ignored) {
      // B2: sin cierre previo disponible no falla el listado del sidebar.
    }
    return null;
  }

  private PortfolioResponse toResponse(UUID userId, Portfolio p) {
    PortfolioIcon icon = p.toIcon();
    return new PortfolioResponse(
        p.getPortfolioId(),
        p.getName(),
        new PortfolioResponse.IconView(icon.type(), icon.emoji()),
        p.getColorToken(),
        p.isDefault(),
        p.isIncludeInOverview(),
        p.getSortOrder(),
        p.getCreatedAt(),
        transactionLifecycle.countTransactions(userId, p.getPortfolioId()),
        portfolioEntryRepository.countByPortfolioId(p.getPortfolioId()));
  }

  private static String normalizeKey(String raw) {
    if (raw == null || raw.isBlank() || raw.trim().length() > MAX_KEY_LENGTH) {
      throw new PortfolioInvalidRequestException(
          "Idempotency-Key es obligatoria y debe medir hasta 200 caracteres");
    }
    return raw.trim();
  }

  private static String hash(CreatePortfolioRequest r) {
    String canonical =
        r.name().trim()
            + "|"
            + r.icon().type()
            + "|"
            + (r.icon().emoji() == null ? "" : r.icon().emoji())
            + "|"
            + r.colorToken();
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException(ex);
    }
  }
}
