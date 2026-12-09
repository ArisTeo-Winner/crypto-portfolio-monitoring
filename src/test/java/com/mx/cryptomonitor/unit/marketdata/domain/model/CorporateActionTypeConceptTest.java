package com.mx.cryptomonitor.unit.marketdata.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.marketdata.domain.model.CorporateActionType;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * ADR-0050 D3 (F2): cada concepto que nombra un {@link CorporateActionType} existe en el catálogo
 * publicado, no está retirado y pertenece a un espacio cuyo dueño es {@code marketdata}.
 *
 * <p>Lee {@code terminology-concepts.v1.json}, que {@code TerminologySchemaFitnessIT} compara con
 * la base. Así {@code marketdata} no depende de {@code terminology} en producción.
 */
class CorporateActionTypeConceptTest {

  private static final Path CONCEPTS =
      Path.of("docs/contracts/terminology/terminology-concepts.v1.json");

  private static final Map<String, String> STATUS_BY_ID = new HashMap<>();
  private static final Map<String, String> NAMESPACE_BY_ID = new HashMap<>();
  private static final Map<String, String> OWNER_BY_NAMESPACE = new HashMap<>();

  @BeforeAll
  static void loadCatalog() throws Exception {
    JsonNode root = JsonMapper.builder().build().readTree(Files.readString(CONCEPTS));
    for (JsonNode ns : root.get("namespaces")) {
      OWNER_BY_NAMESPACE.put(ns.get("namespace").asString(), ns.get("owner").asString());
    }
    for (JsonNode concept : root.get("concepts")) {
      String id = concept.get("id").asString();
      STATUS_BY_ID.put(id, concept.get("status").asString());
      NAMESPACE_BY_ID.put(id, concept.get("namespace").asString());
    }
  }

  @Test
  @DisplayName("Cada concepto mapeado existe, no está retirado y es de un espacio de marketdata")
  void mappedConceptsExistAndBelongToMarketdata() {
    for (CorporateActionType type : CorporateActionType.values()) {
      type.conceptId()
          .ifPresent(
              id -> {
                assertThat(STATUS_BY_ID)
                    .as("%s → %s no existe en el catálogo", type, id)
                    .containsKey(id);
                assertThat(STATUS_BY_ID.get(id))
                    .as("%s → %s está retirado; usar su replacedBy", type, id)
                    .isNotEqualTo("retired");
                assertThat(OWNER_BY_NAMESPACE.get(NAMESPACE_BY_ID.get(id)))
                    .as("%s → %s debe ser de un espacio cuyo dueño es marketdata", type, id)
                    .isEqualTo("marketdata");
              });
    }
  }

  @Test
  @DisplayName("Dos tipos no comparten concepto")
  void conceptsAreNotShared() {
    Map<String, CorporateActionType> seen = new HashMap<>();
    for (CorporateActionType type : CorporateActionType.values()) {
      type.conceptId()
          .ifPresent(id -> assertThat(seen.put(id, type)).as("%s repite %s", type, id).isNull());
    }
  }

  @Test
  void splitIsNamed() {
    assertThat(CorporateActionType.SPLIT.conceptId()).contains("fin.corporateAction.split");
  }
}
