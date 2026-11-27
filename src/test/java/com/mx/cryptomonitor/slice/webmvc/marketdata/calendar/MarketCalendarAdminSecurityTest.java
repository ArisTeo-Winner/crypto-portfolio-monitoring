package com.mx.cryptomonitor.slice.webmvc.marketdata.calendar;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.mx.cryptomonitor.marketdata.application.port.in.CalendarOverrideUseCase;
import com.mx.cryptomonitor.marketdata.application.port.in.OfficialCalendarUseCase;
import com.mx.cryptomonitor.marketdata.application.port.out.CalendarAuditPort;
import com.mx.cryptomonitor.marketdata.domain.exception.CalendarPublicationValidationException;
import com.mx.cryptomonitor.marketdata.domain.exception.CalendarVersionMismatchException;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.infrastructure.inbound.rest.MarketCalendarAdminController;
import com.mx.cryptomonitor.marketdata.infrastructure.inbound.rest.problem.MarketCalendarAdminExceptionHandler;
import com.mx.cryptomonitor.marketdata.infrastructure.inbound.rest.security.AdminCalendarRateLimiter;
import com.mx.cryptomonitor.user.application.port.in.CurrentUserPort;
import com.mx.cryptomonitor.user.application.service.JwtUserDetailsService;
import com.mx.cryptomonitor.user.domain.repository.SessionRepository;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;
import com.mx.cryptomonitor.user.infrastructure.security.CustomAccessDeniedHandler;
import com.mx.cryptomonitor.user.infrastructure.security.JwtAuthenticationEntryPoint;
import com.mx.cryptomonitor.user.infrastructure.security.JwtRequestFilter;
import com.mx.cryptomonitor.user.infrastructure.security.JwtTokenUtil;
import com.mx.cryptomonitor.user.infrastructure.security.SecurityConfig;
import com.mx.cryptomonitor.user.infrastructure.security.handler.CustomOAuth2FailureHandler;
import com.mx.cryptomonitor.user.infrastructure.security.handler.OAuth2AuthenticationSuccessHandler;
import com.mx.cryptomonitor.user.infrastructure.security.oauth.CustomOAuth2UserService;
import com.mx.cryptomonitor.user.infrastructure.security.oidc.CustomOidcUserService;

/**
 * Seguridad HTTP de la administración del calendario (ADR-0043 D5) con el SecurityFilterChain real:
 * doble barrera (rol por URL + permiso por método), If-Match, Idempotency-Key y errores RFC 9457.
 */
