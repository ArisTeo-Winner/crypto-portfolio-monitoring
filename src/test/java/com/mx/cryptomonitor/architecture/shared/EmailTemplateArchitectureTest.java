package com.mx.cryptomonitor.architecture.shared;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** ADR-0059 D5: el motor de plantillas es un detalle del adaptador de correo. */
@AnalyzeClasses(
    packages = "com.mx.cryptomonitor",
    importOptions = {ImportOption.DoNotIncludeTests.class})
class EmailTemplateArchitectureTest {

  @ArchTest
  static final ArchRule only_the_mail_adapter_uses_mustache =
      noClasses()
          .that()
          .resideOutsideOfPackage("..shared.infrastructure.outbound.mail..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("com.samskivert.mustache..");

  @ArchTest
  static final ArchRule application_layers_do_not_depend_on_the_mail_adapter =
      noClasses()
          .that()
          .resideInAPackage("..application..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..shared.infrastructure.outbound.mail..");
}
