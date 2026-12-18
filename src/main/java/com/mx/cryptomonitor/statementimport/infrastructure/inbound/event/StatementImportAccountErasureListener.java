package com.mx.cryptomonitor.statementimport.infrastructure.inbound.event;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.statementimport.application.port.in.EraseUserDataUseCase;
import com.mx.cryptomonitor.user.api.events.AccountErasureRequestedEvent;

import lombok.RequiredArgsConstructor;

/** Turno de este módulo en la saga de borrado de cuenta (ADR-0058 D4). */
@Component
@RequiredArgsConstructor
public class StatementImportAccountErasureListener {

  private final EraseUserDataUseCase eraseUserData;

  @ApplicationModuleListener
  public void on(AccountErasureRequestedEvent event) {
    if (EraseUserDataUseCase.MODULE.equals(event.module())) {
      eraseUserData.eraseUserData(event.userId(), event.requestId());
    }
  }
}
