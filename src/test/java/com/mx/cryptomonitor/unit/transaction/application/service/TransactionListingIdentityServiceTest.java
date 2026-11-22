package com.mx.cryptomonitor.unit.transaction.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import com.mx.cryptomonitor.asset.application.port.in.ListingIdentityQueryPort;
import com.mx.cryptomonitor.asset.application.port.in.ListingIdentityQueryPort.ListingIdentity;
import com.mx.cryptomonitor.portfolio.application.port.in.PortfolioListingIdentityPort;
import com.mx.cryptomonitor.shared.event.ListingIdentityRequestedEvent;
import com.mx.cryptomonitor.shared.event.ListingIdentityResolvedEvent;
import com.mx.cryptomonitor.transaction.application.port.out.PortfolioProjectionSyncPort;
import com.mx.cryptomonitor.transaction.application.service.TransactionListingIdentityService;
import com.mx.cryptomonitor.transaction.domain.model.AssetType;
import com.mx.cryptomonitor.transaction.domain.model.Transaction;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;
import com.mx.cryptomonitor.user.domain.model.User;

/** Sellado de identidad de listado en operaciones y posiciones (ADR-0040 F2). */
@ExtendWith(MockitoExtension.class)
class TransactionListingIdentityServiceTest {

  private static final String MELI_US = "BBG000GQPB11";
  private static final String MELI_MM = "BBG000K2KZP5";
  private static final String MELI_SHARE_CLASS = "BBG001SM32G3";

  @Mock private TransactionRepository transactionRepository;
  @Mock private ListingIdentityQueryPort listingIdentityQuery;
  @Mock private PortfolioListingIdentityPort portfolioListingIdentity;
  @Mock private ApplicationEventPublisher events;
  @Mock private PortfolioProjectionSyncPort portfolioProjectionSync;

  @InjectMocks private TransactionListingIdentityService service;

  @Test
  void sicPurchaseInPesosGetsMarketAndCurrencyEvenBeforeTheListingIsKnown() {
    Transaction meli = tx("MELI", AssetType.STOCK, null, "MXN", UUID.randomUUID());
    when(listingIdentityQuery.findResolved("MELI", null, "MXN")).thenReturn(Optional.empty());

    service.stampOnRegistration(meli);

    assertThat(meli.getMic()).isEqualTo("XMEX");
    assertThat(meli.getQuoteCurrency()).isEqualTo("MXN");
    assertThat(meli.getCompositeFigi()).isNull();
  }

  @Test
  void knownListingIsStampedOnRegistration() {
    Transaction meli = tx("MELI", AssetType.STOCK, null, "USD", UUID.randomUUID());
    when(listingIdentityQuery.findResolved("MELI", null, "USD"))
        .thenReturn(
            Optional.of(new ListingIdentity("US", "XNAS", "USD", MELI_US, MELI_SHARE_CLASS)));

    service.stampOnRegistration(meli);

    assertThat(meli.getCompositeFigi()).isEqualTo(MELI_US);
    assertThat(meli.getShareClassFigi()).isEqualTo(MELI_SHARE_CLASS);
    assertThat(meli.getMic()).isEqualTo("XNAS");
  }

  @Test
  void cryptoIsNeitherStampedNorRequested() {
    Transaction btc = tx("BTC", AssetType.CRYPTO, null, "USD", UUID.randomUUID());

    service.stampOnRegistration(btc);
    service.requestAfterRegistration(btc);

    assertThat(btc.getMic()).isNull();
    verifyNoInteractions(listingIdentityQuery, events);
  }

  @Test
  void registrationAsksAssetForTheListing() {
    Transaction crcl = tx("CRCL", AssetType.STOCK, "NYSE", "USD", UUID.randomUUID());

    service.requestAfterRegistration(crcl);

    verify(events).publishEvent(new ListingIdentityRequestedEvent("CRCL", "STOCK", "NYSE", "USD"));
  }

  @Test
  void resolvedListingStampsOnlyOperationsOfItsMarket() {
    UUID position = UUID.randomUUID();
    Transaction boughtInUs = tx("MELI", AssetType.STOCK, "NASDAQ", "USD", position);
    Transaction boughtInSic = tx("MELI", AssetType.STOCK, null, "MXN", position);
    when(transactionRepository.findByAssetSymbolAndAssetTypeInAndCompositeFigiIsNull(
            any(), anyList()))
        .thenReturn(List.of(boughtInUs, boughtInSic));
    when(transactionRepository.findByAssetSymbolOrderByTransactionDateAscCreatedAtAsc("MELI"))
        .thenReturn(List.of(boughtInUs, boughtInSic));
    when(transactionRepository.findByPortfolioEntryIdAndAssetTypeIn(any(), anyList()))
        .thenReturn(List.of(boughtInUs, boughtInSic));

    int stamped =
        service.stamp(
            new ListingIdentityResolvedEvent(
                "MELI", "MM", "XMEX", "MXN", MELI_MM, MELI_SHARE_CLASS));

    assertThat(stamped).isEqualTo(1);
    assertThat(boughtInSic.getCompositeFigi()).isEqualTo(MELI_MM);
    assertThat(boughtInUs.getCompositeFigi()).isNull();
    // La posición mezcla dos listados (uno aún sin resolver): no se sella su listado.
    verify(portfolioListingIdentity, never())
        .updateListingIdentity(any(), any(), any(), any(), any());
  }

