package com.mx.cryptomonitor.shared.infrastructure.config;

import org.springframework.boot.LazyInitializationExcludeFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** ADR-0039: configuración del Event Publication Registry (outbox) de Spring Modulith. */
@Configuration
public class EventPublicationConfig {

  private static final String SCHEMA_INITIALIZER =
      "org.springframework.modulith.events.jdbc.DatabaseSchemaInitializer";

  /**
   * El inicializador que crea {@code event_publication} es un {@code InitializingBean} del que
   * nadie depende. Con {@code spring.main.lazy-initialization=true} (varios IT) nunca se instancia
   * y la primera publicación falla con "relation event_publication does not exist". En producción
   * el inicializador está desactivado (Flyway crea la tabla), así que este filtro no hace nada
   * allí.
   */
  @Bean
  static LazyInitializationExcludeFilter eventPublicationSchemaInitializerIsEager() {
    return (beanName, beanDefinition, beanType) -> SCHEMA_INITIALIZER.equals(beanType.getName());
  }
}
