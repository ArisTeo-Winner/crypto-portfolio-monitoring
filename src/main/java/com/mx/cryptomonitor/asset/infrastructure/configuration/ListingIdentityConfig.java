package com.mx.cryptomonitor.asset.infrastructure.configuration;

import java.time.Clock;
import java.time.Duration;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort;
import com.mx.cryptomonitor.asset.application.port.out.UsListingReferencePort;
import com.mx.cryptomonitor.asset.application.service.BmvIssueService;
import com.mx.cryptomonitor.asset.application.service.ListingIdentityResolver;
import com.mx.cryptomonitor.asset.application.service.ListingIdentityService;
import com.mx.cryptomonitor.asset.domain.repository.SecurityListingRepository;
import com.mx.cryptomonitor.asset.infrastructure.outbound.massive.MassiveListingReferenceAdapter;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;

/**
 * Identidad de listados (ADR-0040 F2). El servicio existe siempre, porque {@code transaction} lo
 * consulta al registrar (solo lee la base); el listener y los reintentos programados, que sí llaman
 * a proveedores, dependen de {@code listing-identity.enabled}.
 */
@Configuration
@Slf4j
public class ListingIdentityConfig {

  @Bean
  @ConditionalOnExpression(
      "!'${marketdata.massive.base-url:}'.isBlank() and !'${marketdata.massive.api-key:}'.isBlank()")
  public UsListingReferencePort massiveListingReference(
      WebClient.Builder webClientBuilder,
      @Value("${marketdata.massive.base-url}") String baseUrl,
      @Value("${marketdata.massive.api-key}") String apiKey) {
    return new MassiveListingReferenceAdapter(webClientBuilder.build(), baseUrl, apiKey);
  }

  @Bean
  public ListingIdentityResolver listingIdentityResolver(
      InstrumentIdentityPort openFigi, ObjectProvider<UsListingReferencePort> usReference) {
    return new ListingIdentityResolver(openFigi, usReference.getIfAvailable());
  }

  @Bean
  public ListingIdentityService listingIdentityService(
      SecurityListingRepository repository,
      ListingIdentityResolver resolver,
      ApplicationEventPublisher events,
      MeterRegistry meterRegistry,
      Clock clock,
      @Value("${listing-identity.error-retry:PT1H}") Duration errorRetry,
      @Value("${listing-identity.max-backoff:P30D}") Duration maxBackoff) {
    return new ListingIdentityService(
        repository, resolver, events, meterRegistry, clock, errorRetry, maxBackoff);
  }

  @Bean
  public BmvIssueService bmvIssueService(
      InstrumentIdentityPort openFigi,
      @Value("${listing-identity.enabled:true}") boolean providerEnabled) {
    return new BmvIssueService(openFigi, providerEnabled);
  }

  /**
   * Un solo hilo: las resoluciones van en fila y respetan el límite por minuto de OpenFIGI. Si la
   * cola se llena se descarta el pedido; el respaldo diario de {@code transaction} lo vuelve a
   * pedir.
   */
  @Bean(name = "listingIdentityExecutor")
  public ThreadPoolTaskExecutor listingIdentityExecutor() {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(1);
    executor.setMaxPoolSize(1);
    executor.setQueueCapacity(500);
    executor.setThreadNamePrefix("listing-identity-");
    executor.setRejectedExecutionHandler(
        (task, pool) ->
            log.warn(
                "Cola de identidad de listados llena; se descarta un pedido (lo retoma el"
                    + " respaldo diario)"));
    executor.initialize();
    return executor;
  }
}
