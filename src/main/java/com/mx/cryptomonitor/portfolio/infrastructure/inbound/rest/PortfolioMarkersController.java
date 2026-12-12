package com.mx.cryptomonitor.portfolio.infrastructure.inbound.rest;

import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioMarkerResponse;
import com.mx.cryptomonitor.portfolio.application.port.in.GetPortfolioMarkersUseCase;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioScopeResolver;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioScope;
import com.mx.cryptomonitor.portfolio.infrastructure.inbound.rest.mapper.PortfolioResponseMapper;
import com.mx.cryptomonitor.portfolio.infrastructure.inbound.rest.security.PortfolioHistoryRateLimiter;
import com.mx.cryptomonitor.user.application.port.in.CurrentUserPort;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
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
public class PortfolioMarkersController {

  private static final String SCOPE_HEADER = "X-Portfolio-Scope";

  private final GetPortfolioMarkersUseCase getPortfolioMarkersUseCase;
  private final CurrentUserPort currentUserPort;
  private final PortfolioHistoryRateLimiter portfolioHistoryRateLimiter;
  private final PortfolioScopeResolver scopeResolver;

  @Operation(
      summary = "Obtener marcadores BUY/SELL del historico total del portafolio",
      description =
          "Devuelve marcadores de transacciones del usuario alineados al timeline del chart total.")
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
        @ApiResponse(responseCode = "400", description = "Rango o assetTypes invalido"),
        @ApiResponse(responseCode = "401", description = "Usuario no autenticado"),
        @ApiResponse(responseCode = "403", description = "Usuario no autorizado")
      })
  @GetMapping("/markers")
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<List<PortfolioMarkerResponse>> getMarkers(
      @RequestParam(defaultValue = "1M") String range,
      @Parameter(example = "CRYPTO,STOCK") @RequestParam(required = false) String assetTypes,
      @RequestParam(required = false) String portfolioId,
      Authentication authentication,
      HttpServletRequest request) {
    portfolioHistoryRateLimiter.validate(request);
    UUID userId = currentUserPort.resolveUserId(authentication);
    PortfolioScope scope = scopeResolver.resolve(userId, portfolioId);
    List<PortfolioMarkerResponse> body =
        getPortfolioMarkersUseCase.getMarkers(userId, scope, range, assetTypes).stream()
            .map(PortfolioResponseMapper::toMarker)
            .toList();
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore().cachePrivate())
        .header(SCOPE_HEADER, scope.headerValue())
        .body(body);
  }
}
