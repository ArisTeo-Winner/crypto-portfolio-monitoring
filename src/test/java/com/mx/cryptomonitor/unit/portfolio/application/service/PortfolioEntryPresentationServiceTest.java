package com.mx.cryptomonitor.unit.portfolio.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.asset.application.port.in.AssetCatalogQueryPort;
import com.mx.cryptomonitor.asset.application.port.in.AssetCatalogQueryPort.ListingStatus;
import com.mx.cryptomonitor.marketdata.application.port.out.FxRatePort;
import com.mx.cryptomonitor.marketdata.application.port.out.MarketCalendarQueryPort;
import com.mx.cryptomonitor.marketdata.application.port.out.MarketCalendarQueryPort.MarketSession;
import com.mx.cryptomonitor.marketdata.application.port.out.UsdMxnRateDetail;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioEntryResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioEntryResponse.MarketSessionView;
import com.mx.cryptomonitor.portfolio.application.mapper.PortfolioEntryMapper;
import com.mx.cryptomonitor.portfolio.application.service.MoneyPresentationConverter;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioEntryPresentationService;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioEntry;
import com.mx.cryptomonitor.portfolio.domain.model.PresentationCurrency;

class PortfolioEntryPresentationServiceTest {

  private final FxRatePort fxRatePort = mock(FxRatePort.class);
  private final AssetCatalogQueryPort catalog = mock(AssetCatalogQueryPort.class);
  private final MarketCalendarQueryPort calendar = mock(MarketCalendarQueryPort.class);
  private final PortfolioEntryPresentationService service =
      new PortfolioEntryPresentationService(
          new PortfolioEntryMapper(),
          new MoneyPresentationConverter(fxRatePort),
          catalog,
          calendar);

  private PortfolioEntry sampleEntry() {
    return PortfolioEntry.builder()
        .portfolioEntryId(UUID.randomUUID())
        .userId(UUID.randomUUID())
        .assetSymbol("MELI")
        .assetType("STOCK")
        .totalQuantity(new BigDecimal("10"))
        .totalInvested(new BigDecimal("80.00"))
        .averagePricePerUnit(new BigDecimal("8.00"))
        .lastTransactionPrice(new BigDecimal("10.00"))
        .currentValue(new BigDecimal("100.00"))
        .totalProfitLoss(new BigDecimal("20.00"))
        .build();
  }

  @Test
  void usdPresentationLeavesMoneyUntouched() {
    PortfolioEntryResponse response = service.present(sampleEntry(), PresentationCurrency.USD);

    assertThat(response.currentValue()).isEqualByComparingTo("100.00");
    assertThat(response.totalInvested()).isEqualByComparingTo("80.00");
    assertThat(response.totalProfitLoss()).isEqualByComparingTo("20.00");
    assertThat(response.totalQuantity()).isEqualByComparingTo("10");
    assertThat(response.presentation().displayCurrency()).isEqualTo("USD");
    assertThat(response.presentation().fxRate()).isEqualByComparingTo(BigDecimal.ONE);
  }

  @Test
  void mxnPresentationConvertsMoneyButNotQuantity() {
    when(fxRatePort.usdMxnRateDetail())
        .thenReturn(
            Optional.of(
                new UsdMxnRateDetail(
                    new BigDecimal("17.5147"),
                    "BANXICO",
                    OffsetDateTime.of(2026, 9, 26, 0, 0, 0, 0, ZoneOffset.UTC))));

    List<PortfolioEntryResponse> responses =
        service.present(List.of(sampleEntry()), PresentationCurrency.MXN);

    PortfolioEntryResponse response = responses.get(0);
    assertThat(response.currentValue()).isEqualByComparingTo("1751.47"); // 100 * 17.5147
    assertThat(response.totalInvested()).isEqualByComparingTo("1401.18"); // 80 * 17.5147
    assertThat(response.totalProfitLoss()).isEqualByComparingTo("350.29"); // 20 * 17.5147
    assertThat(response.totalQuantity()).isEqualByComparingTo("10"); // cantidad intacta
    assertThat(response.presentation().baseCurrency()).isEqualTo("USD");
    assertThat(response.presentation().displayCurrency()).isEqualTo("MXN");
    assertThat(response.presentation().fxRate()).isEqualByComparingTo("17.5147");
  }

  @Test
  void symbolOutsideTheCatalogIsPresentedAsActive() {
    PortfolioEntryResponse response = service.present(sampleEntry(), PresentationCurrency.USD);

    assertThat(response.marketStatus()).isEqualTo("ACTIVE");
    assertThat(response.delistedOn()).isNull();
  }

  @Test
  void delistedSymbolCarriesItsStatusDateAndLastValidValue() {
    when(catalog.findListingStatusBySymbols(anyCollection()))
        .thenReturn(Map.of("MELI", new ListingStatus("DELISTED", LocalDate.of(2018, 10, 10))));

    List<PortfolioEntryResponse> responses =
        service.present(List.of(sampleEntry()), PresentationCurrency.USD);

    PortfolioEntryResponse response = responses.get(0);
    assertThat(response.marketStatus()).isEqualTo("DELISTED");
    assertThat(response.delistedOn()).isEqualTo(LocalDate.of(2018, 10, 10));
    // El valor no se borra: es el ultimo con precio valido.
    assertThat(response.currentValue()).isEqualByComparingTo("100.00");
  }

  @Test
  void sicPositionFollowsTheBmvCalendarOnItsHoliday() {
    PortfolioEntry sic = sampleEntry();
    sic.setMic("XMEX");
    sic.setQuoteCurrency("MXN");
    Instant opens = Instant.parse("2026-11-03T14:30:00Z");
    when(calendar.sessionFor("XMEX", "MXN"))
        .thenReturn(
            Optional.of(new MarketSession("BMV", "CLOSED", "HOLIDAY", false, opens, "OPEN")));

    PortfolioEntryResponse response = service.present(sic, PresentationCurrency.USD);

    assertThat(response.marketSession())
        .isEqualTo(new MarketSessionView("BMV", "CLOSED", "HOLIDAY", false, opens, "OPEN"));
  }

  @Test
  void positionsOfTheSameMarketShareOneCalendarLookup() {
    PortfolioEntry a = sampleEntry();
    a.setMic("XNAS");
    a.setQuoteCurrency("USD");
    PortfolioEntry b = sampleEntry();
    b.setMic("XNAS");
    b.setQuoteCurrency("USD");
    when(calendar.sessionFor("XNAS", "USD"))
        .thenReturn(
            Optional.of(
                new MarketSession("NYSE", "OPEN", "REGULAR", true, Instant.now(), "CLOSE")));

    List<PortfolioEntryResponse> responses =
        service.present(List.of(a, b), PresentationCurrency.USD);

    assertThat(responses).allMatch(r -> r.marketSession().open());
    verify(calendar, times(1)).sessionFor("XNAS", "USD");
  }

  @Test
  void positionWithoutListingOrNotExchangeTradedHasNoSession() {
    PortfolioEntry crypto = sampleEntry();
    crypto.setAssetType("CRYPTO");
    crypto.setQuoteCurrency("USD");

    assertThat(service.present(sampleEntry(), PresentationCurrency.USD).marketSession()).isNull();
    assertThat(service.present(crypto, PresentationCurrency.USD).marketSession()).isNull();
    verifyNoInteractions(calendar);
  }
}
