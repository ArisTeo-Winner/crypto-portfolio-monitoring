package com.mx.cryptomonitor.slice.webmvc.terminology;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.mx.cryptomonitor.terminology.application.dto.response.ConceptDetailResponse;
import com.mx.cryptomonitor.terminology.application.dto.response.TerminologyBundleResponse;
import com.mx.cryptomonitor.terminology.application.port.in.GetConceptUseCase;
import com.mx.cryptomonitor.terminology.application.port.in.GetTerminologyBundleUseCase;
import com.mx.cryptomonitor.terminology.application.service.TerminologyContextParser;
import com.mx.cryptomonitor.terminology.domain.exception.InvalidTerminologyConceptIdException;
import com.mx.cryptomonitor.terminology.domain.exception.TerminologyConceptNotFoundException;
import com.mx.cryptomonitor.terminology.domain.exception.TerminologyConceptRetiredException;
import com.mx.cryptomonitor.terminology.domain.exception.TooManyTerminologyRequestsException;
import com.mx.cryptomonitor.terminology.infrastructure.inbound.rest.TerminologyController;
import com.mx.cryptomonitor.terminology.infrastructure.inbound.rest.TerminologyEtagCalculator;
import com.mx.cryptomonitor.terminology.infrastructure.inbound.rest.problem.TerminologyExceptionHandler;
import com.mx.cryptomonitor.terminology.infrastructure.inbound.rest.security.TerminologyRateLimiter;
import com.mx.cryptomonitor.user.infrastructure.security.JwtRequestFilter;

/** Contrato HTTP de la terminología (ADR-0049 D4): forma, caché, 304 y errores RFC 9457. */
@WebMvcTest(TerminologyController.class)
@AutoConfigureMockMvc(addFilters = false)
@Import({
  TerminologyExceptionHandler.class,
  TerminologyEtagCalculator.class,
  TerminologyContextParser.class
})
class TerminologyControllerWebMvcTest {

  private static final String URL = "/api/v1/terminology?locale=es&region=MX&domain=portfolio";

  @Autowired private MockMvc mockMvc;
  @MockitoBean private GetTerminologyBundleUseCase bundleUseCase;
  @MockitoBean private GetConceptUseCase conceptUseCase;
  @MockitoBean private TerminologyRateLimiter rateLimiter;
  @MockitoBean private JwtRequestFilter jwtRequestFilter;

