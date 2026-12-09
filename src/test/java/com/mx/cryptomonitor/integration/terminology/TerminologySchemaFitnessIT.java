package com.mx.cryptomonitor.integration.terminology;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Funciones de aptitud del ADR-0050: el esquema {@code terminology} guarda lenguaje, no hechos.
 *
 * <p>Agregar una tabla o columna obliga a cambiar {@link #APPROVED_COLUMNS} en el mismo PR; esa
 * línea del diff es la que se revisa contra la prueba de pertenencia del ADR-0050 D1.
 */
@Testcontainers(disabledWithoutDocker = true)
class TerminologySchemaFitnessIT {

  /** ADR-0050 D4.1: columnas aprobadas del esquema, como {@code tabla.columna}. */
  private static final Set<String> APPROVED_COLUMNS =
      Set.of(
          "bundle_release.changelog",
          "bundle_release.released_at",
          "bundle_release.version",
          "concept.computation_method",
          "concept.concept_version",
          "concept.id",
          "concept.inflation_adjusted",
          "concept.namespace",
          "concept.replaced_by",
          "concept.source_fields",
          "concept.status",
          "concept_namespace.description",
          "concept_namespace.namespace",
          "concept_namespace.owner_context",
          "concept_not_equivalent.concept_id",
          "concept_not_equivalent.id",
          "concept_not_equivalent.other_concept_id",
          "concept_variant.asset_class",
          "concept_variant.concept_id",
          "concept_variant.definition",
          "concept_variant.domain",
          "concept_variant.id",
          "concept_variant.investor_level",
          "concept_variant.label",
          "concept_variant.locale",
          "concept_variant.region",
          "concept_variant.short_label",
          "forbidden_term.concept_id",
          "forbidden_term.id",
          "forbidden_term.locale",
          "forbidden_term.region",
          "forbidden_term.scope",
          "forbidden_term.term");

  /**
   * Nombres que delatan un dato de instancia. Aunque alguien amplíe la lista blanca, estos nombres
   * no pasan: su dueño es otro módulo (ADR-0050 D1, D6).
   */
  private static final List<String> INSTANCE_DATA_MARKERS =
      List.of(
          "symbol",
          "isin",
          "figi",
          "cusip",
          "mic",
          "price",
          "amount",
          "quantity",
          "rate",
          "ex_date",
          "pay_date",
          "record_date",
          "user_id",
          "portfolio_id",
          "transaction_id",
          "filing",
          "cik");

  /** ADR-0050 D2: dueño de significado de cada espacio. Cambiarlo es enmendar el ADR. */
  private static final Map<String, String> NAMESPACE_OWNERS =
      Map.ofEntries(
          Map.entry("portfolio", "portfolio"),
          Map.entry("cryptoWallet", "portfolio"),
          Map.entry("invested", "portfolio"),
          Map.entry("costBasis", "portfolio"),
          Map.entry("method", "portfolio"),
          Map.entry("pnl", "portfolio"),
          Map.entry("return", "portfolio"),
          Map.entry("income", "transaction"),
          Map.entry("corporateAction", "marketdata"),
          Map.entry("fixedIncome", "asset"),
          Map.entry("shares", "asset"));

  private static final Path CONCEPTS_ARTIFACT =
      Path.of("docs/contracts/terminology/terminology-concepts.v1.json");

  @Container
  static final PostgreSQLContainer<?> postgres =
      new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

  @BeforeAll
  static void migrate() {
    Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .locations("classpath:db/migration")
        .load()
        .migrate();
  }

  @Test
  @DisplayName("El esquema terminology solo tiene las columnas aprobadas")
  void schemaHasOnlyApprovedColumns() throws Exception {
    Set<String> actual = new TreeSet<>();
    try (Connection c = connection();
        ResultSet rs =
            c.createStatement()
                .executeQuery(
                    "SELECT table_name, column_name FROM information_schema.columns"
                        + " WHERE table_schema = 'terminology'")) {
      while (rs.next()) {
        actual.add(rs.getString(1) + "." + rs.getString(2));
      }
    }

    assertThat(actual)
        .as(
            "Columna nueva en el esquema terminology: aplicar la prueba de pertenencia del ADR-0050"
                + " D1 y, si pasa, agregarla a APPROVED_COLUMNS en el mismo PR")
        .containsExactlyInAnyOrderElementsOf(APPROVED_COLUMNS);
  }

  @Test
  @DisplayName("Ninguna columna aprobada tiene nombre de dato de instancia")
  void approvedColumnsCarryNoInstanceData() {
    List<String> offenders = new ArrayList<>();
    for (String column : APPROVED_COLUMNS) {
      String name = column.substring(column.indexOf('.') + 1);
      for (String marker : INSTANCE_DATA_MARKERS) {
        if (name.equals(marker) || name.startsWith(marker + "_") || name.endsWith("_" + marker)) {
          offenders.add(column + " (" + marker + ")");
        }
      }
    }
    assertThat(offenders)
        .as("Dato de instancia en terminology: pertenece a su módulo dueño (ADR-0050 D6)")
        .isEmpty();
  }

  @Test
  @DisplayName("Cada espacio tiene el dueño del ADR-0050 D2 y cada concepto un espacio registrado")
  void namespacesMatchTheAdrRegistry() throws Exception {
    Map<String, String> owners = new TreeMap<>();
    try (Connection c = connection();
        ResultSet rs =
            c.createStatement()
                .executeQuery(
                    "SELECT namespace, owner_context FROM terminology.concept_namespace")) {
      while (rs.next()) {
        owners.put(rs.getString(1), rs.getString(2));
      }
    }
    assertThat(owners).containsExactlyInAnyOrderEntriesOf(NAMESPACE_OWNERS);

    try (Connection c = connection();
        ResultSet rs =
            c.createStatement()
                .executeQuery(
                    "SELECT count(*) FROM terminology.concept c"
                        + " LEFT JOIN terminology.concept_namespace n ON n.namespace = c.namespace"
                        + " WHERE n.namespace IS NULL")) {
      rs.next();
      assertThat(rs.getInt(1)).isZero();
    }
  }

  @Test
  @DisplayName("El espacio se deriva del ID y un concepto sin espacio registrado no entra")
  void conceptWithoutRegisteredNamespaceIsRejected() throws Exception {
    try (Connection c = connection();
        Statement st = c.createStatement()) {
      try (ResultSet rs =
          st.executeQuery(
              "SELECT namespace FROM terminology.concept WHERE id = 'fin.pnl.unrealized'")) {
        rs.next();
        assertThat(rs.getString(1)).isEqualTo("pnl");
      }

      assertThatThrownBy(
              () ->
                  st.execute(
                      "INSERT INTO terminology.concept (id, status, concept_version)"
                          + " VALUES ('fin.filing.annualReport', 'DRAFT', '0.1.0')"))
          .isInstanceOf(SQLException.class)
          .hasMessageContaining("fk_terminology_concept_namespace");

      assertThatThrownBy(
              () ->
                  st.execute(
                      "INSERT INTO terminology.concept_namespace"
                          + " (namespace, owner_context, description)"
                          + " VALUES ('filing', 'filings', 'Módulo que no existe')"))
          .isInstanceOf(SQLException.class)
          .hasMessageContaining("ck_terminology_namespace_owner");
    }
  }

  @Test
  @DisplayName("El texto que se muestra es texto plano: la base rechaza '<' y '>'")
  void displayedTextRejectsMarkup() throws Exception {
    try (Connection c = connection();
        Statement st = c.createStatement()) {
      assertThatThrownBy(
              () ->
                  st.execute(
                      "INSERT INTO terminology.concept_variant"
                          + " (id, concept_id, locale, region, label, definition)"
                          + " VALUES (gen_random_uuid(), 'fin.portfolio', 'es', 'AR',"
                          + " '<b>Cartera</b>', 'Texto')"))
          .isInstanceOf(SQLException.class)
          .hasMessageContaining("ck_terminology_variant_label_plain");

      assertThatThrownBy(
              () ->
                  st.execute(
                      "INSERT INTO terminology.concept_variant"
                          + " (id, concept_id, locale, region, label, definition)"
                          + " VALUES (gen_random_uuid(), 'fin.portfolio', 'es', 'AR', 'Cartera',"
                          + " '<img src=x onerror=alert(1)>')"))
          .isInstanceOf(SQLException.class)
          .hasMessageContaining("ck_terminology_variant_definition_plain");

      assertThatThrownBy(
              () ->
                  st.execute(
                      "UPDATE terminology.concept SET computation_method = 'a > b'"
                          + " WHERE id = 'fin.pnl.unrealized'"))
          .isInstanceOf(SQLException.class)
          .hasMessageContaining("ck_terminology_concept_computation_plain");
    }
  }

  /**
   * C2 (acordado con el frontend): {@code terminology-concepts.v1.json} es la copia publicada del
   * registro sembrado por Flyway, de donde el frontend genera su tipo {@code ConceptId}. No se
   * edita a mano: si una migración cambia conceptos o espacios, se reemplaza por lo que imprime
   * esta prueba y se actualiza {@code SHA256SUMS}.
   */
  @Test
  @DisplayName("terminology-concepts.v1.json coincide con el catálogo sembrado")
  void conceptsArtifactMatchesSeededCatalog() throws Exception {
    JsonMapper mapper = JsonMapper.builder().build();
    ObjectNode expected = mapper.createObjectNode();
    expected.put("artifact", "terminology-concepts");

    try (Connection c = connection();
        Statement st = c.createStatement()) {
      try (ResultSet rs =
          st.executeQuery(
              "SELECT version FROM terminology.bundle_release"
                  + " ORDER BY released_at DESC, version DESC LIMIT 1")) {
        rs.next();
        expected.put("bundleVersion", rs.getString(1));
      }

      Map<String, String> owners = new TreeMap<>();
      try (ResultSet rs =
          st.executeQuery("SELECT namespace, owner_context FROM terminology.concept_namespace")) {
        while (rs.next()) {
          owners.put(rs.getString(1), rs.getString(2));
        }
      }
      ArrayNode namespaces = expected.putArray("namespaces");
      owners.forEach(
          (namespace, owner) ->
              namespaces.addObject().put("namespace", namespace).put("owner", owner));

      Map<String, String[]> concepts = new TreeMap<>();
      try (ResultSet rs =
          st.executeQuery("SELECT id, namespace, status, replaced_by FROM terminology.concept")) {
        while (rs.next()) {
          concepts.put(
              rs.getString(1),
              new String[] {
                rs.getString(2), rs.getString(3).toLowerCase(Locale.ROOT), rs.getString(4)
              });
        }
      }
      ArrayNode conceptNodes = expected.putArray("concepts");
      concepts.forEach(
          (id, row) -> {
            ObjectNode node =
                conceptNodes
                    .addObject()
                    .put("id", id)
                    .put("namespace", row[0])
                    .put("status", row[1]);
            if (row[2] == null) {
              node.putNull("replacedBy");
            } else {
              node.put("replacedBy", row[2]);
            }
          });
    }

    JsonNode published = mapper.readTree(Files.readString(CONCEPTS_ARTIFACT));
    assertThat(published)
        .as(
            "%s no coincide con el catálogo. Reemplázalo por:%n%s",
            CONCEPTS_ARTIFACT, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(expected))
        .isEqualTo(expected);
  }

  private static Connection connection() throws SQLException {
    return DriverManager.getConnection(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
  }
}
