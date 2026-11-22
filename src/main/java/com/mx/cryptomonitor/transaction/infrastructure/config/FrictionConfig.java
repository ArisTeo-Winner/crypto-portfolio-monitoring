package com.mx.cryptomonitor.transaction.infrastructure.config;

import java.util.List;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import com.mx.cryptomonitor.transaction.domain.friction.FrictionCalculator;
import com.mx.cryptomonitor.transaction.domain.friction.FrictionCalculators;
import com.mx.cryptomonitor.transaction.domain.friction.GbmFrictionCalculator;

@Configuration
@EnableConfigurationProperties(GbmFrictionProperties.class)
public class FrictionConfig {

  @Bean
  public GbmFrictionCalculator gbmFrictionCalculator(GbmFrictionProperties properties) {
    return new GbmFrictionCalculator(properties.toRates());
  }

  /** Puerto de fricción (ADR-0040 F5). Hoy solo GBM; un broker nuevo se agrega a la lista. */
  @Bean
  @Primary
  public FrictionCalculator frictionCalculator(GbmFrictionCalculator gbmFrictionCalculator) {
    return new FrictionCalculators(List.of(gbmFrictionCalculator));
  }
}
