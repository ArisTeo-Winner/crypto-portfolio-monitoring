package com.mx.cryptomonitor.terminology.infrastructure.inbound.rest;

import java.time.Duration;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.mx.cryptomonitor.terminology.application.dto.response.ConceptDetailResponse;
import com.mx.cryptomonitor.terminology.application.dto.response.TerminologyBundleResponse;
import com.mx.cryptomonitor.terminology.application.port.in.GetConceptUseCase;
import com.mx.cryptomonitor.terminology.application.port.in.GetTerminologyBundleUseCase;
import com.mx.cryptomonitor.terminology.application.service.TerminologyContextParser;
import com.mx.cryptomonitor.terminology.domain.model.TermContext;
import com.mx.cryptomonitor.terminology.infrastructure.inbound.rest.security.TerminologyRateLimiter;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;

/**
 * Terminología financiera (ADR-0049 D4). Público y sin datos del usuario; lo consume el BFF, nunca
 * el navegador. Con {@code If-None-Match} vigente, Spring responde 304 sin cuerpo a partir del ETag
 * de la respuesta.
 *
 * <p>Contrato revisable: {@code docs/contracts/terminology/terminology.v1.openapi.yaml}. Los
 * parámetros se declaran a mano porque el método los lee de {@link HttpServletRequest} para poder
 * rechazar los desconocidos (FDR-01).
 */
@Tag(name = "Terminology", description = "Términos financieros gobernados (Terminology Service)")
@RestController
@RequestMapping("/api/v1/terminology")
@RequiredArgsConstructor
public class TerminologyController {

  private static final CacheControl CACHE =
      CacheControl.maxAge(Duration.ofMinutes(5))
          .cachePublic()
          .staleWhileRevalidate(Duration.ofDays(1));

  private final GetTerminologyBundleUseCase bundleUseCase;
  private final GetConceptUseCase conceptUseCase;
  private final TerminologyContextParser contextParser;
  private final TerminologyRateLimiter rateLimiter;
  private final TerminologyEtagCalculator etags;

  @Operation(
      operationId = "getTerminologyBundle",
      summary = "Paquete de términos resueltos para un contexto",
      description =
          "Conceptos approved o deprecated resueltos para el contexto y ordenados por ID; los draft"
              + " no aparecen y terms puede venir vacío. Un parámetro desconocido, repetido o"
              + " inválido responde 400.")
  @Parameters({
    @Parameter(
        name = "locale",
        in = ParameterIn.QUERY,
        required = true,
        description = "Idioma; la región va aparte, nunca es-MX",
        schema =
            @Schema(
                type = "string",
                allowableValues = {"es", "en"})),
    @Parameter(
        name = "domain",
        in = ParameterIn.QUERY,
        required = true,
        schema =
            @Schema(
                type = "string",
                allowableValues = {"portfolio", "transactions", "reporting"})),
    @Parameter(
        name = "region",
        in = ParameterIn.QUERY,
        description = "ISO-3166 alfa-2 en mayúsculas",
        example = "MX",
        schema = @Schema(type = "string", pattern = "^[A-Z]{2}$")),
    @Parameter(
        name = "assetClass",
        in = ParameterIn.QUERY,
        schema =
            @Schema(
                type = "string",
                allowableValues = {"crypto", "equity", "etf", "fixedIncome"})),
    @Parameter(
        name = "level",
        in = ParameterIn.QUERY,
        description = "En v1 solo default",
        schema =
            @Schema(
                type = "string",
                allowableValues = {"default"},
                defaultValue = "default")),
    @Parameter(name = "If-None-Match", in = ParameterIn.HEADER, schema = @Schema(type = "string"))
  })
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "Paquete de términos del contexto",
        headers = {
          @Header(name = "ETag", description = "\"tv-{version}-{hash}\""),
          @Header(
              name = "Cache-Control",
              description = "max-age=300, public, stale-while-revalidate=86400")
        }),
    @ApiResponse(
        responseCode = "304",
        description = "ETag vigente; sin cuerpo",
        content = @Content),
    @ApiResponse(
        responseCode = "400",
        description = "TERMINOLOGY_INVALID_CONTEXT",
        content = @Content(mediaType = "application/problem+json")),
    @ApiResponse(
        responseCode = "429",
        description = "TERMINOLOGY_RATE_LIMIT_EXCEEDED",
        content = @Content(mediaType = "application/problem+json")),
    @ApiResponse(
        responseCode = "503",
        description = "TERMINOLOGY_UNAVAILABLE",
        content = @Content(mediaType = "application/problem+json")),
    @ApiResponse(
        responseCode = "500",
        description = "TERMINOLOGY_INTERNAL_ERROR",
        content = @Content(mediaType = "application/problem+json"))
  })
  @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<TerminologyBundleResponse> bundle(HttpServletRequest request) {
    rateLimiter.validateOrThrow(request);
    TermContext context = contextParser.parse(request.getParameterMap());
    TerminologyBundleResponse body = bundleUseCase.bundle(context);
    return ResponseEntity.ok()
        .eTag(etags.of("tv", body.version(), body))
        .cacheControl(CACHE)
        .body(body);
  }

  @Operation(
      operationId = "getTerminologyConcept",
      summary = "Concepto completo por ID",
      description =
          "Para herramientas, pruebas de contrato y Tolgee; incluye borradores con su status.")
  @Parameter(name = "If-None-Match", in = ParameterIn.HEADER, schema = @Schema(type = "string"))
  @ApiResponses({
    @ApiResponse(
        responseCode = "200",
        description = "Concepto completo",
        headers = @Header(name = "ETag", description = "\"tc-{conceptVersion}-{hash}\"")),
    @ApiResponse(
        responseCode = "304",
        description = "ETag vigente; sin cuerpo",
        content = @Content),
    @ApiResponse(
        responseCode = "400",
        description = "TERMINOLOGY_INVALID_CONCEPT_ID",
        content = @Content(mediaType = "application/problem+json")),
    @ApiResponse(
        responseCode = "404",
        description = "TERMINOLOGY_CONCEPT_NOT_FOUND",
        content = @Content(mediaType = "application/problem+json")),
    @ApiResponse(
        responseCode = "410",
        description = "TERMINOLOGY_CONCEPT_RETIRED, con replacedBy",
        content = @Content(mediaType = "application/problem+json")),
    @ApiResponse(
        responseCode = "429",
        description = "TERMINOLOGY_RATE_LIMIT_EXCEEDED",
        content = @Content(mediaType = "application/problem+json")),
    @ApiResponse(
        responseCode = "503",
        description = "TERMINOLOGY_UNAVAILABLE",
        content = @Content(mediaType = "application/problem+json")),
    @ApiResponse(
        responseCode = "500",
        description = "TERMINOLOGY_INTERNAL_ERROR",
        content = @Content(mediaType = "application/problem+json"))
  })
  @GetMapping(value = "/concepts/{conceptId}", produces = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<ConceptDetailResponse> concept(
      @Parameter(
              description = "ID estable del concepto",
              example = "fin.pnl.unrealized",
              schema =
                  @Schema(type = "string", pattern = "^fin(\\.[a-z][A-Za-z]*)+$", maxLength = 100))
          @PathVariable
          String conceptId,
      HttpServletRequest request) {
    rateLimiter.validateOrThrow(request);
    ConceptDetailResponse body = conceptUseCase.concept(conceptId);
    return ResponseEntity.ok()
        .eTag(etags.of("tc", body.conceptVersion(), body))
        .cacheControl(CACHE)
        .body(body);
  }
}
