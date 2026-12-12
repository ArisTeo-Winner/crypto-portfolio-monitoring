package com.mx.cryptomonitor.user.application.port.in;

import java.util.Optional;
import java.util.UUID;

/**
 * Puerto de entrada para persistir el último contexto de portafolio activo del usuario (FDR-15).
 */
public interface UserLastActivePortfolioPort {

  Optional<String> getLastActivePortfolioId(UUID userId);

  void setLastActivePortfolioId(UUID userId, String portfolioScope);

  void clearLastActivePortfolioIdIfMatches(UUID userId, UUID portfolioId);
}
