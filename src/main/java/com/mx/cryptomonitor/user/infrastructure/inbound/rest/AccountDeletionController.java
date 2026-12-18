package com.mx.cryptomonitor.user.infrastructure.inbound.rest;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.mx.cryptomonitor.user.application.dto.request.ConfirmAccountDeletionCodeRequest;
import com.mx.cryptomonitor.user.application.dto.request.RequestAccountDeletionRequest;
import com.mx.cryptomonitor.user.application.dto.response.AccountDeletionChallengeResponse;
import com.mx.cryptomonitor.user.application.dto.response.AccountDeletionScheduledResponse;
import com.mx.cryptomonitor.user.application.port.in.ConfirmAccountDeletionUseCase;
import com.mx.cryptomonitor.user.application.port.in.RequestAccountDeletionUseCase;
import com.mx.cryptomonitor.user.infrastructure.inbound.rest.security.AccountDeletionConfirmRateLimiter;
import com.mx.cryptomonitor.user.infrastructure.inbound.rest.security.AccountDeletionRequestRateLimiter;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * Eliminación de cuenta con sesión (ADR-0058 D2, contrato {@code account-deletion.v1}): pedir,
 * consultar, reenviar y confirmar con el código.
 */
@RestController
@RequestMapping("/api/v1/me/account/deletion")
@RequiredArgsConstructor
@Tag(name = "Account deletion", description = "Eliminación de cuenta (ADR-0058)")
public class AccountDeletionController {

  private final RequestAccountDeletionUseCase requestUseCase;
  private final ConfirmAccountDeletionUseCase confirmUseCase;
  private final AccountDeletionRequestRateLimiter requestRateLimiter;
  private final AccountDeletionConfirmRateLimiter confirmRateLimiter;

  @Operation(summary = "Pedir la eliminación y enviar el código (C1)")
  @ApiResponses({
    @ApiResponse(responseCode = "202", description = "Código enviado"),
    @ApiResponse(responseCode = "400", description = "Frase incorrecta o cuerpo inválido"),
    @ApiResponse(responseCode = "409", description = "Correo sin verificar o solicitud en curso"),
    @ApiResponse(responseCode = "429", description = "Demasiadas solicitudes (3 por día)")
  })
  @PostMapping
  public ResponseEntity<AccountDeletionChallengeResponse> request(
      @Valid @RequestBody RequestAccountDeletionRequest body,
      HttpServletRequest httpRequest,
      Authentication authentication) {
    requestRateLimiter.validateAccountOrThrow(authentication.getName());
    return ResponseEntity.accepted()
        .cacheControl(CacheControl.noStore())
        .body(
            requestUseCase.request(
                authentication.getName(), body.confirmation(), body.locale(), httpRequest));
  }

  @Operation(summary = "Estado del código vigente, si existe")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "Hay un código vigente"),
    @ApiResponse(responseCode = "204", description = "No hay solicitud en curso")
  })
  @GetMapping
  public ResponseEntity<AccountDeletionChallengeResponse> status(Authentication authentication) {
    return requestUseCase
        .currentChallenge(authentication.getName())
        .map(body -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body))
        .orElseGet(() -> ResponseEntity.noContent().build());
  }

  @Operation(summary = "Reenviar el código (reemplaza código y enlace vigentes)")
  @ApiResponses({
    @ApiResponse(responseCode = "202", description = "Código reenviado"),
    @ApiResponse(responseCode = "409", description = "No hay código vigente"),
    @ApiResponse(responseCode = "429", description = "Aún no toca o reenvíos agotados")
  })
  @PostMapping("/resend")
  public ResponseEntity<AccountDeletionChallengeResponse> resend(Authentication authentication) {
    return ResponseEntity.accepted()
        .cacheControl(CacheControl.noStore())
        .body(requestUseCase.resend(authentication.getName()));
  }

  @Operation(summary = "Confirmar con el código: arranca la gracia y cierra todas las sesiones")
  @ApiResponses({
    @ApiResponse(responseCode = "202", description = "Solicitud en gracia"),
    @ApiResponse(responseCode = "400", description = "Código inválido, vencido o agotado"),
    @ApiResponse(responseCode = "409", description = "No hay código vigente"),
    @ApiResponse(responseCode = "429", description = "Demasiados intentos")
  })
  @PostMapping("/confirm")
  public ResponseEntity<AccountDeletionScheduledResponse> confirm(
      @Valid @RequestBody ConfirmAccountDeletionCodeRequest body,
      HttpServletRequest httpRequest,
      Authentication authentication) {
    confirmRateLimiter.validateAccountOrThrow(authentication.getName());
    return ResponseEntity.accepted()
        .cacheControl(CacheControl.noStore())
        .body(confirmUseCase.confirmWithCode(authentication.getName(), body.code(), httpRequest));
  }
}