  @Test
  @DisplayName("200 con la forma del contrato, ETag fuerte versionado y Cache-Control público")
  void bundleIsServedWithCacheHeaders() throws Exception {
    when(bundleUseCase.bundle(any())).thenReturn(bundle());

    mockMvc
        .perform(get(URL))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.version").value("1.1.0"))
        .andExpect(jsonPath("$.context.locale").value("es"))
        .andExpect(jsonPath("$.context.assetClass").isEmpty())
        .andExpect(jsonPath("$.terms['fin.pnl.unrealized'].label").value("Ganancia no realizada"))
        .andExpect(jsonPath("$.terms['fin.pnl.unrealized'].short").value("No realizada"))
        .andExpect(jsonPath("$.terms['fin.pnl.unrealized'].status").value("approved"))
        .andExpect(jsonPath("$.terms['fin.pnl.unrealized'].replacedBy").isEmpty())
        .andExpect(jsonPath("$.terms['fin.pnl.unrealized'].resolvedFrom.region").isEmpty())
        .andExpect(
            header()
                .string(
                    "ETag",
                    org.hamcrest.Matchers.matchesPattern("^\"tv-1\\.1\\.0-[0-9a-f]{16}\"$")))
        .andExpect(
            header().string("Cache-Control", org.hamcrest.Matchers.containsString("max-age=300")))
        .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("public")))
        .andExpect(
            header()
                .string(
                    "Cache-Control",
                    org.hamcrest.Matchers.containsString("stale-while-revalidate=86400")));
  }

  @Test
  @DisplayName("If-None-Match con el ETag vigente responde 304 sin cuerpo")
  void matchingEtagIsNotModified() throws Exception {
    when(bundleUseCase.bundle(any())).thenReturn(bundle());
    MvcResult first = mockMvc.perform(get(URL)).andExpect(status().isOk()).andReturn();
    String etag = first.getResponse().getHeader("ETag");

    MvcResult second =
        mockMvc
            .perform(get(URL).header("If-None-Match", etag))
            .andExpect(status().isNotModified())
            .andExpect(header().string("ETag", etag))
            .andReturn();

    assertThat(second.getResponse().getContentAsByteArray()).isEmpty();
  }

  @Test
  @DisplayName("Dos respuestas de la misma versión y contexto son idénticas")
  void responsesAreDeterministic() throws Exception {
    when(bundleUseCase.bundle(any())).thenReturn(bundle());

    String a = mockMvc.perform(get(URL)).andReturn().getResponse().getContentAsString();
    String b = mockMvc.perform(get(URL)).andReturn().getResponse().getContentAsString();

    assertThat(a).isEqualTo(b);
  }

  @Test
  @DisplayName("Un parámetro desconocido es 400 RFC 9457 con errorCode y traceId, sin paquete")
  void unknownParameterIsProblem() throws Exception {
    mockMvc
        .perform(get(URL + "&lang=es"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.errorCode").value("TERMINOLOGY_INVALID_CONTEXT"))
        .andExpect(jsonPath("$.traceId").isNotEmpty())
        .andExpect(jsonPath("$.errors[0]").value("Parámetro no permitido: lang"));
    verifyNoInteractions(bundleUseCase);
  }

  @Test
  void invalidLocaleIsProblem() throws Exception {
    mockMvc
        .perform(get("/api/v1/terminology?locale=es-MX&domain=portfolio"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errorCode").value("TERMINOLOGY_INVALID_CONTEXT"));
  }

  @Test
  void conceptDetailIsServed() throws Exception {
    when(conceptUseCase.concept("fin.pnl.unrealized"))
        .thenReturn(
            new ConceptDetailResponse(
                "fin.pnl.unrealized",
                "approved",
                "1.0.0",
                null,
                new ConceptDetailResponse.Computation(
                    "Valor actual menos costo", List.of("summary.unrealizedPnl"), false),
                List.of("fin.pnl.allTime"),
                List.of(),
                List.of()));

    mockMvc
        .perform(get("/api/v1/terminology/concepts/fin.pnl.unrealized"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value("fin.pnl.unrealized"))
        .andExpect(jsonPath("$.computation.sourceFields[0]").value("summary.unrealizedPnl"))
        .andExpect(jsonPath("$.replacedBy").isEmpty())
        .andExpect(header().string("ETag", org.hamcrest.Matchers.startsWith("\"tc-1.0.0-")));
  }

  @Test
  void unknownConceptIs404() throws Exception {
    when(conceptUseCase.concept("fin.nope")).thenThrow(new TerminologyConceptNotFoundException());

    mockMvc
        .perform(get("/api/v1/terminology/concepts/fin.nope"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.errorCode").value("TERMINOLOGY_CONCEPT_NOT_FOUND"));
  }

  @Test
  void malformedConceptIdIs400() throws Exception {
    when(conceptUseCase.concept("FIN.nope")).thenThrow(new InvalidTerminologyConceptIdException());

    mockMvc
        .perform(get("/api/v1/terminology/concepts/FIN.nope"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.errorCode").value("TERMINOLOGY_INVALID_CONCEPT_ID"));
  }

  @Test
  @DisplayName("Una falla inesperada es 500 genérico: el cuerpo no filtra mensaje, clase ni SQL")
  void unexpectedFailureIsGenericProblem() throws Exception {
    when(bundleUseCase.bundle(any()))
        .thenThrow(new IllegalStateException("SELECT secreto FROM terminology.concept"));

    String body =
        mockMvc
            .perform(get(URL))
            .andExpect(status().isInternalServerError())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.errorCode").value("TERMINOLOGY_INTERNAL_ERROR"))
            .andExpect(jsonPath("$.traceId").isNotEmpty())
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertThat(body).doesNotContain("secreto", "SELECT", "IllegalStateException", "at com.");
  }

  @Test
  void retiredConceptIs410WithReplacement() throws Exception {
    when(conceptUseCase.concept("fin.cryptoWallet"))
        .thenThrow(new TerminologyConceptRetiredException("fin.portfolio"));

    mockMvc
        .perform(get("/api/v1/terminology/concepts/fin.cryptoWallet"))
        .andExpect(status().isGone())
        .andExpect(jsonPath("$.errorCode").value("TERMINOLOGY_CONCEPT_RETIRED"))
        .andExpect(jsonPath("$.replacedBy").value("fin.portfolio"));
  }

  @Test
  void rateLimitedIs429WithRetryAfter() throws Exception {
    doThrow(new TooManyTerminologyRequestsException(30)).when(rateLimiter).validateOrThrow(any());

    mockMvc
        .perform(get(URL))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string("Retry-After", "30"))
        .andExpect(jsonPath("$.errorCode").value("TERMINOLOGY_RATE_LIMIT_EXCEEDED"));
  }

  private static TerminologyBundleResponse bundle() {
    return new TerminologyBundleResponse(
        "1.1.0",
        new TerminologyBundleResponse.Context("es", "MX", "portfolio", null, "default"),
        Map.of(
            "fin.pnl.unrealized",
            new TerminologyBundleResponse.Term(
                "Ganancia no realizada",
                "No realizada",
                "Diferencia entre el valor actual de lo que tienes y lo que pagaste por ello.",
                "1.0.0",
                "approved",
                null,
                new TerminologyBundleResponse.ResolvedFrom("es", null, null, null)),
            "fin.invested.cumulative",
            new TerminologyBundleResponse.Term(
                "Total invertido",
                "Invertido",
                "Suma de lo que pagaste en todas tus compras.",
                "1.0.0",
                "approved",
                null,
                new TerminologyBundleResponse.ResolvedFrom("es", null, null, null))));
  }
}
