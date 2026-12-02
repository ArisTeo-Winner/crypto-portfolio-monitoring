package com.mx.cryptomonitor.portfolio.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.asset.application.port.in.AssetCatalogQueryPort;
import com.mx.cryptomonitor.asset.application.port.in.AssetCatalogQueryPort.ListingStatus;
import com.mx.cryptomonitor.marketdata.application.port.out.FxRateHistoryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.StockSplitPort;
import com.mx.cryptomonitor.marketdata.application.port.out.TradingSessionQueryPort;
import com.mx.cryptomonitor.portfolio.application.dto.response.DailySummaryResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.DailySummaryResponse.Row;
import com.mx.cryptomonitor.portfolio.application.dto.response.MoneyPresentation;
import com.mx.cryptomonitor.portfolio.application.port.out.MarketPriceHistoryPort;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioTransactionSnapshot;
import com.mx.cryptomonitor.portfolio.application.port.out.TransactionHistoryPort;
import com.mx.cryptomonitor.portfolio.application.service.CurrentAssetPriceResolver.PriceSource;
import com.mx.cryptomonitor.portfolio.application.service.CurrentAssetPriceResolver.QuotedPrice;
import com.mx.cryptomonitor.portfolio.application.service.MoneyPresentationConverter.PresentationContext;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioInvalidRequestException;
import com.mx.cryptomonitor.portfolio.domain.model.AssetType;
import com.mx.cryptomonitor.portfolio.domain.model.ChartResolution;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioEntry;
import com.mx.cryptomonitor.portfolio.domain.model.PresentationCurrency;
import com.mx.cryptomonitor.portfolio.domain.model.PricePoint;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioEntryRepository;

/** ADR-0046 D2: el "ayer" y el "hoy" de cada mercado, y los totales como suma de renglones. */
class GetDailySummaryServiceTest {

  private static final UUID USER = UUID.randomUUID();
  // Domingo: el mercado de EUA está cerrado. El jueves 26 fue Thanksgiving.
  private static final Instant SUNDAY = Instant.parse("2026-11-29T15:00:00Z");
  private static final LocalDate WEDNESDAY = LocalDate.of(2026, 11, 25);
  private static final LocalDate FRIDAY = LocalDate.of(2026, 11, 27);

  private final TransactionHistoryPort history = mock(TransactionHistoryPort.class);
  private final DailyPriceHistoryStore store = mock(DailyPriceHistoryStore.class);
  private final TradingSessionQueryPort sessions = mock(TradingSessionQueryPort.class);
  private final MarketPriceHistoryPort candles = mock(MarketPriceHistoryPort.class);
  private final CurrentAssetPriceResolver livePrices = mock(CurrentAssetPriceResolver.class);
  private final FxRateHistoryPort fixHistory = mock(FxRateHistoryPort.class);
  private final CurrencyConverter currencyConverter = mock(CurrencyConverter.class);
  private final MoneyPresentationConverter presentation = mock(MoneyPresentationConverter.class);
  private final AssetCatalogQueryPort catalog = mock(AssetCatalogQueryPort.class);
  private final PortfolioEntryRepository entries = mock(PortfolioEntryRepository.class);
  private GetDailySummaryService service;

  @BeforeEach
  void setUp() {
    service =
        new GetDailySummaryService(
            history,
            store,
            sessions,
            candles,
            livePrices,
            mock(StockSplitPort.class),
            fixHistory,
            currencyConverter,
            presentation,
            catalog,
            entries,
            Clock.fixed(SUNDAY, ZoneOffset.UTC));
    when(sessions.tradingToday("US")).thenReturn(Optional.empty());
    when(sessions.isOpenNow("US")).thenReturn(false);
    when(sessions.lastCompletedSession("US")).thenReturn(Optional.of(FRIDAY));
    when(sessions.previousSession("US", FRIDAY)).thenReturn(Optional.of(WEDNESDAY));
    base(PresentationCurrency.USD, BigDecimal.ONE);
  }

  @Test
  void aDayMoreThanAYearBackIsRejectedBeforeAnyProviderBackfill() {
    // Sin el tope, ?date=1900-01-01 haría que el almacén pidiera décadas de cierres para leer dos.
    assertThatThrownBy(
            () ->
                service.getDailySummary(
                    USER, LocalDate.of(1900, 1, 1), PresentationCurrency.USD))
        .isInstanceOf(PortfolioInvalidRequestException.class);
    assertThatThrownBy(
            () ->
                service.getDailySummary(
                    USER, LocalDate.of(2025, 11, 28), PresentationCurrency.USD))
        .isInstanceOf(PortfolioInvalidRequestException.class);
    verifyNoInteractions(history, store);
  }

  @Test
  void aDayWithinTheLastYearIsAccepted() {
    when(history.getTransactionsByUser(USER)).thenReturn(List.of());

    // 2025-11-29 es justo un año antes del domingo 2026-11-29: todavía se admite.
    assertThatCode(
            () ->
                service.getDailySummary(
                    USER, LocalDate.of(2025, 11, 29), PresentationCurrency.USD))
        .doesNotThrowAnyException();
  }

