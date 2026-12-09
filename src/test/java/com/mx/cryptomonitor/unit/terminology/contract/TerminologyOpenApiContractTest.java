package com.mx.cryptomonitor.unit.terminology.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.yaml.snakeyaml.Yaml;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.mx.cryptomonitor.terminology.application.dto.response.ConceptDetailResponse;
import com.mx.cryptomonitor.terminology.application.dto.response.TerminologyBundleResponse;
import com.mx.cryptomonitor.terminology.application.service.TerminologyContextParser;
import com.mx.cryptomonitor.terminology.domain.model.ConceptStatus;
import com.mx.cryptomonitor.terminology.domain.model.TermAssetClass;
import com.mx.cryptomonitor.terminology.domain.model.TermDomain;
import com.mx.cryptomonitor.terminology.domain.model.TermLocale;
import com.mx.cryptomonitor.terminology.infrastructure.inbound.rest.TerminologyController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Deriva entre el contrato revisable ({@code terminology.v1.openapi.yaml}) y el código: rutas,
 * operationId, parámetros, enums, códigos de respuesta, errorCode y campos de los DTOs. También que
 * el paquete del OpenAPI y el JSON Schema que valida Zod en el BFF exijan los mismos campos. Si
 * alguien cambia uno sin el otro, esta prueba falla antes de llegar al frontend (ADR-0049 D4).
 */
class TerminologyOpenApiContractTest {

  private static final Path CONTRACT_DIR = Path.of("docs/contracts/terminology");
  private static final Path HANDLER_SOURCE =
      Path.of(
          "src/main/java/com/mx/cryptomonitor/terminology/infrastructure/inbound/rest/problem/"
              + "TerminologyExceptionHandler.java");
  private static final String BUNDLE_PATH = "/api/v1/terminology";
  private static final String CONCEPT_PATH = "/api/v1/terminology/concepts/{conceptId}";

  private static Map<String, Object> openApi;

  @BeforeAll
  static void loadContract() throws IOException {
    try (Reader reader =
        Files.newBufferedReader(CONTRACT_DIR.resolve("terminology.v1.openapi.yaml"))) {
      openApi = new Yaml().load(reader);
    }
  }

  @Test
  @DisplayName("Las rutas y operationId del contrato son las del controlador")
  void pathsAndOperationIdsMatchController() {
    assertThat(map(openApi, "paths").keySet()).isEqualTo(controllerOperations().keySet());
    controllerOperations()
        .forEach(
            (path, method) ->
                assertThat(String.valueOf(operation(path).get("operationId")))
                    .as(path)
                    .isEqualTo(method.getAnnotation(Operation.class).operationId()));
  }

  @Test
  @DisplayName("Los códigos de respuesta del contrato son los que declara el controlador")
  void responseCodesMatchController() {
    controllerOperations()
        .forEach(
            (path, method) -> {
              Set<String> declared =
                  Arrays.stream(method.getAnnotation(ApiResponses.class).value())
                      .map(ApiResponse::responseCode)
                      .collect(Collectors.toSet());
              assertThat(map(operation(path), "responses").keySet()).as(path).isEqualTo(declared);
            });
  }

  @Test
  @DisplayName("Los parámetros de la query son exactamente los que acepta el parser")
  void queryParametersMatchParser() {
    assertThat(queryParameters().keySet()).isEqualTo(TerminologyContextParser.allowedParameters());
    assertThat(requiredParameters(queryParameters())).containsExactlyInAnyOrder("locale", "domain");
  }

  @Test
  @DisplayName("Los enums del contrato son los valores que acepta el dominio")
  void enumsMatchDomain() {
    Map<String, Map<String, Object>> params = queryParameters();
    assertThat(enumOf(params.get("locale")))
        .containsExactlyInAnyOrderElementsOf(wires(TermLocale.values(), TermLocale::wire));
    assertThat(enumOf(params.get("domain")))
        .containsExactlyInAnyOrderElementsOf(wires(TermDomain.values(), TermDomain::wire));
    assertThat(enumOf(params.get("assetClass")))
        .containsExactlyInAnyOrderElementsOf(wires(TermAssetClass.values(), TermAssetClass::wire));
    assertThat(enumOf(params.get("level"))).containsExactly("default");
  }

  @Test
  @DisplayName("El estado de un término del paquete solo admite los estados servibles")
  void termStatusEnumIsServableStatuses() {
    List<String> servable =
        Arrays.stream(ConceptStatus.values())
            .filter(ConceptStatus::servable)
            .map(ConceptStatus::wire)
            .toList();
    Map<String, Object> termProperties = map(schema("Term"), "properties");

    assertThat(list(map(termProperties, "status"), "enum"))
        .containsExactlyInAnyOrderElementsOf(servable);
    assertThat(list(map(map(schema("TerminologyContext"), "properties"), "level"), "enum"))
        .containsExactly("default");
  }

