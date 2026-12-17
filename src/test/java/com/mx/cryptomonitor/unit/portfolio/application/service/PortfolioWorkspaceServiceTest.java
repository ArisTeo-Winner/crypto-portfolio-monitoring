package com.mx.cryptomonitor.unit.portfolio.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.mx.cryptomonitor.portfolio.application.dto.request.CreatePortfolioRequest;
import com.mx.cryptomonitor.portfolio.application.dto.request.CreatePortfolioRequest.IconRequest;
import com.mx.cryptomonitor.portfolio.application.dto.response.DeletePortfolioResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioResponse;
import com.mx.cryptomonitor.portfolio.application.port.in.GetDailySummaryUseCase;
import com.mx.cryptomonitor.portfolio.application.port.in.PortfolioEntryPort;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioTransactionLifecyclePort;
import com.mx.cryptomonitor.portfolio.application.service.MoneyPresentationConverter;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioEntryPresentationService;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioWorkspaceService;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioIdempotencyConflictException;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioInvalidRequestException;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioLastOneException;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioLimitReachedException;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioNameTakenException;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioNotFoundException;
import com.mx.cryptomonitor.portfolio.domain.model.Portfolio;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioIconType;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioIdempotencyRecord;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioIdempotencyStatus;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioEntryRepository;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioIdempotencyRepository;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioRepository;
import com.mx.cryptomonitor.user.application.port.in.UserLastActivePortfolioPort;
import com.mx.cryptomonitor.user.application.service.AuditLogService;

@ExtendWith(MockitoExtension.class)
class PortfolioWorkspaceServiceTest {

  @Mock private PortfolioRepository portfolioRepository;
  @Mock private PortfolioEntryRepository portfolioEntryRepository;
  @Mock private PortfolioIdempotencyRepository idempotencyRepository;
  @Mock private PortfolioTransactionLifecyclePort transactionLifecycle;
  @Mock private PortfolioEntryPort portfolioEntryPort;
  @Mock private UserLastActivePortfolioPort lastActivePort;
  @Mock private AuditLogService auditLogService;
  @Mock private PortfolioEntryPresentationService entryPresentationService;
  @Mock private MoneyPresentationConverter moneyPresentationConverter;
  @Mock private GetDailySummaryUseCase dailySummaryUseCase;

  private PlatformTransactionManager transactionManager;
  private PortfolioWorkspaceService service;
  private UUID userId;

  @BeforeEach
  void setUp() {
    transactionManager = mock(PlatformTransactionManager.class);
    service =
        new PortfolioWorkspaceService(
            portfolioRepository,
            portfolioEntryRepository,
            idempotencyRepository,
            transactionLifecycle,
            portfolioEntryPort,
            lastActivePort,
            auditLogService,
            entryPresentationService,
            moneyPresentationConverter,
            dailySummaryUseCase,
            new TransactionTemplate(transactionManager));
    userId = UUID.randomUUID();
  }

  @Test
  void createRejectsForbiddenNameCharacters() {
    when(idempotencyRepository.findByUserIdAndOperationScopeAndIdempotencyKey(any(), any(), any()))
        .thenReturn(Optional.empty());
    var req =
        new CreatePortfolioRequest(
            "<script>", new IconRequest(PortfolioIconType.GENERATED, null), 1);
    assertThatThrownBy(() -> service.create(userId, "k1", req))
        .isInstanceOf(PortfolioInvalidRequestException.class);
  }

  @Test
  void createRejectsDisallowedEmoji() {
    when(idempotencyRepository.findByUserIdAndOperationScopeAndIdempotencyKey(any(), any(), any()))
        .thenReturn(Optional.empty());
    var req =
        new CreatePortfolioRequest("Crypto", new IconRequest(PortfolioIconType.EMOJI, "💩"), 1);
    assertThatThrownBy(() -> service.create(userId, "k1", req))
        .isInstanceOf(PortfolioInvalidRequestException.class);
  }

  @Test
  void createRejectsWhenLimitReached() {
    when(idempotencyRepository.findByUserIdAndOperationScopeAndIdempotencyKey(any(), any(), any()))
        .thenReturn(Optional.empty());
    when(portfolioRepository.countActiveByUser(userId))
        .thenReturn((long) Portfolio.MAX_PORTFOLIOS_PER_USER);
    var req =
        new CreatePortfolioRequest("Extra", new IconRequest(PortfolioIconType.GENERATED, null), 2);
    assertThatThrownBy(() -> service.create(userId, "k1", req))
        .isInstanceOf(PortfolioLimitReachedException.class);
  }

