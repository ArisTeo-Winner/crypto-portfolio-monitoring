package com.mx.cryptomonitor.portfolio.application.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.portfolio.application.port.out.AssetTransactionHistoryPort;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioEntry;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioEntryRepository;

/**
 * Recalcula cada 5 minutos el valor de las posiciones. El valor y el P&L quedan en la moneda de la
 * posición (ADR-0032 D4): un precio en otra moneda se convierte con el tipo de cambio de hoy, y sin
 * tipo de cambio se conserva el valor previo.
 */
@Service
@ConditionalOnProperty(
    value = "portfolio.price-update.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class PriceUpdateService {

  private final Logger logger = LoggerFactory.getLogger(PriceUpdateService.class);
  private final CurrentAssetPriceResolver currentAssetPriceResolver;
  private final AssetTransactionHistoryPort assetTransactionHistoryPort;
  private final PortfolioEntryRepository portfolioEntryRepository;
  private final CurrencyConverter currencyConverter;
  private final Clock clock;

  public PriceUpdateService(
      CurrentAssetPriceResolver currentAssetPriceResolver,
      AssetTransactionHistoryPort assetTransactionHistoryPort,
      PortfolioEntryRepository portfolioEntryRepository,
      Clock clock) {
    this(
        currentAssetPriceResolver,
        assetTransactionHistoryPort,
        portfolioEntryRepository,
        new CurrencyConverter(null, null),
        clock);
  }

  @Autowired
  public PriceUpdateService(
      CurrentAssetPriceResolver currentAssetPriceResolver,
      AssetTransactionHistoryPort assetTransactionHistoryPort,
      PortfolioEntryRepository portfolioEntryRepository,
      CurrencyConverter currencyConverter,
      Clock clock) {
    this.currentAssetPriceResolver = currentAssetPriceResolver;
    this.assetTransactionHistoryPort = assetTransactionHistoryPort;
    this.portfolioEntryRepository = portfolioEntryRepository;
    this.currencyConverter = currencyConverter;
    this.clock = clock;
  }

  @Scheduled(fixedRate = 300000)
  public void updatePrices() {

    for (PortfolioEntry entry : portfolioEntryRepository.findAll()) {
      if (alreadyValuedToday(entry)) {
        continue;
      }
      try {
        Optional<BigDecimal> priceOpt = resolveCurrentAssetPrice(entry);
        if (priceOpt.isPresent()) {
          BigDecimal currentPrice = priceOpt.get();
          BigDecimal currentValue = entry.getTotalQuantity().multiply(currentPrice);
          BigDecimal totalProfitLoss = currentValue.subtract(entry.getTotalInvested());
          entry.setCurrentValue(currentValue);
          entry.setTotalProfitLoss(totalProfitLoss);
          entry.setLastUpdated(LocalDateTime.now(clock));
          portfolioEntryRepository.save(entry);
        }
      } catch (RuntimeException ex) {
        logger.warn(
            "No se pudo actualizar el precio de {} (entry {}), se conserva el valor previo: {}",
            entry.getAssetSymbol(),
            entry.getPortfolioEntryId(),
            ex.getMessage());
      }
    }
  }

  // El devengo de un bono cambia una vez al día (ADR-0035 R4): recalcularlo cada 5 minutos solo
  // repetiría la lectura de sus operaciones.
  private boolean alreadyValuedToday(PortfolioEntry entry) {
    return CurrentAssetPriceResolver.changesOncePerDay(entry.getAssetType())
        && entry.getLastUpdated() != null
        && entry.getLastUpdated().toLocalDate().equals(LocalDate.now(clock));
  }

  private Optional<BigDecimal> resolveCurrentAssetPrice(PortfolioEntry entry) {
    return currentAssetPriceResolver
        .currentQuote(
            entry.getAssetSymbol(),
            entry.getAssetType(),
            entry.getMic(),
            () ->
                assetTransactionHistoryPort
                    .getTransactionsByUserAndSymbol(entry.getUserId(), entry.getAssetSymbol())
                    .stream()
                    .filter(t -> CurrencyConverter.same(t.currency(), entry.getPositionCurrency()))
                    .toList())
        .flatMap(
            quote ->
                currencyConverter.atToday(
                    quote.amount(), quote.currency(), entry.getPositionCurrency()));
  }
}
