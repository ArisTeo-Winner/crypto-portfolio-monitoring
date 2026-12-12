package com.mx.cryptomonitor.portfolio.infrastructure.inbound.rest;

import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.mx.cryptomonitor.portfolio.application.dto.response.AssetHistoryEnvelopeResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioHistoryPointResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioMarkerResponse;
import com.mx.cryptomonitor.portfolio.application.port.in.GetAssetHoldingsHistoryUseCase;
import com.mx.cryptomonitor.portfolio.application.port.in.GetAssetMarkersUseCase;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioPerformancePresentationService;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioScopeResolver;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioScope;
import com.mx.cryptomonitor.portfolio.domain.model.PresentationCurrency;
import com.mx.cryptomonitor.portfolio.infrastructure.inbound.rest.mapper.PortfolioResponseMapper;
import com.mx.cryptomonitor.portfolio.infrastructure.inbound.rest.security.PortfolioHistoryRateLimiter;
import com.mx.cryptomonitor.user.application.port.in.CurrentUserPort;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/me/portfolio")
@RequiredArgsConstructor
public class PortfolioAssetHistoryController {

  /** Envoltorio con moneda declarada (ADR-0044 F3); sin este Accept, el arreglo sin envoltorio. */
  static final String ENVELOPE_MEDIA_TYPE = "application/vnd.portfolio.v2+json";

  private static final String SCOPE_HEADER = "X-Portfolio-Scope";

  private final GetAssetHoldingsHistoryUseCase getAssetHoldingsHistoryUseCase;
  private final GetAssetMarkersUseCase getAssetMarkersUseCase;
  private final CurrentUserPort currentUserPort;
  private final PortfolioHistoryRateLimiter portfolioHistoryRateLimiter;
  private final PortfolioPerformancePresentationService portfolioPerformancePresentationService;
  private final PortfolioScopeResolver scopeResolver;

  @Operation(
      summary = "Obtener historico de valor de holdings por activo",
      description =
          "Valor de la posicion por dia (titulos x cierre), reconstruido desde las transacciones,"
              + " en la moneda base del usuario con el FIX de cada dia (ADR-0044 F3). Por omision:"
              + " arreglo [{time, value}]. Con Accept: application/vnd.portfolio.v2+json:"
              + " {meta, series, markers}, con meta.currency y las operaciones.")
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "Historico calculado exitosamente",
            content =
                @Content(
                    mediaType = "application/json",
                    array =
                        @ArraySchema(
                            schema =
                                @Schema(implementation = PortfolioHistoryPointResponse.class)))),
        @ApiResponse(responseCode = "400", description = "Rango invalido"),
        @ApiResponse(responseCode = "401", description = "Usuario no autenticado"),
        @ApiResponse(responseCode = "403", description = "Usuario no autorizado")
      })
  @GetMapping("/assets/{symbol}/history")
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<Object> getAssetHoldingsHistory(
      @PathVariable String symbol,
      @RequestParam(defaultValue = "6M") String range,
      @RequestParam(required = false) String portfolioId,
      Authentication authentication,
      HttpServletRequest request) {
    portfolioHistoryRateLimiter.validate(request);
    UUID userId = currentUserPort.resolveUserId(authentication);
    PortfolioScope scope = scopeResolver.resolve(userId, portfolioId);
    // ADR-0044 F3: siempre en la base del usuario con el FIX de cada día, como la gráfica total y
    // las tarjetas del detalle. El header solo elige la forma de la respuesta.
    PresentationCurrency displayCurrency =
        PresentationCurrency.fromCodeOrDefault(
            currentUserPort.resolvePreferredCurrency(authentication));
    AssetHistoryEnvelopeResponse envelope =
        portfolioPerformancePresentationService.presentAssetHistoryComputedIn(
            base ->
                getAssetHoldingsHistoryUseCase.getAssetHoldingsHistory(
                    userId, scope, symbol, range, base),
            symbol,
            range,
            displayCurrency,
            scope);
    String accept = request.getHeader("Accept");
    if (accept != null && accept.contains(ENVELOPE_MEDIA_TYPE)) {
      return ResponseEntity.ok()
          .cacheControl(CacheControl.noStore().cachePrivate())
          .header(SCOPE_HEADER, scope.headerValue())
          .body(envelope);
    }
    List<PortfolioHistoryPointResponse> series = envelope.series();
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore().cachePrivate())
        .header(SCOPE_HEADER, scope.headerValue())
        .body(series);
  }

  @Operation(
      summary = "Obtener marcadores BUY/SELL por activo",
      description =
          "Devuelve marcadores de transacciones del activo autenticado compatibles con Lightweight Charts.")
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "Marcadores calculados exitosamente",
            content =
                @Content(
                    mediaType = "application/json",
                    array =
                        @ArraySchema(
                            schema = @Schema(implementation = PortfolioMarkerResponse.class)))),
        @ApiResponse(responseCode = "400", description = "Rango invalido"),
        @ApiResponse(responseCode = "401", description = "Usuario no autenticado"),
        @ApiResponse(responseCode = "403", description = "Usuario no autorizado")
      })
  @GetMapping("/assets/{symbol}/markers")
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<List<PortfolioMarkerResponse>> getAssetMarkers(
      @PathVariable String symbol,
      @RequestParam(defaultValue = "6M") String range,
      @RequestParam(required = false) String portfolioId,
      Authentication authentication,
      HttpServletRequest request) {
    portfolioHistoryRateLimiter.validate(request);
    UUID userId = currentUserPort.resolveUserId(authentication);
    PortfolioScope scope = scopeResolver.resolve(userId, portfolioId);
    List<PortfolioMarkerResponse> markers =
        getAssetMarkersUseCase.getAssetMarkers(userId, scope, symbol, range).stream()
            .map(PortfolioResponseMapper::toMarker)
            .toList();
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore().cachePrivate())
        .header(SCOPE_HEADER, scope.headerValue())
        .body(markers);
  }
}
