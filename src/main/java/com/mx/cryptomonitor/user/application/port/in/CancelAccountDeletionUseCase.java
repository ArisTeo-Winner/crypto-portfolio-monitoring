package com.mx.cryptomonitor.user.application.port.in;

import jakarta.servlet.http.HttpServletRequest;

/** Cancelación con el enlace de C2 durante la gracia (ADR-0058 D2). No inicia sesión. */
public interface CancelAccountDeletionUseCase {

  void cancel(String cancelToken, HttpServletRequest request);
}
