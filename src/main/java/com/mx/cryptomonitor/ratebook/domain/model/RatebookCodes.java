package com.mx.cryptomonitor.ratebook.domain.model;

import java.util.Arrays;
import java.util.Optional;

/**
 * Códigos válidos del tarifario (ADR-0047 D1). Las tablas los guardan como texto; aquí se valida
 * que cada valor exista, para que un error de captura no llegue a la base.
 */
public final class RatebookCodes {

  private RatebookCodes() {}

  public enum Status {
    DRAFT,
    PUBLISHED,
    SUPERSEDED,
    WITHDRAWN,
    DISCARDED
  }

  public enum TaxConcept {
    VAT_ON_BROKERAGE,
    ISR_CEDULAR_EQUITY,
    DIVIDEND_WITHHOLDING_MX,
    DIVIDEND_WITHHOLDING_SOURCE
  }

  public enum Region {
    GENERAL,
    FRONTERA_NORTE,
    FRONTERA_SUR
  }

  public enum Condition {
    ANY,
    PROFITS_FROM_2014,
    TREATY_W8BEN,
    NO_TREATY
  }

  public enum Basis {
    ON_COMMISSION,
    ON_ANNUAL_NET_GAIN,
    ON_GROSS_DIVIDEND,
    ON_NET_AFTER_FOREIGN
  }

  public enum Period {
    PER_TRANSACTION,
    PER_PAYMENT,
    ANNUAL
  }

  public enum Market {
    MX_BMV,
    MX_SIC,
    US_EQUITY,
    CRYPTO_MXN
  }

  public enum Instrument {
    STOCK,
    ETF,
    CRYPTO,
    ANY
  }

  public enum Component {
    COMMISSION_PCT,
    COMMISSION_PER_SHARE,
    COMMISSION_PER_ORDER,
    REGULATORY_SEC,
    REGULATORY_FINRA_TAF,
    PASS_THROUGH
  }

  public enum Side {
    BUY,
    SELL,
    ANY
  }

  public enum LiquidityRole {
    MAKER,
    TAKER,
    ANY
  }

  public enum TierBasis {
    NONE,
    AVG_TRADED_3M,
    SUM_TRADED_30_BUSINESS_DAYS,
    VOLUME_30D,
    SHARES_MONTH
  }

  public enum TierUnit {
    MXN,
    USD,
    SHARES
  }

  public enum Rounding {
    TRUNCATE_2,
    HALF_UP_2
  }

  public enum VatBase {
    RAW,
    ROUNDED
  }

  public enum Eligibility {
    ANY,
    US_RESIDENTS_ONLY,
    MX_RESIDENTS_ONLY
  }

  /** El valor del enum si existe; vacío si no, para reportarlo como violación y no como 500. */
  public static <E extends Enum<E>> Optional<E> parse(Class<E> type, String raw) {
    if (raw == null) {
      return Optional.empty();
    }
    return Arrays.stream(type.getEnumConstants())
        .filter(e -> e.name().equals(raw.trim()))
        .findFirst();
  }
}
