package com.mx.cryptomonitor.unit.portfolio.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.asset.application.port.in.AssetCatalogQueryPort;
import com.mx.cryptomonitor.asset.application.port.in.BmvIssueQueryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.AssetPricePort;
import com.mx.cryptomonitor.marketdata.application.port.out.CryptoHistoricalPricePort;
import com.mx.cryptomonitor.marketdata.application.port.out.FxRateHistoryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.FxRatePort;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingQuote;
import com.mx.cryptomonitor.marketdata.application.port.out.ListingQuotePort.ListingRef;
import com.mx.cryptomonitor.marketdata.application.port.out.MarketCalendarQueryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.MarketDataProvider;
import com.mx.cryptomonitor.marketdata.application.port.out.StockSplitPort;
import com.mx.cryptomonitor.marketdata.application.port.out.UsdMxnRateDetail;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioEntryResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioHoldingsPerformanceResponse;
import com.mx.cryptomonitor.portfolio.application.mapper.PortfolioEntryMapper;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioTransactionSnapshot;
import com.mx.cryptomonitor.portfolio.application.port.out.TransactionHistoryPort;
import com.mx.cryptomonitor.portfolio.application.service.CurrencyConverter;
import com.mx.cryptomonitor.portfolio.application.service.CurrentAssetPriceResolver;
import com.mx.cryptomonitor.portfolio.application.service.CurrentAssetPriceResolver.PriceSource;
import com.mx.cryptomonitor.portfolio.application.service.CurrentAssetPriceResolver.QuotedPrice;
import com.mx.cryptomonitor.portfolio.application.service.MoneyPresentationConverter;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioEntryPresentationService;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioService;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioService.ConvertedCost;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioEntry;
import com.mx.cryptomonitor.portfolio.domain.model.PresentationCurrency;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioEntryRepository;

/**
 * Cada posición se calcula en su moneda y se convierte solo al presentar (ADR-0032 F1).
 *
 * <p>Tipos de cambio: 17.50 el 17-sep-2026 (compras en pesos), 20.00 el 2-mar-2026 (compras en
 * dólares) y 18.50 hoy. MELIN es la compra real del estado de cuenta de GBM.
 */
class PositionCurrencyTest {

  private static final UUID USER = UUID.randomUUID();
  private static final OffsetDateTime SEP_17 =
      OffsetDateTime.of(2026, 9, 17, 15, 0, 0, 0, ZoneOffset.UTC);
  private static final OffsetDateTime MAR_2 =
      OffsetDateTime.of(2026, 3, 2, 15, 0, 0, 0, ZoneOffset.UTC);

  private final PortfolioEntryRepository repository = mock(PortfolioEntryRepository.class);
  private final AssetPricePort assetPricePort = mock(AssetPricePort.class);
  private final MarketDataProvider usChain = mock(MarketDataProvider.class);
  private final FxRatePort fxRatePort = mock(FxRatePort.class);
  private final FxRateHistoryPort fxHistory = mock(FxRateHistoryPort.class);
  private final ListingQuotePort listingQuotes = mock(ListingQuotePort.class);
  private final BmvIssueQueryPort bmvIssues = mock(BmvIssueQueryPort.class);
  private final TransactionHistoryPort history = mock(TransactionHistoryPort.class);
  private final AssetCatalogQueryPort catalog = mock(AssetCatalogQueryPort.class);
  private final MarketCalendarQueryPort calendar = mock(MarketCalendarQueryPort.class);

  private final CurrencyConverter converter = new CurrencyConverter(fxRatePort, fxHistory);
  private final CurrentAssetPriceResolver resolver =
      new CurrentAssetPriceResolver(
          assetPricePort,
          usChain,
          fxRatePort,
          listingQuotes,
          bmvIssues,
          Clock.fixed(Instant.parse("2026-11-21T18:00:00Z"), ZoneOffset.UTC));
  private final PortfolioService service =
      new PortfolioService(
          repository,
          resolver,
          assetPricePort,
          mock(CryptoHistoricalPricePort.class),
          catalog,
          history,
          mock(StockSplitPort.class),
          converter);

