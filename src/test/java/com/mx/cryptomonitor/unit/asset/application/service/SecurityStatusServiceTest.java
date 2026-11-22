package com.mx.cryptomonitor.unit.asset.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.mx.cryptomonitor.asset.application.port.in.AssetCatalogQueryPort.ListingStatus;
import com.mx.cryptomonitor.asset.application.port.out.CatalogStorePort;
import com.mx.cryptomonitor.asset.application.port.out.ListingSearchCachePort;
import com.mx.cryptomonitor.asset.application.port.out.ListingSearchPort;
import com.mx.cryptomonitor.asset.application.service.AssetSearchService;
import com.mx.cryptomonitor.asset.application.service.SecurityStatusService;
import com.mx.cryptomonitor.asset.domain.model.AssetCatalogEntity;
import com.mx.cryptomonitor.asset.domain.repository.AssetCatalogRepository;

/** Estado en plaza del catálogo (ADR-0040 F1): marcar la baja con su fecha y consultarla. */
@ExtendWith(MockitoExtension.class)
class SecurityStatusServiceTest {

  @Mock private AssetCatalogRepository repository;
  @Mock private CatalogStorePort catalogStore;
  @Mock private ListingSearchPort listingSearch;
  @Mock private ListingSearchCachePort listingSearchCache;

  @InjectMocks private SecurityStatusService statusService;

  @Test
  void markDelistedWithDateRecordsStatusAndDate() {
    AssetCatalogEntity row = row("SYNT");
    when(repository.findById("SYNT")).thenReturn(Optional.of(row));

    statusService.markDelisted(" synt ", LocalDate.of(2018, 10, 10));

    assertThat(row.getMarketStatus()).isEqualTo("DELISTED");
    assertThat(row.getDelistedOn()).isEqualTo(LocalDate.of(2018, 10, 10));
    verify(repository).save(row);
  }

  @Test
  void markDelistedWithoutDateKeepsAPreviouslyKnownDate() {
    AssetCatalogEntity row = row("SYNT");
    row.setDelistedOn(LocalDate.of(2018, 10, 10));
    when(repository.findById("SYNT")).thenReturn(Optional.of(row));

    statusService.markDelisted("SYNT");

    assertThat(row.getMarketStatus()).isEqualTo("DELISTED");
    assertThat(row.getDelistedOn()).isEqualTo(LocalDate.of(2018, 10, 10));
  }

  @Test
  void symbolOutsideTheCatalogIsIgnored() {
    when(repository.findById("NOPE")).thenReturn(Optional.empty());

    statusService.markDelisted("NOPE", LocalDate.of(2020, 1, 1));

    verify(repository, never()).save(any());
  }

  @Test
  void listingStatusIsReadInOneQueryWithCanonicalSymbols() {
    AssetSearchService search =
        new AssetSearchService(catalogStore, repository, listingSearch, listingSearchCache);
    AssetCatalogEntity synt = row("SYNT");
    synt.setMarketStatus("DELISTED");
    synt.setDelistedOn(LocalDate.of(2018, 10, 10));
    when(repository.findAllById(List.of("SYNT", "AAPL"))).thenReturn(List.of(synt, row("AAPL")));

    Map<String, ListingStatus> statuses =
        search.findListingStatusBySymbols(List.of("synt", "AAPL", " aapl ", ""));

    assertThat(statuses)
        .containsEntry("SYNT", new ListingStatus("DELISTED", LocalDate.of(2018, 10, 10)))
        .containsEntry("AAPL", new ListingStatus("ACTIVE", null));
  }

  private static AssetCatalogEntity row(String symbol) {
    return AssetCatalogEntity.builder().symbol(symbol).assetType("STOCK").build();
  }
}
