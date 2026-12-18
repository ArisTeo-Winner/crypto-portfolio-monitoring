package com.mx.cryptomonitor.user.application.port.in;

import java.util.Optional;

import com.mx.cryptomonitor.user.application.dto.response.AccountDeletionChallengeResponse;

import jakarta.servlet.http.HttpServletRequest;

/** Paso 1 de ADR-0058 D2: pedir la eliminación, consultar y reenviar el código (C1). */
public interface RequestAccountDeletionUseCase {

  AccountDeletionChallengeResponse request(
      String email, String confirmation, String locale, HttpServletRequest request);

  Optional<AccountDeletionChallengeResponse> currentChallenge(String email);

  AccountDeletionChallengeResponse resend(String email);
}