  @BeforeEach
  void setUp() {
    when(fxRatePort.usdMxnRate()).thenReturn(Optional.of(new BigDecimal("18.50")));
    when(fxRatePort.usdMxnRateDetail())
        .thenReturn(
            Optional.of(
                new UsdMxnRateDetail(
                    new BigDecimal("18.50"),
                    "BANXICO",
                    OffsetDateTime.of(2026, 11, 21, 12, 0, 0, 0, ZoneOffset.UTC))));
    when(fxHistory.usdMxnRateOn(LocalDate.of(2026, 9, 17)))
        .thenReturn(Optional.of(new BigDecimal("17.50")));
    when(fxHistory.usdMxnRateOn(LocalDate.of(2026, 3, 2)))
        .thenReturn(Optional.of(new BigDecimal("20.00")));

    when(listingQuotes.routes("XMEX")).thenReturn(true);
    when(listingQuotes.latest(new ListingRef("MELIN", "XMEX", null)))
        .thenReturn(Optional.of(quote("33890", "MXN")));
    when(listingQuotes.latest(new ListingRef("NVDA", "XMEX", null)))
        .thenReturn(Optional.of(quote("3400", "MXN")));
    when(usChain.getLatest("NVDA")).thenReturn(Optional.of(new BigDecimal("185")));
    when(usChain.getLatest("GOOGL")).thenReturn(Optional.of(new BigDecimal("150")));

    when(history.getTransactionsByUser(USER))
        .thenReturn(
            List.of(
                buy("NVDA", "1", "180", "0", "USD", "XNAS", MAR_2),
                buy("GOOGL", "1", "134", "0.99", "USD", "XNAS", MAR_2),
                buy("MELIN", "1", "31562.38", "91.52", "MXN", "XMEX", SEP_17),
                buy("NVDA", "2", "3307", "19.17", "MXN", "XMEX", SEP_17)));
    when(repository.findByUserId(USER)).thenReturn(List.of());
  }

  @Test
  void melinIsValuedInPesosWithTheBmvPrice() {
    PortfolioEntry melin = reconciled().get("MELIN|MXN");

    assertThat(melin.getPositionCurrency()).isEqualTo("MXN");
    // Lo que dice el estado de cuenta: 31,562.38 + 91.52 de comisión.
    assertThat(melin.getTotalInvested()).isEqualByComparingTo("31653.90");
    assertThat(melin.getCurrentValue()).isEqualByComparingTo("33890.00");
    assertThat(melin.getTotalProfitLoss()).isEqualByComparingTo("2236.10");
  }

  @Test
  void nvdaInPesosAndNvdaInDollarsAreTwoPositions() {
    Map<String, PortfolioEntry> positions = reconciled();

    PortfolioEntry pesos = positions.get("NVDA|MXN");
    assertThat(pesos.getTotalQuantity()).isEqualByComparingTo("2");
    assertThat(pesos.getTotalInvested()).isEqualByComparingTo("6633.17");
    assertThat(pesos.getCurrentValue()).isEqualByComparingTo("6800.00");

    PortfolioEntry dollars = positions.get("NVDA|USD");
    assertThat(dollars.getTotalQuantity()).isEqualByComparingTo("1");
    assertThat(dollars.getTotalInvested()).isEqualByComparingTo("180");
    assertThat(dollars.getCurrentValue()).isEqualByComparingTo("185.00");
  }

