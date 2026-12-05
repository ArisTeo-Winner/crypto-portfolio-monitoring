package com.mx.cryptomonitor.unit.terminology.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.terminology.application.dto.response.TerminologyBundleResponse;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * El JSON que produce el DTO cumple lo que el JSON Schema publicado exige como requerido (FDR-01,
 * ADR-0049 D4). Si alguien renombra o quita un campo, esta prueba se rompe antes que el BFF.
 */
class TerminologyBundleSchemaContractTest {

  private static final Path SCHEMA =
      Path.of("docs/contracts/terminology/terminology-bundle.v1.schema.json");

  private final ObjectMapper mapper = JsonMapper.builder().build();

  @Test
  @DisplayName("Todos los campos requeridos están presentes, con null explícito")
  void serializedBundleHasEveryRequiredField() {
    JsonNode schema = mapper.readTree(SCHEMA.toFile());
    TerminologyBundleResponse bundle =
        new TerminologyBundleResponse(
            "1.0.0",
            new TerminologyBundleResponse.Context("es", null, "portfolio", null, "default"),
            Map.of(
                "fin.pnl.unrealized",
                new TerminologyBundleResponse.Term(
                    "Ganancia no realizada",
                    null,
                    "Diferencia entre el valor actual y lo pagado.",
                    "1.0.0",
                    "approved",
                    null,
                    new TerminologyBundleResponse.ResolvedFrom("es", null, null, null))));

    JsonNode json = mapper.valueToTree(bundle);

    assertRequired(schema, json);
    assertRequired(schema.at("/properties/context"), json.get("context"));
    JsonNode term = json.at("/terms/fin.pnl.unrealized");
    assertRequired(schema.at("/$defs/Term"), term);
    assertRequired(schema.at("/$defs/ResolvedFrom"), term.get("resolvedFrom"));
    assertThat(term.get("short").isNull()).isTrue();
    assertThat(term.get("replacedBy").isNull()).isTrue();
    assertThat(json.at("/context/region").isNull()).isTrue();
  }

  private static void assertRequired(JsonNode schemaNode, JsonNode jsonNode) {
    Set<String> required = new HashSet<>();
    schemaNode.get("required").forEach(name -> required.add(name.asString()));
    Set<String> present = new HashSet<>(jsonNode.propertyNames());
    assertThat(present).containsAll(required);
  }
}
