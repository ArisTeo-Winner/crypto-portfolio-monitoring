package com.mx.cryptomonitor.asset.application.service;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import com.mx.cryptomonitor.asset.application.port.in.SecurityStatusPort;
import com.mx.cryptomonitor.asset.domain.model.MarketStatus;
import com.mx.cryptomonitor.asset.domain.repository.AssetCatalogRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Transiciones de estado de seguridades en el catálogo (ADR-0014 F6c+). Best-effort. */
@Service
@RequiredArgsConstructor
@Slf4j
public class SecurityStatusService implements SecurityStatusPort {

  private final AssetCatalogRepository assetCatalogRepository;

  @Override
  @Transactional
  public void markDelisted(String symbol) {
    applyStatus(symbol, MarketStatus.DELISTED, null);
  }

  @Override
  @Transactional
  public void markDelisted(String symbol, LocalDate delistedOn) {
    applyStatus(symbol, MarketStatus.DELISTED, delistedOn);
  }

  @Override
  @Transactional
  public void markBankrupt(String symbol) {
    applyStatus(symbol, MarketStatus.BANKRUPT, null);
  }

  private void applyStatus(String symbol, MarketStatus status, LocalDate delistedOn) {
    if (!StringUtils.hasText(symbol)) {
      return;
    }
    String normalized = symbol.trim().toUpperCase(Locale.ROOT);
    assetCatalogRepository
        .findById(normalized)
        .ifPresent(
            row -> {
              row.setMarketStatus(status.name());
              if (delistedOn != null) {
                row.setDelistedOn(delistedOn);
              }
              row.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
              assetCatalogRepository.save(row);
              log.info("Seguridad {} marcada {}", normalized, status);
            });
  }
}