  @Test
  void costInAnotherCurrencyUsesTheRateOfEachPurchaseDay() {
    List<PortfolioEntry> entries = withIds(reconciled().values());

    Map<UUID, ConvertedCost> inPesos = service.costIn(USER, entries, "MXN");

    // GOOGL: (134 + 0.99) × 20.00 del 2-mar; MELIN ya está en pesos y no se convierte.
    assertThat(inPesos.get(idOf(entries, "GOOGL", "USD")).totalInvested())
        .isEqualByComparingTo("2699.80");
    assertThat(inPesos).doesNotContainKey(idOf(entries, "MELIN", "MXN"));
  }

  @Test
  void googlInDollarsShownInPesosConvertsCostAtPurchaseRateAndValueAtTodaysRate() {
    List<PortfolioEntry> entries = withIds(reconciled().values());
    PortfolioEntry googl = byPosition(entries).get("GOOGL|USD");

    PortfolioEntryResponse shown = presentation().present(googl, PresentationCurrency.MXN);

    assertThat(shown.totalInvested()).isEqualByComparingTo("2699.80");
    assertThat(shown.currentValue()).isEqualByComparingTo("2775.00");
    assertThat(shown.totalProfitLoss()).isEqualByComparingTo("75.20");
  }

  @Test
  void melinShowsTheStatementCostInPesosAndItsOwnReturnInDollars() {
    List<PortfolioEntry> entries = withIds(reconciled().values());
    PortfolioEntry melin = byPosition(entries).get("MELIN|MXN");

    PortfolioEntryResponse inPesos = presentation().present(melin, PresentationCurrency.MXN);
    PortfolioEntryResponse inDollars = presentation().present(melin, PresentationCurrency.USD);

    assertThat(inPesos.totalInvested()).isEqualByComparingTo("31653.90");
    assertThat(inPesos.totalProfitLoss()).isEqualByComparingTo("2236.10");
    // En dólares el rendimiento es otro, y es correcto: el peso se depreció de 17.50 a 18.50.
    assertThat(inDollars.totalInvested()).isEqualByComparingTo("1808.79");
    assertThat(inDollars.currentValue()).isEqualByComparingTo("1831.89");
    assertThat(inDollars.totalProfitLoss()).isEqualByComparingTo("23.10");
  }

  @Test
  void performanceIsSummedInTheRequestedCurrency() {
    when(history.getTransactionsByUser(USER))
        .thenReturn(List.of(buy("MELIN", "1", "31562.38", "91.52", "MXN", "XMEX", SEP_17)));
    PortfolioHoldingsPerformanceResponse pesos =
        service.getHoldingsPerformanceByPortfolioId(USER, "overview", "ALL", "MXN");
    PortfolioHoldingsPerformanceResponse dollars =
        service.getHoldingsPerformanceByPortfolioId(USER, "overview", "ALL", "USD");

    assertThat(pesos.costBasis()).isEqualByComparingTo("31653.90");
    assertThat(pesos.unrealizedPnl()).isEqualByComparingTo("2236.10");
    assertThat(dollars.costBasis()).isEqualByComparingTo("1808.79");
    assertThat(dollars.unrealizedPnl()).isEqualByComparingTo("23.10");
  }

  @Test
  void withoutABmvPriceASicListingIsDerivedFromItsUsReference() {
    when(listingQuotes.latest(new ListingRef("MELIN", "XMEX", null))).thenReturn(Optional.empty());
    when(bmvIssues.referenceTicker("MELIN")).thenReturn(Optional.of("MELI"));
    when(usChain.getLatest("MELI")).thenReturn(Optional.of(new BigDecimal("1832")));

    Optional<QuotedPrice> price = resolver.currentQuote("MELIN", "STOCK", "XMEX", List::of);

    assertThat(price).isPresent();
    assertThat(price.get().amount()).isEqualByComparingTo("33892.00");
    assertThat(price.get().currency()).isEqualTo("MXN");
    assertThat(price.get().source()).isEqualTo(PriceSource.DERIVED_FX);
  }

