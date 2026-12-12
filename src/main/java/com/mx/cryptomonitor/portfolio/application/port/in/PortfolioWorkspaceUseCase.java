package com.mx.cryptomonitor.portfolio.application.port.in;

import java.util.List;
import java.util.UUID;

import com.mx.cryptomonitor.portfolio.application.dto.request.CreatePortfolioRequest;
import com.mx.cryptomonitor.portfolio.application.dto.request.UpdatePortfolioRequest;
import com.mx.cryptomonitor.portfolio.application.dto.response.DeletePortfolioResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioListResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioResponse;
import com.mx.cryptomonitor.portfolio.domain.model.PresentationCurrency;

/** Gestión de espacios de trabajo (ADR-0052). Toda operación se acota al usuario (R10). */
public interface PortfolioWorkspaceUseCase {

  PortfolioListResponse list(UUID userId, PresentationCurrency displayCurrency);

  default PortfolioListResponse list(UUID userId) {
    return list(userId, PresentationCurrency.USD);
  }

  PortfolioResponse get(UUID userId, UUID portfolioId);

  PortfolioResponse create(UUID userId, String idempotencyKey, CreatePortfolioRequest request);

  PortfolioResponse update(UUID userId, UUID portfolioId, UpdatePortfolioRequest request);

  void reorder(UUID userId, List<UUID> orderedIds);

  void setDefault(UUID userId, UUID portfolioId);

  DeletePortfolioResponse delete(UUID userId, UUID portfolioId);

  PortfolioResponse restore(UUID userId, UUID portfolioId);

  void setLastActive(UUID userId, String scope);
}
