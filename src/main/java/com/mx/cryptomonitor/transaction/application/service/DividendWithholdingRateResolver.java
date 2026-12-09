package com.mx.cryptomonitor.transaction.application.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.ratebook.api.RateQueryPort;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort.TaxRuleView;
import com.mx.cryptomonitor.transaction.domain.dividend.DividendTaxCalculator;
import com.mx.cryptomonitor.transaction.domain.dividend.DividendTaxRates;
import com.mx.cryptomonitor.transaction.domain.model.RateStamp;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Tasas de retención de un pago de dividendo en su fecha de pago (ADR-0047 D6), desde las reglas
 * publicadas:
 *
 * <ul>
 *   <li>origen ({@code DIVIDEND_WITHHOLDING_SOURCE}, jurisdicción del emisor): 10 % de EUA con
 *       W-8BEN ({@code TREATY_W8BEN}) o 30 % sin él ({@code NO_TREATY});
 *   <li>local ({@code DIVIDEND_WITHHOLDING_MX}): 10 % sobre el bruto de una emisora mexicana o
 *       sobre el neto de la retención extranjera.
 * </ul>
 *
 * <p>Hasta que exista la cuenta de broker del usuario con su W-8BEN (F3), se supone {@code
 * TREATY_W8BEN}: es lo que ya hacía el sistema y lo que cobra GBM, que gestiona el formato.
 *
 * <p>Convivencia (D8.2): sin reglas publicadas se usan las propiedades {@code dividend.tax.*} y
 * queda un {@code WARN}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DividendWithholdingRateResolver {

  static final String TREATY_W8BEN = "TREATY_W8BEN";
  private static final String MX = "MX";
  private static final String US = "US";

  private final RateQueryPort rates;
  private final DividendTaxCalculator calculator;

  /**
   * @param condition condición de la retención de origen aplicada
   * @param rules reglas publicadas usadas (vacío si vinieron de las propiedades)
   */
  public record ResolvedWithholding(
      BigDecimal sourceRate,
      BigDecimal localRate,
      boolean localOnGross,
      String condition,
      UUID sourcePublicationId,
      UUID localPublicationId,
      List<RateStamp.AppliedRule> rules) {

    public boolean fromRatebook() {
      return !rules.isEmpty();
    }
  }

  /**
   * @param originCountry país del emisor ({@code US}, {@code MX}); null = EUA, como antes
   * @param paymentDate fecha de pago: la que decide la regla vigente
   */
  public ResolvedWithholding resolve(String originCountry, LocalDate paymentDate) {
    String country =
        originCountry == null || originCountry.isBlank()
            ? US
            : originCountry.trim().toUpperCase(Locale.ROOT);
    boolean domestic = MX.equals(country);
    Optional<TaxRuleView> source =
        domestic
            ? Optional.empty()
            : rates.taxRule(
                country,
                "DIVIDEND_WITHHOLDING_SOURCE",
                "GENERAL",
                country,
                TREATY_W8BEN,
                paymentDate);
    Optional<TaxRuleView> local =
        rates.taxRule(
            MX,
            "DIVIDEND_WITHHOLDING_MX",
            "GENERAL",
            country,
            domestic ? "PROFITS_FROM_2014" : "ANY",
            paymentDate);
    if (local.isPresent() && (domestic || source.isPresent())) {
      List<RateStamp.AppliedRule> used = new ArrayList<>();
      source.ifPresent(r -> used.add(new RateStamp.AppliedRule(r.publicationId(), r.ruleKey())));
      used.add(new RateStamp.AppliedRule(local.get().publicationId(), local.get().ruleKey()));
      return new ResolvedWithholding(
          source.map(TaxRuleView::rate).orElse(BigDecimal.ZERO),
          local.get().rate(),
          "ON_GROSS_DIVIDEND".equals(local.get().basis()),
          domestic ? local.get().condition() : source.get().condition(),
          source.map(TaxRuleView::publicationId).orElse(null),
          local.get().publicationId(),
          used);
    }
    log.warn(
        "Sin reglas de retención publicadas para dividendos de {} al {}: se usan dividend.tax.*",
        country,
        paymentDate);
    DividendTaxRates configured = calculator.rates();
    BigDecimal sourceRate =
        configured.sourceRateFor(country).orElse(configured.sourceWithholdingRate());
    return new ResolvedWithholding(
        sourceRate,
        configured.localWithholdingRate(),
        false,
        domestic ? null : TREATY_W8BEN,
        null,
        null,
        List.of());
  }
}
