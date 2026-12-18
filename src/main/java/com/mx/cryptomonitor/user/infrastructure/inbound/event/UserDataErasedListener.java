package com.mx.cryptomonitor.user.infrastructure.inbound.event;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.shared.event.UserDataErasedEvent;
import com.mx.cryptomonitor.user.application.port.in.RecordModuleErasureUseCase;

import lombok.RequiredArgsConstructor;

/** Avance de la saga de borrado de cuenta (ADR-0058 D4 paso 3). */
@Component
@RequiredArgsConstructor
public class UserDataErasedListener {

  private final RecordModuleErasureUseCase recordModuleErasure;

  @ApplicationModuleListener
  public void on(UserDataErasedEvent event) {
    recordModuleErasure.recordModuleErased(event.requestId(), event.userId(), event.module());
  }
}
