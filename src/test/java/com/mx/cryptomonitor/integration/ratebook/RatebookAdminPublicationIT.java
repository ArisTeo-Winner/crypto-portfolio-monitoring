package com.mx.cryptomonitor.integration.ratebook;

import static com.mx.cryptomonitor.integration.support.AuditTestSupport.awaitAuditWritesDrained;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import com.jayway.jsonpath.JsonPath;
import com.mx.cryptomonitor.ratebook.api.RateAppliedEvent;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort;
import com.mx.cryptomonitor.ratebook.api.RateQueryPort.FeeRuleView;
import com.mx.cryptomonitor.ratebook.application.service.RateUsageProjection;
import com.mx.cryptomonitor.ratebook.domain.model.RateUsageEntity;
import com.mx.cryptomonitor.ratebook.domain.model.RatebookCodes.Status;
import com.mx.cryptomonitor.ratebook.domain.repository.RateUsageRepository;
import com.mx.cryptomonitor.ratebook.domain.repository.RatebookPublicationRepository;
import com.mx.cryptomonitor.user.application.dto.request.LoginRequest;
import com.mx.cryptomonitor.user.application.dto.request.UserRegistrationRequest;
import com.mx.cryptomonitor.user.domain.model.AuditEventType;
import com.mx.cryptomonitor.user.domain.model.AuditLog;
import com.mx.cryptomonitor.user.domain.model.Role;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.repository.AuditLogRepository;
import com.mx.cryptomonitor.user.domain.repository.RoleRepository;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;
import com.redis.testcontainers.RedisContainer;

import tools.jackson.databind.ObjectMapper;

