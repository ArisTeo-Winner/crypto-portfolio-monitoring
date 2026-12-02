package com.mx.cryptomonitor.portfolio.infrastructure.inbound.rest;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.mx.cryptomonitor.portfolio.application.dto.response.DailySummaryResponse;
import com.mx.cryptomonitor.portfolio.application.port.in.GetDailySummaryUseCase;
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

  private final GetDailySummaryUseCase getDailySummaryUseCase;
  private final CurrentUserPort currentUserPort;
  private final PortfolioHistoryRateLimiter portfolioHistoryRateLimiter;

  @Operation(
      summary = "Resumen del día",
      description =
          "Cuánto cambió el portafolio desde el último cierre de cada mercado y por qué: precio,"
              + " compras y ventas del día, comisiones, intereses devengados y tipo de cambio, en la"
              + " moneda base del usuario.")
  @GetMapping("/daily-summary")
  @PreAuthorize("hasRole('USER')")
  public DailySummaryResponse getDailySummary(
      @Parameter(description = "Día a resumir (YYYY-MM-DD); sin él, la sesión en curso o la última")
          @RequestParam(required = false)
          @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
          LocalDate date,
      Authentication authentication,
      HttpServletRequest request) {
    portfolioHistoryRateLimiter.validate(request);
    UUID userId = currentUserPort.resolveUserId(authentication);
    PresentationCurrency displayCurrency =
        PresentationCurrency.fromCodeOrDefault(
            currentUserPort.resolvePreferredCurrency(authentication));
    return getDailySummaryUseCase.getDailySummary(userId, date, displayCurrency);
  }
}
