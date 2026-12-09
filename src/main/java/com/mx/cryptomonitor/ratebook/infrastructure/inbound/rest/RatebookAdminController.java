package com.mx.cryptomonitor.ratebook.infrastructure.inbound.rest;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.mx.cryptomonitor.ratebook.api.RatebookKind;
import com.mx.cryptomonitor.ratebook.application.dto.request.RatebookDraftRequest;
import com.mx.cryptomonitor.ratebook.application.dto.request.RatebookReasonRequest;
import com.mx.cryptomonitor.ratebook.application.dto.response.RatebookCommandResult;
import com.mx.cryptomonitor.ratebook.application.dto.response.RatebookOverviewResponse;
import com.mx.cryptomonitor.ratebook.application.dto.response.RatebookPublicationResponse;
import com.mx.cryptomonitor.ratebook.application.port.in.RatebookAdminUseCase;
import com.mx.cryptomonitor.ratebook.domain.exception.RatebookBadRequestException;
import com.mx.cryptomonitor.ratebook.infrastructure.inbound.rest.security.AdminRatebookRateLimiter;
import com.mx.cryptomonitor.user.application.port.in.CurrentUserPort;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.type.LogicalType;

/**
 * Administración del tarifario (ADR-0047 D3, D5). Doble barrera: la URL exige {@code ROLE_ADMIN} en
 * {@code SecurityConfig} y cada método su permiso {@code RATEBOOK_*}. Las modificaciones exigen
 * {@code If-Match} con la versión leída; las creaciones, {@code Idempotency-Key}.
 *
 * <p>El borrador se lee en modo estricto: un campo desconocido o una tasa enviada como número (y no
 * como texto decimal) es 400.
 */
@RestController
@RequestMapping("/api/v1/admin/ratebook/{kind}/{scope}")
@Tag(name = "Admin · Tarifario", description = "ADR-0047 (ROLE_ADMIN)")
public class RatebookAdminController {

  private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("^[A-Za-z0-9_-]{8,80}$");
  private static final Pattern ETAG = Pattern.compile("^(W/)?\"?(\\d{1,18})\"?$");
  private static final Pattern SCOPE = Pattern.compile("^[A-Z][A-Z0-9_]{1,31}$");

  private final RatebookAdminUseCase ratebook;
  private final CurrentUserPort currentUser;
  private final AdminRatebookRateLimiter rateLimiter;
  private final Validator validator;
  private final ObjectMapper strictMapper;

  public RatebookAdminController(
      RatebookAdminUseCase ratebook,
      CurrentUserPort currentUser,
      AdminRatebookRateLimiter rateLimiter,
      Validator validator,
      ObjectMapper objectMapper) {
    this.ratebook = ratebook;
    this.currentUser = currentUser;
    this.rateLimiter = rateLimiter;
    this.validator = validator;
    this.strictMapper = strict(objectMapper);
  }

  @Operation(
      summary = "Estado de un ámbito",
      description = "Versión vigente, borradores e historial.")
  @PreAuthorize("hasAuthority('RATEBOOK_READ')")
  @GetMapping
  public RatebookOverviewResponse overview(@PathVariable String kind, @PathVariable String scope) {
    return ratebook.overview(kind(kind), scope(scope));
  }

  @Operation(
      summary = "Crear borrador",
      description =
          "Captura la línea de tiempo completa del ámbito. Sin líneas, copia las de la vigente."
              + " Devuelve la vista previa contra la vigente con su impacto. Repetir la misma"
              + " Idempotency-Key devuelve el borrador ya creado (200).")
  @ApiResponses({
    @ApiResponse(responseCode = "201", description = "Borrador creado; ETag con su versión"),
    @ApiResponse(responseCode = "200", description = "Misma Idempotency-Key: borrador existente"),
    @ApiResponse(
        responseCode = "400",
        description = "Contrato: Idempotency-Key, campos, decimales"),
    @ApiResponse(responseCode = "422", description = "Reglas de negocio (D4)"),
    @ApiResponse(responseCode = "429", description = "Demasiadas escrituras")
  })
  @PreAuthorize("hasAuthority('RATEBOOK_WRITE')")
  @PostMapping("/publications")
  public ResponseEntity<RatebookPublicationResponse> createDraft(
      @PathVariable String kind,
      @PathVariable String scope,
      @Parameter(description = "Llave única por intento (8-80: letras, números, - y _)")
          @RequestHeader("Idempotency-Key")
          String idempotencyKey,
      @RequestBody JsonNode body,
      Authentication authentication,
      HttpServletRequest request) {
    rateLimiter.validateOrThrow(request);
    RatebookKind parsedKind = kind(kind);
    String parsedScope = scope(scope);
    RatebookCommandResult<RatebookPublicationResponse> result =
        ratebook.createDraft(
            parsedKind,
            parsedScope,
            readDraft(body).toDraft(),
            currentUser.resolveUserId(authentication),
            idempotencyKey(idempotencyKey));
    RatebookPublicationResponse created = result.body();
    ResponseEntity.BodyBuilder response =
        result.replayed()
            ? ResponseEntity.ok()
            : ResponseEntity.created(
                URI.create(
                    "/api/v1/admin/ratebook/"
                        + parsedKind.path()
                        + "/"
                        + parsedScope
                        + "/publications/"
                        + created.id()));
    return response.eTag(etag(created.rowVersion())).body(created);
  }

