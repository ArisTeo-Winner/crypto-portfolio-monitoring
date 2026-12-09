package com.mx.cryptomonitor.architecture.terminology;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackages;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** Reglas del módulo {@code terminology} (ADR-0049 D1): hexagonal y aislado. */
@AnalyzeClasses(
    packages = "com.mx.cryptomonitor",
    importOptions = {ImportOption.DoNotIncludeTests.class})
class TerminologyModuleArchitectureTest {

  @ArchTest
  static final ArchRule controllers_live_in_inbound_rest =
      classes()
          .that()
          .haveSimpleNameEndingWith("Controller")
          .and()
          .resideInAPackage("..terminology..")
          .should()
          .resideInAPackage("..terminology.infrastructure.inbound.rest..");

  @ArchTest
  static final ArchRule services_live_in_application_service =
      classes()
          .that()
          .haveSimpleNameEndingWith("Service")
          .and()
          .resideInAPackage("..terminology..")
          .should()
          .resideInAPackage("..terminology.application.service..");

  @ArchTest
  static final ArchRule repositories_live_in_domain_repository =
      classes()
          .that()
          .haveSimpleNameEndingWith("Repository")
          .and()
          .resideInAPackage("..terminology..")
          .should()
          .resideInAPackage("..terminology.domain.repository..");

  @ArchTest
  static final ArchRule entities_live_in_domain_model =
      classes()
          .that()
          .areAnnotatedWith("jakarta.persistence.Entity")
          .and()
          .resideInAPackage("..terminology..")
          .should()
          .resideInAPackage("..terminology.domain.model..");

  @ArchTest
  static final ArchRule domain_does_not_depend_on_application_or_infrastructure =
      noClasses()
          .that()
          .resideInAPackage("..terminology.domain..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("..terminology.application..", "..terminology.infrastructure..");

  @ArchTest
  static final ArchRule application_does_not_depend_on_infrastructure =
      noClasses()
          .that()
          .resideInAPackage("..terminology.application..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..terminology.infrastructure..");

  /** La resolución es lógica pura: sin Spring, JPA ni Micrometer. */
  @ArchTest
  static final ArchRule resolver_is_pure_java =
      classes()
          .that()
          .haveSimpleName("TermResolver")
          .should()
          .onlyDependOnClassesThat()
          .resideInAnyPackage("java..", "..terminology.domain.model..");

  @ArchTest
  static final ArchRule controllers_do_not_use_repositories =
      noClasses()
          .that()
          .resideInAPackage("..terminology.infrastructure..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..terminology.domain.repository..");

  /**
   * ADR-0050 D4.2: la dependencia va en un solo sentido. Los módulos dueños podrán usar {@code
   * terminology.api} (F2); nada fuera del módulo toca su interior.
   */
  @ArchTest
  static final ArchRule other_modules_only_reach_terminology_through_its_api =
      noClasses()
          .that()
          .resideOutsideOfPackage("com.mx.cryptomonitor.terminology..")
          .should()
          .dependOnClassesThat(
              resideInAPackage("com.mx.cryptomonitor.terminology..")
                  .and(resideOutsideOfPackage("com.mx.cryptomonitor.terminology.api..")));

  /**
   * ADR-0050 D4.2: la terminología no conoce ningún otro módulo de la aplicación, ni los de hoy ni
   * los que nazcan después (p. ej. {@code filings}); solo la infraestructura común de {@code
   * shared}.
   */
  @ArchTest
  static final ArchRule terminology_depends_only_on_itself_and_shared =
      noClasses()
          .that()
          .resideInAPackage("com.mx.cryptomonitor.terminology..")
          .should()
          .dependOnClassesThat(
              resideInAPackage("com.mx.cryptomonitor..")
                  .and(
                      resideOutsideOfPackages(
                          "com.mx.cryptomonitor.terminology..", "com.mx.cryptomonitor.shared..")));

  @ArchTest
  static final ArchRule packages_are_cycle_free =
      slices().matching("com.mx.cryptomonitor.terminology.(*)..").should().beFreeOfCycles();
}