  @Test
  void aMexicanIssuerWithoutBmvPriceHasNoDerivedPrice() {
    when(listingQuotes.latest(any())).thenReturn(Optional.empty());
    when(bmvIssues.referenceTicker("FMTY14")).thenReturn(Optional.empty());

    assertThat(resolver.currentQuote("FMTY14", "STOCK", "XMEX", List::of)).isEmpty();
  }

  /** La migración marcó USD todas las filas; las de FOREX y bonos ya guardaban pesos. */
  @Test
  void pesoPositionMarkedAsDollarsIsRelabeledInPlace() {
    PortfolioEntry mislabeled = storedInDollars("USDMXN", "FOREX", "121", "2315.99", "121.00");
    UUID id = mislabeled.getPortfolioEntryId();
    when(repository.findByUserId(USER)).thenReturn(List.of(mislabeled));
    when(history.getTransactionsByUser(USER))
        .thenReturn(
            List.of(
                operation("USDMXN", "FOREX", "BUY", "6", "19.175", "MXN", null, SEP_17),
                operation("USDMXN", "FOREX", "BUY", "115", "19.13865", "MXN", null, SEP_17)));

    PortfolioEntry fixed = reconciled().get("USDMXN|MXN");

    assertThat(fixed.getPortfolioEntryId()).isEqualTo(id);
    assertThat(fixed.getTotalInvested()).isEqualByComparingTo("2315.99475");
    // 121 dólares a 18.50: antes valían "121.00" y mostraban una pérdida falsa de 2,194.99.
    assertThat(fixed.getCurrentValue()).isEqualByComparingTo("2238.50");
    assertThat(fixed.getTotalProfitLoss()).isEqualByComparingTo("-77.49");
    verify(repository, never()).deleteAllInBatch(any());
  }

  /** Los dividendos de NVDA en el SIC llegan en dólares: no son una posición en dólares. */
  @Test
  void dollarDividendsDoNotKeepAPesoPositionInDollars() {
    PortfolioEntry mislabeled = storedInDollars("NVDA", "STOCK", "2", "357.58", "251.86");
    mislabeled.setMic("XNAS");
    mislabeled.setCompositeFigi("BBG000BBJQV0");
    mislabeled.setQuoteCurrency("USD");
    UUID id = mislabeled.getPortfolioEntryId();
    when(repository.findByUserId(USER)).thenReturn(List.of(mislabeled));
    when(history.getTransactionsByUser(USER))
        .thenReturn(
            List.of(
                buy("NVDA", "2", "3307", "0", "MXN", "XMEX", SEP_17),
                operation("NVDA", "STOCK", "DIVIDEND", "0", "0", "USD", "XNAS", SEP_17)));

    Map<String, PortfolioEntry> positions = reconciled();

    assertThat(positions).containsOnlyKeys("NVDA|MXN");
    PortfolioEntry nvda = positions.get("NVDA|MXN");
    assertThat(nvda.getPortfolioEntryId()).isEqualTo(id);
    assertThat(nvda.getTotalInvested()).isEqualByComparingTo("6614");
    assertThat(nvda.getCurrentValue()).isEqualByComparingTo("6800.00");
    // El listado de EUA ya no es el suyo: se vuelve a sellar con el de sus compras.
    assertThat(nvda.getMic()).isNull();
    assertThat(nvda.getCompositeFigi()).isNull();
    assertThat(nvda.getQuoteCurrency()).isNull();
  }

  @Test
  void positionWithPurchasesInBothCurrenciesKeepsItsDollarRowAndGetsAPesoOne() {
    PortfolioEntry mixed = storedInDollars("NVDA", "STOCK", "3", "537.58", "555.00");
    UUID id = mixed.getPortfolioEntryId();
    when(repository.findByUserId(USER)).thenReturn(List.of(mixed));
    when(history.getTransactionsByUser(USER))
        .thenReturn(
            List.of(
                buy("NVDA", "2", "3307", "0", "MXN", "XMEX", SEP_17),
                buy("NVDA", "1", "180", "0", "USD", "XNAS", MAR_2)));

    Map<String, PortfolioEntry> positions = reconciled();

    assertThat(positions.get("NVDA|USD").getPortfolioEntryId()).isEqualTo(id);
    assertThat(positions.get("NVDA|USD").getTotalQuantity()).isEqualByComparingTo("1");
    assertThat(positions.get("NVDA|MXN").getPortfolioEntryId()).isNotEqualTo(id);
    assertThat(positions.get("NVDA|MXN").getTotalQuantity()).isEqualByComparingTo("2");
  }