  @Test
  void onAWeekendItShowsTheLastSessionAgainstTheOneBefore() {
    when(history.getTransactionsByUser(USER)).thenReturn(List.of(buy("AWK", "2000", "70")));
    closes("AWK", "81.35", "80.80");

    DailySummaryResponse summary = service.getDailySummary(USER, null, PresentationCurrency.USD);

    Row awk = onlyRow(summary);
    assertThat(awk.reference().kind()).isEqualTo("PREVIOUS_SESSION");
    assertThat(awk.reference().previousDate()).isEqualTo(WEDNESDAY);
    assertThat(awk.reference().currentDate()).isEqualTo(FRIDAY);
    assertThat(awk.reference().live()).isFalse();
    assertThat(awk.priceMove()).isEqualByComparingTo("-1100.00");
    assertThat(summary.status()).isEqualTo("CLOSED");
    assertThat(summary.complete()).isTrue();
    assertThat(summary.totals().dayGain()).isEqualByComparingTo("-1100.00");
  }

  @Test
  void withoutThePreviousCloseTheRowStaysOutOfTheTotal() {
    when(history.getTransactionsByUser(USER)).thenReturn(List.of(buy("AWK", "2000", "70")));
    when(store.series(any(), eq(WEDNESDAY)))
        .thenReturn(List.of(point(FRIDAY, "80.80")));

    DailySummaryResponse summary = service.getDailySummary(USER, null, PresentationCurrency.USD);

    Row awk = onlyRow(summary);
    assertThat(awk.flags()).contains(GetDailySummaryService.NO_PREVIOUS_CLOSE);
    assertThat(awk.dayChange()).isNull();
    assertThat(summary.complete()).isFalse();
    assertThat(summary.missingPreviousClose()).containsExactly("AWK");
    assertThat(summary.totals().previousValue()).isEqualByComparingTo("0");
    assertThat(summary.totals().dayGain()).isEqualByComparingTo("0");
  }

  @Test
  void cryptoComparesAgainstMidnightUtcWithTheLivePrice() {
    PortfolioTransactionSnapshot btc =
        new PortfolioTransactionSnapshot(
            "BTC",
            "CRYPTO",
            "BUY",
            null,
            new BigDecimal("0.5"),
            new BigDecimal("40000"),
            new BigDecimal("80000"),
            BigDecimal.ZERO,
            null,
            OffsetDateTime.of(2026, 11, 1, 12, 0, 0, 0, ZoneOffset.UTC),
            "USD");
    when(history.getTransactionsByUser(USER)).thenReturn(List.of(btc));
    // Velas etiquetadas por su inicio: la del sábado 28 cierra a las 00:00 UTC del domingo.
    when(candles.getPriceHistory(eq(AssetType.CRYPTO), eq("BTC"), any(ChartResolution.class)))
        .thenReturn(
            List.of(
                point(LocalDate.of(2026, 11, 27), "89000"),
                point(LocalDate.of(2026, 11, 28), "90000")));
    when(livePrices.currentQuote(eq("BTC"), eq("CRYPTO"), any(), any()))
        .thenReturn(Optional.of(new QuotedPrice(new BigDecimal("91000"), "USD", PriceSource.MARKET)));

    DailySummaryResponse summary = service.getDailySummary(USER, null, PresentationCurrency.USD);

    Row row = onlyRow(summary);
    assertThat(row.reference().kind()).isEqualTo("UTC_MIDNIGHT");
    assertThat(row.reference().previousDate()).isEqualTo(LocalDate.of(2026, 11, 28));
    assertThat(row.pricePrevious()).isEqualByComparingTo("90000");
    assertThat(row.priceMove()).isEqualByComparingTo("500.00");
    assertThat(summary.status()).isEqualTo("LIVE");
  }

  @Test
  void mxnBaseShowsThePriceGainAndTheDollarEffectApart() {
    base(PresentationCurrency.MXN, new BigDecimal("18.40"));
    when(currencyConverter.todayUsdMxnRate()).thenReturn(Optional.of(new BigDecimal("18.40")));
    TreeMap<LocalDate, BigDecimal> fix = new TreeMap<>();
    fix.put(WEDNESDAY, new BigDecimal("18.50"));
    when(fixHistory.usdMxnRatesBetween(any(), any())).thenReturn(fix);
    when(history.getTransactionsByUser(USER)).thenReturn(List.of(buy("AAPL", "10", "200")));
    closes("AAPL", "230.00", "232.00");

    DailySummaryResponse summary = service.getDailySummary(USER, null, PresentationCurrency.MXN);

    Row aapl = onlyRow(summary);
    assertThat(aapl.valuePrevious()).isEqualByComparingTo("42550.00");
    assertThat(aapl.priceMove()).isEqualByComparingTo("368.00");
    assertThat(aapl.fxEffect()).isEqualByComparingTo("-230.00");
    assertThat(aapl.valueCurrent()).isEqualByComparingTo("42688.00");
    assertThat(summary.totals().fxEffect()).isEqualByComparingTo("-230.00");
  }