  @Test
  void positionBoughtInASingleListingCarriesTheWholeIdentity() {
    UUID position = UUID.randomUUID();
    Transaction a = stamped(tx("CRCL", AssetType.STOCK, "NYSE", "USD", position), "BBG01T61V2V3");
    Transaction b = stamped(tx("CRCL", AssetType.STOCK, null, "USD", position), "BBG01T61V2V3");
    when(transactionRepository.findByPortfolioEntryIdAndAssetTypeIn(any(), anyList()))
        .thenReturn(List.of(a, b));

    service.refreshPosition(position);

    verify(portfolioListingIdentity)
        .updateListingIdentity(position, "BBG01T61V3Q7", "BBG01T61V2V3", "XNYS", "USD");
  }

  @Test
  void positionBoughtInTwoMarketsKeepsOnlyTheInstrument() {
    UUID position = UUID.randomUUID();
    Transaction us = stamped(tx("MELI", AssetType.STOCK, "NASDAQ", "USD", position), MELI_US);
    us.setShareClassFigi(MELI_SHARE_CLASS);
    Transaction sic = stamped(tx("MELI", AssetType.STOCK, null, "MXN", position), MELI_MM);
    sic.setShareClassFigi(MELI_SHARE_CLASS);
    when(transactionRepository.findByPortfolioEntryIdAndAssetTypeIn(any(), anyList()))
        .thenReturn(List.of(us, sic));

    service.refreshPosition(position);

    verify(portfolioListingIdentity)
        .updateListingIdentity(position, MELI_SHARE_CLASS, null, null, null);
  }

  @Test
  void aMexicanListingWithAnotherBmvTickerMovesItsPesoOperationsToThatTicker() {
    UUID owner = UUID.randomUUID();
    UUID newPosition = UUID.randomUUID();
    Transaction boughtInSic = owned(tx("MELI", AssetType.STOCK, null, "MXN", null), owner);
    Transaction boughtInUs = owned(tx("MELI", AssetType.STOCK, "NASDAQ", "USD", null), owner);
    when(transactionRepository.findByAssetSymbolAndAssetTypeInAndCompositeFigiIsNull(
            any(), anyList()))
        .thenReturn(List.of());
    when(transactionRepository.findByAssetSymbolOrderByTransactionDateAscCreatedAtAsc("MELI"))
        .thenReturn(List.of(boughtInUs, boughtInSic));
    when(portfolioProjectionSync.resolvePortfolioEntryId(owner, "MELIN", "MXN"))
        .thenReturn(Optional.of(newPosition));
    when(transactionRepository.findByPortfolioEntryIdAndAssetTypeIn(any(), anyList()))
        .thenReturn(List.of());

    service.stamp(
        new ListingIdentityResolvedEvent(
            "MELI", "MM", "XMEX", "MXN", MELI_MM, MELI_SHARE_CLASS, "MELIN"));

    // ADR-0032 D1: el comprobante dice "MELI N"; la BMV y su precio solo conocen MELIN.
    assertThat(boughtInSic.getAssetSymbol()).isEqualTo("MELIN");
    assertThat(boughtInSic.getPortfolioEntryId()).isEqualTo(newPosition);
    assertThat(boughtInUs.getAssetSymbol()).isEqualTo("MELI");
    verify(portfolioProjectionSync).reconcileUserPortfolio(owner);
  }

  @Test
  void theSingleSeriesAsteriskIsNotARename() {
    when(transactionRepository.findByAssetSymbolAndAssetTypeInAndCompositeFigiIsNull(
            any(), anyList()))
        .thenReturn(List.of());
    when(transactionRepository.findByAssetSymbolOrderByTransactionDateAscCreatedAtAsc("NVDA"))
        .thenReturn(List.of());

    service.stamp(
        new ListingIdentityResolvedEvent(
            "NVDA", "MM", "XMEX", "MXN", "BBG00ZZZZZZ1", "BBG001S5TZJ6", "NVDA*"));

    verifyNoInteractions(portfolioProjectionSync);
  }

  @Test
  void backfillRequestsEveryListingStillWithoutFigi() {
    when(transactionRepository.findDistinctListingsWithoutIdentity(anyList()))
        .thenReturn(
            List.<Object[]>of(
                new Object[] {"MELI", AssetType.STOCK, null, "MXN"},
                new Object[] {"VOO", AssetType.ETF, "NYSE", "USD"}));
    when(transactionRepository.findPortfolioEntryIdsWithIdentity(anyList())).thenReturn(List.of());

    assertThat(service.requestMissing()).isEqualTo(2);

    verify(events).publishEvent(new ListingIdentityRequestedEvent("MELI", "STOCK", null, "MXN"));
    verify(events).publishEvent(new ListingIdentityRequestedEvent("VOO", "ETF", "NYSE", "USD"));
  }

  private static Transaction tx(
      String symbol, AssetType type, String exchange, String currency, UUID position) {
    Transaction t = new Transaction();
    t.setAssetSymbol(symbol);
    t.setAssetType(type);
    t.setExchange(exchange);
    t.setCurrency(currency);
    t.setPortfolioEntryId(position);
    return t;
  }

  private static Transaction owned(Transaction t, UUID owner) {
    t.setUser(User.builder().id(owner).build());
    return t;
  }

  private static Transaction stamped(Transaction t, String composite) {
    t.setCompositeFigi(composite);
    t.setShareClassFigi("BBG01T61V3Q7");
    t.setMic(t.getCurrency().equals("MXN") ? "XMEX" : "XNYS");
    t.setQuoteCurrency(t.getCurrency());
    return t;
  }
}
