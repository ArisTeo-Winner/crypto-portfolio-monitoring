package com.mx.cryptomonitor.slice.webmvc.ratebook;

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

import java.util.Arrays;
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

import com.mx.cryptomonitor.ratebook.api.RatebookKind;
import com.mx.cryptomonitor.ratebook.application.port.in.RatebookAdminUseCase;
import com.mx.cryptomonitor.ratebook.application.port.out.RatebookAuditPort;
import com.mx.cryptomonitor.ratebook.domain.exception.RatebookValidationException;
import com.mx.cryptomonitor.ratebook.domain.exception.RatebookVersionMismatchException;
import com.mx.cryptomonitor.ratebook.infrastructure.inbound.rest.RatebookAdminController;
import com.mx.cryptomonitor.ratebook.infrastructure.inbound.rest.problem.RatebookAdminExceptionHandler;
import com.mx.cryptomonitor.ratebook.infrastructure.inbound.rest.security.AdminRatebookRateLimiter;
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
 * Seguridad HTTP de la administración del tarifario (ADR-0047 D5) con el SecurityFilterChain real:
 * doble barrera (rol por URL + permiso por método), contrato estricto del borrador (tasas como
 * texto, sin campos desconocidos), If-Match, Idempotency-Key y errores RFC 9457.
 */
