package com.mx.cryptomonitor.user.infrastructure.inbound.rest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.mx.cryptomonitor.user.application.dto.request.VerifyEmailLinkRequest;
import com.mx.cryptomonitor.user.application.service.EmailVerificationService;
import com.mx.cryptomonitor.user.infrastructure.inbound.rest.security.EmailVerifyLinkRateLimiter;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * Botón "Verificar mi correo" del correo de verificación (ADR-0057 D2.1c). Público porque se puede
 * abrir en otro dispositivo; solo verifica, nunca emite sesión. POST y no GET: los antivirus de
 * correo abren los enlaces y lo quemarían.
 */
@RestController
@RequestMapping("/api/v1/auth/email/verify-link")
@RequiredArgsConstructor
@Tag(name = "Authentication", description = "Verificación de correo por enlace")
public class EmailVerificationLinkController {

  private final EmailVerificationService emailVerificationService;
  private final EmailVerifyLinkRateLimiter rateLimiter;

  @Operation(
      summary = "Verificar correo con el enlace",
      description =
          "Canjea el token de un solo uso del botón del correo. No inicia sesión. Usarlo invalida"
              + " también el código de 6 dígitos.")
  @ApiResponses({
    @ApiResponse(responseCode = "204", description = "Correo verificado"),
    @ApiResponse(
        responseCode = "400",
        description = "Enlace inválido, vencido o ya usado (EMAIL_VERIFICATION_LINK_INVALID)"),
    @ApiResponse(responseCode = "429", description = "Demasiados intentos")
  })
  @PostMapping
  public ResponseEntity<Void> verify(
      @Valid @RequestBody VerifyEmailLinkRequest request, HttpServletRequest httpRequest) {
    rateLimiter.validateOrThrow(request.token());
    emailVerificationService.verifyLink(request.token(), httpRequest);
    return ResponseEntity.noContent().build();
  }
}
