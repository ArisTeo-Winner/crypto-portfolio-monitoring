package com.mx.cryptomonitor.user.application.port.in;

import com.mx.cryptomonitor.user.application.dto.response.AccountDeletionScheduledResponse;

import jakarta.servlet.http.HttpServletRequest;

/** Paso 2 de ADR-0058 D2: probar el buzón con el código o el enlace; arranca la gracia (C2). */
public interface ConfirmAccountDeletionUseCase {

  AccountDeletionScheduledResponse confirmWithCode(
      String email, String code, HttpServletRequest request);

  AccountDeletionScheduledResponse confirmWithLink(String linkToken, HttpServletRequest request);
}