@SpringBootTest(classes = MarketCalendarAdminSecurityTest.TestApp.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class MarketCalendarAdminSecurityTest {

  private static final String BASE = "/api/v1/admin/market-calendars/MX_BMV";
  private static final String DRAFT =
      """
      {"sourceUrl":"https://www.bmv.com.mx/x","sourceCapturedAt":"2026-12-03",
       "holidays":[{"date":"2027-01-01","name":"Año Nuevo"}]}
      """;

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @Import({
    SecurityConfig.class,
    JwtAuthenticationEntryPoint.class,
    CustomAccessDeniedHandler.class,
    MarketCalendarAdminController.class,
    MarketCalendarAdminExceptionHandler.class,
  })
  static class TestApp {

    @Bean
    JwtRequestFilter jwtRequestFilter() {
      return new JwtRequestFilter();
    }

    @Bean
    UserRepository userRepository() {
      return Mockito.mock(UserRepository.class);
    }

    @Bean
    UserDetailsService userDetailsService() {
      return Mockito.mock(UserDetailsService.class);
    }

    @Bean
    JwtTokenUtil jwtTokenUtil() {
      return Mockito.mock(JwtTokenUtil.class);
    }

    @Bean
    SessionRepository sessionRepository() {
      return Mockito.mock(SessionRepository.class);
    }
  }

  @Autowired private MockMvc mockMvc;

  @MockitoBean private OfficialCalendarUseCase calendars;
  @MockitoBean private CalendarOverrideUseCase overrides;
  @MockitoBean private CurrentUserPort currentUser;
  @MockitoBean private AdminCalendarRateLimiter rateLimiter;
  @MockitoBean private CalendarAuditPort audit;

  @MockitoBean private JwtUserDetailsService jwtUserDetailsService;
  @MockitoBean private OAuth2AuthenticationSuccessHandler oAuth2AuthenticationSuccessHandler;
  @MockitoBean private CustomOAuth2FailureHandler customOAuth2FailureHandler;
  @MockitoBean private CustomOAuth2UserService customOAuth2UserService;
  @MockitoBean private CustomOidcUserService customOidcUserService;
  @MockitoBean private PasswordEncoder passwordEncoder;

  @Test
  @DisplayName("Sin JWT → 401")
  void withoutTokenIsUnauthorized() throws Exception {
    mockMvc.perform(get(BASE + "/years/2027")).andExpect(status().isUnauthorized());
    verifyNoInteractions(calendars);
  }

  @Test
  @DisplayName("Usuario normal → 403 por la regla de URL")
  void aRegularUserIsForbidden() throws Exception {
    mockMvc
        .perform(get(BASE + "/years/2027").with(as("ROLE_USER")))
        .andExpect(status().isForbidden());
    verifyNoInteractions(calendars);
  }

  @Test
  @DisplayName("Admin sin el permiso del método → 403 por @PreAuthorize")
  void anAdminWithoutThePermissionIsForbidden() throws Exception {
    mockMvc
        .perform(
            post(BASE + "/publications/" + UUID.randomUUID() + "/publish")
                .header("If-Match", "\"0\"")
                .with(as("ROLE_ADMIN", "MARKET_CALENDAR_READ", "MARKET_CALENDAR_WRITE")))
        .andExpect(status().isForbidden());
    verifyNoInteractions(calendars);
  }

  @Test
  @DisplayName("Admin con permiso de lectura → 200")
  void anAdminWithReadPermissionSeesTheYear() throws Exception {
    mockMvc
        .perform(get(BASE + "/years/2027").with(as("ROLE_ADMIN", "MARKET_CALENDAR_READ")))
        .andExpect(status().isOk());
  }

  @Test
  @DisplayName("Crear borrador sin Idempotency-Key → 400 problem+json")
  void creatingADraftRequiresAnIdempotencyKey() throws Exception {
    mockMvc
        .perform(
            post(BASE + "/years/2027/publications")
                .contentType(MediaType.APPLICATION_JSON)
                .content(DRAFT)
                .with(as("ROLE_ADMIN", "MARKET_CALENDAR_WRITE")))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Content-Type", MediaType.APPLICATION_PROBLEM_JSON_VALUE));
    verifyNoInteractions(calendars);
  }

  @Test
  @DisplayName("Publicar sin If-Match → 428")
  void publishingRequiresIfMatch() throws Exception {
    mockMvc
        .perform(
            post(BASE + "/publications/" + UUID.randomUUID() + "/publish")
                .with(as("ROLE_ADMIN", "MARKET_CALENDAR_PUBLISH")))
        .andExpect(status().isPreconditionRequired());
    verifyNoInteractions(calendars);
  }

  @Test
  @DisplayName("If-Match desactualizado → 412 con el ETag vigente")
  void aStaleVersionIsPreconditionFailed() throws Exception {
    when(calendars.publish(eq(Market.MX_BMV), any(), anyLong(), any()))
        .thenThrow(new CalendarVersionMismatchException(3));

    mockMvc
        .perform(
            post(BASE + "/publications/" + UUID.randomUUID() + "/publish")
                .header("If-Match", "\"1\"")
                .with(as("ROLE_ADMIN", "MARKET_CALENDAR_PUBLISH")))
        .andExpect(status().isPreconditionFailed())
        .andExpect(header().string("ETag", "\"3\""));
  }

  @Test
  @DisplayName("Captura inválida → 422 con cada violación")
  void anInvalidCaptureIsUnprocessable() throws Exception {
    when(calendars.createDraft(eq(Market.MX_BMV), eq(2027), any(), any(), any()))
        .thenThrow(new CalendarPublicationValidationException(List.of("sourceUrl inválida")));

    mockMvc
        .perform(
            post(BASE + "/years/2027/publications")
                .header("Idempotency-Key", "draft-2027-0001")
                .contentType(MediaType.APPLICATION_JSON)
                .content(DRAFT)
                .with(as("ROLE_ADMIN", "MARKET_CALENDAR_WRITE")))
        .andExpect(status().is(422))
        .andExpect(jsonPath("$.errors[0]").value("sourceUrl inválida"));
  }

  @Test
  @DisplayName("Mercado inexistente → 400")
  void anUnknownMarketIsABadRequest() throws Exception {
    mockMvc
        .perform(
            get("/api/v1/admin/market-calendars/XLON/years/2027")
                .with(as("ROLE_ADMIN", "MARKET_CALENDAR_READ")))
        .andExpect(status().isBadRequest());
  }

  private static RequestPostProcessor as(String... authorities) {
    return user("admin@example.com")
        .authorities(
            java.util.Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList());
  }
}
