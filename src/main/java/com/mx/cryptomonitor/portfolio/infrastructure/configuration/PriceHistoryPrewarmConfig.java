package com.mx.cryptomonitor.portfolio.infrastructure.configuration;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Executor de la precarga de cierres (ADR-0034 D11). Pocos hilos a propósito: una importación
 * masiva no debe disparar descargas en paralelo contra proveedores con cuota por minuto o por día.
 * Si la cola se llena, la precarga se descarta: es best-effort y la gráfica descarga lo que falte.
 */
@Configuration
public class PriceHistoryPrewarmConfig {

  @Bean(name = "priceHistoryPrewarmExecutor")
  public Executor priceHistoryPrewarmExecutor() {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(1);
    executor.setMaxPoolSize(2);
    executor.setQueueCapacity(200);
    executor.setThreadNamePrefix("price-prewarm-");
    executor.setRejectedExecutionHandler(new ThreadPoolExecutor.DiscardPolicy());
    executor.initialize();
    return executor;
  }
}
