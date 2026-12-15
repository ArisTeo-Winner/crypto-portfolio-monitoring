package com.mx.cryptomonitor.user.infrastructure.configuration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import lombok.extern.slf4j.Slf4j;

@Configuration
@Slf4j
public class PasswordRecoveryConfig {

  /**
   * Executor del correo de recuperación (ADR-0055). Si la cola se llena se descarta el envío: el
   * usuario puede volver a pedir el enlace, y no se bloquea la petición HTTP.
   */
  @Bean(name = "passwordResetMailExecutor")
  public ThreadPoolTaskExecutor passwordResetMailExecutor() {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(1);
    executor.setMaxPoolSize(2);
    executor.setQueueCapacity(200);
    executor.setThreadNamePrefix("password-reset-mail-");
    executor.setRejectedExecutionHandler(
        (task, pool) ->
            log.warn("Cola de correos de recuperación llena; se descarta un envío"));
    executor.initialize();
    return executor;
  }
}
