package com.mx.cryptomonitor.user.infrastructure.inbound.rest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.mx.cryptomonitor.user.application.dto.request.ForgotPasswordRequest;
import com.mx.cryptomonitor.user.application.dto.request.ResetPasswordRequest;
import com.mx.cryptomonitor.user.application.service.PasswordRecoveryService;
import com.mx.cryptomonitor.user.infrastructure.inbound.rest.security.PasswordResetConfirmRateLimiter;
import com.mx.cryptomonitor.user.infrastructure.inbound.rest.security.PasswordResetEmailRateLimiter;
import com.mx.cryptomonitor.user.infrastructure.inbound.rest.security.PasswordResetRateLimiter;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** Recuperación de contraseña por correo (ADR-0055). Público: el usuario no tiene sesión. */
@RestController
@RequestMapping("/api/v1/auth/password")
@RequiredArgsConstructor
@Tag(name = "Auth", description = "Recuperación de contraseña")
public class PasswordRecoveryController {

  private final PasswordRecoveryService passwordRecoveryService;
  private final PasswordResetRateLimiter ipRateLimiter;
  private final PasswordResetEmailRateLimiter emailRateLimiter;
  private final PasswordResetConfirmRateLimiter confirmRateLimiter;

  @Operation(
      summary = "Solicitar enlace de recuperación",
      description =
          "Responde 202 exista o no el correo, y también cuando ese correo ya recibió demasiados"
              + " enlaces. Si existe, envía un enlace de un solo uso que vence en 30 minutos.")
  @ApiResponses({
    @ApiResponse(responseCode = "202", description = "Solicitud aceptada"),
    @ApiResponse(responseCode = "400", description = "Solicitud inválida"),
    @ApiResponse(responseCode = "429", description = "Demasiados intentos desde esta IP")
  })
  @PostMapping("/forgot")
  public ResponseEntity<Void> forgot(
      @Valid @RequestBody ForgotPasswordRequest request, HttpServletRequest httpRequest) {
    ipRateLimiter.validateOrThrow(httpRequest);
    if (emailRateLimiter.tryAcquire(request.email())) {
      passwordRecoveryService.requestReset(request.email(), request.locale(), httpRequest);
    }
    return ResponseEntity.accepted().build();
  }

  @Operation(
      summary = "Fijar contraseña nueva con el token",
      description =
          "Consume el token, fija la contraseña y cierra todas las sesiones del usuario.")
  @ApiResponses({
    @ApiResponse(responseCode = "204", description = "Contraseña actualizada"),
    @ApiResponse(
        responseCode = "400",
        description = "Token inválido, vencido o ya usado, o contraseña que no cumple"),
    @ApiResponse(responseCode = "429", description = "Demasiados intentos")
  })
  @PostMapping("/reset")
  public ResponseEntity<Void> reset(
      @Valid @RequestBody ResetPasswordRequest request, HttpServletRequest httpRequest) {
    confirmRateLimiter.validateOrThrow(httpRequest);
    passwordRecoveryService.resetPassword(request.token(), request.newPassword(), httpRequest);
    return ResponseEntity.noContent().build();
  }
}
