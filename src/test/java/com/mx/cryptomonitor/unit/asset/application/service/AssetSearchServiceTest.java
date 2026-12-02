package com.mx.cryptomonitor.unit.asset.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.mx.cryptomonitor.asset.application.dto.AssetCatalogDto;
import com.mx.cryptomonitor.asset.application.dto.response.AssetOptionResponse;
import com.mx.cryptomonitor.asset.application.dto.response.AssetSearchResponse;
import com.mx.cryptomonitor.asset.application.port.out.CatalogStorePort;
import com.mx.cryptomonitor.asset.application.port.out.ListingSearchCachePort;
import com.mx.cryptomonitor.asset.application.port.out.ListingSearchPort;
import com.mx.cryptomonitor.asset.application.port.out.ListingSearchPort.ListingCandidate;
import com.mx.cryptomonitor.asset.application.service.AssetSearchService;
import com.mx.cryptomonitor.asset.domain.repository.AssetCatalogRepository;

class AssetSearchServiceTest {

  // Respuesta real de TwelveData symbol_search para "BIMB" el 2026-11-21 (recortada).
  private static final List<ListingCandidate> BIMB_LISTINGS =
      List.of(
          listing("BIMBOA", "Grupo Bimbo S.A.B. de C.V.", "BMV", "XMEX", "MXN", "Common Stock"),
          listing("BIMBX", "BlackRock Systematic", "NASDAQ", "XNAS", "USD", "Mutual Fund"),
          listing("4GM", "Grupo Bimbo S.A.B. de C.V.", "FSX", "XFRA", "EUR", "Common Stock"),
          listing("GRBMF", "Grupo Bimbo S.A.B. de C.V.", "OTC", "PINX", "USD", "Common Stock"),
          listing(
              "BMBOY",
              "Grupo Bimbo S.A.B. de C.V. Sponsored ADR",
              "OTC",
              "PINX",
              "USD",
              "American Depositary Receipt"),
          listing("BIMAGDS", "BIMB-Arabesque Fund", "MYX", "XKLS", "MYR", "Mutual Fund"));

  private final CatalogStorePort redisService = mock(CatalogStorePort.class);
  private final AssetCatalogRepository assetCatalogRepository = mock(AssetCatalogRepository.class);
  private final ListingSearchPort listingSearch = mock(ListingSearchPort.class);
  private final ListingSearchCachePort listingSearchCache = mock(ListingSearchCachePort.class);
  private AssetSearchService service;

  @BeforeEach
  void setUp() {
    service =
        new AssetSearchService(
            redisService, assetCatalogRepository, listingSearch, listingSearchCache);
    when(redisService.getTopSymbols(anyString(), anyInt())).thenReturn(List.of());
    when(redisService.findEntry(anyString())).thenReturn(Optional.empty());
    when(listingSearchCache.find(anyString())).thenReturn(Optional.empty());
    when(listingSearch.search(anyString())).thenReturn(Optional.of(List.of()));
  }

  @Test
  void searchReturnsEmptyWhenCatalogAndProviderAreEmpty() {
    AssetSearchResponse result = service.search("btc", 10);

    assertThat(result.query()).isEqualTo("btc");
    assertThat(result.total()).isZero();
    assertThat(result.items()).isEmpty();
  }

  @Test
  void searchReturnsRedisResultsWhenPresent() {
    AssetCatalogDto ethEntry =
        new AssetCatalogDto("ETH", "Ethereum", "CRYPTO", null, null, null, null);
    when(redisService.getTopSymbols("catalog:search:crypto", 50)).thenReturn(List.of("ETH"));
    when(redisService.findEntry("ETH")).thenReturn(Optional.of(ethEntry));

    AssetSearchResponse result = service.search("eth", 10);

    assertThat(result.items()).hasSize(1);
    assertThat(result.items().get(0).symbol()).isEqualTo("ETH");
    assertThat(result.items().get(0).name()).isEqualTo("Ethereum");
    assertThat(result.items().get(0).mic()).isNull();
  }

  @Test
  void aTickerPrefixFindsTheBmvListingInPesosAndTheOtcListingsInDollars() {
    when(listingSearch.search("BIMB")).thenReturn(Optional.of(BIMB_LISTINGS));

    AssetSearchResponse result = service.search("bimb", 10);

    // Como en Google Finance: el prefijo del ticker primero; cada listado con su bolsa y moneda.
    assertThat(result.items())
        .extracting(
            AssetOptionResponse::symbol,
            AssetOptionResponse::exchange,
            AssetOptionResponse::mic,
            AssetOptionResponse::country,
            AssetOptionResponse::currency,
            AssetOptionResponse::assetType)
        .containsExactly(
            tuple("BIMBOA", "BMV", "XMEX", "MX", "MXN", "STOCK"),
            tuple("GRBMF", "OTC", "PINX", "US", "USD", "STOCK"),
            tuple("BMBOY", "OTC", "PINX", "US", "USD", "STOCK"));
    assertThat(result.items().get(0).assetId()).isEqualTo("bimboa:xmex");
    assertThat(result.items()).allMatch(AssetOptionResponse::supportedForTransactions);
  }

