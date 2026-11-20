package com.mx.cryptomonitor.integration.support;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.concurrent.Executor;

import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * ADR-0039: la bitácora se escribe en el executor {@code auditExecutor}. Los tests que limpian
 * {@code audit_logs} y luego {@code users} deben esperar a que no quede ninguna escritura en vuelo;
 * si no, una fila que llega entre ambos borrados viola la FK de {@code users}.
 */
public final class AuditTestSupport {

  private AuditTestSupport() {}

  public static void awaitAuditWritesDrained(Executor auditExecutor) {
    ThreadPoolTaskExecutor executor = (ThreadPoolTaskExecutor) auditExecutor;
    await()
        .atMost(Duration.ofSeconds(10))
        .until(
            () ->
                executor.getActiveCount() == 0
                    && executor.getThreadPoolExecutor().getQueue().isEmpty());
  }
}
