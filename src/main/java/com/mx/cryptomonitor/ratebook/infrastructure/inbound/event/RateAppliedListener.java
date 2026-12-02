package com.mx.cryptomonitor.ratebook.infrastructure.inbound.event;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import com.mx.cryptomonitor.ratebook.api.RateAppliedEvent;
import com.mx.cryptomonitor.ratebook.application.service.RateUsageProjection;

import lombok.RequiredArgsConstructor;

/**
 * Recibe por el outbox los usos que sellan {@code transaction} y {@code tax} (ADR-0047 D0, D6). Es
 * la única forma en que {@code ratebook} se entera de ellos: nunca lee sus tablas.
 */
@Component
@RequiredArgsConstructor
public class RateAppliedListener {

  private final RateUsageProjection projection;

  @ApplicationModuleListener
  public void on(RateAppliedEvent event) {
    projection.apply(event);
  }
}