  @Test
  void onlyPriceableListingsAreRememberedSoTheProviderIsAskedOncePerQuery() {
    when(listingSearch.search("BIMB")).thenReturn(Optional.of(BIMB_LISTINGS));

    service.search("BIMB", 10);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<ListingCandidate>> saved = ArgumentCaptor.forClass(List.class);
    verify(listingSearchCache).save(eq("BIMB"), saved.capture(), eq(Duration.ofHours(24)));
    // Fráncfort (EUR), Kuala Lumpur y los fondos mutuos no se pueden cotizar ni registrar.
    assertThat(saved.getValue())
        .extracting(ListingCandidate::symbol)
        .containsExactly("BIMBOA", "GRBMF", "BMBOY");
  }

  @Test
  void aRememberedQueryDoesNotCallTheProvider() {
    when(listingSearchCache.find("BIMB")).thenReturn(Optional.of(BIMB_LISTINGS.subList(0, 1)));

    AssetSearchResponse result = service.search("bimb", 10);

    assertThat(result.items()).extracting(AssetOptionResponse::symbol).containsExactly("BIMBOA");
    verifyNoInteractions(listingSearch);
  }

  @Test
  void aCatalogListingIsNotRepeatedByTheSameListingFromTheProvider() {
    AssetCatalogDto nvda =
        new AssetCatalogDto("NVDA", "NVIDIA Corp", "STOCK", "logo", "NASDAQ", "USD", 1L);
    when(redisService.getTopSymbols("catalog:search:stock", 50)).thenReturn(List.of("NVDA"));
    when(redisService.findEntry("NVDA")).thenReturn(Optional.of(nvda));
    when(listingSearch.search("NVDA"))
        .thenReturn(
            Optional.of(
                List.of(
                    listing("NVDA", "NVIDIA Corporation", "NASDAQ", "XNAS", "USD", "Common Stock"),
                    listing("NVDA", "NVIDIA Corporation", "BMV", "XMEX", "MXN", "Common Stock"))));

    AssetSearchResponse result = service.search("NVDA", 10);

    // El de EUA ya viene del catálogo (con logo); el del SIC en pesos es otro listado.
    assertThat(result.items())
        .extracting(
            AssetOptionResponse::assetId,
            AssetOptionResponse::mic,
            AssetOptionResponse::currency,
            AssetOptionResponse::logoUrl)
        .containsExactly(
            tuple("nvda", "XNAS", "USD", "logo"), tuple("nvda:xmex", "XMEX", "MXN", null));
  }

  @Test
  void aCatalogEntryWithoutExchangeHidesTheProviderListingWithItsSymbol() {
    // TLT está en el catálogo como bono; TwelveData la devuelve como ETF de NASDAQ.
    AssetCatalogDto tlt =
        new AssetCatalogDto(
            "TLT", "iShares 20+ Year Treasury", "GOVERNMENT_BOND", null, null, null, null);
    when(redisService.getTopSymbols("catalog:search:government_bond", 50))
        .thenReturn(List.of("TLT"));
    when(redisService.findEntry("TLT")).thenReturn(Optional.of(tlt));
    when(listingSearch.search("TLT"))
        .thenReturn(
            Optional.of(
                List.of(listing("TLT", "iShares 20+ Year", "NASDAQ", "XNAS", "USD", "ETF"))));

    AssetSearchResponse result = service.search("TLT", 10);

    assertThat(result.items())
        .extracting(AssetOptionResponse::assetType)
        .containsExactly("GOVERNMENT_BOND");
  }