  @Test
  void createRejectsDuplicateName() {
    when(idempotencyRepository.findByUserIdAndOperationScopeAndIdempotencyKey(any(), any(), any()))
        .thenReturn(Optional.empty());
    when(portfolioRepository.countActiveByUser(userId)).thenReturn(1L);
    when(portfolioRepository.existsActiveName(userId, "Crypto", null)).thenReturn(true);
    var req =
        new CreatePortfolioRequest(
            " Crypto ", new IconRequest(PortfolioIconType.GENERATED, null), 2);
    assertThatThrownBy(() -> service.create(userId, "k1", req))
        .isInstanceOf(PortfolioNameTakenException.class);
  }

  @Test
  void createReplaysIdempotentRequestAndRejectsMismatch() {
    UUID pid = UUID.randomUUID();
    var req =
        new CreatePortfolioRequest("Crypto", new IconRequest(PortfolioIconType.GENERATED, null), 1);
    var otherReq =
        new CreatePortfolioRequest("Stocks", new IconRequest(PortfolioIconType.GENERATED, null), 1);

    Portfolio stored =
        Portfolio.builder()
            .portfolioId(pid)
            .userId(userId)
            .name("Crypto")
            .iconType(PortfolioIconType.GENERATED)
            .colorToken(1)
            .isDefault(true)
            .includeInOverview(true)
            .sortOrder(0)
            .createdAt(OffsetDateTime.now(ZoneOffset.UTC))
            .updatedAt(OffsetDateTime.now(ZoneOffset.UTC))
            .build();
    when(portfolioRepository.findActiveByIdAndUser(pid, userId)).thenReturn(Optional.of(stored));

    // Primero creamos hash real capturando el record guardado
    when(idempotencyRepository.findByUserIdAndOperationScopeAndIdempotencyKey(any(), any(), any()))
        .thenReturn(Optional.empty());
    when(portfolioRepository.countActiveByUser(userId)).thenReturn(0L);
    when(portfolioRepository.existsActiveName(userId, "Crypto", null)).thenReturn(false);
    when(portfolioRepository.findActiveByUser(userId)).thenReturn(List.of());
    when(portfolioRepository.saveAndFlush(any(Portfolio.class))).thenReturn(stored);
    var savedCap = org.mockito.ArgumentCaptor.forClass(PortfolioIdempotencyRecord.class);
    PortfolioResponse first = service.create(userId, "same-key", req);
    verify(idempotencyRepository).save(savedCap.capture());
    assertThat(first.id()).isEqualTo(pid);

    PortfolioIdempotencyRecord rec = savedCap.getValue();
    rec.setStatus(PortfolioIdempotencyStatus.COMPLETED);
    when(idempotencyRepository.findByUserIdAndOperationScopeAndIdempotencyKey(
            userId, "portfolios:create", "same-key"))
        .thenReturn(Optional.of(rec));

    PortfolioResponse replayed = service.create(userId, "same-key", req);
    assertThat(replayed.id()).isEqualTo(pid);

    assertThatThrownBy(() -> service.create(userId, "same-key", otherReq))
        .isInstanceOf(PortfolioIdempotencyConflictException.class);
  }

  @Test
  void deleteRejectsLastPortfolio() {
    UUID pid = UUID.randomUUID();
    Portfolio only =
        Portfolio.builder().portfolioId(pid).userId(userId).name("Mi portafolio").build();
    when(portfolioRepository.findActiveByIdAndUser(pid, userId)).thenReturn(Optional.of(only));
    when(portfolioRepository.findActiveByUser(userId)).thenReturn(List.of(only));

    assertThatThrownBy(() -> service.delete(userId, pid))
        .isInstanceOf(PortfolioLastOneException.class);
  }

  @Test
  void deletePromotesNextDefaultAndClearsLastActive() {
    UUID p1Id = UUID.randomUUID();
    UUID p2Id = UUID.randomUUID();
    Portfolio p1 =
        Portfolio.builder()
            .portfolioId(p1Id)
            .userId(userId)
            .name("Default")
            .isDefault(true)
            .sortOrder(0)
            .build();
    Portfolio p2 =
        Portfolio.builder()
            .portfolioId(p2Id)
            .userId(userId)
            .name("Segundo")
            .isDefault(false)
            .sortOrder(1)
            .build();
    when(portfolioRepository.findActiveByIdAndUser(p1Id, userId)).thenReturn(Optional.of(p1));
    when(portfolioRepository.findActiveByUser(userId)).thenReturn(List.of(p1, p2));

    DeletePortfolioResponse res = service.delete(userId, p1Id);
    assertThat(res.id()).isEqualTo(p1Id);
    assertThat(p2.isDefault()).isTrue();
    assertThat(p2.getSortOrder()).isZero();
    verify(transactionLifecycle).softDeleteTransactions(eq(userId), eq(p1Id), any());
    verify(portfolioEntryRepository).deleteByPortfolioId(p1Id);
    verify(lastActivePort).clearLastActivePortfolioIdIfMatches(userId, p1Id);
  }

