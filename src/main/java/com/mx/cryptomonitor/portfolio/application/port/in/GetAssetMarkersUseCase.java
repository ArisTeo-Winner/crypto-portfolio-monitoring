package com.mx.cryptomonitor.portfolio.application.port.in;

import java.util.List;
import java.util.UUID;

import com.mx.cryptomonitor.portfolio.domain.model.PortfolioMarker;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioScope;

public interface GetAssetMarkersUseCase {

  List<PortfolioMarker> getAssetMarkers(UUID userId, String symbol, String range);

  default List<PortfolioMarker> getAssetMarkers(
      UUID userId, PortfolioScope scope, String symbol, String range) {
    return getAssetMarkers(userId, symbol, range);
  }
}
