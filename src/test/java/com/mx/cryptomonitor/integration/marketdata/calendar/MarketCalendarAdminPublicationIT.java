package com.mx.cryptomonitor.integration.marketdata.calendar;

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

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import com.jayway.jsonpath.JsonPath;
import com.mx.cryptomonitor.marketdata.application.service.TradingCalendarService;
import com.mx.cryptomonitor.marketdata.domain.model.HolidaySource;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.domain.model.MarketHolidayEntity;
import com.mx.cryptomonitor.marketdata.domain.model.OfficialCalendarStatus;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketCalendarPublicationRepository;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketHolidayObservationRepository;
import com.mx.cryptomonitor.marketdata.domain.repository.MarketHolidayRepository;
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
 * ADR-0043 de punta a punta contra Postgres y Redis reales: el administrador publica el calendario
 * oficial de la BMV por la API y se verifica {@code market_holiday}, la evidencia {@code
 * BMV_OFFICIAL}, el caché del calendario y las filas de {@code audit_logs}.
 *
 * <p>Corre con Flyway y {@code ddl-auto=validate}, igual que producción: así también comprueba que
 * las migraciones del calendario (índices parciales, CHECK de auditoría, tipos de columna)
 * coinciden con las entidades. Por eso no extiende las clases base, que fuerzan {@code create-drop}
 * sin Flyway (ver {@code AssetCatalogSeedIT}).
 *
 * <p>Usa el año siguiente al actual para que la prueba no caduque: la regla de captura admite del
 * año pasado a dentro de dos años.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