  @Test
  void getForeignPortfolioReturnsNotFound() {
    UUID foreignId = UUID.randomUUID();
    when(portfolioRepository.findActiveByIdAndUser(foreignId, userId)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.get(userId, foreignId))
        .isInstanceOf(PortfolioNotFoundException.class);
  }

  @Test
  void concurrentFirstCreateRetriesWithoutStarInsteadOfReportingNameTaken() {
    // Dos creaciones simultáneas con llaves distintas para una cuenta sin portafolios: la otra
    // petición ya tomó la estrella y el índice parcial de predeterminado rechaza esta (R4).
    Portfolio winner =
        Portfolio.builder()
            .portfolioId(UUID.randomUUID())
            .userId(userId)
            .name("Cripto")
            .isDefault(true)
            .sortOrder(0)
            .build();
    when(idempotencyRepository.findByUserIdAndOperationScopeAndIdempotencyKey(any(), any(), any()))
        .thenReturn(Optional.empty());
    when(portfolioRepository.countActiveByUser(userId)).thenReturn(0L, 1L);
    when(portfolioRepository.existsActiveName(userId, "Acciones", null)).thenReturn(false);
    when(portfolioRepository.findActiveByUser(userId)).thenReturn(List.of(), List.of(winner));
    when(portfolioRepository.saveAndFlush(any(Portfolio.class)))
        .thenThrow(uniqueViolation("uq_portfolios_active_user_default"))
        .thenAnswer(inv -> inv.getArgument(0));
    var req =
        new CreatePortfolioRequest(
            "Acciones", new IconRequest(PortfolioIconType.GENERATED, null), 2);

    PortfolioResponse created = service.create(userId, "key-b", req);

    assertThat(created.name()).isEqualTo("Acciones");
    assertThat(created.isDefault()).isFalse();
    assertThat(created.sortOrder()).isEqualTo(1);
    ArgumentCaptor<Portfolio> attempts = ArgumentCaptor.forClass(Portfolio.class);
    verify(portfolioRepository, times(2)).saveAndFlush(attempts.capture());
    assertThat(attempts.getAllValues())
        .extracting(Portfolio::isDefault)
        .containsExactly(true, false);
    // El primer intento se revierte completo (su llave de idempotencia no queda guardada).
    verify(transactionManager, times(1)).rollback(any());
    verify(idempotencyRepository, times(1)).save(any(PortfolioIdempotencyRecord.class));
  }

  @Test
  void concurrentCreateWithSameNameStillReportsNameTaken() {
    when(idempotencyRepository.findByUserIdAndOperationScopeAndIdempotencyKey(any(), any(), any()))
        .thenReturn(Optional.empty());
    when(portfolioRepository.countActiveByUser(userId)).thenReturn(1L);
    when(portfolioRepository.existsActiveName(userId, "Cripto", null)).thenReturn(false);
    when(portfolioRepository.findActiveByUser(userId))
        .thenReturn(
            List.of(
                Portfolio.builder()
                    .portfolioId(UUID.randomUUID())
                    .userId(userId)
                    .name("Otro")
                    .isDefault(true)
                    .build()));
    when(portfolioRepository.saveAndFlush(any(Portfolio.class)))
        .thenThrow(uniqueViolation("uq_portfolios_active_user_name"));
    var req =
        new CreatePortfolioRequest("Cripto", new IconRequest(PortfolioIconType.GENERATED, null), 2);

    assertThatThrownBy(() -> service.create(userId, "key-a", req))
        .isInstanceOf(PortfolioNameTakenException.class);
    verify(portfolioRepository, times(1)).saveAndFlush(any(Portfolio.class));
    verify(idempotencyRepository, never()).save(any(PortfolioIdempotencyRecord.class));
  }

  private static DataIntegrityViolationException uniqueViolation(String index) {
    return new DataIntegrityViolationException(
        "could not execute statement",
        new RuntimeException(
            "ERROR: duplicate key value violates unique constraint \"" + index + "\""));
  }
}
