package com.mx.cryptomonitor.portfolio.application.port.in;

import java.util.List;
import java.util.UUID;

import com.mx.cryptomonitor.portfolio.domain.model.PortfolioMarker;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioScope;

public interface GetPortfolioMarkersUseCase {

  List<PortfolioMarker> getMarkers(UUID userId, String range, String assetTypes);

  default List<PortfolioMarker> getMarkers(
      UUID userId, PortfolioScope scope, String range, String assetTypes) {
    return getMarkers(userId, range, assetTypes);
  }
}
