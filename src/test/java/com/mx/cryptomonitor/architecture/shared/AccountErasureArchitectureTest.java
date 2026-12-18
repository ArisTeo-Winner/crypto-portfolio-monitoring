package com.mx.cryptomonitor.architecture.shared;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import com.mx.cryptomonitor.shared.event.DomainEvent;
import com.mx.cryptomonitor.user.domain.model.AccountDeletionRequest;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;

/** Reglas verificables de la saga de borrado de cuenta (ADR-0058 D6). */
@AnalyzeClasses(
    packages = "com.mx.cryptomonitor",
    importOptions = {ImportOption.DoNotIncludeTests.class})
class AccountErasureArchitectureTest {

  /** Módulos con tablas que guardan {@code user_id}: al crear otro, agrégalo aquí (D6 regla 4). */
  static final List<String> MODULES_WITH_USER_DATA =
      List.of("statementimport", "transaction", "portfolio");

  private static final Pattern SENSITIVE =
      Pattern.compile(".*(token|code|password|hash).*|email", Pattern.CASE_INSENSITIVE);

  /** D6 regla 2: los listeners de la saga solo hablan con el puerto de entrada de su módulo. */
  @ArchTest
  static final ArchRule erasure_listeners_depend_only_on_input_ports =
      noClasses()
          .that()
          .haveSimpleNameEndingWith("ErasureListener")
          .or()
          .haveSimpleName("UserDataErasedListener")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("..application.service..", "..domain.repository..");

  /** D6 regla 3 y ADR-0057 R1: ningún evento de dominio lleva secretos ni el correo. */
  @ArchTest
  static final ArchRule domain_events_carry_no_secrets =
      classes()
          .that()
          .implement(DomainEvent.class)
          .should(
              new ArchCondition<>("not have fields named like secrets or the email") {
                @Override
                public void check(JavaClass item, ConditionEvents events) {
                  for (JavaField field : item.getFields()) {
                    if (!field
                            .getModifiers()
                            .contains(com.tngtech.archunit.core.domain.JavaModifier.STATIC)
                        && SENSITIVE.matcher(field.getName().toLowerCase(Locale.ROOT)).matches()) {
                      events.add(
                          SimpleConditionEvent.violated(
                              item, item.getName() + " has sensitive field " + field.getName()));
                    }
                  }
                }
              });

  /** D6 regla 4: cada módulo dueño de datos del usuario sabe borrarlos. */
  @ArchTest
  static final ArchRule every_module_with_user_data_can_erase_it =
      classes()
          .that()
          .haveSimpleName("EraseUserDataUseCase")
          .should(
              new ArchCondition<>("exist for every module with user data") {
                private final java.util.Set<String> seen = new java.util.HashSet<>();

                @Override
                public void check(JavaClass item, ConditionEvents events) {
                  seen.add(item.getPackageName());
                }

                @Override
                public void finish(ConditionEvents events) {
                  for (String module : MODULES_WITH_USER_DATA) {
                    String expected = "com.mx.cryptomonitor." + module + ".application.port.in";
                    if (!seen.contains(expected)) {
                      events.add(
                          SimpleConditionEvent.violated(
                              module, module + " has user data but no EraseUserDataUseCase"));
                    }
                  }
                }
              });

  /** D6 regla 5: el estado del agregado solo cambia por sus métodos. */
  @ArchTest
  static final ArchRule deletion_request_has_no_setters =
      noMethods()
          .that()
          .areDeclaredIn(AccountDeletionRequest.class)
          .should()
          .haveNameStartingWith("set");
}
