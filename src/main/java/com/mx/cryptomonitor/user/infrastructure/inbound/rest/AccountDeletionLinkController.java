package com.mx.cryptomonitor.user.infrastructure.inbound.rest;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.mx.cryptomonitor.user.application.dto.request.AccountDeletionTokenRequest;
import com.mx.cryptomonitor.user.application.dto.response.AccountDeletionScheduledResponse;
import com.mx.cryptomonitor.user.application.port.in.CancelAccountDeletionUseCase;
import com.mx.cryptomonitor.user.application.port.in.ConfirmAccountDeletionUseCase;
import com.mx.cryptomonitor.user.infrastructure.inbound.rest.security.AccountDeletionLinkRateLimiter;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * Botones de los correos de ADR-0058 (públicos: se abren en cualquier dispositivo). Nunca emiten
 * sesión ni revelan si la cuenta existe. POST y no GET: los antivirus de correo abren los enlaces.
 */
@RestController
@RequestMapping("/api/v1/auth/account-deletion")
@RequiredArgsConstructor
@Tag(name = "Account deletion", description = "Eliminación de cuenta (ADR-0058)")
public class AccountDeletionLinkController {

  private final ConfirmAccountDeletionUseCase confirmUseCase;
  private final CancelAccountDeletionUseCase cancelUseCase;
  private final AccountDeletionLinkRateLimiter rateLimiter;

  @Operation(summary = "Confirmar con el botón de C1")
  @ApiResponses({
    @ApiResponse(responseCode = "202", description = "Solicitud en gracia"),
    @ApiResponse(
        responseCode = "400",
        description = "Enlace inválido, vencido, usado o reemplazado"),
    @ApiResponse(responseCode = "429", description = "Demasiados intentos")
  })
  @PostMapping("/confirm-link")
  public ResponseEntity<AccountDeletionScheduledResponse> confirmLink(
      @Valid @RequestBody AccountDeletionTokenRequest body, HttpServletRequest httpRequest) {
    rateLimiter.validateOrThrow("confirm", body.token());
    return ResponseEntity.accepted()
        .cacheControl(CacheControl.noStore())
        .body(confirmUseCase.confirmWithLink(body.token(), httpRequest));
  }

  @Operation(summary = "Cancelar durante la gracia con el botón de C2")
  @ApiResponses({
    @ApiResponse(responseCode = "204", description = "Eliminación cancelada"),
    @ApiResponse(responseCode = "400", description = "Enlace inválido, vencido o usado"),
    @ApiResponse(responseCode = "429", description = "Demasiados intentos")
  })
  @PostMapping("/cancel")
  public ResponseEntity<Void> cancel(
      @Valid @RequestBody AccountDeletionTokenRequest body, HttpServletRequest httpRequest) {
    rateLimiter.validateOrThrow("cancel", body.token());
    cancelUseCase.cancel(body.token(), httpRequest);
    return ResponseEntity.noContent().build();
  }
}
