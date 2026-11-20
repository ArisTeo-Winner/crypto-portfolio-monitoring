package com.mx.cryptomonitor.portfolio.application.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.marketdata.application.port.out.AssetPricePort;
import com.mx.cryptomonitor.marketdata.application.port.out.FxRatePort;
import com.mx.cryptomonitor.marketdata.application.port.out.MarketDataProvider;
import com.mx.cryptomonitor.portfolio.application.port.out.PortfolioTransactionSnapshot;
import com.mx.cryptomonitor.portfolio.domain.model.AssetType;

import lombok.extern.slf4j.Slf4j;

/**
 * Único lugar que decide de dónde sale el precio actual de una posición (ADR-0035).
 *
 * <p>Bonos y divisas nunca entran a la cadena de cotizaciones de acciones: ningún proveedor de
 * acciones los cotiza y cada intento gasta cuota. Un resultado vacío significa "sin fuente"; cada
 * llamador aplica su propio respaldo (valor previo, último precio de operación).
 */
@Component
@Slf4j
public class CurrentAssetPriceResolver {

  private static final String USD_MXN = "USDMXN";

  private final AssetPricePort assetPricePort;
  private final MarketDataProvider marketDataProvider;
  private final FxRatePort fxRatePort;
  private final Clock clock;
  private final FixedIncomeSeriesBuilder fixedIncomeSeriesBuilder = new FixedIncomeSeriesBuilder();

  public CurrentAssetPriceResolver(
      AssetPricePort assetPricePort,
      MarketDataProvider marketDataProvider,
      FxRatePort fxRatePort,
      Clock clock) {
    this.assetPricePort = assetPricePort;
    this.marketDataProvider = marketDataProvider;
    this.fxRatePort = fxRatePort;
    this.clock = clock;
  }

  /**
   * @param transactions operaciones de la posición; solo se consultan para valuar un bono, así el
   *     llamador que ya las tiene no paga una segunda lectura y el que no las necesita no la hace
   */
  public Optional<BigDecimal> currentPrice(
      String symbol, String assetType, Supplier<List<PortfolioTransactionSnapshot>> transactions) {
    Optional<AssetType> type = AssetType.fromSafe(assetType);
    if (type.isEmpty()) {
      // Tipo desconocido: se conserva el comportamiento previo; la memoria de símbolos
      // desconocidos de marketdata acota el costo si nadie lo cotiza.
      return marketDataProvider.getLatest(symbol);
    }
    return switch (type.get()) {
      case CRYPTO -> assetPricePort.getCryptoPriceAmount(symbol).blockOptional();
      case STOCK, ETF, INDEX -> marketDataProvider.getLatest(symbol);
      case GOVERNMENT_BOND -> accruedBondPrice(symbol, transactions.get());
      case FOREX -> forexRate(symbol);
      case CORPORATE_BOND -> Optional.empty();
    };
  }

  public static boolean changesOncePerDay(String assetType) {
    return AssetType.fromSafe(assetType).filter(t -> t == AssetType.GOVERNMENT_BOND).isPresent();
  }

  private Optional<BigDecimal> accruedBondPrice(
      String symbol, List<PortfolioTransactionSnapshot> transactions) {
    Optional<BigDecimal> price =
        fixedIncomeSeriesBuilder.accruedPriceAt(transactions, clock.instant());
    if (price.isEmpty()) {
      log.debug(
          "Bono {} sin compras con nominal y vencimiento: se conserva el valor previo.", symbol);
    }
    return price;
  }

  private Optional<BigDecimal> forexRate(String symbol) {
    String pair = symbol == null ? "" : symbol.replaceAll("[^A-Za-z]", "").toUpperCase(Locale.ROOT);
    if (USD_MXN.equals(pair)) {
      return fxRatePort.usdMxnRate();
    }
    log.debug("Par de divisas {} sin fuente de precio: se conserva el valor previo.", symbol);
    return Optional.empty();
  }
}
