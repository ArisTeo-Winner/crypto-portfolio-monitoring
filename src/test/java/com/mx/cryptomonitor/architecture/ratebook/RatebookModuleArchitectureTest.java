package com.mx.cryptomonitor.architecture.ratebook;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Reglas del módulo {@code ratebook} (ADR-0047 D0). Lo que se comparte con otros módulos vive en
 * {@code ratebook.api} (puerto de lectura y eventos); todo lo demás es interno.
 */
@AnalyzeClasses(
    packages = "com.mx.cryptomonitor",
    importOptions = {ImportOption.DoNotIncludeTests.class})
class RatebookModuleArchitectureTest {

  @ArchTest
  static final ArchRule ratebook_controllers_should_live_in_inbound_rest =
      classes()
          .that()
          .haveSimpleNameEndingWith("Controller")
          .and()
          .resideInAPackage("..ratebook..")
          .should()
          .resideInAPackage("..ratebook.infrastructure.inbound.rest..");

  @ArchTest
  static final ArchRule ratebook_services_should_live_in_application_service =
      classes()
          .that()
          .haveSimpleNameEndingWith("Service")
          .and()
          .resideInAPackage("..ratebook..")
          .should()
          .resideInAPackage("..ratebook.application.service..");

  /** Excepción deliberada: {@code RateQueryPort} es la API pública y vive en {@code api}. */
  @ArchTest
  static final ArchRule ratebook_ports_should_live_in_application_port_or_api =
      classes()
          .that()
          .haveSimpleNameEndingWith("Port")
          .and()
          .resideInAPackage("..ratebook..")
          .should()
          .resideInAnyPackage("..ratebook.application.port..", "..ratebook.api..");

  @ArchTest
  static final ArchRule ratebook_repositories_should_live_in_domain_repository =
      classes()
          .that()
          .haveSimpleNameEndingWith("Repository")
          .and()
          .resideInAPackage("..ratebook..")
          .should()
          .resideInAPackage("..ratebook.domain.repository..");

  @ArchTest
  static final ArchRule ratebook_entities_should_live_in_domain_model =
      classes()
          .that()
          .areAnnotatedWith("jakarta.persistence.Entity")
          .and()
          .resideInAPackage("..ratebook..")
          .should()
          .resideInAPackage("..ratebook.domain.model..");

  @ArchTest
  static final ArchRule ratebook_domain_should_not_depend_on_application_or_infrastructure =
      noClasses()
          .that()
          .resideInAnyPackage("..ratebook.domain..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("..ratebook.application..", "..ratebook.infrastructure..");

  @ArchTest
  static final ArchRule ratebook_application_should_not_depend_on_infrastructure =
      noClasses()
          .that()
          .resideInAnyPackage("..ratebook.application..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("..ratebook.infrastructure..");

  /** La API pública solo lleva tipos del JDK: un consumidor no arrastra el dominio ni JPA. */
  @ArchTest
  static final ArchRule ratebook_api_should_only_expose_jdk_types =
      classes()
          .that()
          .resideInAPackage("..ratebook.api..")
          .should()
          .onlyDependOnClassesThat()
          .resideInAnyPackage("java..", "..ratebook.api..", "org.springframework.modulith..");

  /** Ningún módulo lee el tarifario por dentro: solo por {@code ratebook.api} (D0, Regla 1). */
  @ArchTest
  static final ArchRule other_modules_should_reach_ratebook_only_through_its_api =
      noClasses()
          .that()
          .resideOutsideOfPackage("..ratebook..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "..ratebook.domain..", "..ratebook.application..", "..ratebook.infrastructure..");

  /**
   * {@code ratebook} es proveedor: no depende de los módulos que lo consumen ({@code transaction},
   * {@code tax}), para que no haya ciclos.
   */
  @ArchTest
  static final ArchRule ratebook_should_not_depend_on_business_modules =
      noClasses()
          .that()
          .resideInAPackage("..ratebook..")
          .should()
          .dependOnClassesThat()
          // Con el prefijo del proyecto: "..transaction.." también atraparía
          // org.springframework.transaction (@Transactional).
          .resideInAnyPackage(
              "com.mx.cryptomonitor.transaction..",
              "com.mx.cryptomonitor.tax..",
              "com.mx.cryptomonitor.portfolio..",
              "com.mx.cryptomonitor.marketdata..",
              "com.mx.cryptomonitor.asset..");

  /** La costura con {@code user} (auditoría, usuario actual) queda en los adaptadores. */
  @ArchTest
  static final ArchRule only_ratebook_adapters_should_touch_the_user_module =
      noClasses()
          .that()
          .resideInAnyPackage("..ratebook.domain..", "..ratebook.application..", "..ratebook.api..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("com.mx.cryptomonitor.user..");

  @ArchTest
  static final ArchRule ratebook_module_packages_should_be_cycle_free =
      slices().matching("com.mx.cryptomonitor.ratebook.(*)..").should().beFreeOfCycles();
}
