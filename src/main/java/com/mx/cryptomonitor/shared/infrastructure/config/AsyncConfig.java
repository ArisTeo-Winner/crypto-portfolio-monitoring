package com.mx.cryptomonitor.shared.infrastructure.config;

import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Habilita {@code @Async} y define el executor dedicado para tareas best-effort de catálogo (p.ej.
 * resolución de íconos on-demand). Cola acotada + DiscardPolicy: si el sistema está saturado se
 * descarta la tarea — el activo se catalogará en una transacción/lectura posterior; nunca bloquea
 * el hot path.
 */
@Configuration
// proxyTargetClass = true (CGLIB): CatalogSyncService implementa AssetCatalogRefreshPort y ademas
// tiene metodos @Scheduled/@Async que no estan en la interfaz; con proxy JDK (por interfaz) esos
// metodos no serian invocables. CGLIB proxya la clase concreta y los preserva.
@EnableAsync(proxyTargetClass = true)
public class AsyncConfig {

  @Bean(name = "assetIconExecutor")
  public Executor assetIconExecutor() {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(2);
    executor.setMaxPoolSize(4);
    executor.setQueueCapacity(500);
    executor.setThreadNamePrefix("asset-icon-");
    executor.setRejectedExecutionHandler(new ThreadPoolExecutor.DiscardPolicy());
    executor.initialize();
    return executor;
  }

  /**
   * ADR-0028 F1: executor dedicado para el procesamiento de dividendos (auto-poblado + accrual del
   * late joiner). A diferencia del de íconos, usa {@link ThreadPoolExecutor.CallerRunsPolicy}: bajo
   * saturación la tarea corre en el hilo llamante (backpressure) — <b>nunca se descarta</b>, porque
   * perder una acreditación de dividendo es un error de corrección, no una tarea best-effort.
   */
  @Bean(name = "dividendProcessingExecutor")
  public Executor dividendProcessingExecutor() {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(2);
    executor.setMaxPoolSize(4);
    executor.setQueueCapacity(1000);
    executor.setThreadNamePrefix("dividend-proc-");
    executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
    executor.initialize();
    return executor;
  }

  /**
   * ADR-0039: executor de la bitácora de auditoría. {@link ThreadPoolExecutor.CallerRunsPolicy}:
   * bajo saturación la escritura corre en el hilo llamante (contrapresión) en vez de descartarse.
   * Al apagarse espera las tareas en cola (dentro de los 20 s de {@code
   * timeout-per-shutdown-phase}) para no perder eventos best-effort en cada despliegue. Copia el
   * MDC para que los logs del listener conserven traceId/requestId.
   */
  @Bean(name = "auditExecutor")
  public Executor auditExecutor() {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(2);
    executor.setMaxPoolSize(4);
    executor.setQueueCapacity(2000);
    executor.setThreadNamePrefix("audit-");
    executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
    executor.setTaskDecorator(AsyncConfig::propagateMdc);
    executor.setWaitForTasksToCompleteOnShutdown(true);
    executor.setAwaitTerminationSeconds(15);
    executor.initialize();
    return executor;
  }

  static Runnable propagateMdc(Runnable task) {
    Map<String, String> context = MDC.getCopyOfContextMap();
    return () -> {
      Map<String, String> previous = MDC.getCopyOfContextMap();
      if (context == null) {
        MDC.clear();
      } else {
        MDC.setContextMap(context);
      }
      try {
        task.run();
      } finally {
        if (previous == null) {
          MDC.clear();
        } else {
          MDC.setContextMap(previous);
        }
      }
    };
  }
}