  @Test
  void totalsAreTheSumOfTheVisibleRows() {
    when(history.getTransactionsByUser(USER))
        .thenReturn(List.of(buy("AWK", "2000", "70"), buy("GM", "1000", "30")));
    when(store.series(any(), eq(WEDNESDAY)))
        .thenAnswer(
            invocation -> {
              PriceListing listing = invocation.getArgument(0);
              return "AWK".equals(listing.symbol())
                  ? List.of(point(WEDNESDAY, "81.35"), point(FRIDAY, "80.80"))
                  : List.of(point(WEDNESDAY, "35.62"), point(FRIDAY, "35.94"));
            });

    DailySummaryResponse summary = service.getDailySummary(USER, null, PresentationCurrency.USD);

    BigDecimal rowsChange =
        summary.groups().getFirst().rows().stream()
            .map(Row::dayChange)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    assertThat(rowsChange).isEqualByComparingTo("-780.00"); // −1,100 + 320
    assertThat(summary.totals().dayGain()).isEqualByComparingTo(rowsChange);
    assertThat(summary.totals().previousValue()).isEqualByComparingTo("198320.00");
    assertThat(summary.groups().getFirst().subtotal().dayGain()).isEqualByComparingTo("-780.00");
  }

  @Test
  void aDelistedPositionKeepsItsLastValidValueAndDoesNotMove() {
    when(history.getTransactionsByUser(USER)).thenReturn(List.of(buy("XYZ", "100", "8")));
    when(catalog.findListingStatusBySymbols(any()))
        .thenReturn(Map.of("XYZ", new ListingStatus("DELISTED", LocalDate.of(2026, 10, 1))));
    // El mismo valor que muestra la tabla de posiciones: 500 por 100 títulos.
    when(entries.findByUserId(USER))
        .thenReturn(
            List.of(
                PortfolioEntry.builder()
                    .userId(USER)
                    .assetSymbol("XYZ")
                    .assetType("STOCK")
                    .totalQuantity(new BigDecimal("100"))
                    .currentValue(new BigDecimal("500.00"))
                    .build()));

    DailySummaryResponse summary = service.getDailySummary(USER, null, PresentationCurrency.USD);

    Row xyz = onlyRow(summary);
    assertThat(xyz.flags()).containsExactly(GetDailySummaryService.DELISTED);
    assertThat(xyz.pricePrevious()).isEqualByComparingTo("5");
    assertThat(xyz.priceCurrent()).isEqualByComparingTo("5");
    assertThat(xyz.valuePrevious()).isEqualByComparingTo("500.00");
    assertThat(xyz.valueCurrent()).isEqualByComparingTo("500.00");
    assertThat(xyz.dayChange()).isEqualByComparingTo("0.00");
    // Entra al total y no pide cierres a un valor que ya no cotiza.
    assertThat(summary.complete()).isTrue();
    assertThat(summary.totals().currentValue()).isEqualByComparingTo("500.00");
    org.mockito.Mockito.verifyNoInteractions(store);
  }

  @Test
  void aDelistedPositionWithoutAStoredValueUsesItsLastTradePrice() {
    when(history.getTransactionsByUser(USER)).thenReturn(List.of(buy("XYZ", "100", "8")));
    when(catalog.findListingStatusBySymbols(any()))
        .thenReturn(Map.of("XYZ", new ListingStatus("DELISTED", null)));

    Row xyz = onlyRow(service.getDailySummary(USER, null, PresentationCurrency.USD));

    assertThat(xyz.valueCurrent()).isEqualByComparingTo("800.00");
    assertThat(xyz.dayChange()).isEqualByComparingTo("0.00");
  }

  private void base(PresentationCurrency currency, BigDecimal rate) {
    PresentationContext ctx = new PresentationContext(currency, rate, null, null);
    when(presentation.resolve(any())).thenReturn(ctx);
    when(presentation.toEnvelope(ctx))
        .thenReturn(new MoneyPresentation("USD", currency.name(), rate, null, null));
  }

  private void closes(String symbol, String wednesday, String friday) {
    when(store.series(any(), eq(WEDNESDAY)))
        .thenReturn(List.of(point(WEDNESDAY, wednesday), point(FRIDAY, friday)));
  }

  private static Row onlyRow(DailySummaryResponse summary) {
    assertThat(summary.groups()).hasSize(1);
    assertThat(summary.groups().getFirst().rows()).hasSize(1);
    return summary.groups().getFirst().rows().getFirst();
  }

  private static PortfolioTransactionSnapshot buy(String symbol, String quantity, String price) {
    BigDecimal qty = new BigDecimal(quantity);
    BigDecimal unit = new BigDecimal(price);
    return new PortfolioTransactionSnapshot(
        symbol,
        "STOCK",
        "BUY",
        null,
        qty,
        qty.multiply(unit),
        unit,
        BigDecimal.ZERO,
        null,
        OffsetDateTime.of(2026, 11, 2, 0, 0, 0, 0, ZoneOffset.UTC),
        "USD");
  }

  private static PricePoint point(LocalDate date, String price) {
    return new PricePoint(date.atStartOfDay().toInstant(ZoneOffset.UTC), new BigDecimal(price));
  }
}
