package com.mx.cryptomonitor.portfolio.application.port.in;

import java.util.List;
import java.util.UUID;

/**
 * Puerto de entrada de {@code portfolio} para que {@code transaction} y {@code statementimport}
 * validen propiedad y existencia de un portafolio sin acoplarse al repositorio interno (ADR-0052).
 */
public interface PortfolioLookupPort {

  /**
   * Resuelve y valida el portafolio destino de una operación.
   *
   * @param userId propietario autenticado
   * @param requestedPortfolioId portafolio solicitado; {@code null} usa el predeterminado (B4)
   * @param required si {@code true}, rechaza {@code null} con {@code PORTFOLIO_REQUIRED}
   * @return UUID del portafolio activo perteneciente al usuario
   * @throws com.mx.cryptomonitor.portfolio.domain.exception.PortfolioRequiredException si llega
   *     {@code null} y el usuario aún no tiene portafolios (R3b: nunca se crea uno automático)
   */
  UUID resolveTargetPortfolioId(UUID userId, UUID requestedPortfolioId, boolean required);

  /** Verifica si el portafolio existe, está activo y pertenece al usuario (FDR-14). */
  boolean isActiveOwnedPortfolio(UUID userId, UUID portfolioId);

  /**
   * Resuelve un alcance de lectura ({@code overview} o UUID) a su valor de header y los IDs de
   * portafolios incluidos.
   */
  default ResolvedScope resolveReadScope(UUID userId, String rawScope) {
    return new ResolvedScope("overview", List.of());
  }

  record ResolvedScope(String headerValue, List<UUID> portfolioIds) {}
}