// El contexto se cierra antes que su contenedor: si queda en caché, al apagar la JVM espera 20 s
// por cada consulta a una base que ya no existe.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MarketCalendarAdminPublicationIT {

  private static final String PASSWORD = "StrongP@ssw0rd!2026";
  private static final String BMV_URL = "https://www.bmv.com.mx/es/mercados/calendario";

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
    registry.add("security.admin-calendar-rate-limit.enabled", () -> "false");
    // Sin llamadas a FMP/Banxico/API Ninjas: el calendario cambia solo por la API de
    // administración.
    registry.add("marketdata.calendar.ingestion.enabled", () -> "false");
  }

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private UserRepository userRepository;
  @Autowired private RoleRepository roleRepository;
  @Autowired private MarketHolidayRepository holidays;
  @Autowired private MarketHolidayObservationRepository observations;
  @Autowired private MarketCalendarPublicationRepository publications;
  @Autowired private TradingCalendarService tradingCalendar;
  @Autowired private AuditLogRepository auditLogs;
  @Autowired private JdbcTemplate jdbc;

  @Autowired
  @Qualifier("auditExecutor")
  private Executor auditExecutor;

  @Test
  void anAdminPublishesReplacesAndWithdrawsTheOfficialCalendarAndEveryStepIsAudited()
      throws Exception {
    Admin admin = registerAdmin();
    int year = LocalDate.now().getYear() + 1;
    LocalDate newYear = weekdayOnOrAfter(LocalDate.of(year, 1, 1));
    LocalDate extraordinary = weekdayOnOrAfter(LocalDate.of(year, 6, 15));
    LocalDate allSouls = weekdayOnOrAfter(LocalDate.of(year, 11, 2));

    // El caché del calendario ya conoce el año: así se comprueba que el evento lo invalida.
    assertThat(tradingCalendar.isTradingDay(Market.MX_BMV, extraordinary)).isTrue();

    // 1. Borrador; la misma Idempotency-Key no crea otro.
    String draftKey = "it-draft-" + UUID.randomUUID();
    MvcResult created =
        mockMvc
            .perform(
                post(base() + "/years/" + year + "/publications")
                    .header("Authorization", admin.bearer())
                    .header("Idempotency-Key", draftKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(draft(newYear, extraordinary)))
            .andExpect(status().isCreated())
            .andExpect(header().string("ETag", "\"0\""))
            .andExpect(jsonPath("$.status").value("DRAFT"))
            .andExpect(jsonPath("$.preview.summary.weekdayClosures").value(2))
            .andReturn();
    String firstId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
    mockMvc
        .perform(
            post(base() + "/years/" + year + "/publications")
                .header("Authorization", admin.bearer())
                .header("Idempotency-Key", draftKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(draft(newYear, extraordinary)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(firstId));

    // 2. Publicar con una versión vieja falla; con la vigente, aplica el año completo.
    mockMvc
        .perform(
            post(base() + "/publications/" + firstId + "/publish")
                .header("Authorization", admin.bearer())
                .header("If-Match", "\"7\""))
        .andExpect(status().isPreconditionFailed())
        .andExpect(header().string("ETag", "\"0\""));
    mockMvc
        .perform(
            post(base() + "/publications/" + firstId + "/publish")
                .header("Authorization", admin.bearer())
                .header("If-Match", "\"0\""))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("PUBLISHED"));

    // La lista oficial es completa: solo sus días quedan cerrados, aunque hubiera semilla del año.
    assertThat(closedDays(year)).containsExactlyInAnyOrder(newYear, extraordinary);
    assertThat(appliedRow(extraordinary).getStatus()).isEqualTo("CONFIRMED");
    assertThat(appliedRow(extraordinary).getSources()).contains(HolidaySource.BMV_OFFICIAL.name());
    assertThat(
            observations
                .findByMarketAndHolidayDateBetween(
                    "MX_BMV", LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))
                .stream()
                .filter(o -> o.getSource() == HolidaySource.BMV_OFFICIAL)
                .count())
        .as("una observación oficial por cada día hábil del año")
        .isEqualTo(weekdaysOf(year));
    assertThat(tradingCalendar.isTradingDay(Market.MX_BMV, extraordinary))
        .as("el cambio se ve de inmediato, sin esperar a que el caché caduque")
        .isFalse();

    // 3. Una versión nueva reemplaza a la vigente: el día extraordinario vuelve a tener sesión.
    String secondId =
        createDraft(admin, year, "it-draft-" + UUID.randomUUID(), draft(newYear, allSouls));
    publish(admin, secondId, 0);
    assertThat(closedDays(year)).containsExactlyInAnyOrder(newYear, allSouls);
    assertThat(publications.findById(UUID.fromString(firstId)).orElseThrow().getStatus())
        .isEqualTo(OfficialCalendarStatus.SUPERSEDED);
    assertThat(tradingCalendar.isTradingDay(Market.MX_BMV, extraordinary)).isTrue();

    // 4. Ajuste de un día: gana sobre el calendario oficial; al revocarlo, vuelve a decidir éste.
    MvcResult override =
        mockMvc
            .perform(
                post(base() + "/overrides")
                    .header("Authorization", admin.bearer())
                    .header("Idempotency-Key", "it-override-" + UUID.randomUUID())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {"date":"%s","verdict":"CLOSED",
                         "reason":"Cierre extraordinario anunciado por la BMV",
                         "evidenceUrl":"%s"}
                        """
                            .formatted(extraordinary, BMV_URL)))
            .andExpect(status().isCreated())
            .andReturn();
    assertThat(appliedRow(extraordinary).getStatus()).isEqualTo("OVERRIDE");
    String overrideId = JsonPath.read(override.getResponse().getContentAsString(), "$.id");
    mockMvc
        .perform(
            post(base() + "/overrides/" + overrideId + "/revoke")
                .header("Authorization", admin.bearer())
                .header("If-Match", override.getResponse().getHeader("ETag"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"La BMV canceló el cierre\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("REVOKED"));
    assertThat(closedDays(year)).doesNotContain(extraordinary);

    // 5. Retirar: el año vuelve a decidirse por las fuentes automáticas, sin rastro oficial.
    mockMvc
        .perform(
            post(base() + "/publications/" + secondId + "/withdraw")
                .header("Authorization", admin.bearer())
                .header("If-Match", "\"1\"")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"Prueba de retiro\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("WITHDRAWN"));
    assertThat(
            holidays.findByMarketAndHolidayDateBetween(
                "MX_BMV", LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31)))
        .noneMatch(h -> h.getSources().contains(HolidaySource.BMV_OFFICIAL.name()));

    // 6. Cada paso quedó en la bitácora con el administrador como actor (outbox + executor).
    await()
        .atMost(Duration.ofSeconds(15))
        .untilAsserted(
            () ->
                assertThat(auditTypesOf(admin.id()))
                    .contains(
                        AuditEventType.MARKET_CALENDAR_DRAFT_CREATED,
                        AuditEventType.MARKET_CALENDAR_PUBLISHED,
                        AuditEventType.MARKET_CALENDAR_OVERRIDE_CREATED,
                        AuditEventType.MARKET_CALENDAR_OVERRIDE_REVOKED,
                        AuditEventType.MARKET_CALENDAR_WITHDRAWN));
    awaitAuditWritesDrained(auditExecutor);
    assertThat(
            auditLogs.findAll().stream()
                .filter(a -> a.getEventType() == AuditEventType.MARKET_CALENDAR_PUBLISHED)
                .map(AuditLog::getDescription))
        .anyMatch(d -> d.contains("MX_BMV " + year + " v2") && d.contains("reemplaza v1"));
  }

  @Test
  void theDatabaseItselfRefusesTwoPublishedVersionsOfTheSameYear() throws Exception {
    Admin admin = registerAdmin();
    int year = LocalDate.now().getYear() + 2;
    LocalDate day = weekdayOnOrAfter(LocalDate.of(year, 1, 1));
    String published = createDraft(admin, year, "it-idx-" + UUID.randomUUID(), draft(day));
    publish(admin, published, 0);
    String other = createDraft(admin, year, "it-idx-" + UUID.randomUUID(), draft(day));

    // Aunque un error de código se saltara la máquina de estados, el índice parcial lo impide.
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "UPDATE market_calendar_publication SET status = 'PUBLISHED' WHERE id = ?",
                    UUID.fromString(other)))
        .isInstanceOf(DataIntegrityViolationException.class);

    mockMvc
        .perform(
            delete(base() + "/publications/" + other)
                .header("Authorization", admin.bearer())
                .header("If-Match", "\"0\""))
        .andExpect(status().isNoContent());
  }

  @Test
  void aRegularUserCannotEvenReadTheAdminCalendar() throws Exception {
    String email = "user_" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
    register(email);
    mockMvc
        .perform(
            get(base() + "/years/" + LocalDate.now().getYear())
                .header("Authorization", "Bearer " + login(email)))
        .andExpect(status().isForbidden());
  }

  // ---- helpers ------------------------------------------------------------

  private record Admin(UUID id, String token) {
    String bearer() {
      return "Bearer " + token;
    }
  }

  /** ROLE_ADMIN ya trae los permisos MARKET_CALENDAR_* que siembra SecurityInitializer. */
  private Admin registerAdmin() throws Exception {
    String email = "admin_" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
    register(email);
    Role admin = roleRepository.findByName("ROLE_ADMIN").orElseThrow();
    assertThat(admin.getPermissions())
        .extracting(p -> p.getCode())
        .contains("MARKET_CALENDAR_READ", "MARKET_CALENDAR_WRITE", "MARKET_CALENDAR_PUBLISH");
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

  private String createDraft(Admin admin, int year, String key, String body) throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                post(base() + "/years/" + year + "/publications")
                    .header("Authorization", admin.bearer())
                    .header("Idempotency-Key", key)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body))
            .andExpect(status().isCreated())
            .andReturn();
    return JsonPath.read(result.getResponse().getContentAsString(), "$.id");
  }

  private void publish(Admin admin, String id, long version) throws Exception {
    mockMvc
        .perform(
            post(base() + "/publications/" + id + "/publish")
                .header("Authorization", admin.bearer())
                .header("If-Match", "\"" + version + "\""))
        .andExpect(status().isOk());
  }

  private static String draft(LocalDate... days) {
    String holidays =
        Arrays.stream(days)
            .map(d -> "{\"date\":\"" + d + "\",\"name\":\"Dia no laborable\"}")
            .collect(Collectors.joining(","));
    return """
        {"sourceUrl":"%s","sourceCapturedAt":"%s","notes":"Prueba de integracion",
         "holidays":[%s]}
        """
        .formatted(BMV_URL, LocalDate.now(), holidays);
  }

  private Set<LocalDate> closedDays(int year) {
    return holidays
        .findByMarketAndHolidayDateBetween(
            "MX_BMV", LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))
        .stream()
        .map(MarketHolidayEntity::getHolidayDate)
        .collect(Collectors.toSet());
  }

  private MarketHolidayEntity appliedRow(LocalDate date) {
    return holidays.findByMarketAndHolidayDateBetween("MX_BMV", date, date).stream()
        .findFirst()
        .orElseThrow(() -> new AssertionError(date + " no está en market_holiday"));
  }

  private List<AuditEventType> auditTypesOf(UUID actor) {
    return auditLogs.findAll().stream()
        .filter(a -> a.getUser() != null && actor.equals(a.getUser().getId()))
        .map(AuditLog::getEventType)
        .toList();
  }

  private static long weekdaysOf(int year) {
    return LocalDate.of(year, 1, 1)
        .datesUntil(LocalDate.of(year + 1, 1, 1))
        .filter(d -> d.getDayOfWeek().getValue() < 6)
        .count();
  }

  private static LocalDate weekdayOnOrAfter(LocalDate date) {
    LocalDate day = date;
    while (day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY) {
      day = day.plusDays(1);
    }
    return day;
  }

  private static String base() {
    return "/api/v1/admin/market-calendars/MX_BMV";
  }
}