/**
 * ADR-0047 F1 de punta a punta contra Postgres y Redis reales: el administrador publica la carga
 * inicial de GBM por la API, la reemplaza y la retira; se verifica lo que ve un consumidor por
 * {@link RateQueryPort}, el outbox (eventos entregados), la invalidación del caché, el índice de
 * "una sola publicada" y la auditoría.
 *
 * <p>Corre con Flyway y {@code ddl-auto=validate}, igual que producción: comprueba que el esquema
 * {@code ratebook}, la semilla y el CHECK de auditoría coinciden con las entidades.
 *
 * <p>Cada prueba usa un ámbito distinto de la semilla (GBM, MX, ACTINVER_TRADE) para no depender
 * del orden de ejecución.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
// El contexto se cierra antes que su contenedor: si queda en caché, al apagar la JVM espera 20 s
// por cada consulta a una base que ya no existe.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RatebookAdminPublicationIT {

  private static final String PASSWORD = "StrongP@ssw0rd!2026";
  private static final UUID SEED_TAX_MX = UUID.fromString("a0470000-0000-4000-8000-000000000001");
  private static final UUID SEED_GBM = UUID.fromString("a0470000-0000-4000-8000-000000000003");
  private static final UUID SEED_ACTINVER = UUID.fromString("a0470000-0000-4000-8000-000000000004");
  private static final String GBM_URL =
      "https://gbm.com/faqs/que-comisiones-cobran-al-invertir-en-gbm";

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
    registry.add("security.login-rate-limit.enabled", () -> "false");
    registry.add("security.registration-rate-limit.enabled", () -> "false");
    registry.add("security.admin-ratebook-rate-limit.enabled", () -> "false");
    registry.add("marketdata.calendar.ingestion.enabled", () -> "false");
  }

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private UserRepository userRepository;
  @Autowired private RoleRepository roleRepository;
  @Autowired private AuditLogRepository auditLogs;
  @Autowired private RatebookPublicationRepository publications;
  @Autowired private RateUsageRepository usage;
  @Autowired private RateUsageProjection usageProjection;
  @Autowired private RateQueryPort rates;
  @Autowired private StringRedisTemplate redisTemplate;
  @Autowired private ApplicationEventPublisher events;
  @Autowired private TransactionTemplate transactions;
  @Autowired private JdbcTemplate jdbc;

  @Autowired
  @Qualifier("auditExecutor")
  private Executor auditExecutor;

  @Test
  void anAdminPublishesReplacesAndWithdrawsTheGbmScheduleAndConsumersFollowEveryStep()
      throws Exception {
    Admin admin = registerAdmin();
    String base = "/api/v1/admin/ratebook/broker-fees/GBM";

    // Sin versión publicada, el consumidor no recibe tasa (no inventa una). Esta lectura además
    // deja el puntero "sin vigente" en caché: así se comprueba que el evento lo invalida.
    assertThat(gbmSchedule()).isEmpty();

    // 0. La carga inicial llega como borrador, para que el administrador la confirme.
    mockMvc
        .perform(get(base).header("Authorization", admin.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.current").doesNotExist())
        .andExpect(jsonPath("$.drafts[0].id").value(SEED_GBM.toString()));
    mockMvc
        .perform(get(base + "/publications/" + SEED_GBM).header("Authorization", admin.bearer()))
        .andExpect(status().isOk())
        .andExpect(header().string("ETag", "\"0\""))
        .andExpect(jsonPath("$.feeRules.length()").value(5))
        .andExpect(jsonPath("$.feeRules[0].rate").value("0.0025"))
        .andExpect(jsonPath("$.preview.againstVersion").doesNotExist());

    // 1. Publicar con una versión vieja falla; con la leída, queda vigente.
    mockMvc
        .perform(
            post(base + "/publications/" + SEED_GBM + "/publish")
                .header("Authorization", admin.bearer())
                .header("If-Match", "\"7\""))
        .andExpect(status().isPreconditionFailed())
        .andExpect(header().string("ETag", "\"0\""));
    mockMvc
        .perform(
            post(base + "/publications/" + SEED_GBM + "/publish")
                .header("Authorization", admin.bearer())
                .header("If-Match", "\"0\""))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("PUBLISHED"))
        .andExpect(jsonPath("$.publishedBy").value(admin.id().toString()));

    // El consumidor ve la versión nueva sin esperar a que el puntero caduque (evento → evict).
    await()
        .atMost(Duration.ofSeconds(15))
        .untilAsserted(() -> assertThat(gbmSchedule()).hasSize(5));
    List<FeeRuleView> v1 = gbmSchedule();
    assertThat(v1).allMatch(f -> f.publicationId().equals(SEED_GBM) && f.version() == 1);
    assertThat(v1)
        .filteredOn(f -> f.tierLower().signum() == 0)
        .singleElement()
        .satisfies(
            first -> {
              assertThat(first.rate()).isEqualByComparingTo(new BigDecimal("0.0025"));
              assertThat(first.rounding()).isEqualTo("TRUNCATE_2");
              assertThat(first.vatApplies()).isTrue();
            });
    assertThat(redisTemplate.hasKey("ratebook:current:BROKER_FEES:GBM"))
        .as("el puntero vigente vive en Redis, compartido entre instancias")
        .isTrue();

    // 2. Borrador sin líneas: copia las de la vigente. La misma Idempotency-Key no crea otro.
    String draftKey = "it-ratebook-" + UUID.randomUUID();
    String sourceOnly =
        """
        {"sourceReference":"GBM FAQ comisiones (revisión)","sourceUrl":"%s",
         "sourceCapturedAt":"%s","notes":"Prueba de integracion"}
        """
            .formatted(GBM_URL, today());
    MvcResult created =
        mockMvc
            .perform(
                post(base + "/publications")
                    .header("Authorization", admin.bearer())
                    .header("Idempotency-Key", draftKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(sourceOnly))
            .andExpect(status().isCreated())
            .andExpect(header().string("ETag", "\"0\""))
            .andExpect(jsonPath("$.version").value(2))
            .andExpect(jsonPath("$.feeRules.length()").value(5))
            .andExpect(jsonPath("$.preview.againstVersion").value(1))
            .andExpect(jsonPath("$.preview.added.length()").value(0))
            .andExpect(jsonPath("$.preview.impact.retroactive").value(false))
            .andReturn();
    String secondId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
    mockMvc
        .perform(
            post(base + "/publications")
                .header("Authorization", admin.bearer())
                .header("Idempotency-Key", draftKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(sourceOnly))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(secondId));

    // 3. Publicar v2 reemplaza a v1.
    mockMvc
        .perform(
            post(base + "/publications/" + secondId + "/publish")
                .header("Authorization", admin.bearer())
                .header("If-Match", "\"0\""))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.supersedesId").value(SEED_GBM.toString()));
    assertThat(publications.findById(SEED_GBM).orElseThrow().getStatus())
        .isEqualTo(Status.SUPERSEDED);
    await()
        .atMost(Duration.ofSeconds(15))
        .untilAsserted(() -> assertThat(gbmSchedule()).allMatch(f -> f.version() == 2));

    // 4. Retirar sin reemplazo: el consumidor deja de recibir tasa.
    mockMvc
        .perform(
            post(base + "/publications/" + secondId + "/withdraw")
                .header("Authorization", admin.bearer())
                .header("If-Match", "\"1\"")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"Prueba de retiro\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("WITHDRAWN"));
    await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(gbmSchedule()).isEmpty());

    // 5. Outbox: cada evento del tarifario se entregó (ninguna publicación queda incompleta).
    await()
        .atMost(Duration.ofSeconds(15))
        .untilAsserted(
            () ->
                assertThat(
                        jdbc.queryForObject(
                            "SELECT COUNT(*) FROM event_publication WHERE completion_date IS NULL"
                                + " AND event_type LIKE '%ratebook%'",
                            Long.class))
                    .isZero());

    // 6. Cada paso quedó en la bitácora con el administrador como actor.
    await()
        .atMost(Duration.ofSeconds(15))
        .untilAsserted(
            () ->
                assertThat(auditTypesOf(admin.id()))
                    .contains(
                        AuditEventType.RATEBOOK_DRAFT_CREATED,
                        AuditEventType.RATEBOOK_PUBLISHED,
                        AuditEventType.RATEBOOK_WITHDRAWN));
    awaitAuditWritesDrained(auditExecutor);
    assertThat(
            auditLogs.findAll().stream()
                .filter(a -> a.getEventType() == AuditEventType.RATEBOOK_PUBLISHED)
                .map(AuditLog::getDescription))
        .anyMatch(d -> d.contains("broker-fees/GBM v2") && d.contains("reemplaza v1"));
  }

  @Test
  void theDatabaseItselfRefusesTwoPublishedVersionsOfTheSameScope() throws Exception {
    Admin admin = registerAdmin();
    String base = "/api/v1/admin/ratebook/tax-rules/MX";
    mockMvc
        .perform(
            post(base + "/publications/" + SEED_TAX_MX + "/publish")
                .header("Authorization", admin.bearer())
                .header("If-Match", "\"0\""))
        .andExpect(status().isOk());

    // El IVA de corretaje ya se lee de la versión publicada (F2 lo usará en lugar del 0.16 fijo).
    await()
        .atMost(Duration.ofSeconds(15))
        .untilAsserted(
            () ->
                assertThat(
                        rates.taxRule("MX", "VAT_ON_BROKERAGE", "GENERAL", "ANY", "ANY", today()))
                    .hasValueSatisfying(
                        vat ->
                            assertThat(vat.rate()).isEqualByComparingTo(new BigDecimal("0.16"))));

    MvcResult created =
        mockMvc
            .perform(
                post(base + "/publications")
                    .header("Authorization", admin.bearer())
                    .header("Idempotency-Key", "it-idx-" + UUID.randomUUID())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {"sourceReference":"LIVA art. 1","sourceUrl":"https://www.dof.gob.mx/",
                         "sourceCapturedAt":"%s"}
                        """
                            .formatted(today())))
            .andExpect(status().isCreated())
            .andReturn();
    String other = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

    // Aunque un error de código se saltara la máquina de estados, el índice parcial lo impide.
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "UPDATE ratebook.publication SET status = 'PUBLISHED' WHERE id = ?",
                    UUID.fromString(other)))
        .isInstanceOf(DataIntegrityViolationException.class);

    mockMvc
        .perform(
            delete(base + "/publications/" + other)
                .header("Authorization", admin.bearer())
                .header("If-Match", "\"0\""))
        .andExpect(status().isNoContent());
  }

  @Test
  void aRateAppliedEventArrivesThroughTheOutboxAndIsCountedOnceEvenIfDeliveredTwice() {
    LocalDate appliedOn = LocalDate.of(2026, 12, 1);
    String ruleKey =
        "FEE:STANDARD:MX_BMV:ANY:COMMISSION_PCT:ANY:ANY:SUM_TRADED_30_BUSINESS_DAYS:0..-";
    RateAppliedEvent event =
        new RateAppliedEvent(
            UUID.randomUUID(),
            Instant.now(),
            RateAppliedEvent.CURRENT_SCHEMA_VERSION,
            SEED_ACTINVER,
            ruleKey,
            appliedOn);

    // Como lo hará transaction en F2: el evento sale en la transacción que guarda el sello.
    transactions.executeWithoutResult(tx -> events.publishEvent(event));
    RateUsageEntity.Key key = new RateUsageEntity.Key(SEED_ACTINVER, ruleKey, appliedOn);
    await()
        .atMost(Duration.ofSeconds(15))
        .untilAsserted(
            () ->
                assertThat(usage.findById(key))
                    .hasValueSatisfying(u -> assertThat(u.getUsageCount()).isEqualTo(1)));

    // La entrega es al menos una vez: un reenvío del mismo evento no vuelve a contar.
    usageProjection.apply(event);
    assertThat(usage.findById(key).orElseThrow().getUsageCount()).isEqualTo(1);
  }

  @Test
  void aRateAppliedEventIsNotDeliveredWhenItsTransactionRollsBack() {
    LocalDate appliedOn = LocalDate.of(2026, 12, 2);
    String ruleKey =
        "FEE:STANDARD:MX_BMV:ANY:COMMISSION_PCT:ANY:ANY:SUM_TRADED_30_BUSINESS_DAYS:0..-";
    UUID eventId = UUID.randomUUID();
    RateAppliedEvent event =
        new RateAppliedEvent(
            eventId,
            Instant.now(),
            RateAppliedEvent.CURRENT_SCHEMA_VERSION,
            SEED_ACTINVER,
            ruleKey,
            appliedOn);

    // El sello que lo originó no se guardó: el evento tampoco debe existir.
    transactions.executeWithoutResult(
        tx -> {
          events.publishEvent(event);
          tx.setRollbackOnly();
        });

    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_publication WHERE serialized_event LIKE ?",
                Long.class,
                "%" + eventId + "%"))
        .isZero();
    assertThat(usage.findById(new RateUsageEntity.Key(SEED_ACTINVER, ruleKey, appliedOn)))
        .isEmpty();
  }

  @Test
  void aRegularUserCannotEvenReadTheRatebook() throws Exception {
    String email = "user_" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
    register(email);
    mockMvc
        .perform(
            get("/api/v1/admin/ratebook/broker-fees/GBM")
                .header("Authorization", "Bearer " + login(email)))
        .andExpect(status().isForbidden());
  }

  // ---- helpers ------------------------------------------------------------

  private record Admin(UUID id, String token) {
    String bearer() {
      return "Bearer " + token;
    }
  }

  private List<FeeRuleView> gbmSchedule() {
    return rates.feeSchedule("GBM", "STANDARD", "MX_BMV", "STOCK", "BUY", "ANY", today());
  }

  private static LocalDate today() {
    return LocalDate.now(ZoneId.of("America/Mexico_City"));
  }

  /** ROLE_ADMIN ya trae los permisos RATEBOOK_* que siembra SecurityInitializer. */
  private Admin registerAdmin() throws Exception {
    String email = "admin_" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
    register(email);
    Role admin = roleRepository.findByName("ROLE_ADMIN").orElseThrow();
    assertThat(admin.getPermissions())
        .extracting(p -> p.getCode())
        .contains("RATEBOOK_READ", "RATEBOOK_WRITE", "RATEBOOK_PUBLISH");
    User user = userRepository.findByEmailIgnoreCase(email).orElseThrow();
    user.addRole(admin);
    userRepository.save(user);
    return new Admin(user.getId(), login(email));
  }

  private void register(String email) throws Exception {
    String username = email.substring(0, email.indexOf('@'));
    mockMvc
        .perform(
            post("/api/v1/users/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        new UserRegistrationRequest(
                            username, email, PASSWORD, "Test", "User", null, null, null, null, null,
                            null, null, null, null))))
        .andExpect(status().isCreated());
  }

  private String login(String email) throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                post("/api/v1/auth/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(new LoginRequest(email, PASSWORD))))
            .andExpect(status().isOk())
            .andReturn();
    return JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
  }

  private List<AuditEventType> auditTypesOf(UUID actor) {
    return auditLogs.findAll().stream()
        .filter(a -> a.getUser() != null && actor.equals(a.getUser().getId()))
        .map(AuditLog::getEventType)
        .toList();
  }
}
