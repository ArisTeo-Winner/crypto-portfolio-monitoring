package com.mx.cryptomonitor.user.infrastructure.configuration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import lombok.extern.slf4j.Slf4j;

@Configuration
@Slf4j
public class PasswordRecoveryConfig {

  /**
   * Executor exclusivo de las solicitudes de recuperación (ADR-0055): cada tarea busca la cuenta,
   * emite el token y envía el correo en el mismo hilo, sin encolar una segunda tarea. No lo comparte
   * nadie más. Si la cola se llena se descarta la solicitud (igual exista o no el correo); la
   * protegen el límite por IP y el de correo destino.
   */
  @Bean(name = "passwordResetRequestExecutor")
  public ThreadPoolTaskExecutor passwordResetRequestExecutor() {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(2);
    executor.setMaxPoolSize(4);
    executor.setQueueCapacity(1000);
    executor.setThreadNamePrefix("password-reset-request-");
    executor.setRejectedExecutionHandler(
        (task, pool) ->
            log.warn("Cola de solicitudes de recuperación llena; se descarta una"));
    executor.initialize();
    return executor;
  }
}
