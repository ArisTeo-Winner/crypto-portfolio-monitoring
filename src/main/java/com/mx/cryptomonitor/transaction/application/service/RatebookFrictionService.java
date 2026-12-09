package com.mx.cryptomonitor.transaction.application.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.ratebook.api.FeeScheduleEvaluator.FeeQuote;
import com.mx.cryptomonitor.transaction.application.service.BrokerFeeQuoteService.PricedQuote;
import com.mx.cryptomonitor.transaction.application.service.BrokerFeeQuoteService.QuoteRequest;
import com.mx.cryptomonitor.transaction.domain.friction.FrictionBreakdown;
import com.mx.cryptomonitor.transaction.domain.friction.FrictionSide;
import com.mx.cryptomonitor.transaction.domain.friction.GbmFrictionCalculator;
import com.mx.cryptomonitor.transaction.domain.friction.ManualIvaPolicy;
import com.mx.cryptomonitor.transaction.domain.model.RateStamp;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * La fricción de {@code transaction} con el tarifario publicado (ADR-0047 F2).
 *
 * <p>Convivencia (D8.2): si el tarifario no tiene versión publicada para el broker, o no tiene la
 * regla del IVA, se usan las propiedades de siempre ({@code friction.gbm.*}) y queda un {@code
 * WARN}. Así publicar la carga inicial es lo que activa el cambio, sin un despliegue aparte.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RatebookFrictionService {

  private static final ZoneId BUSINESS_ZONE = ZoneId.of("America/Mexico_City");
  private static final String GBM = "GBM";

  private final BrokerFeeQuoteService quotes;
  private final GbmFrictionCalculator gbmCalculator;
  private final RateStampService stamps;

  /** Fricción calculada y, si salió del sistema, con qué tasas (para sellar). */
  public record PricedFriction(FrictionBreakdown breakdown, RateStamp stamp) {}

  /**
   * Comprobante de GBM en pesos (BMV/SIC). Manda la tasa impresa en el comprobante; si no la trae,
   * la del escalón calculado. El IVA sale de la regla fiscal vigente en la fecha de la operación.
   */
  public PricedFriction priceGbmMexicanEquity(
      UUID userId,
      FrictionSide side,
      BigDecimal quantity,
      BigDecimal unitPrice,
      BigDecimal confirmationRate,
      BigDecimal reportedTotal,
      String exchange,
      OffsetDateTime transactionDate) {
    LocalDate tradeDate = businessDate(transactionDate);
    String sideCode = side == FrictionSide.SELL ? "SELL" : "BUY";
    Optional<PricedQuote> priced =
        quotes
            .quote(
                request(
                    userId,
                    marketOf(exchange),
                    sideCode,
                    quantity,
                    unitPrice,
                    tradeDate,
                    confirmationRate))
            // GBM cobra igual en el SIC: si la versión publicada no lo separa, vale la de la BMV.
            .or(
                () ->
                    "MX_SIC".equals(marketOf(exchange))
                        ? quotes.quote(
                            request(
                                userId,
                                "MX_BMV",
                                sideCode,
                                quantity,
                                unitPrice,
                                tradeDate,
                                confirmationRate))
                        : Optional.empty());
    if (priced.isEmpty() || priced.get().quote().vat() == null) {
      log.warn(
          "Tarifario sin {} publicada para GBM al {}: se usan las propiedades friction.gbm.*",
          priced.isEmpty() ? "tarifa" : "regla del IVA",
          tradeDate);
      FrictionBreakdown legacy =
          gbmCalculator.mexicanEquity(side, quantity, unitPrice, confirmationRate, reportedTotal);
      RateStamp stamp =
          confirmationRate == null
              ? null
              : new RateStamp(confirmationRate, null, null, null, null, tradeDate);
      return new PricedFriction(legacy, stamp);
    }
    PricedQuote result = priced.get();
    warnIfConfirmationDiffers(result, confirmationRate);
    FeeQuote quote = result.quote();
    FrictionBreakdown breakdown =
        gbmCalculator.priced(
            side,
            quantity,
            unitPrice,
            quote.commission(),
            quote.vat(),
            quote.regulatoryFees(),
            reportedTotal);
    return new PricedFriction(breakdown, result.stamp());
  }

  /**
   * Tope de la tasa del IVA capturado a mano en una fecha: la tasa general publicada o, sin ella,
   * el tope legal de {@link ManualIvaPolicy}.
   */
  public BigDecimal maxVatRate(OffsetDateTime transactionDate) {
    LocalDate date = businessDate(transactionDate);
    return quotes
        .generalVatRate(date)
        .orElseGet(
            () -> {
              log.warn(
                  "Sin regla de IVA publicada al {}: el tope del IVA es el legal general", date);
              return ManualIvaPolicy.MAX_IVA_RATE;
            });
  }

  /** Sella la operación y publica su uso por el outbox. */
  public void stamp(UUID userId, UUID transactionId, RateStamp stamp) {
    stamps.stampTransaction(userId, transactionId, stamp);
  }

  private void warnIfConfirmationDiffers(PricedQuote result, BigDecimal confirmationRate) {
    if (confirmationRate != null
        && result.tierRate() != null
        && confirmationRate.compareTo(result.tierRate()) != 0) {
      // Pasa si el usuario no registró todas sus operaciones del broker: manda el comprobante.
      log.warn(
          "La tasa del comprobante de {} ({}) difiere del escalón calculado ({})",
          result.brokerCode(),
          confirmationRate.toPlainString(),
          result.tierRate().toPlainString());
    }
  }

  private static QuoteRequest request(
      UUID userId,
      String market,
      String side,
      BigDecimal quantity,
      BigDecimal unitPrice,
      LocalDate tradeDate,
      BigDecimal confirmationRate) {
    return new QuoteRequest(
        userId,
        GBM,
        null,
        market,
        "STOCK",
        side,
        "ANY",
        quantity,
        unitPrice,
        tradeDate,
        confirmationRate);
  }

  private static String marketOf(String exchange) {
    return exchange != null && exchange.toUpperCase(Locale.ROOT).contains("SIC")
        ? "MX_SIC"
        : "MX_BMV";
  }

  static LocalDate businessDate(OffsetDateTime transactionDate) {
    return transactionDate == null
        ? LocalDate.now(BUSINESS_ZONE)
        : transactionDate.atZoneSameInstant(BUSINESS_ZONE).toLocalDate();
  }
}
