package com.mx.cryptomonitor.portfolio.infrastructure.inbound.rest;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.mx.cryptomonitor.portfolio.application.dto.response.DailySummaryResponse;
import com.mx.cryptomonitor.portfolio.application.dto.response.PortfolioScopeView;
import com.mx.cryptomonitor.portfolio.application.port.in.GetDailySummaryUseCase;
import com.mx.cryptomonitor.portfolio.application.service.PortfolioScopeResolver;
import com.mx.cryptomonitor.portfolio.domain.model.PortfolioScope;
import com.mx.cryptomonitor.portfolio.domain.model.PresentationCurrency;
import com.mx.cryptomonitor.portfolio.infrastructure.inbound.rest.security.PortfolioHistoryRateLimiter;
import com.mx.cryptomonitor.user.application.port.in.CurrentUserPort;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;

/** Resumen del día del portafolio autenticado (ADR-0046). */
@RestController
@RequestMapping("/api/v1/me/portfolio")
@RequiredArgsConstructor
public class PortfolioDailySummaryController {

  private static final String SCOPE_HEADER = "X-Portfolio-Scope";

  private final GetDailySummaryUseCase getDailySummaryUseCase;
  private final CurrentUserPort currentUserPort;
  private final PortfolioHistoryRateLimiter portfolioHistoryRateLimiter;
  private final PortfolioScopeResolver scopeResolver;

  @Operation(
      summary = "Resumen del día",
      description =
          "Cuánto cambió el portafolio desde el último cierre de cada mercado y por qué: precio,"
              + " compras y ventas del día, comisiones, intereses devengados y tipo de cambio, en la"
              + " moneda base del usuario.")
  @GetMapping("/daily-summary")
  @PreAuthorize("hasRole('USER')")
  public ResponseEntity<DailySummaryResponse> getDailySummary(
      @Parameter(description = "Día a resumir (YYYY-MM-DD); sin él, la sesión en curso o la última")
          @RequestParam(required = false)
          @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
          LocalDate date,
      @RequestParam(required = false) String portfolioId,
      Authentication authentication,
      HttpServletRequest request) {
    portfolioHistoryRateLimiter.validate(request);
    UUID userId = currentUserPort.resolveUserId(authentication);
    PortfolioScope scope = scopeResolver.resolve(userId, portfolioId);
    PresentationCurrency displayCurrency =
        PresentationCurrency.fromCodeOrDefault(
            currentUserPort.resolvePreferredCurrency(authentication));
    DailySummaryResponse raw =
        getDailySummaryUseCase.getDailySummary(userId, scope, date, displayCurrency);
    DailySummaryResponse body =
        new DailySummaryResponse(
            raw.asOf(),
            raw.status(),
            raw.complete(),
            raw.missingPreviousClose(),
            raw.presentation(),
            raw.totals(),
            raw.groups(),
            PortfolioScopeView.from(scope));
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore().cachePrivate())
        .header(SCOPE_HEADER, scope.headerValue())
        .body(body);
  }
}