  @Test
  @DisplayName("Cada errorCode que emite el manejador está en el contrato, y al revés")
  void errorCodesMatchHandler() throws IOException {
    Set<String> emitted = new HashSet<>();
    Matcher matcher =
        Pattern.compile("\"(TERMINOLOGY_[A-Z_]+)\"").matcher(Files.readString(HANDLER_SOURCE));
    while (matcher.find()) {
      emitted.add(matcher.group(1));
    }
    Map<String, Object> errorCode = map(map(schema("ProblemDetail"), "properties"), "errorCode");

    assertThat(Set.copyOf(list(errorCode, "enum"))).isEqualTo(emitted);
  }

  @Test
  @DisplayName("Los campos requeridos del contrato son los que serializan los DTOs")
  void requiredFieldsMatchDtos() {
    assertRequiredEqualsComponents("TerminologyBundle", TerminologyBundleResponse.class);
    assertRequiredEqualsComponents("TerminologyContext", TerminologyBundleResponse.Context.class);
    assertRequiredEqualsComponents("Term", TerminologyBundleResponse.Term.class);
    assertRequiredEqualsComponents("ResolvedFrom", TerminologyBundleResponse.ResolvedFrom.class);
    assertRequiredEqualsComponents("ConceptDetail", ConceptDetailResponse.class);
    assertRequiredEqualsComponents("ConceptVariant", ConceptDetailResponse.Variant.class);
    assertRequiredEqualsComponents("ForbiddenTerm", ConceptDetailResponse.Forbidden.class);
  }

  @Test
  @DisplayName("El paquete del OpenAPI y el JSON Schema del BFF exigen los mismos campos")
  void openApiBundleMatchesJsonSchema() {
    JsonNode jsonSchema =
        JsonMapper.builder()
            .build()
            .readTree(CONTRACT_DIR.resolve("terminology-bundle.v1.schema.json").toFile());

    assertThat(required(schema("TerminologyBundle"))).isEqualTo(required(jsonSchema));
    assertThat(required(schema("TerminologyContext")))
        .isEqualTo(required(jsonSchema.at("/properties/context")));
    assertThat(required(schema("Term"))).isEqualTo(required(jsonSchema.at("/$defs/Term")));
    assertThat(required(schema("ResolvedFrom")))
        .isEqualTo(required(jsonSchema.at("/$defs/ResolvedFrom")));
  }

  private static void assertRequiredEqualsComponents(String schemaName, Class<?> record) {
    Set<String> serialized =
        Arrays.stream(record.getRecordComponents())
            .map(TerminologyOpenApiContractTest::jsonName)
            .collect(Collectors.toSet());
    assertThat(required(schema(schemaName))).as(schemaName).isEqualTo(serialized);
  }

  private static String jsonName(RecordComponent component) {
    JsonProperty property = component.getAccessor().getAnnotation(JsonProperty.class);
    if (property == null) {
      property = component.getAnnotation(JsonProperty.class);
    }
    return property == null || property.value().isEmpty() ? component.getName() : property.value();
  }

  private static Map<String, Method> controllerOperations() {
    String base = TerminologyController.class.getAnnotation(RequestMapping.class).value()[0];
    Map<String, Method> operations = new HashMap<>();
    for (Method method : TerminologyController.class.getDeclaredMethods()) {
      GetMapping get = method.getAnnotation(GetMapping.class);
      if (get != null) {
        String suffix = get.value().length == 0 ? "" : get.value()[0];
        operations.put(base + suffix, method);
      }
    }
    return operations;
  }

  private static Map<String, Map<String, Object>> queryParameters() {
    Map<String, Map<String, Object>> params = new HashMap<>();
    for (Object item : list(operation(BUNDLE_PATH), "parameters")) {
      @SuppressWarnings("unchecked")
      Map<String, Object> param = (Map<String, Object>) item;
      if ("query".equals(param.get("in"))) {
        params.put(param.get("name").toString(), param);
      }
    }
    return params;
  }

  private static Set<String> requiredParameters(Map<String, Map<String, Object>> params) {
    return params.values().stream()
        .filter(p -> Boolean.TRUE.equals(p.get("required")))
        .map(p -> p.get("name").toString())
        .collect(Collectors.toSet());
  }

  private static Set<String> required(Map<String, Object> schemaNode) {
    return list(schemaNode, "required").stream().map(Object::toString).collect(Collectors.toSet());
  }

  private static Set<String> required(JsonNode schemaNode) {
    Set<String> names = new HashSet<>();
    schemaNode.get("required").forEach(name -> names.add(name.asString()));
    return names;
  }

  private static List<String> enumOf(Map<String, Object> param) {
    return list(map(param, "schema"), "enum").stream().map(Object::toString).toList();
  }

  private static <E> List<String> wires(E[] values, java.util.function.Function<E, String> wire) {
    return Arrays.stream(values).map(wire).toList();
  }

  private static Map<String, Object> operation(String path) {
    return map(map(map(openApi, "paths"), path), "get");
  }

  private static Map<String, Object> schema(String name) {
    return map(map(map(openApi, "components"), "schemas"), name);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> map(Map<String, Object> node, String key) {
    return (Map<String, Object>) node.get(key);
  }

  @SuppressWarnings("unchecked")
  private static List<Object> list(Map<String, Object> node, String key) {
    return (List<Object>) node.get(key);
  }
}
