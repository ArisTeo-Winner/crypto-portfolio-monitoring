package com.mx.cryptomonitor.user.infrastructure.inbound.rest;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.mx.cryptomonitor.user.application.dto.request.ResendEmailVerificationRequest;
import com.mx.cryptomonitor.user.application.dto.request.VerifyEmailCodeRequest;
import com.mx.cryptomonitor.user.application.service.ClientContextSummary;
import com.mx.cryptomonitor.user.application.service.EmailVerificationService;
import com.mx.cryptomonitor.user.infrastructure.inbound.rest.security.EmailVerificationResendRateLimiter;
import com.mx.cryptomonitor.user.infrastructure.inbound.rest.security.EmailVerifyRateLimiter;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * Verificación de correo con código de 6 dígitos (ADR-0057 D2.1). Requiere sesión: el código solo
 * se puede probar contra la propia cuenta, y el tope de intentos vive en el código.
 */
@RestController
@RequestMapping("/api/v1/me/email/verify")
@RequiredArgsConstructor
@Tag(name = "Users", description = "Verificación de correo")
public class EmailVerificationController {

  private final EmailVerificationService emailVerificationService;
  private final EmailVerifyRateLimiter verifyRateLimiter;
  private final EmailVerificationResendRateLimiter resendRateLimiter;

  @Operation(
      summary = "Verificar correo con código",
      description =
          "Canjea el código de 6 dígitos que llegó por correo. Idempotente si ya verificó.")
  @ApiResponses({
    @ApiResponse(responseCode = "204", description = "Correo verificado"),
    @ApiResponse(
        responseCode = "400",
        description = "Código inválido, vencido o agotado (EMAIL_VERIFICATION_CODE_INVALID)"),
    @ApiResponse(responseCode = "401", description = "Sin sesión"),
    @ApiResponse(responseCode = "429", description = "Demasiados intentos")
  })
  @PostMapping
  public ResponseEntity<Void> verify(
      @Valid @RequestBody VerifyEmailCodeRequest request,
      HttpServletRequest httpRequest,
      Authentication authentication) {
    verifyRateLimiter.validateOrThrow(httpRequest);
    emailVerificationService.verify(authentication.getName(), request.code(), httpRequest);
    return ResponseEntity.noContent().build();
  }

  @Operation(
      summary = "Reenviar código",
      description = "Envía un código nuevo e invalida el anterior. No hace nada si ya verificó.")
  @ApiResponses({
    @ApiResponse(responseCode = "202", description = "Solicitud aceptada"),
    @ApiResponse(responseCode = "401", description = "Sin sesión"),
    @ApiResponse(responseCode = "429", description = "Demasiados reenvíos (3 por hora)")
  })
  @PostMapping("/resend")
  public ResponseEntity<Void> resend(
      @Valid @RequestBody(required = false) ResendEmailVerificationRequest request,
      HttpServletRequest httpRequest,
      Authentication authentication) {
    resendRateLimiter.validateAccountOrThrow(authentication.getName());
    String locale =
        ClientContextSummary.resolveLocale(
            request == null ? null : request.locale(), httpRequest.getHeader("Accept-Language"));
    emailVerificationService.resend(authentication.getName(), locale);
    return ResponseEntity.accepted().build();
  }
}
