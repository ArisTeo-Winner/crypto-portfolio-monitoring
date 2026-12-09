package com.mx.cryptomonitor.transaction.infrastructure.inbound.rest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.mx.cryptomonitor.transaction.application.dto.request.FeeQuoteQuery;
import com.mx.cryptomonitor.transaction.application.dto.response.FeeQuoteResponse;
import com.mx.cryptomonitor.transaction.application.port.in.QuoteBrokerFeeUseCase;
import com.mx.cryptomonitor.user.application.port.in.CurrentUserPort;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import lombok.RequiredArgsConstructor;

/**
 * Propuesta de comisión e IVA para el formulario de alta (ADR-0047 D6). Usa la tarifa publicada del
 * broker y el escalón calculado con las operaciones registradas del usuario. No guarda nada.
 */
@RestController
@RequestMapping("/api/v1/me/transactions/fee-quote")
@RequiredArgsConstructor
public class FeeQuoteController {

  private static final Pattern CODE = Pattern.compile("^[A-Za-z][A-Za-z0-9_ ]{1,40}$");
  private static final Set<String> SIDES = Set.of("BUY", "SELL");
  private static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000000000");

  private final QuoteBrokerFeeUseCase quotes;
  private final CurrentUserPort currentUserPort;

  @Operation(
      summary = "Proponer comisión e IVA de una operación",
      description =
          """
          Calcula la comisión y el IVA con la tarifa publicada del broker en la fecha de la
          operación y el escalón del usuario. Si no hay tarifa publicada, responde available=false
          con su motivo (NO_PUBLISHED_SCHEDULE o PLAN_REQUIRED). complete=false indica cargos que
          el sistema no estima: el formulario debe pedirlos al usuario.
          """)
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "Propuesta (o motivo por el que no la hay)"),
    @ApiResponse(responseCode = "400", description = "Parámetros inválidos"),
    @ApiResponse(responseCode = "401", description = "Token ausente, inválido o expirado")
  })
  @GetMapping
  public ResponseEntity<FeeQuoteResponse> quote(
      @Parameter(description = "Broker o alias: GBM, Bursanet, IBKR, Bitso") @RequestParam
          String broker,
      @Parameter(description = "MX_BMV, MX_SIC, US_EQUITY o CRYPTO_MXN") @RequestParam
          String market,
      @Parameter(description = "BUY o SELL") @RequestParam String side,
      @RequestParam BigDecimal quantity,
      @RequestParam BigDecimal unitPrice,
      @Parameter(description = "Plan del broker; obligatorio si tiene varios (IBKR)")
          @RequestParam(required = false)
          String plan,
      @Parameter(description = "STOCK, ETF o CRYPTO") @RequestParam(required = false)
          String instrument,
      @Parameter(description = "MAKER o TAKER (Bitso)") @RequestParam(required = false)
          String liquidityRole,
      @Parameter(description = "Fecha de la operación; por omisión, hoy")
          @RequestParam(required = false)
          @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
          LocalDate date,
      Authentication authentication) {
    UUID userId = currentUserPort.resolveUserId(authentication);
    String sideCode = upper(side);
    if (!SIDES.contains(sideCode)) {
      throw badRequest("side debe ser BUY o SELL");
    }
    if (!positive(quantity) || !positive(unitPrice)) {
      throw badRequest("quantity y unitPrice deben ser mayores que cero");
    }
    FeeQuoteQuery query =
        new FeeQuoteQuery(
            code("broker", broker),
            plan == null ? null : code("plan", plan),
            code("market", market),
            instrument == null ? null : code("instrument", instrument),
            sideCode,
            liquidityRole == null ? null : code("liquidityRole", liquidityRole),
            quantity,
            unitPrice,
            date);
    return ResponseEntity.ok(quotes.quote(userId, query));
  }

  private static String code(String field, String raw) {
    if (raw == null || !CODE.matcher(raw.trim()).matches()) {
      throw badRequest(field + " inválido");
    }
    return upper(raw);
  }

  private static boolean positive(BigDecimal value) {
    return value != null && value.signum() > 0 && value.compareTo(MAX_AMOUNT) < 0;
  }

  private static String upper(String raw) {
    return raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
  }

  private static ResponseStatusException badRequest(String reason) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
  }
}
