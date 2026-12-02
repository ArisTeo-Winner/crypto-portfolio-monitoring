package com.mx.cryptomonitor.ratebook;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

import com.mx.cryptomonitor.CryptoPortfolioMonitoringApplication;
import com.mx.cryptomonitor.ratebook.application.service.RatebookPublicationService;

/** {@code ratebook} es un módulo propio y solo expone su paquete {@code api} (ADR-0047 D0). */
class RatebookModuleModulithTest {

  @Test
  void ratebookIsAModuleThatExposesOnlyItsApi() {
    ApplicationModules modules = ApplicationModules.of(CryptoPortfolioMonitoringApplication.class);

    var ratebook = modules.getModuleByType(RatebookPublicationService.class).orElseThrow();

    assertThat(ratebook.getBasePackage().getName()).isEqualTo("com.mx.cryptomonitor.ratebook");
    assertThat(ratebook.getNamedInterfaces().getByName("api")).isPresent();
  }
}