  @Operation(summary = "Ver una versión o borrador con su vista previa")
  @PreAuthorize("hasAuthority('RATEBOOK_READ')")
  @GetMapping("/publications/{publicationId}")
  public ResponseEntity<RatebookPublicationResponse> get(
      @PathVariable String kind, @PathVariable String scope, @PathVariable UUID publicationId) {
    RatebookPublicationResponse publication = ratebook.get(kind(kind), scope(scope), publicationId);
    return ResponseEntity.ok().eTag(etag(publication.rowVersion())).body(publication);
  }

  @Operation(summary = "Editar un borrador", description = "Requiere If-Match con el ETag leído.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "Borrador editado"),
    @ApiResponse(responseCode = "409", description = "Ya no es borrador"),
    @ApiResponse(responseCode = "412", description = "Cambió desde que se leyó"),
    @ApiResponse(responseCode = "428", description = "Falta If-Match")
  })
  @PreAuthorize("hasAuthority('RATEBOOK_WRITE')")
  @PutMapping("/publications/{publicationId}")
  public ResponseEntity<RatebookPublicationResponse> reviseDraft(
      @PathVariable String kind,
      @PathVariable String scope,
      @PathVariable UUID publicationId,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
      @RequestBody JsonNode body,
      Authentication authentication,
      HttpServletRequest request) {
    rateLimiter.validateOrThrow(request);
    RatebookPublicationResponse revised =
        ratebook.reviseDraft(
            kind(kind),
            scope(scope),
            publicationId,
            expectedVersion(ifMatch),
            readDraft(body).toDraft(),
            currentUser.resolveUserId(authentication));
    return ResponseEntity.ok().eTag(etag(revised.rowVersion())).body(revised);
  }

  @Operation(
      summary = "Publicar el borrador",
      description =
          "Revalida el borrador contra la vigente de este momento, la reemplaza, deja el evento en"
              + " el outbox y lo audita. Con cuatro ojos activo, quien creó el borrador no puede"
              + " publicarlo.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "Publicado"),
    @ApiResponse(responseCode = "403", description = "Sin permiso o falta segundo aprobador"),
    @ApiResponse(responseCode = "409", description = "Ya no es borrador"),
    @ApiResponse(responseCode = "412", description = "Cambió desde que se leyó"),
    @ApiResponse(responseCode = "422", description = "Ya no cumple las reglas"),
    @ApiResponse(responseCode = "428", description = "Falta If-Match")
  })
  @PreAuthorize("hasAuthority('RATEBOOK_PUBLISH')")
  @PostMapping("/publications/{publicationId}/publish")
  public ResponseEntity<RatebookPublicationResponse> publish(
      @PathVariable String kind,
      @PathVariable String scope,
      @PathVariable UUID publicationId,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
      Authentication authentication,
      HttpServletRequest request) {
    rateLimiter.validateOrThrow(request);
    RatebookPublicationResponse published =
        ratebook.publish(
            kind(kind),
            scope(scope),
            publicationId,
            expectedVersion(ifMatch),
            currentUser.resolveUserId(authentication));
    return ResponseEntity.ok().eTag(etag(published.rowVersion())).body(published);
  }

  @Operation(
      summary = "Retirar la versión vigente",
      description = "Sin reemplazo: el ámbito queda sin tasas publicadas.")
  @PreAuthorize("hasAuthority('RATEBOOK_PUBLISH')")
  @PostMapping("/publications/{publicationId}/withdraw")
  public ResponseEntity<RatebookPublicationResponse> withdraw(
      @PathVariable String kind,
      @PathVariable String scope,
      @PathVariable UUID publicationId,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
      @Valid @RequestBody RatebookReasonRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    rateLimiter.validateOrThrow(request);
    RatebookPublicationResponse withdrawn =
        ratebook.withdraw(
            kind(kind),
            scope(scope),
            publicationId,
            expectedVersion(ifMatch),
            body.reason(),
            currentUser.resolveUserId(authentication));
    return ResponseEntity.ok().eTag(etag(withdrawn.rowVersion())).body(withdrawn);
  }

  @Operation(summary = "Descartar un borrador")
  @PreAuthorize("hasAuthority('RATEBOOK_WRITE')")
  @DeleteMapping("/publications/{publicationId}")
  public ResponseEntity<Void> discard(
      @PathVariable String kind,
      @PathVariable String scope,
      @PathVariable UUID publicationId,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
      Authentication authentication,
      HttpServletRequest request) {
    rateLimiter.validateOrThrow(request);
    ratebook.discardDraft(
        kind(kind),
        scope(scope),
        publicationId,
        expectedVersion(ifMatch),
        currentUser.resolveUserId(authentication));
    return ResponseEntity.noContent().build();
  }

  // ── Contrato de entrada ─────────────────────────────────────────────────────

  private RatebookDraftRequest readDraft(JsonNode body) {
    if (body == null || !body.isObject()) {
      throw new RatebookBadRequestException(List.of("El cuerpo debe ser un objeto JSON"));
    }
    RatebookDraftRequest draft;
    try {
      draft = strictMapper.treeToValue(body, RatebookDraftRequest.class);
    } catch (DatabindException ex) {
      // Solo la ruta del campo: el mensaje de Jackson puede repetir el valor recibido.
      throw new RatebookBadRequestException(
          List.of(path(ex) + ": campo desconocido o de tipo inválido"));
    } catch (JacksonException ex) {
      throw new RatebookBadRequestException(List.of("JSON inválido"));
    }
    List<String> errors = new ArrayList<>();
    for (ConstraintViolation<RatebookDraftRequest> v : validator.validate(draft)) {
      errors.add(v.getPropertyPath() + ": " + v.getMessage());
    }
    if (!errors.isEmpty()) {
      throw new RatebookBadRequestException(errors.stream().sorted().toList());
    }
    return draft;
  }

  private static ObjectMapper strict(ObjectMapper base) {
    // Jackson 3: el mapper es inmutable; se reconstruye una copia estricta solo para este contrato.
    // Tasas, montos y textos solo como texto: un 0.16 numérico podría llegar como 0.1599999.
    return base.rebuild()
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .withCoercionConfig(
            LogicalType.Textual,
            cfg ->
                cfg.setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
        .build();
  }

  private static String path(JacksonException ex) {
    StringBuilder sb = new StringBuilder();
    for (JacksonException.Reference ref : ex.getPath()) {
      if (ref.getPropertyName() != null) {
        if (!sb.isEmpty()) {
          sb.append('.');
        }
        sb.append(ref.getPropertyName());
      } else if (ref.getIndex() >= 0) {
        sb.append('[').append(ref.getIndex()).append(']');
      }
    }
    return sb.isEmpty() ? "cuerpo" : sb.toString();
  }

  private static RatebookKind kind(String raw) {
    return RatebookKind.fromPath(raw)
        .orElseThrow(
            () ->
                new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Tipo de catálogo inválido: tax-rules o broker-fees"));
  }

  private static String scope(String raw) {
    String scope = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
    if (!SCOPE.matcher(scope).matches()) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Ámbito inválido: mayúsculas, números y _ (2 a 32)");
    }
    return scope;
  }

  private static String idempotencyKey(String raw) {
    if (raw == null || !IDEMPOTENCY_KEY.matcher(raw.trim()).matches()) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST,
          "Idempotency-Key debe tener de 8 a 80 caracteres: letras, números, - y _");
    }
    return raw.trim();
  }

  private static long expectedVersion(String ifMatch) {
    if (ifMatch == null || ifMatch.isBlank()) {
      throw new ResponseStatusException(
          HttpStatus.PRECONDITION_REQUIRED, "Falta If-Match con el ETag que leíste");
    }
    var matcher = ETAG.matcher(ifMatch.trim());
    if (!matcher.matches()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "If-Match no es un ETag válido");
    }
    return Long.parseLong(matcher.group(2));
  }

  private static String etag(long version) {
    return "\"" + version + "\"";
  }
}