@SpringBootTest(classes = RatebookAdminSecurityTest.TestApp.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RatebookAdminSecurityTest {

  private static final String BASE = "/api/v1/admin/ratebook/broker-fees/GBM";
  private static final String DRAFT =
      """
      {"sourceReference":"GBM FAQ comisiones",
       "sourceUrl":"https://gbm.com/faqs/que-comisiones-cobran-al-invertir-en-gbm",
       "sourceCapturedAt":"2026-11-29",
       "plans":[{"planCode":"STANDARD","displayName":"GBM Trading MX"}],
       "feeRules":[{"planCode":"STANDARD","market":"MX_BMV","component":"COMMISSION_PCT",
                    "rate":"0.0025","currency":"MXN","rounding":"TRUNCATE_2",
                    "validFrom":"2026-11-29"}]}
      """;

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @Import({
    SecurityConfig.class,
    JwtAuthenticationEntryPoint.class,
    CustomAccessDeniedHandler.class,
    RatebookAdminController.class,
    RatebookAdminExceptionHandler.class,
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

  @MockitoBean private RatebookAdminUseCase ratebook;
  @MockitoBean private CurrentUserPort currentUser;
  @MockitoBean private AdminRatebookRateLimiter rateLimiter;
  @MockitoBean private RatebookAuditPort audit;

  @MockitoBean private JwtUserDetailsService jwtUserDetailsService;
  @MockitoBean private OAuth2AuthenticationSuccessHandler oAuth2AuthenticationSuccessHandler;
  @MockitoBean private CustomOAuth2FailureHandler customOAuth2FailureHandler;
  @MockitoBean private CustomOAuth2UserService customOAuth2UserService;
  @MockitoBean private CustomOidcUserService customOidcUserService;
  @MockitoBean private PasswordEncoder passwordEncoder;

  @Test
  @DisplayName("Sin JWT → 401")
  void withoutTokenIsUnauthorized() throws Exception {
    mockMvc.perform(get(BASE)).andExpect(status().isUnauthorized());
    verifyNoInteractions(ratebook);
  }

  @Test
  @DisplayName("Usuario normal → 403 por la regla de URL")
  void aRegularUserIsForbidden() throws Exception {
    mockMvc.perform(get(BASE).with(as("ROLE_USER"))).andExpect(status().isForbidden());
    verifyNoInteractions(ratebook);
  }

  @Test
  @DisplayName("Usuario con el permiso pero sin ROLE_ADMIN → 403 por la regla de URL")
  void thePermissionAloneIsNotEnough() throws Exception {
    mockMvc
        .perform(get(BASE).with(as("ROLE_USER", "RATEBOOK_READ")))
        .andExpect(status().isForbidden());
    verifyNoInteractions(ratebook);
  }

  @Test
  @DisplayName("Admin sin el permiso de publicar → 403 por @PreAuthorize")
  void anAdminWithoutThePublishPermissionIsForbidden() throws Exception {
    mockMvc
        .perform(
            post(BASE + "/publications/" + UUID.randomUUID() + "/publish")
                .header("If-Match", "\"0\"")
                .with(as("ROLE_ADMIN", "RATEBOOK_READ", "RATEBOOK_WRITE")))
        .andExpect(status().isForbidden());
    verifyNoInteractions(ratebook);
  }

  @Test
  @DisplayName("Admin con permiso de lectura → 200")
  void anAdminWithReadPermissionSeesTheScope() throws Exception {
    mockMvc.perform(get(BASE).with(as("ROLE_ADMIN", "RATEBOOK_READ"))).andExpect(status().isOk());
  }

  @Test
  @DisplayName("Crear borrador sin Idempotency-Key → 400 problem+json")
  void creatingADraftRequiresAnIdempotencyKey() throws Exception {
    mockMvc
        .perform(
            post(BASE + "/publications")
                .contentType(MediaType.APPLICATION_JSON)
                .content(DRAFT)
                .with(as("ROLE_ADMIN", "RATEBOOK_WRITE")))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Content-Type", MediaType.APPLICATION_PROBLEM_JSON_VALUE));
    verifyNoInteractions(ratebook);
  }

  @Test
  @DisplayName("Idempotency-Key con caracteres no permitidos → 400")
  void aMalformedIdempotencyKeyIsRejected() throws Exception {
    mockMvc
        .perform(
            post(BASE + "/publications")
                .header("Idempotency-Key", "short")
                .contentType(MediaType.APPLICATION_JSON)
                .content(DRAFT)
                .with(as("ROLE_ADMIN", "RATEBOOK_WRITE")))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(ratebook);
  }

  @Test
  @DisplayName("Tasa enviada como número flotante → 400 (debe ser texto decimal)")
  void aFloatingPointRateIsRejected() throws Exception {
    String withFloat = DRAFT.replace("\"rate\":\"0.0025\"", "\"rate\":0.0025");

    mockMvc
        .perform(
            post(BASE + "/publications")
                .header("Idempotency-Key", "draft-gbm-0001")
                .contentType(MediaType.APPLICATION_JSON)
                .content(withFloat)
                .with(as("ROLE_ADMIN", "RATEBOOK_WRITE")))
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.errors[0]")
                .value("feeRules[0].rate: campo desconocido o de tipo inválido"));
    verifyNoInteractions(ratebook);
  }

  @Test
  @DisplayName("Campo desconocido en el borrador → 400")
  void anUnknownFieldIsRejected() throws Exception {
    String withUnknown =
        DRAFT.replace("\"sourceReference\"", "\"status\":\"PUBLISHED\",\"sourceReference\"");

    mockMvc
        .perform(
            post(BASE + "/publications")
                .header("Idempotency-Key", "draft-gbm-0002")
                .contentType(MediaType.APPLICATION_JSON)
                .content(withUnknown)
                .with(as("ROLE_ADMIN", "RATEBOOK_WRITE")))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(ratebook);
  }

  @Test
  @DisplayName("Decimal con forma inválida (\"16%\") → 400")
  void aMalformedDecimalIsRejected() throws Exception {
    String withPercent = DRAFT.replace("\"rate\":\"0.0025\"", "\"rate\":\"0.25%\"");

    mockMvc
        .perform(
            post(BASE + "/publications")
                .header("Idempotency-Key", "draft-gbm-0003")
                .contentType(MediaType.APPLICATION_JSON)
                .content(withPercent)
                .with(as("ROLE_ADMIN", "RATEBOOK_WRITE")))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(ratebook);
  }

  @Test
  @DisplayName("Tipo de catálogo inexistente → 400")
  void anUnknownKindIsABadRequest() throws Exception {
    mockMvc
        .perform(get("/api/v1/admin/ratebook/fees/GBM").with(as("ROLE_ADMIN", "RATEBOOK_READ")))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(ratebook);
  }

  @Test
  @DisplayName("Publicar sin If-Match → 428")
  void publishingRequiresIfMatch() throws Exception {
    mockMvc
        .perform(
            post(BASE + "/publications/" + UUID.randomUUID() + "/publish")
                .with(as("ROLE_ADMIN", "RATEBOOK_PUBLISH")))
        .andExpect(status().isPreconditionRequired());
    verifyNoInteractions(ratebook);
  }

  @Test
  @DisplayName("If-Match desactualizado → 412 con el ETag vigente")
  void aStaleVersionIsPreconditionFailed() throws Exception {
    when(ratebook.publish(eq(RatebookKind.BROKER_FEES), eq("GBM"), any(), anyLong(), any()))
        .thenThrow(new RatebookVersionMismatchException(3));

    mockMvc
        .perform(
            post(BASE + "/publications/" + UUID.randomUUID() + "/publish")
                .header("If-Match", "\"1\"")
                .with(as("ROLE_ADMIN", "RATEBOOK_PUBLISH")))
        .andExpect(status().isPreconditionFailed())
        .andExpect(header().string("ETag", "\"3\""));
  }

  @Test
  @DisplayName("Captura que rompe las reglas de negocio → 422 con cada violación")
  void anInvalidCaptureIsUnprocessable() throws Exception {
    when(ratebook.createDraft(eq(RatebookKind.BROKER_FEES), eq("GBM"), any(), any(), any()))
        .thenThrow(new RatebookValidationException(List.of("feeRules[0].rate fuera de rango")));

    mockMvc
        .perform(
            post(BASE + "/publications")
                .header("Idempotency-Key", "draft-gbm-0004")
                .contentType(MediaType.APPLICATION_JSON)
                .content(DRAFT)
                .with(as("ROLE_ADMIN", "RATEBOOK_WRITE")))
        .andExpect(status().is(422))
        .andExpect(jsonPath("$.errors[0]").value("feeRules[0].rate fuera de rango"));
  }

  private static RequestPostProcessor as(String... authorities) {
    return user("admin@example.com")
        .authorities(Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toList());
  }
}
