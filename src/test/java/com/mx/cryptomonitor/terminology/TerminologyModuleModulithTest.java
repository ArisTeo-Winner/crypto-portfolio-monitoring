package com.mx.cryptomonitor.terminology;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

import com.mx.cryptomonitor.CryptoPortfolioMonitoringApplication;
import com.mx.cryptomonitor.terminology.application.service.TerminologyQueryService;

/** {@code terminology} es un módulo propio sin superficie Java pública (ADR-0049 D1). */
class TerminologyModuleModulithTest {

  @Test
  void terminologyIsAModuleWithoutPublicInterfaces() {
    ApplicationModules modules = ApplicationModules.of(CryptoPortfolioMonitoringApplication.class);

    var terminology = modules.getModuleByType(TerminologyQueryService.class).orElseThrow();

    assertThat(terminology.getBasePackage().getName())
        .isEqualTo("com.mx.cryptomonitor.terminology");
    assertThat(terminology.getNamedInterfaces().getByName("api")).isEmpty();
  }
}
