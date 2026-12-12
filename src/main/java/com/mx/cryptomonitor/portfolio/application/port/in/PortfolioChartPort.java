package com.mx.cryptomonitor.portfolio.application.port.in;

import java.util.List;
import java.util.UUID;

import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioChartPointResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioMarkerResponse;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioScope;

public interface PortfolioChartPort {

  List<PortfolioChartPointResponse> getEquityHistory(UUID userId, String range);

  List<PortfolioMarkerResponse> getMarkers(UUID userId, String range);

  /** Ganancia realizada con costo promedio (el método por defecto de la vista). */
  default List<PortfolioChartPointResponse> getRealizedPnl(UUID userId, String range) {
    return getRealizedPnl(userId, range, RealizedGainsQueryPort.CostingMethod.AVERAGE_COST);
  }

  /**
   * Ganancia realizada con el método elegido (ADR-0045 D10). FIFO empareja cada venta con las
   * compras más antiguas, como el estado de cuenta de IBKR; el costo promedio es el de siempre.
   */
  List<PortfolioChartPointResponse> getRealizedPnl(
      UUID userId, String range, RealizedGainsQueryPort.CostingMethod method);

  default List<PortfolioChartPointResponse> getRealizedPnl(
      UUID userId,
      PortfolioScope scope,
      String range,
      RealizedGainsQueryPort.CostingMethod method) {
    return getRealizedPnl(userId, range, method);
  }

  void recordEquitySnapshot(UUID userId);

  void recordEquitySnapshotsForActiveUsers();
}