  private Map<String, PortfolioEntry> reconciled() {
    List<PortfolioEntry> saved = new ArrayList<>();
    when(repository.saveAll(anyList()))
        .thenAnswer(
            inv -> {
              List<PortfolioEntry> list = inv.getArgument(0);
              saved.addAll(list);
              return list;
            });
    service.reconcilePortfolio(USER);
    return byPosition(saved);
  }

  private PortfolioEntryPresentationService presentation() {
    return new PortfolioEntryPresentationService(
        new PortfolioEntryMapper(),
        new MoneyPresentationConverter(fxRatePort),
        catalog,
        calendar,
        service,
        converter);
  }

  private static Map<String, PortfolioEntry> byPosition(
      java.util.Collection<PortfolioEntry> entries) {
    return entries.stream()
        .collect(
            Collectors.toMap(
                e -> e.getAssetSymbol() + "|" + e.getPositionCurrency(), Function.identity()));
  }

  private static List<PortfolioEntry> withIds(java.util.Collection<PortfolioEntry> entries) {
    entries.forEach(
        e -> {
          e.setPortfolioEntryId(UUID.randomUUID());
          e.setUserId(USER);
        });
    return List.copyOf(entries);
  }

  private static UUID idOf(List<PortfolioEntry> entries, String symbol, String currency) {
    return byPosition(entries).get(symbol + "|" + currency).getPortfolioEntryId();
  }

  private static ListingQuote quote(String price, String currency) {
    return new ListingQuote(
        new BigDecimal(price), currency, Instant.parse("2026-11-21T17:55:00Z"), "databursatil");
  }

  private static PortfolioEntry storedInDollars(
      String symbol, String type, String quantity, String invested, String value) {
    PortfolioEntry entry =
        PortfolioEntry.builder()
            .userId(USER)
            .assetSymbol(symbol)
            .assetType(type)
            .positionCurrency("USD")
            .totalQuantity(new BigDecimal(quantity))
            .totalInvested(new BigDecimal(invested))
            .currentValue(new BigDecimal(value))
            .build();
    entry.setPortfolioEntryId(UUID.randomUUID());
    return entry;
  }

  private static PortfolioTransactionSnapshot buy(
      String symbol,
      String quantity,
      String price,
      String fee,
      String currency,
      String mic,
      OffsetDateTime date) {
    return snapshot(symbol, "STOCK", "BUY", quantity, price, fee, currency, mic, date);
  }

  private static PortfolioTransactionSnapshot operation(
      String symbol,
      String assetType,
      String type,
      String quantity,
      String price,
      String currency,
      String mic,
      OffsetDateTime date) {
    return snapshot(symbol, assetType, type, quantity, price, "0", currency, mic, date);
  }

  private static PortfolioTransactionSnapshot snapshot(
      String symbol,
      String assetType,
      String type,
      String quantity,
      String price,
      String fee,
      String currency,
      String mic,
      OffsetDateTime date) {
    BigDecimal qty = new BigDecimal(quantity);
    BigDecimal unit = new BigDecimal(price);
    return new PortfolioTransactionSnapshot(
        symbol,
        assetType,
        type,
        null,
        qty,
        qty.multiply(unit),
        unit,
        new BigDecimal(fee),
        null,
        date,
        currency,
        null,
        null,
        null,
        null,
        mic);
  }
}
