package com.mx.cryptomonitor.marketdata.infrastructure.configuration;

import java.util.concurrent.ThreadPoolExecutor;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.asset.application.port.in.SecurityStatusPort;
import com.mx.cryptomonitor.marketdata.application.port.out.DelistedSymbolPort;
import com.mx.cryptomonitor.marketdata.application.port.out.TickerReferencePort;
import com.mx.cryptomonitor.marketdata.application.service.DelistingDetector;
import com.mx.cryptomonitor.marketdata.infrastructure.outbound.massive.MassiveTickerReferenceAdapter;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/**
 * Detección de bajas en bolsa (ADR-0040 F1). Requiere la referencia de tickers de Massive; sin
 * Massive configurado, o con {@code marketdata.quote.delisting.enabled=false}, el orquestador
 * cotiza como antes.
 */
@Configuration
@ConditionalOnExpression(
    "${marketdata.quote.delisting.enabled:true}"
        + " and '${marketdata.massive.base-url:}' != '' and '${marketdata.massive.api-key:}' != ''")
public class DelistingDetectionConfig {

  @Bean
  public TickerReferencePort massiveTickerReference(
      WebClient webClient, MassiveProperties massiveProperties) {
    return new MassiveTickerReferenceAdapter(
        webClient, massiveProperties.getBaseUrl(), massiveProperties.getApiKey());
  }

  /**
   * Un hilo y cola corta: la referencia de Massive tiene límite de peticiones y la verificación es
   * de mejor esfuerzo. Con la cola llena se descarta; el siguiente fallo la vuelve a pedir.
   */
  @Bean
  public ThreadPoolTaskExecutor delistingCheckExecutor() {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(1);
    executor.setMaxPoolSize(1);
    executor.setQueueCapacity(100);
    executor.setThreadNamePrefix("delisting-");
    executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
    executor.setWaitForTasksToCompleteOnShutdown(false);
    return executor;
  }

  @Bean
  public DelistingDetector delistingDetector(
      TickerReferencePort massiveTickerReference,
      DelistedSymbolPort delistedSymbolPort,
      SecurityStatusPort securityStatusPort,
      @Qualifier("delistingCheckExecutor") ThreadPoolTaskExecutor delistingCheckExecutor,
      ObjectProvider<MeterRegistry> meterRegistry) {
    return new DelistingDetector(
        massiveTickerReference,
        delistedSymbolPort,
        securityStatusPort,
        delistingCheckExecutor,
        meterRegistry.getIfAvailable(SimpleMeterRegistry::new));
  }
}
