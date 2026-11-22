package com.mx.cryptomonitor.transaction.application.service;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.asset.application.port.in.ListingIdentityQueryPort;
import com.mx.cryptomonitor.asset.application.port.in.ListingIdentityQueryPort.ListingIdentity;
import com.mx.cryptomonitor.portfolio.application.port.in.PortfolioListingIdentityPort;
import com.mx.cryptomonitor.shared.event.ListingIdentityRequestedEvent;
import com.mx.cryptomonitor.shared.event.ListingIdentityResolvedEvent;
import com.mx.cryptomonitor.shared.identity.ListingMarkets;
import com.mx.cryptomonitor.transaction.application.port.in.ListingIdentityStampingUseCase;
import com.mx.cryptomonitor.transaction.application.port.out.PortfolioProjectionSyncPort;
import com.mx.cryptomonitor.transaction.domain.model.AssetType;
import com.mx.cryptomonitor.transaction.domain.model.Transaction;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Identidad del listado en operaciones y posiciones (ADR-0040 F2).
 *
 * <ul>
 *   <li>Al registrar: se sella lo que se sabe sin red (MIC y moneda de cotización deducidos de la
 *       bolsa y la moneda; el FIGI si el listado ya está resuelto) y se pide a {@code asset} que lo
 *       resuelva.
 *   <li>Cuando {@code asset} anuncia un listado resuelto: se sellan sus operaciones pendientes y se
 *       recalcula la identidad de las posiciones de ese listado.
 *   <li>Respaldo diario: se vuelven a pedir los listados de las operaciones que siguen sin FIGI.
 *   <li>Si el listado mexicano tiene otro ticker en la BMV ({@code MELI} → {@code MELIN}), sus
 *       operaciones pasan a ese ticker (ADR-0032 D1).
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class TransactionListingIdentityService implements ListingIdentityStampingUseCase {

  static final List<AssetType> ELIGIBLE = List.of(AssetType.STOCK, AssetType.ETF);
  // asset_symbol admite 10 caracteres.
  private static final Pattern BMV_SYMBOL = Pattern.compile("^[A-Z0-9][A-Z0-9.]{0,9}$");

  private final TransactionRepository transactionRepository;
  private final ListingIdentityQueryPort listingIdentityQuery;
  private final PortfolioListingIdentityPort portfolioListingIdentity;
  private final ApplicationEventPublisher events;
  private final PortfolioProjectionSyncPort portfolioProjectionSync;

  /** Antes de guardar una operación nueva. Solo lee la base; nunca llama a un proveedor. */
  public void stampOnRegistration(Transaction transaction) {
    if (!ELIGIBLE.contains(transaction.getAssetType())) {
      return;
    }
    String exchange = transaction.getExchange();
    String currency = transaction.getCurrency();
    Optional<String> code = ListingMarkets.compositeCode(exchange, currency);
    if (code.isEmpty()) {
      return;
    }
    transaction.setMic(ListingMarkets.mic(exchange, currency).orElse(null));
    transaction.setQuoteCurrency(ListingMarkets.quoteCurrency(code.get(), currency).orElse(null));
    listingIdentityQuery
        .findResolved(transaction.getAssetSymbol(), exchange, currency)
        .ifPresent(identity -> apply(transaction, identity));
  }

  /**
   * Después de guardar: pide el listado aunque ya esté sellado, porque el anuncio de vuelta es lo
   * que recalcula la identidad de la posición (fuera de esta transacción, que todavía la modifica).
   */
  public void requestAfterRegistration(Transaction transaction) {
    if (!ELIGIBLE.contains(transaction.getAssetType())) {
      return;
    }
    events.publishEvent(
        new ListingIdentityRequestedEvent(
            transaction.getAssetSymbol(),
            transaction.getAssetType().name(),
            transaction.getExchange(),
            transaction.getCurrency()));
  }

  /** Sella las operaciones pendientes del listado anunciado y recalcula sus posiciones. */
  @Override
  @Transactional
  public int stamp(ListingIdentityResolvedEvent event) {
    if (event.symbol() == null || event.compositeCode() == null) {
      return 0;
    }
    ListingIdentity identity =
        new ListingIdentity(
            event.compositeCode(),
            event.mic(),
            event.quoteCurrency(),
            event.compositeFigi(),
            event.shareClassFigi());

    List<Transaction> pending =
        transactionRepository
            .findByAssetSymbolAndAssetTypeInAndCompositeFigiIsNull(event.symbol(), ELIGIBLE)
            .stream()
            .filter(t -> belongsTo(t, event.compositeCode()))
            .toList();
    pending.forEach(t -> apply(t, identity));
    transactionRepository.saveAll(pending);

    Set<UUID> positions = new LinkedHashSet<>();
    transactionRepository
        .findByAssetSymbolOrderByTransactionDateAscCreatedAtAsc(event.symbol())
        .stream()
        .filter(t -> ELIGIBLE.contains(t.getAssetType()))
        .filter(t -> belongsTo(t, event.compositeCode()))
        .map(Transaction::getPortfolioEntryId)
        .filter(Objects::nonNull)
        .forEach(positions::add);
    positions.forEach(this::refreshPosition);

    if (!pending.isEmpty()) {
      log.info(
          "Identidad de listado {}/{} sellada en {} operaciones",
          event.symbol(),
          event.compositeCode(),
          pending.size());
    }
    bmvSymbol(event).ifPresent(bmv -> renameToBmvTicker(event.symbol(), bmv));
    return pending.size();
  }

  /**
   * Ticker de la BMV de un listado mexicano registrado con otro símbolo (ADR-0032 D1): {@code MELI}
   * en pesos es {@code MELIN} en la BMV. La serie única ({@code NVDA*}, {@code WALMEX*}) no forma
   * parte del símbolo, así que no renombra.
   */
  private static Optional<String> bmvSymbol(ListingIdentityResolvedEvent event) {
    if (!ListingMarkets.MX.equals(event.compositeCode()) || event.localTicker() == null) {
      return Optional.empty();
    }
    String local =
        event.localTicker().replace(" ", "").replaceAll("\\*$", "").toUpperCase(Locale.ROOT);
    if (!BMV_SYMBOL.matcher(local).matches() || local.equalsIgnoreCase(event.symbol())) {
      return Optional.empty();
    }
    return Optional.of(local);
  }

  /**
   * Pasa las operaciones en México del símbolo al ticker de la BMV y reconstruye las posiciones de
   * sus dueños: la posición se valúa con el precio de la BMV, que solo conoce ese ticker. Las
   * llaves de idempotencia de los comprobantes usan el texto original, así que reimportar no
   * duplica.
   */
  private void renameToBmvTicker(String symbol, String bmvSymbol) {
    List<Transaction> listed =
        transactionRepository
            .findByAssetSymbolOrderByTransactionDateAscCreatedAtAsc(symbol)
            .stream()
            .filter(t -> ELIGIBLE.contains(t.getAssetType()))
            .filter(t -> belongsTo(t, ListingMarkets.MX))
            .toList();
    if (listed.isEmpty()) {
      return;
    }
    listed.forEach(t -> t.setAssetSymbol(bmvSymbol));
    transactionRepository.saveAll(listed);

    Set<UUID> users = new LinkedHashSet<>();
    listed.stream().map(t -> t.getUser().getId()).forEach(users::add);
    users.forEach(portfolioProjectionSync::reconcileUserPortfolio);

    Set<UUID> positions = new LinkedHashSet<>();
    for (Transaction t : listed) {
      portfolioProjectionSync
          .resolvePortfolioEntryId(t.getUser().getId(), bmvSymbol, t.getCurrency())
          .ifPresent(
              id -> {
                t.setPortfolioEntryId(id);
                positions.add(id);
              });
    }
    transactionRepository.saveAll(listed);
    positions.forEach(this::refreshPosition);
    log.info(
        "{} operaciones de {} en la BMV pasan a {} (ADR-0032 D1); {} portafolios reconstruidos",
        listed.size(),
        symbol,
        bmvSymbol,
        users.size());
  }

  /**
   * La posición guarda el listado solo si todas sus operaciones son del mismo; si se compró en dos
   * mercados, guarda solo el instrumento.
   */
  @Transactional
  public void refreshPosition(UUID portfolioEntryId) {
    List<Transaction> transactions =
        transactionRepository
            .findByPortfolioEntryIdAndAssetTypeIn(portfolioEntryId, ELIGIBLE)
            .stream()
            // Los dividendos de un valor del SIC llegan en dólares: no dicen dónde se compró.
            .filter(t -> !"DIVIDEND".equalsIgnoreCase(t.getTransactionType()))
            .toList();
    if (transactions.isEmpty()) {
      return;
    }
    Set<String> shareClasses = new LinkedHashSet<>();
    Set<String> composites = new LinkedHashSet<>();
    for (Transaction t : transactions) {
      shareClasses.add(t.getShareClassFigi());
      composites.add(t.getCompositeFigi());
    }
    String shareClass =
        shareClasses.size() == 1 && !shareClasses.contains(null)
            ? shareClasses.iterator().next()
            : null;
    if (composites.size() == 1 && !composites.contains(null)) {
      Transaction first = transactions.get(0);
      portfolioListingIdentity.updateListingIdentity(
          portfolioEntryId,
          shareClass,
          first.getCompositeFigi(),
          first.getMic(),
          first.getQuoteCurrency());
    } else if (shareClass != null) {
      portfolioListingIdentity.updateListingIdentity(
          portfolioEntryId, shareClass, null, null, null);
    }
  }

  /**
   * Respaldo: pide los listados de las operaciones sin FIGI (filas anteriores a F2 o pedidos que se
   * perdieron) y recalcula las posiciones que ya tienen operaciones selladas.
   */
  @Override
  public int requestMissing() {
    List<Object[]> missing = transactionRepository.findDistinctListingsWithoutIdentity(ELIGIBLE);
    for (Object[] row : missing) {
      events.publishEvent(
          new ListingIdentityRequestedEvent(
              (String) row[0], ((AssetType) row[1]).name(), (String) row[2], (String) row[3]));
    }
    for (UUID position : transactionRepository.findPortfolioEntryIdsWithIdentity(ELIGIBLE)) {
      if (position != null) {
        refreshPosition(position);
      }
    }
    return missing.size();
  }

  private static boolean belongsTo(Transaction transaction, String compositeCode) {
    return ListingMarkets.compositeCode(transaction.getExchange(), transaction.getCurrency())
        .map(compositeCode::equals)
        .orElse(false);
  }

  private static void apply(Transaction transaction, ListingIdentity identity) {
    transaction.setCompositeFigi(identity.compositeFigi());
    transaction.setShareClassFigi(identity.shareClassFigi());
    if (identity.mic() != null) {
      transaction.setMic(identity.mic());
    }
    if (identity.quoteCurrency() != null) {
      transaction.setQuoteCurrency(identity.quoteCurrency());
    }
  }
}
