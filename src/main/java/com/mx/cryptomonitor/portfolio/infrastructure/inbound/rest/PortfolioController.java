package com.mx.cryptomonitor.portfolio.infrastructure.inbound.rest;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioEntryResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioHoldingsPerformanceResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioScopeView;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioSummaryResponse;
import com.mx.cryptomonitor.portfolio.application.port.in.PortfolioEntryPort;
import com.mx.cryptomonitor.portfolio.application.port.in.PortfolioQueryPort;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioEntryPresentationService;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioPerformancePresentationService;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioScopeResolver;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioEntryNotFoundException;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioEntry;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioScope;
import com.mx.cryptomonitor.portfolio.domain.model.PresentationCurrency;
import com.mx.cryptomonitor.user.application.port.in.CurrentUserPort;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/me/portfolio")
@RequiredArgsConstructor
public class PortfolioController {

  private static final String SCOPE_HEADER = "X-Portfolio-Scope";

  private final PortfolioQueryPort portfolioQueryPort;
  private final PortfolioEntryPort portfolioEntryPort;
  private final PortfolioEntryPresentationService portfolioEntryPresentationService;
  private final PortfolioPerformancePresentationService portfolioPerformancePresentationService;
  private final PortfolioScopeResolver scopeResolver;
  private final CurrentUserPort currentUserPort;

