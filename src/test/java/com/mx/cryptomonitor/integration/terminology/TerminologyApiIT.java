package com.mx.cryptomonitor.integration.terminology;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import com.jayway.jsonpath.JsonPath;
import com.mx.cryptomonitor.terminology.application.service.TerminologyCatalogService;
import com.redis.testcontainers.RedisContainer;

/**
 * ADR-0049 F1 de punta a punta contra Postgres real, con Flyway y {@code ddl-auto=validate} como en
 * producción: valida la migración (esquema, CHECKs y el lote del glosario v0.1), que las entidades
 * coinciden con ella, y la API pública sin token.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
// El contexto se cierra antes que su contenedor: si queda en caché, al apagar la JVM espera 20 s
// por cada consulta a una base que ya no existe.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TerminologyApiIT {

  private static final String ES_MX = "/api/v1/terminology?locale=es&region=MX&domain=portfolio";

  @Container @ServiceConnection
  static PostgreSQLContainer<?> postgres =
      new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

  @Container @ServiceConnection
  static RedisContainer redis = new RedisContainer(DockerImageName.parse("redis:7"));

  @DynamicPropertySource
  static void productionLikeSchema(DynamicPropertyRegistry registry) {
    registry.add("spring.flyway.enabled", () -> "true");
    registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
    registry.add(
        "spring.jpa.properties.hibernate.dialect", () -> "org.hibernate.dialect.PostgreSQLDialect");
    registry.add("jwt.access-token-expiration", () -> "3600000");
    registry.add("jwt.refresh-token-expiration", () -> "604800000");
    registry.add("marketdata.calendar.ingestion.enabled", () -> "false");
  }

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private TerminologyCatalogService catalog;

  @Test
  @DisplayName("Sirve solo los 9 aprobados por el PO; aprobar otro por migración lo agrega")
  void servesApprovedConceptsAndResolvesByContext() throws Exception {
    assertThat(jdbc.queryForObject("SELECT count(*) FROM terminology.concept", Integer.class))
        .isEqualTo(15);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM terminology.concept WHERE status = 'APPROVED'",
                Integer.class))
        .isEqualTo(9);

    // Público y sin token. F2 (V2026_12_03_02) aprobó los 9 "en uso"; los borradores no salen.
    mockMvc
        .perform(get(ES_MX))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.version").value("1.1.2"))
        .andExpect(jsonPath("$.terms.length()").value(9))
        .andExpect(jsonPath("$.terms['fin.invested.cumulative'].label").value("Total invertido"))
        .andExpect(jsonPath("$.terms['fin.costBasis.open'].short").value("Costo abierto"))
        .andExpect(jsonPath("$.terms['fin.pnl.allTime'].conceptVersion").value("1.0.2"))
        .andExpect(jsonPath("$.terms['fin.pnl.allTime'].status").value("approved"))
        .andExpect(jsonPath("$.terms['fin.shares']").doesNotExist());

    mockMvc
        .perform(get("/api/v1/terminology/concepts/fin.costBasis.open"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("approved"))
        .andExpect(jsonPath("$.variants.length()").value(2))
        .andExpect(jsonPath("$.notEquivalentTo[0]").value("fin.invested.cumulative"))
        .andExpect(jsonPath("$.forbiddenTerms[?(@.term == 'costo base')].region").value("MX"));

    // El detalle sí muestra un borrador, con su estado.
    mockMvc
        .perform(get("/api/v1/terminology/concepts/fin.shares"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("draft"));

    // Una aprobación futura: cambio de estado + fila de release, y el catálogo la recoge.
    jdbc.update(
        "UPDATE terminology.concept SET status = 'APPROVED', concept_version = '1.0.0'"
            + " WHERE id IN ('fin.shares', 'fin.fixedIncome.government')");
    jdbc.update(
        "INSERT INTO terminology.bundle_release (version, released_at, changelog)"
            + " VALUES ('1.2.0', now(), 'Prueba: aprobación de 2 conceptos')");
    catalog.refresh();

    String etag =
        mockMvc
            .perform(get(ES_MX))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.version").value("1.2.0"))
            .andExpect(jsonPath("$.terms.length()").value(11))
            .andExpect(
                jsonPath("$.terms['fin.pnl.unrealized'].label").value("Resultado no realizado"))
            .andExpect(jsonPath("$.terms['fin.fixedIncome.government'].label").value("CETES"))
            .andExpect(
                jsonPath("$.terms['fin.fixedIncome.government'].resolvedFrom.region").value("MX"))
            .andExpect(jsonPath("$.terms['fin.shares'].label").value("Títulos"))
            .andExpect(header().exists("ETag"))
            .andReturn()
            .getResponse()
            .getHeader("ETag");

    mockMvc.perform(get(ES_MX).header("If-None-Match", etag)).andExpect(status().isNotModified());

    mockMvc
        .perform(get("/api/v1/terminology?locale=es&region=AR&domain=portfolio&assetClass=crypto"))
        .andExpect(status().isOk())
        .andExpect(
            jsonPath("$.terms['fin.fixedIncome.government'].label").value("Bonos gubernamentales"))
        .andExpect(jsonPath("$.terms['fin.shares'].label").value("Unidades"))
        .andExpect(jsonPath("$.terms['fin.shares'].resolvedFrom.assetClass").value("crypto"));

    mockMvc
        .perform(get("/api/v1/terminology?locale=en&domain=transactions"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.terms['fin.pnl.unrealized'].label").value("Unrealized result"));
  }

  @Test
  @DisplayName("La base impide dos variantes con los mismos ejes, aunque sean NULL")
  void duplicateVariantAxesAreRejected() {
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO terminology.concept_variant"
                        + " (id, concept_id, locale, label, definition)"
                        + " VALUES (gen_random_uuid(), 'fin.portfolio', 'es', 'Otro', 'Otra')"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("Un concepto retirado necesita reemplazo; un ID fuera de la convención no entra")
  void conceptChecksHold() {
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "UPDATE terminology.concept SET status = 'RETIRED' WHERE id = 'fin.cryptoWallet'"))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO terminology.concept (id, status, concept_version)"
                        + " VALUES ('stock_split.description', 'DRAFT', '0.1.0')"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  /**
   * ADR-0050 D7: cada paquete cabe en el presupuesto. Si se acerca al tope, se parte por familia de
   * pantallas; nunca se mete lógica en el servicio.
   */
  @Test
  @DisplayName("Cada paquete por idioma y dominio cumple el presupuesto de conceptos y tamaño")
  void everyBundleFitsTheBudget() throws Exception {
    int maxTerms = 300;
    int maxGzipBytes = 100 * 1024;
    for (String locale : new String[] {"es", "en"}) {
      for (String domain : new String[] {"portfolio", "transactions", "reporting"}) {
        String body =
            mockMvc
                .perform(get("/api/v1/terminology?locale=" + locale + "&domain=" + domain))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        int terms = JsonPath.<Integer>read(body, "$.terms.length()");
        assertThat(terms).as("conceptos en %s/%s", locale, domain).isLessThanOrEqualTo(maxTerms);
        assertThat(gzipSize(body))
            .as("bytes comprimidos de %s/%s", locale, domain)
            .isLessThanOrEqualTo(maxGzipBytes);
      }
    }
  }

  private static int gzipSize(String body) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
      gzip.write(body.getBytes(StandardCharsets.UTF_8));
    }
    return out.size();
  }

  @Test
  void invalidContextIsProblemDetail() throws Exception {
    mockMvc
        .perform(get("/api/v1/terminology?locale=es-MX&domain=investing"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("TERMINOLOGY_INVALID_CONTEXT"))
        .andExpect(jsonPath("$.errors.length()").value(2));
  }
}
