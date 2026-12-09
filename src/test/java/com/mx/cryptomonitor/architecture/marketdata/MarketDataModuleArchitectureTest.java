package com.mx.cryptomonitor.architecture.marketdata;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import java.util.Set;
import java.util.stream.Collectors;

import com.mx.cryptomonitor.marketdata.domain.model.CorporateActionType;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;

@AnalyzeClasses(
    packages = "com.mx.cryptomonitor.marketdata",
    importOptions = {ImportOption.DoNotIncludeTests.class})
class MarketDataModuleArchitectureTest {

  @ArchTest
  static final ArchRule marketdata_controllers_should_live_in_inbound_rest =
      classes()
          .that()
          .haveSimpleNameEndingWith("Controller")
          .and()
          .resideInAnyPackage("com.mx.cryptomonitor.marketdata..")
          .should()
          .resideInAPackage("..marketdata.infrastructure.inbound.rest..");

  @ArchTest
  static final ArchRule marketdata_exception_handlers_should_live_in_problem_package =
      classes()
          .that()
          .haveSimpleNameEndingWith("ExceptionHandler")
          .and()
          .resideInAnyPackage("com.mx.cryptomonitor.marketdata..")
          .should()
          .resideInAPackage("..marketdata.infrastructure.inbound.rest.problem..");

  @ArchTest
  static final ArchRule marketdata_services_should_live_in_application_service =
      classes()
          .that()
          .haveSimpleNameEndingWith("Service")
          .and()
          .resideInAnyPackage("com.mx.cryptomonitor.marketdata..")
          .should()
          .resideInAPackage("..marketdata.application.service..");

  @ArchTest
  static final ArchRule marketdata_ports_should_live_in_application_port =
      classes()
          .that()
          .haveSimpleNameEndingWith("Port")
          .and()
          .resideInAnyPackage("com.mx.cryptomonitor.marketdata..")
          .should()
          .resideInAPackage("..marketdata.application.port..");

  @ArchTest
  static final ArchRule marketdata_adapters_should_live_in_infrastructure_outbound =
      classes()
          .that()
          .haveSimpleNameEndingWith("Adapter")
          .and()
          .resideInAnyPackage("com.mx.cryptomonitor.marketdata..")
          .should()
          .resideInAPackage("..marketdata.infrastructure.outbound..");

  @ArchTest
  static final ArchRule marketdata_configs_should_live_in_infrastructure_configuration =
      classes()
          .that()
          .haveSimpleNameEndingWith("Config")
          .and()
          .resideInAnyPackage("com.mx.cryptomonitor.marketdata..")
          .should()
          .resideInAPackage("..marketdata.infrastructure.configuration..");

  @ArchTest
  static final ArchRule marketdata_domain_should_not_depend_on_marketdata_infrastructure =
      noClasses()
          .that()
          .resideInAnyPackage("..marketdata.domain..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("..marketdata.infrastructure..");

  @ArchTest
  static final ArchRule marketdata_application_should_not_depend_on_marketdata_infrastructure =
      noClasses()
          .that()
          .resideInAnyPackage("..marketdata.application..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("..marketdata.infrastructure..");

  /**
   * ADR-0050 D3, enmienda C1: un DTO que expone un {@link CorporateActionType} lo acompaña con su
   * concepto de terminología en {@code <campo>ConceptId} (String), tomado de {@code
   * CorporateActionType.conceptId()}. Así el frontend no mantiene mapas propios.
   */
  @ArchTest
  static final ArchRule dtos_exposing_corporate_action_type_carry_its_concept_id =
      classes()
          .that()
          .resideInAnyPackage(
              "..marketdata.application.dto..", "..marketdata.infrastructure.inbound..")
          .should(carryConceptIdBesideCorporateActionType())
          .allowEmptyShould(true);

  private static ArchCondition<JavaClass> carryConceptIdBesideCorporateActionType() {
    return new ArchCondition<>("carry <field>ConceptId beside every CorporateActionType field") {
      @Override
      public void check(JavaClass dto, ConditionEvents events) {
        Set<String> stringFields =
            dto.getFields().stream()
                .filter(f -> f.getRawType().isEquivalentTo(String.class))
                .map(JavaField::getName)
                .collect(Collectors.toSet());
        for (JavaField field : dto.getFields()) {
          if (field.getRawType().isEquivalentTo(CorporateActionType.class)
              && !stringFields.contains(field.getName() + "ConceptId")) {
            events.add(
                SimpleConditionEvent.violated(
                    dto,
                    dto.getName()
                        + "."
                        + field.getName()
                        + " expone un CorporateActionType sin "
                        + field.getName()
                        + "ConceptId (ADR-0050 D3, C1)"));
          }
        }
      }
    };
  }

  @ArchTest
  static final ArchRule marketdata_module_packages_should_be_cycle_free =
      slices().matching("com.mx.cryptomonitor.marketdata.(*)..").should().beFreeOfCycles();
}
