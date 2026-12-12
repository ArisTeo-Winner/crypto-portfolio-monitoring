package com.mx.cryptomonitor.portfolio.application.service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.portfolio.application.port.in.PortfolioLookupPort;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioNotFoundException;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioRequiredException;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioScopeInvalidException;
import com.mx.cryptomonitor.portfolio.domain.model.Portfolio;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioScope;
import com.mx.cryptomonitor.portfolio.domain.repository.PortfolioRepository;

import lombok.RequiredArgsConstructor;

/**
 * Resuelve el alcance {@code portfolioId} de una petición (FDRS §2.1, R10) y valida propiedad de
 * portafolios destino para otros módulos ({@link PortfolioLookupPort}).
 */
@Service
@RequiredArgsConstructor
public class PortfolioScopeResolver implements PortfolioLookupPort {

  private final PortfolioRepository portfolioRepository;

  /**
   * Resuelve el parámetro {@code portfolioId} (query o path). {@code null}/vacío/{@code overview}
   * resuelven a {@link PortfolioScope#overview()}. Un UUID válido debe pertenecer al usuario y
   * estar activo; si no, {@link PortfolioNotFoundException} (404, nunca 403). Cualquier otro valor
   * responde {@link PortfolioScopeInvalidException} (400).
   */
  @Transactional(readOnly = true)
  public PortfolioScope resolve(UUID userId, String rawScope) {
    if (rawScope == null
        || rawScope.isBlank()
        || PortfolioScope.OVERVIEW_LITERAL.equalsIgnoreCase(rawScope.trim())) {
      return PortfolioScope.overview();
    }
    UUID id;
    try {
      id = UUID.fromString(rawScope.trim());
    } catch (IllegalArgumentException ex) {
      throw new PortfolioScopeInvalidException(
          "El alcance portfolioId debe ser 'overview' o un UUID válido");
    }
    portfolioRepository
        .findActiveByIdAndUser(id, userId)
        .orElseThrow(() -> new PortfolioNotFoundException("Portafolio no encontrado"));
    return PortfolioScope.workspace(id);
  }

  /** IDs de portafolios activos incluidos en el alcance (Overview respeta includeInOverview). */
  @Transactional(readOnly = true)
  public List<UUID> includedPortfolioIds(UUID userId, PortfolioScope scope) {
    if (scope != null && !scope.isOverview()) {
      return List.of(scope.portfolioIdOrNull());
    }
    return portfolioRepository.findActiveByUser(userId).stream()
        .filter(Portfolio::isIncludeInOverview)
        .map(Portfolio::getPortfolioId)
        .toList();
  }

  @Override
  @Transactional
  public UUID resolveTargetPortfolioId(UUID userId, UUID requestedPortfolioId, boolean required) {
    if (requestedPortfolioId == null) {
      if (required) {
        throw new PortfolioRequiredException("El portafolio destino es obligatorio");
      }
      return defaultPortfolio(userId)
          .map(Portfolio::getPortfolioId)
          .orElseThrow(
              () ->
                  new PortfolioRequiredException(
                      "Crea tu primer portafolio antes de registrar movimientos"));
    }
    return portfolioRepository
        .findActiveByIdAndUser(requestedPortfolioId, userId)
        .map(Portfolio::getPortfolioId)
        .orElseThrow(() -> new PortfolioNotFoundException("Portafolio no encontrado"));
  }

  @Override
  @Transactional(readOnly = true)
  public boolean isActiveOwnedPortfolio(UUID userId, UUID portfolioId) {
    return portfolioId != null
        && portfolioRepository.findActiveByIdAndUser(portfolioId, userId).isPresent();
  }

  @Override
  @Transactional(readOnly = true)
  public ResolvedScope resolveReadScope(UUID userId, String rawScope) {
    PortfolioScope scope = resolve(userId, rawScope);
    return new ResolvedScope(scope.headerValue(), includedPortfolioIds(userId, scope));
  }

  /**
   * Predeterminado del usuario (R4). Nunca crea uno: una cuenta nueva no tiene portafolios hasta
   * que el usuario crea el primero (R3b). Si hay portafolios activos sin estrella, se promueve el
   * primero por {@code sortOrder} para no rechazar una alta por un estado heredado.
   */
  private Optional<Portfolio> defaultPortfolio(UUID userId) {
    var existingDefault = portfolioRepository.findActiveDefault(userId);
    if (existingDefault.isPresent()) {
      return existingDefault;
    }
    List<Portfolio> active = portfolioRepository.findActiveByUser(userId);
    if (active.isEmpty()) {
      return Optional.empty();
    }
    Portfolio first = active.getFirst();
    first.setDefault(true);
    try {
      return Optional.of(portfolioRepository.saveAndFlush(first));
    } catch (DataIntegrityViolationException ex) {
      return Optional.of(portfolioRepository.findActiveDefault(userId).orElseThrow(() -> ex));
    }
  }
}
