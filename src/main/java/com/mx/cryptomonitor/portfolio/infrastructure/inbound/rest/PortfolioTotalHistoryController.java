package com.mx.cryptomonitor.portfolio.infrastructure.inbound.rest;

import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.mx.cryptomonitor.portfolio.application.port.in.GetPortfolioTotalHistoryUseCase;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioPerformancePresentationService;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioScopeResolver;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioHistoryResult;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioScope;
import com.mx.cryptomonitor.portfolio.domain.model.PresentationCurrency;
import com.mx.cryptomonitor.portfolio.infrastructure.inbound.rest.mapper.PortfolioResponseMapper;
import com.mx.cryptomonitor.portfolio.infrastructure.inbound.rest.security.PortfolioHistoryRateLimiter;
import com.mx.cryptomonitor.user.application.port.in.CurrentUserPort;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestController
@RequestMapping("/api/v1/me/portfolio")
@RequiredArgsConstructor
public class PortfolioTotalHistoryController {

  private static final String LEGACY_MEDIA_TYPE = "application/vnd.portfolio.v1+json";
  private static final String SCOPE_HEADER = "X-Portfolio-Scope";

  private final GetPortfolioTotalHistoryUseCase getPortfolioTotalHistoryUseCase;
  private final CurrentUserPort currentUserPort;
  private final PortfolioHistoryRateLimiter portfolioHistoryRateLimiter;
  private final PortfolioPerformancePresentationService portfolioPerformancePresentationService;
  private final PortfolioScopeResolver scopeResolver;

  @Operation(
      summary = "Obtener historico agregado del portafolio",
      description =
          "Agrega el valor historico total del portafolio usando transacciones del usuario y"
              + " precios compartidos por activo. Devuelve estructura enriquecida por defecto;"
              + " Accept: application/vnd.portfolio.v1+json para formato legado.")
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "Historico agregado calculado exitosamente"),
        @ApiResponse(responseCode = "400", description = "Rango o assetTypes invalido"),
        @ApiResponse(responseCode = "401", description = "Usuario no autenticado"),
        @ApiResponse(responseCode = "403", description = "Usuario no autorizado"),
        @ApiResponse(responseCode = "409", description = "Transacciones inconsistentes")
      })
  @GetMapping("/history")
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<Object> getTotalHistory(
      @RequestParam(defaultValue = "1M") String range,
      @Parameter(example = "CRYPTO,STOCK") @RequestParam(required = false) String assetTypes,
      @Parameter(description = "Alias of assetTypes (singular form accepted for compatibility)")
          @RequestParam(required = false)
          String assetType,
      @RequestParam(required = false) String portfolioId,
      Authentication authentication,
      HttpServletRequest request) {
    portfolioHistoryRateLimiter.validate(request);
    UUID userId = currentUserPort.resolveUserId(authentication);
    PortfolioScope scope = scopeResolver.resolve(userId, portfolioId);

    // Accept both ?assetType=CRYPTO (singular, used by frontend) and ?assetTypes=CRYPTO,STOCK
    String resolvedAssetTypes = assetTypes != null ? assetTypes : assetType;

    String acceptHeader = request.getHeader("Accept");
    if (LEGACY_MEDIA_TYPE.equals(acceptHeader)) {
      // El formato legado sigue en dólares (ADR-0044 D7).
      return ResponseEntity.ok()
          .cacheControl(CacheControl.noStore().cachePrivate())
          .header(SCOPE_HEADER, scope.headerValue())
          .body(
              PortfolioResponseMapper.toLegacySeries(
                  compute(userId, scope, range, resolvedAssetTypes, "USD")));
    }
    // ADR-0044: la serie y sus métricas se calculan en la moneda base del usuario.
    PresentationCurrency displayCurrency =
        PresentationCurrency.fromCodeOrDefault(
            currentUserPort.resolvePreferredCurrency(authentication));
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore().cachePrivate())
        .header(SCOPE_HEADER, scope.headerValue())
        .body(
            portfolioPerformancePresentationService.presentHistoryComputedIn(
                base ->
                    PortfolioResponseMapper.toEnrichedResponse(
                        compute(userId, scope, range, resolvedAssetTypes, base)),
                displayCurrency,
                scope));
  }

  private PortfolioHistoryResult compute(
      UUID userId, PortfolioScope scope, String range, String assetTypes, String baseCurrency) {
    long started = System.nanoTime();
    PortfolioHistoryResult result =
        getPortfolioTotalHistoryUseCase.getTotalHistory(
            userId, scope, range, assetTypes, baseCurrency);
    log.info(
        "portfolio.history.generated userId={} range={} resolution={} points={} currency={}"
            + " durationMs={}",
        userId,
        result.rangeLabel(),
        result.resolution(),
        result.series().size(),
        baseCurrency,
        (System.nanoTime() - started) / 1_000_000L);
    return result;
  }
}