  @Test
  void aStockTheIconLeftWithoutListingIsReplacedByTheBmvListingWithItsLogo() {
    // Respuesta real del 2026-11-25: registrar BIMBOA dejó en el catálogo solo símbolo y logo.
    AssetCatalogDto bimboa =
        new AssetCatalogDto("BIMBOA", null, "STOCK", "https://x/bimboa.png", null, null, null);
    when(redisService.getTopSymbols("catalog:search:stock", 50)).thenReturn(List.of("BIMBOA"));
    when(redisService.findEntry("BIMBOA")).thenReturn(Optional.of(bimboa));
    when(listingSearch.search("BIMBOA")).thenReturn(Optional.of(BIMB_LISTINGS));

    AssetSearchResponse result = service.search("BIMBOA", 10);

    assertThat(result.items())
        .filteredOn(item -> "BIMBOA".equals(item.symbol()))
        .singleElement()
        .satisfies(
            item -> {
              assertThat(item.assetId()).isEqualTo("bimboa:xmex");
              assertThat(item.name()).isEqualTo("Grupo Bimbo S.A.B. de C.V.");
              assertThat(item.mic()).isEqualTo("XMEX");
              assertThat(item.currency()).isEqualTo("MXN");
              assertThat(item.country()).isEqualTo("MX");
              assertThat(item.logoUrl()).isEqualTo("https://x/bimboa.png");
            });
  }

  @Test
  void aStockWithoutListingStaysWhenTheProviderHasNothingForItsSymbol() {
    AssetCatalogDto bimboa =
        new AssetCatalogDto("BIMBOA", null, "STOCK", "https://x/bimboa.png", null, null, null);
    when(redisService.getTopSymbols("catalog:search:stock", 50)).thenReturn(List.of("BIMBOA"));
    when(redisService.findEntry("BIMBOA")).thenReturn(Optional.of(bimboa));

    AssetSearchResponse result = service.search("BIMBOA", 10);

    assertThat(result.items()).extracting(AssetOptionResponse::assetId).containsExactly("bimboa");
  }

  @Test
  void aNasdaqSegmentListingIsKeptAndDeliveredAsNasdaq() {
    // Respuesta real de TwelveData para "MELI": Nasdaq llega como XNGS y la BMV como MELIN.
    when(listingSearch.search("MELI"))
        .thenReturn(
            Optional.of(
                List.of(
                    listing("MELI", "MercadoLibre Inc.", "BCBA", "XBUE", "ARS", "Common Stock"),
                    listing("MELI", "MercadoLibre Inc.", "NASDAQ", "XNGS", "USD", "Common Stock"),
                    listing("MELI", "MercadoLibre Inc.", "IEX", "IEXG", "USD", "Common Stock"),
                    listing("MELIN", "MercadoLibre Inc.", "BMV", "XMEX", "MXN", "Common Stock"))));

    AssetSearchResponse result = service.search("MELI", 10);

    assertThat(result.items())
        .extracting(AssetOptionResponse::symbol, AssetOptionResponse::mic)
        .containsExactly(tuple("MELI", "XNAS"), tuple("MELIN", "XMEX"));
  }

  @Test
  void aProviderFailureLeavesTheCatalogResultsAndIsNotRemembered() {
    when(listingSearch.search(anyString())).thenReturn(Optional.empty());

    AssetSearchResponse result = service.search("xyz", 10);

    assertThat(result.items()).isEmpty();
    verify(listingSearchCache, never()).save(anyString(), any(), any());
  }

  @Test
  void textThatCannotBeATickerOrANameNeverReachesTheProvider() {
    service.search("b", 10);
    service.search("drop table; --", 10);
    service.search("<script>", 10);

    verifyNoInteractions(listingSearch, listingSearchCache);
  }

  @Test
  void searchRejectsBlankQuery() {
    assertThatThrownBy(() -> service.search("   ", 10))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Query parameter q is required.");
  }

  @Test
  void searchRejectsLimitBelowRange() {
    assertThatThrownBy(() -> service.search("btc", 0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Query parameter limit must be between 1 and 20.");
  }

  @Test
  void searchRejectsLimitAboveRange() {
    assertThatThrownBy(() -> service.search("btc", 21))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Query parameter limit must be between 1 and 20.");
  }

  @Test
  void findAssetIdBySymbolReturnsFromRedis() {
    AssetCatalogDto dto =
        new AssetCatalogDto("AAPL", "Apple Inc.", "STOCK", null, null, "USD", null);
    when(redisService.findEntry("AAPL")).thenReturn(Optional.of(dto));

    Optional<String> result = service.findAssetIdBySymbol("AAPL");

    assertThat(result).contains("AAPL");
  }

  @Test
  void findNameBySymbolReturnsFromRedis() {
    AssetCatalogDto dto =
        new AssetCatalogDto("NVDA", "NVIDIA Corp", "STOCK", null, null, "USD", null);
    when(redisService.findEntry("NVDA")).thenReturn(Optional.of(dto));

    Optional<String> result = service.findNameBySymbol("NVDA");

    assertThat(result).contains("NVIDIA Corp");
  }

  private static ListingCandidate listing(
      String symbol, String name, String exchange, String mic, String currency, String type) {
    return new ListingCandidate(symbol, name, exchange, mic, currency, type);
  }
}
