package com.mx.cryptomonitor.ratebook.application.service;

import java.time.Clock;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.ratebook.api.RateAppliedEvent;
import com.mx.cryptomonitor.ratebook.domain.model.RateUsageEntity;
import com.mx.cryptomonitor.ratebook.domain.model.RateUsageEventEntity;
import com.mx.cryptomonitor.ratebook.domain.repository.RateUsageEventRepository;
import com.mx.cryptomonitor.ratebook.domain.repository.RateUsageRepository;
import com.mx.cryptomonitor.ratebook.domain.repository.RatebookPublicationRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Conteo de uso de cada regla (ADR-0047 D7), alimentado por {@link RateAppliedEvent}. La entrega
 * del outbox es al menos una vez: el {@code eventId} se registra en la misma transacción que el
 * incremento, así un reenvío no cuenta dos veces.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RateUsageProjection {

  private final RateUsageRepository usage;
  private final RateUsageEventRepository seen;
  private final RatebookPublicationRepository publications;
  private final Clock clock;

  @Transactional
  public void apply(RateAppliedEvent event) {
    if (event.eventId() == null || seen.existsById(event.eventId())) {
      return;
    }
    if (!publications.existsById(event.publicationId())) {
      // Una versión que no existe aquí no se cuenta; el evento se marca para no reintentarlo.
      log.warn("Uso de una versión desconocida del tarifario: {}", event.publicationId());
      seen.save(new RateUsageEventEntity(event.eventId(), clock.instant()));
      return;
    }
    seen.save(new RateUsageEventEntity(event.eventId(), clock.instant()));
    RateUsageEntity.Key key =
        new RateUsageEntity.Key(event.publicationId(), event.ruleKey(), event.appliedOn());
    usage
        .findById(key)
        .ifPresentOrElse(
            RateUsageEntity::increment,
            () ->
                usage.save(
                    RateUsageEntity.first(
                        event.publicationId(), event.ruleKey(), event.appliedOn())));
  }
}
