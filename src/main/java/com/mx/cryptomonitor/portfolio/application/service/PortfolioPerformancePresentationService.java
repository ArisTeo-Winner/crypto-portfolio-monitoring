package com.mx.cryptomonitor.portfolio.application.service;

import java.util.List;
import java.util.function.Function;

import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.portfolio.application.dto.response.AssetHistoryEnvelopeResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.AssetHoldingsHistoryResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.MoneyPresentation;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioHistoryMeta;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioHistoryPointResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioHistoryResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioHoldingsPerformanceResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioHoldingsPerformanceResponse.SeriesPoint;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioScopeView;
import com.mx.cryptomonitor.portfolio.application.dto.response.ReturnMetricsResponse;
import com.mx.cryptomonitor.portfolio.application.service.MoneyPresentationConverter.PresentationContext;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioScope;
import com.mx.cryptomonitor.portfolio.domain.model.PresentationCurrency;

import lombok.RequiredArgsConstructor;

/**
 * Presenta las respuestas de series (holdings-performance e history) en la moneda del usuario
 * (ADR-0010): convierte los importes (valores de serie, costo base, ganancia absoluta, invertido) y
 * adjunta el envelope. Los retornos (TWR/MWR) y porcentajes son invariantes de moneda y no se
 * tocan.
 */
@Service
@RequiredArgsConstructor
public class PortfolioPerformancePresentationService {

  private final MoneyPresentationConverter moneyPresentationConverter;

  /**
   * Desempeño calculado directamente en la moneda del usuario (ADR-0032 D5): el motor convierte
   * cada operación con el tipo de cambio de su día y el valor con el de hoy, así que aquí ya no se
   * multiplica por nada; solo se adjunta el envelope. Convertir después un total en dólares con el
   * tipo de cambio de hoy alteraría el costo de las compras en pesos.
   *
   * @param computeIn calcula el desempeño en la moneda dada ({@code USD} o {@code MXN})
   */
  public PortfolioHoldingsPerformanceResponse presentComputedIn(
      Function<String, PortfolioHoldingsPerformanceResponse> computeIn,
      PresentationCurrency target) {
    PresentationContext ctx = moneyPresentationConverter.resolve(target);
    PortfolioHoldingsPerformanceResponse base = computeIn.apply(ctx.currency().name());
    return new PortfolioHoldingsPerformanceResponse(
        base.series(),
        base.isProfit(),
        base.allTimeProfit(),
        base.allTimeProfitPercent(),
        base.costBasis(),
        base.firstTransactionDate(),
        moneyPresentationConverter.toEnvelope(ctx),
        base.dividendIncome(),
        base.totalReturn(),
        base.totalReturnPercent(),
        base.realizedPnl(),
        base.unrealizedPnl());
  }

  public PortfolioHoldingsPerformanceResponse present(
      PortfolioHoldingsPerformanceResponse base, PresentationCurrency target) {
    PresentationContext ctx = moneyPresentationConverter.resolve(target);
    MoneyPresentation envelope = moneyPresentationConverter.toEnvelope(ctx);

    List<SeriesPoint> series =
        base.series().stream()
            .map(
                p ->
                    new SeriesPoint(p.time(), moneyPresentationConverter.toDisplay(p.value(), ctx)))
            .toList();

    return new PortfolioHoldingsPerformanceResponse(
        series,
        base.isProfit(),
        moneyPresentationConverter.toDisplay(base.allTimeProfit(), ctx),
        base.allTimeProfitPercent(),
        moneyPresentationConverter.toDisplay(base.costBasis(), ctx),
        base.firstTransactionDate(),
        envelope,
        moneyPresentationConverter.toDisplay(base.dividendIncome(), ctx),
        moneyPresentationConverter.toDisplay(base.totalReturn(), ctx),
        base.totalReturnPercent(),
        moneyPresentationConverter.toDisplay(base.realizedPnl(), ctx),
        moneyPresentationConverter.toDisplay(base.unrealizedPnl(), ctx));
  }

  /**
   * Historial calculado directamente en la moneda del usuario (ADR-0044): el motor lleva cada
   * operación y cada precio a la base con el tipo de cambio de su día, así que aquí no se
   * multiplica nada; solo se declara la moneda y se adjunta el envelope. Si no hay tipo de cambio
   * de hoy, el contexto cae a USD y el historial se calcula en dólares (ADR-0044 D6).
   *
   * @param computeIn calcula el historial en la moneda dada ({@code USD} o {@code MXN})
   */
  public PortfolioHistoryResponse presentHistoryComputedIn(
      Function<String, PortfolioHistoryResponse> computeIn, PresentationCurrency target) {
    return presentHistoryComputedIn(computeIn, target, PortfolioScope.overview());
  }

