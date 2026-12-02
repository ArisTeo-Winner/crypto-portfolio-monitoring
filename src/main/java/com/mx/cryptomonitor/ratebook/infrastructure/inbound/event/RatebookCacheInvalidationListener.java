package com.mx.cryptomonitor.ratebook.infrastructure.inbound.event;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.ratebook.api.RatebookPublishedEvent;
import com.mx.cryptomonitor.ratebook.api.RatebookWithdrawnEvent;
import com.mx.cryptomonitor.ratebook.application.service.RateQueryService;

import lombok.RequiredArgsConstructor;

/**
 * Invalida el puntero de versión vigente al publicar o retirar (ADR-0047 D7). Escucha por el outbox
 * (D0, Regla 3): si falla, la entrega queda pendiente y se reintenta. Repetirla no hace daño: borrar
 * una llave dos veces es lo mismo que una.
 */
@Component
@RequiredArgsConstructor
public class RatebookCacheInvalidationListener {

  private final RateQueryService rateQueryService;

  @ApplicationModuleListener
  public void on(RatebookPublishedEvent event) {
    rateQueryService.evict(event.kind(), event.scope());
  }

  @ApplicationModuleListener
  public void on(RatebookWithdrawnEvent event) {
    rateQueryService.evict(event.kind(), event.scope());
  }
}
