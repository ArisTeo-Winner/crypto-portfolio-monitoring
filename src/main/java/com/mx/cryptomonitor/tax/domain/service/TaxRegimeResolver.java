package com.mx.cryptomonitor.tax.domain.service;

import java.util.Locale;
import java.util.Set;

import com.mx.cryptomonitor.tax.domain.model.Custody;
import com.mx.cryptomonitor.tax.domain.model.MarketJurisdiction;
import com.mx.cryptomonitor.tax.domain.model.TaxRegime;

/**
 * Rutea un holding a su régimen fiscal (ADR-0017 F1; ADR-0040 F5). La jurisdicción determina el
 * régimen de las acciones: bolsa mexicana (BMV/SIC) → {@link TaxRegime#MX_BOLSA} (costo promedio,
 * Art. 129); mercado US → {@link TaxRegime#US_EQUITY} (FIFO).
 *
 * <p><b>ADR-0040 F5: la jurisdicción sale de la bolsa del listado (MIC), no de la moneda.</b> Una
 * operación del SIC registrada en dólares sigue siendo bolsa mexicana. La moneda solo decide cuando
 * el listado aún no tiene MIC.
 *
 * <p>La custodia se deriva de la jurisdicción en el alcance EUA/México: a la BMV y al SIC solo se
 * llega con un intermediario mexicano, y un valor operado en EUA queda en custodia en EUA (las
 * operaciones en dólares de GBM pasan por DriveWealth). Las reglas fiscales de cada caso no se
 * escriben aquí: la tasa de cada régimen es configuración ({@link
 * com.mx.cryptomonitor.tax.domain.model.TaxRates}).
 */
public class TaxRegimeResolver {

  private static final Set<String> US_MICS = Set.of("XNAS", "XNYS", "ARCX", "XASE", "BATS");
  private static final String MX_MIC = "XMEX";

  public MarketJurisdiction jurisdictionOf(String currency) {
    if (currency == null || currency.isBlank()) {
      return MarketJurisdiction.OTHER;
    }
    return switch (currency.trim().toUpperCase(Locale.ROOT)) {
      case "MXN" -> MarketJurisdiction.MX;
      case "USD" -> MarketJurisdiction.US;
      default -> MarketJurisdiction.OTHER;
    };
  }

  /** Jurisdicción por bolsa del listado; sin MIC, por moneda como antes de F5. */
  public MarketJurisdiction jurisdictionOf(String mic, String currency) {
    if (mic != null && !mic.isBlank()) {
      String code = mic.trim().toUpperCase(Locale.ROOT);
      if (MX_MIC.equals(code)) {
        return MarketJurisdiction.MX;
      }
      if (US_MICS.contains(code)) {
        return MarketJurisdiction.US;
      }
      return MarketJurisdiction.OTHER;
    }
    return jurisdictionOf(currency);
  }

  public Custody custodyOf(MarketJurisdiction jurisdiction) {
    return switch (jurisdiction) {
      case MX -> Custody.DOMESTIC_INTERMEDIARY;
      case US -> Custody.FOREIGN_CUSTODIAN;
      case OTHER -> Custody.UNKNOWN;
    };
  }

  /** Custodia de un régimen de acciones; {@link Custody#UNKNOWN} para los demás. */
  public Custody custodyOf(TaxRegime regime) {
    return switch (regime) {
      case MX_BOLSA -> Custody.DOMESTIC_INTERMEDIARY;
      case US_EQUITY -> Custody.FOREIGN_CUSTODIAN;
      default -> Custody.UNKNOWN;
    };
  }

  public TaxRegime resolve(String assetType, String currency) {
    return resolve(assetType, currency, null);
  }

  public TaxRegime resolve(String assetType, String currency, String mic) {
    String type = assetType == null ? "" : assetType.trim().toUpperCase(Locale.ROOT);
    return switch (type) {
      case "STOCK", "ETF" -> equityRegime(jurisdictionOf(mic, currency));
      case "CRYPTO" -> TaxRegime.CRYPTO;
      case "GOVERNMENT_BOND", "CORPORATE_BOND" -> TaxRegime.INTEREST;
      default -> TaxRegime.UNSUPPORTED;
    };
  }

  private TaxRegime equityRegime(MarketJurisdiction jurisdiction) {
    return switch (jurisdiction) {
      case MX -> TaxRegime.MX_BOLSA;
      case US -> TaxRegime.US_EQUITY;
      case OTHER -> TaxRegime.UNSUPPORTED;
    };
  }
}