  public PortfolioHistoryResponse presentHistoryComputedIn(
      Function<String, PortfolioHistoryResponse> computeIn,
      PresentationCurrency target,
      PortfolioScope scope) {
    PresentationContext ctx = moneyPresentationConverter.resolve(target);
    PortfolioHistoryResponse base = computeIn.apply(ctx.currency().name());
    PortfolioHistoryMeta baseMeta = base.meta();
    PortfolioHistoryMeta meta =
        new PortfolioHistoryMeta(
            baseMeta.range(),
            baseMeta.resolution(),
            baseMeta.from(),
            baseMeta.to(),
            ctx.currency().name(),
            baseMeta.points(),
            baseMeta.returns(),
            baseMeta.partial(),
            baseMeta.unavailableSymbols(),
            moneyPresentationConverter.toEnvelope(ctx),
            PortfolioScopeView.from(scope));
    return new PortfolioHistoryResponse(meta, base.series());
  }

  /**
   * Historial de un activo calculado en la moneda base del usuario (ADR-0044 F3), con el mismo
   * patrón que {@link #presentHistoryComputedIn}: se resuelve la base y se calcula en ella, sin
   * multiplicar después por el tipo de cambio de hoy. {@code meta.currency} es la moneda real de la
   * serie: si no hubo tipo de cambio para convertir, la del listado.
   */
  public AssetHistoryEnvelopeResponse presentAssetHistoryComputedIn(
      Function<String, AssetHoldingsHistoryResponse> computeIn,
      String symbol,
      String range,
      PresentationCurrency target) {
    return presentAssetHistoryComputedIn(
        computeIn, symbol, range, target, PortfolioScope.overview());
  }

  public AssetHistoryEnvelopeResponse presentAssetHistoryComputedIn(
      Function<String, AssetHoldingsHistoryResponse> computeIn,
      String symbol,
      String range,
      PresentationCurrency target,
      PortfolioScope scope) {
    PresentationContext ctx = moneyPresentationConverter.resolve(target);
    AssetHoldingsHistoryResponse result = computeIn.apply(ctx.currency().name());
    List<PortfolioHistoryPointResponse> series =
        result.series().stream()
            .map(p -> new PortfolioHistoryPointResponse(p.time(), p.value()))
            .toList();
    String currency = result.currency() != null ? result.currency() : ctx.currency().name();
    return new AssetHistoryEnvelopeResponse(
        new AssetHistoryEnvelopeResponse.Meta(
            symbol,
            range,
            currency,
            AssetHistoryEnvelopeResponse.POSITION_VALUE,
            AssetHistoryEnvelopeResponse.POSITION_VALUE,
            series.size(),
            moneyPresentationConverter.toEnvelope(ctx),
            PortfolioScopeView.from(scope)),
        series,
        result.markers());
  }

  /**
   * Convierte un historial en dólares con el tipo de cambio de hoy (regla v1 de ADR-0010). El
   * endpoint del historial ya no lo usa (ADR-0044): cambia el costo de las compras en pesos.
   */
  public PortfolioHistoryResponse present(
      PortfolioHistoryResponse base, PresentationCurrency target) {
    PresentationContext ctx = moneyPresentationConverter.resolve(target);
    MoneyPresentation envelope = moneyPresentationConverter.toEnvelope(ctx);

    List<PortfolioHistoryPointResponse> series =
        base.series().stream()
            .map(
                p ->
                    new PortfolioHistoryPointResponse(
                        p.time(), moneyPresentationConverter.toDisplay(p.value(), ctx)))
            .toList();

    PortfolioHistoryMeta baseMeta = base.meta();
    ReturnMetricsResponse returns = presentReturns(baseMeta.returns(), ctx);
    PortfolioHistoryMeta meta =
        new PortfolioHistoryMeta(
            baseMeta.range(),
            baseMeta.resolution(),
            baseMeta.from(),
            baseMeta.to(),
            ctx.currency().name(),
            baseMeta.points(),
            returns,
            baseMeta.partial(),
            baseMeta.unavailableSymbols(),
            envelope);
    return new PortfolioHistoryResponse(meta, series);
  }

  private ReturnMetricsResponse presentReturns(
      ReturnMetricsResponse returns, PresentationContext ctx) {
    if (returns == null) {
      return null;
    }
    return new ReturnMetricsResponse(
        returns.twr(),
        returns.mwr(),
        moneyPresentationConverter.toDisplay(returns.absoluteGain(), ctx),
        moneyPresentationConverter.toDisplay(returns.totalInvested(), ctx));
  }
}