  @Operation(
      summary = "Listar holdings del usuario autenticado",
      description = "Obtiene las posiciones actuales del portafolio del usuario autenticado.")
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "Portafolio obtenido exitosamente",
            content =
                @Content(
                    mediaType = "application/json",
                    array =
                        @ArraySchema(
                            schema = @Schema(implementation = PortfolioEntryResponse.class)))),
        @ApiResponse(responseCode = "401", description = "Usuario no autenticado"),
        @ApiResponse(responseCode = "403", description = "Usuario no autorizado")
      })
  @GetMapping
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<List<PortfolioEntryResponse>> getCurrentUserPortfolio(
      @RequestParam(required = false) String portfolioId, Authentication authentication) {
    UUID userId = currentUserPort.resolveUserId(authentication);
    PortfolioScope scope = scopeResolver.resolve(userId, portfolioId);
    PresentationCurrency displayCurrency =
        PresentationCurrency.fromCodeOrDefault(
            currentUserPort.resolvePreferredCurrency(authentication));
    List<UUID> portfolioIds = scopeResolver.includedPortfolioIds(userId, scope);
    List<PortfolioEntry> entries =
        portfolioQueryPort.getPortfolioEntriesByPortfolios(userId, portfolioIds);
    List<PortfolioEntryResponse> body =
        scope.isOverview()
            ? portfolioEntryPresentationService.presentOverview(entries, displayCurrency)
            : portfolioEntryPresentationService.present(entries, displayCurrency);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore().cachePrivate())
        .header(SCOPE_HEADER, scope.headerValue())
        .body(body);
  }

  @Operation(
      summary = "Resumen agregado del portafolio (Total Return)",
      description =
          "Desglose Price / Income / Total Return del portafolio completo (sin serie), para la"
              + " vista consolidada. Importes en divisa de presentacion; porcentajes como % (45.00).")
  @ApiResponse(
      responseCode = "200",
      description = "Resumen calculado",
      content =
          @Content(
              mediaType = "application/json",
              schema = @Schema(implementation = PortfolioSummaryResponse.class)))
  @GetMapping("/summary")
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<PortfolioSummaryResponse> getCurrentUserPortfolioSummary(
      @RequestParam(required = false) String portfolioId, Authentication authentication) {
    UUID userId = currentUserPort.resolveUserId(authentication);
    PortfolioScope scope = scopeResolver.resolve(userId, portfolioId);
    PresentationCurrency displayCurrency =
        PresentationCurrency.fromCodeOrDefault(
            currentUserPort.resolvePreferredCurrency(authentication));
    PortfolioHoldingsPerformanceResponse perf =
        portfolioPerformancePresentationService.presentComputedIn(
            base -> portfolioQueryPort.getHoldingsPerformanceByScope(userId, scope, "ALL", base),
            displayCurrency);
    PortfolioSummaryResponse body =
        new PortfolioSummaryResponse(
            perf.costBasis(),
            perf.allTimeProfit(),
            perf.allTimeProfitPercent(),
            perf.dividendIncome(),
            perf.totalReturn(),
            perf.totalReturnPercent(),
            perf.realizedPnl() != null ? perf.realizedPnl() : BigDecimal.ZERO,
            perf.unrealizedPnl() != null ? perf.unrealizedPnl() : BigDecimal.ZERO,
            perf.presentation(),
            PortfolioScopeView.from(scope));
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore().cachePrivate())
        .header(SCOPE_HEADER, scope.headerValue())
        .body(body);
  }

  @Operation(
      summary = "Obtener holding por activo",
      description =
          "Obtiene la posicion actual del usuario autenticado para un activo especifico. Si el"
              + " activo se compro en dos monedas (NVDA en pesos y en dolares), currency elige la"
              + " posicion; sin currency se devuelve la de dolares.")
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "Holding obtenido exitosamente",
            content =
                @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = PortfolioEntryResponse.class))),
        @ApiResponse(responseCode = "401", description = "Usuario no autenticado"),
        @ApiResponse(responseCode = "403", description = "Usuario no autorizado"),
        @ApiResponse(responseCode = "404", description = "Activo no encontrado en el portafolio")
      })
  @GetMapping("/{assetSymbol}")
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<PortfolioEntryResponse> getCurrentUserPortfolioEntry(
      @PathVariable String assetSymbol,
      @RequestParam(required = false) String currency,
      @RequestParam(required = false) String portfolioId,
      Authentication authentication) {
    UUID userId = currentUserPort.resolveUserId(authentication);
    PortfolioScope scope = scopeResolver.resolve(userId, portfolioId);
    PresentationCurrency displayCurrency =
        PresentationCurrency.fromCodeOrDefault(
            currentUserPort.resolvePreferredCurrency(authentication));
    String symbol = assetSymbol.toUpperCase();
    PortfolioEntryResponse response;
    if (scope.isOverview()) {
      List<UUID> portfolioIds = scopeResolver.includedPortfolioIds(userId, scope);
      List<PortfolioEntry> matching =
          portfolioQueryPort.getPortfolioEntriesByPortfoliosAndSymbol(userId, portfolioIds, symbol);
      if (currency != null && !currency.isBlank()) {
        matching =
            matching.stream()
                .filter(e -> currency.equalsIgnoreCase(e.getPositionCurrency()))
                .toList();
      }
      if (matching.isEmpty()) {
        throw new PortfolioEntryNotFoundException("No portfolio entry found for asset: " + symbol);
      }
      response =
          portfolioEntryPresentationService.presentOverview(matching, displayCurrency).getFirst();
    } else {
      List<PortfolioEntry> matching =
          portfolioQueryPort.getPortfolioEntriesByPortfoliosAndSymbol(
              userId, List.of(scope.portfolioIdOrNull()), symbol);
      PortfolioEntry entry =
          (currency != null && !currency.isBlank()
                  ? matching.stream()
                      .filter(e -> currency.equalsIgnoreCase(e.getPositionCurrency()))
                      .findFirst()
                  : matching.stream()
                      .filter(e -> "USD".equalsIgnoreCase(e.getPositionCurrency()))
                      .findFirst()
                      .or(() -> matching.stream().findFirst()))
              .orElseThrow(
                  () ->
                      new PortfolioEntryNotFoundException(
                          "No portfolio entry found for asset: " + symbol));
      response = portfolioEntryPresentationService.present(entry, displayCurrency);
    }
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore().cachePrivate())
        .header(SCOPE_HEADER, scope.headerValue())
        .body(response);
  }

  @Operation(
      summary = "Obtener performance historica del portfolio",
      description =
          "Calcula la serie temporal de holdings del usuario autenticado usando average cost method.")
  @ApiResponses(
      value = {
        @ApiResponse(
            responseCode = "200",
            description = "Performance historica obtenida exitosamente",
            content =
                @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = PortfolioHoldingsPerformanceResponse.class))),
        @ApiResponse(responseCode = "401", description = "Usuario no autenticado"),
        @ApiResponse(responseCode = "403", description = "Usuario no autorizado")
      })
  @GetMapping("/{portfolioId}/holdings-performance")
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<PortfolioHoldingsPerformanceResponse> getCurrentUserHoldingsPerformance(
      @PathVariable String portfolioId,
      @RequestParam(defaultValue = "ALL") String period,
      Authentication authentication) {
    UUID userId = currentUserPort.resolveUserId(authentication);
    PresentationCurrency displayCurrency =
        PresentationCurrency.fromCodeOrDefault(
            currentUserPort.resolvePreferredCurrency(authentication));
    boolean legacyScope =
        portfolioQueryPort.isLegacyAssetTypeScope(portfolioId)
            || portfolioQueryPort.isLegacyOverviewAlias(portfolioId);
    String headerScope =
        legacyScope
            ? PortfolioScope.OVERVIEW_LITERAL
            : scopeResolver.resolve(userId, portfolioId).headerValue();
    PortfolioHoldingsPerformanceResponse body =
        portfolioPerformancePresentationService.presentComputedIn(
            base ->
                portfolioQueryPort.getHoldingsPerformanceByPortfolioId(
                    userId, portfolioId, period, base),
            displayCurrency);
    var response =
        ResponseEntity.ok()
            .cacheControl(CacheControl.noStore().cachePrivate())
            .header(SCOPE_HEADER, headerScope);
    if (legacyScope) {
      response.header("Deprecation", "true");
    }
    return response.body(body);
  }

  @Operation(
      summary = "Reconciliar portafolio del usuario autenticado",
      description =
          "Reconstruye la proyeccion de holdings del usuario autenticado tomando transaction como fuente de verdad.")
  @ApiResponses(
      value = {
        @ApiResponse(responseCode = "204", description = "Portafolio reconciliado exitosamente"),
        @ApiResponse(responseCode = "401", description = "Usuario no autenticado"),
        @ApiResponse(responseCode = "403", description = "Usuario no autorizado")
      })
  @PostMapping("/reconcile")
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<Void> reconcileCurrentUserPortfolio(Authentication authentication) {
    UUID userId = currentUserPort.resolveUserId(authentication);
    portfolioEntryPort.reconcilePortfolio(userId);
    return ResponseEntity.noContent().build();
  }
}
