package com.mx.cryptomonitor.marketdata.infrastructure.inbound.rest;

import java.net.URI;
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

import com.mx.cryptomonitor.marketdata.application.dto.request.CalendarOverrideRequest;
import com.mx.cryptomonitor.marketdata.application.dto.request.CalendarReasonRequest;
import com.mx.cryptomonitor.marketdata.application.dto.request.OfficialCalendarDraftRequest;
import com.mx.cryptomonitor.marketdata.application.dto.response.CalendarCommandResult;
import com.mx.cryptomonitor.marketdata.application.dto.response.CalendarOverrideResponse;
import com.mx.cryptomonitor.marketdata.application.dto.response.CalendarYearStatusResponse;
import com.mx.cryptomonitor.marketdata.application.dto.response.OfficialCalendarPublicationResponse;
import com.mx.cryptomonitor.marketdata.application.port.in.CalendarOverrideUseCase;
import com.mx.cryptomonitor.marketdata.application.port.in.OfficialCalendarUseCase;
import com.mx.cryptomonitor.marketdata.domain.model.Market;
import com.mx.cryptomonitor.marketdata.infrastructure.inbound.rest.security.AdminCalendarRateLimiter;
import com.mx.cryptomonitor.user.application.port.in.CurrentUserPort;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * Administración del calendario de mercado (ADR-0043): publicación versionada del calendario
 * oficial y ajustes de un día. Doble barrera: la URL exige {@code ROLE_ADMIN} en {@code
 * SecurityConfig} y cada método su permiso. Las modificaciones exigen {@code If-Match} con la
 * versión leída; las creaciones, {@code Idempotency-Key}.
 */
@RestController
@RequestMapping("/api/v1/admin/market-calendars/{market}")
@RequiredArgsConstructor
@Tag(name = "Admin · Calendario de mercado", description = "ADR-0043 (ROLE_ADMIN)")
public class MarketCalendarAdminController {

  private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("^[A-Za-z0-9_-]{8,80}$");
  private static final Pattern ETAG = Pattern.compile("^(W/)?\"?(\\d{1,18})\"?$");

  private final OfficialCalendarUseCase calendars;
  private final CalendarOverrideUseCase overrides;
  private final CurrentUserPort currentUser;
  private final AdminCalendarRateLimiter rateLimiter;

  @Operation(
      summary = "Estado del calendario de un año",
      description =
          "Días aplicados con su estado y fuentes, desacuerdos entre fuentes, qué revisó cada"
              + " fuente, publicación oficial vigente y ajustes activos.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "Estado del año"),
    @ApiResponse(responseCode = "403", description = "Sin MARKET_CALENDAR_READ")
  })
  @PreAuthorize("hasAuthority('MARKET_CALENDAR_READ')")
  @GetMapping("/years/{year}")
  public CalendarYearStatusResponse yearStatus(
      @PathVariable Market market, @PathVariable int year) {
    return calendars.yearStatus(market, year);
  }

  @Operation(
      summary = "Crear borrador del calendario oficial",
      description =
          "Captura la lista completa del año tal como la publica la bolsa. Devuelve la vista"
              + " previa contra el calendario vigente y contra las fuentes automáticas. Repetir"
              + " la misma Idempotency-Key devuelve el borrador ya creado (200).")
  @ApiResponses({
    @ApiResponse(responseCode = "201", description = "Borrador creado; ETag con su versión"),
    @ApiResponse(responseCode = "200", description = "Misma Idempotency-Key: borrador existente"),
    @ApiResponse(responseCode = "400", description = "Falta Idempotency-Key o JSON inválido"),
    @ApiResponse(responseCode = "422", description = "La captura no cumple las reglas"),
    @ApiResponse(responseCode = "429", description = "Demasiadas escrituras")
  })
  @PreAuthorize("hasAuthority('MARKET_CALENDAR_WRITE')")
  @PostMapping("/years/{year}/publications")
  public ResponseEntity<OfficialCalendarPublicationResponse> createDraft(
      @PathVariable Market market,
      @PathVariable int year,
      @Parameter(description = "Llave única por intento (8-80 caracteres: letras, números, - y _)")
          @RequestHeader("Idempotency-Key")
          String idempotencyKey,
      @Valid @RequestBody OfficialCalendarDraftRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    rateLimiter.validateOrThrow(request);
    CalendarCommandResult<OfficialCalendarPublicationResponse> result =
        calendars.createDraft(
            market,
            year,
            body.toDraft(),
            currentUser.resolveUserId(authentication),
            idempotencyKey(idempotencyKey));
    OfficialCalendarPublicationResponse created = result.body();
    ResponseEntity.BodyBuilder response =
        result.replayed()
            ? ResponseEntity.ok()
            : ResponseEntity.created(
                URI.create(
                    "/api/v1/admin/market-calendars/" + market + "/publications/" + created.id()));
    return response.eTag(etag(created.rowVersion())).body(created);
  }

  @Operation(summary = "Ver una publicación o borrador con su vista previa")
  @PreAuthorize("hasAuthority('MARKET_CALENDAR_READ')")
  @GetMapping("/publications/{publicationId}")
  public ResponseEntity<OfficialCalendarPublicationResponse> get(
      @PathVariable Market market, @PathVariable UUID publicationId) {
    OfficialCalendarPublicationResponse publication = calendars.get(market, publicationId);
    return ResponseEntity.ok().eTag(etag(publication.rowVersion())).body(publication);
  }

  @Operation(summary = "Editar un borrador", description = "Requiere If-Match con el ETag leído.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "Borrador editado"),
    @ApiResponse(responseCode = "409", description = "Ya no es borrador"),
    @ApiResponse(responseCode = "412", description = "Cambió desde que se leyó"),
    @ApiResponse(responseCode = "428", description = "Falta If-Match")
  })
  @PreAuthorize("hasAuthority('MARKET_CALENDAR_WRITE')")
  @PutMapping("/publications/{publicationId}")
  public ResponseEntity<OfficialCalendarPublicationResponse> reviseDraft(
      @PathVariable Market market,
      @PathVariable UUID publicationId,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
      @Valid @RequestBody OfficialCalendarDraftRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    rateLimiter.validateOrThrow(request);
    OfficialCalendarPublicationResponse revised =
        calendars.reviseDraft(
            market,
            publicationId,
            expectedVersion(ifMatch),
            body.toDraft(),
            currentUser.resolveUserId(authentication));
    return ResponseEntity.ok().eTag(etag(revised.rowVersion())).body(revised);
  }

  @Operation(
      summary = "Publicar el borrador",
      description =
          "Aplica el calendario oficial del año: reemplaza la versión vigente, concilia el año y"
              + " lo audita. Con cuatro ojos activo, quien creó el borrador no puede publicarlo.")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "Publicado"),
    @ApiResponse(responseCode = "403", description = "Sin permiso o falta segundo aprobador"),
    @ApiResponse(responseCode = "409", description = "Ya no es borrador"),
    @ApiResponse(responseCode = "412", description = "Cambió desde que se leyó"),
    @ApiResponse(responseCode = "428", description = "Falta If-Match")
  })
  @PreAuthorize("hasAuthority('MARKET_CALENDAR_PUBLISH')")
  @PostMapping("/publications/{publicationId}/publish")
  public ResponseEntity<OfficialCalendarPublicationResponse> publish(
      @PathVariable Market market,
      @PathVariable UUID publicationId,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
      Authentication authentication,
      HttpServletRequest request) {
    rateLimiter.validateOrThrow(request);
    OfficialCalendarPublicationResponse published =
        calendars.publish(
            market,
            publicationId,
            expectedVersion(ifMatch),
            currentUser.resolveUserId(authentication));
    return ResponseEntity.ok().eTag(etag(published.rowVersion())).body(published);
  }

  @Operation(
      summary = "Retirar la publicación vigente",
      description = "Sin reemplazo: el año vuelve a decidirse por las fuentes automáticas.")
  @PreAuthorize("hasAuthority('MARKET_CALENDAR_PUBLISH')")
  @PostMapping("/publications/{publicationId}/withdraw")
  public ResponseEntity<OfficialCalendarPublicationResponse> withdraw(
      @PathVariable Market market,
      @PathVariable UUID publicationId,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
      @Valid @RequestBody CalendarReasonRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    rateLimiter.validateOrThrow(request);
    OfficialCalendarPublicationResponse withdrawn =
        calendars.withdraw(
            market,
            publicationId,
            expectedVersion(ifMatch),
            body.reason(),
            currentUser.resolveUserId(authentication));
    return ResponseEntity.ok().eTag(etag(withdrawn.rowVersion())).body(withdrawn);
  }

  @Operation(summary = "Descartar un borrador")
  @PreAuthorize("hasAuthority('MARKET_CALENDAR_WRITE')")
  @DeleteMapping("/publications/{publicationId}")
  public ResponseEntity<Void> discard(
      @PathVariable Market market,
      @PathVariable UUID publicationId,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
      Authentication authentication,
      HttpServletRequest request) {
    rateLimiter.validateOrThrow(request);
    calendars.discardDraft(
        market, publicationId, expectedVersion(ifMatch), currentUser.resolveUserId(authentication));
    return ResponseEntity.noContent().build();
  }

  @Operation(
      summary = "Registrar un ajuste de un día",
      description =
          "Cierre extraordinario o corrección de un falso festivo, con el comunicado de la bolsa"
              + " como evidencia. Gana sobre cualquier otra fuente.")
  @ApiResponses({
    @ApiResponse(responseCode = "201", description = "Ajuste registrado"),
    @ApiResponse(responseCode = "200", description = "Misma Idempotency-Key: ajuste existente"),
    @ApiResponse(responseCode = "409", description = "Ya hay un ajuste activo ese día"),
    @ApiResponse(responseCode = "422", description = "El ajuste no cumple las reglas")
  })
  @PreAuthorize("hasAuthority('MARKET_CALENDAR_PUBLISH')")
  @PostMapping("/overrides")
  public ResponseEntity<CalendarOverrideResponse> createOverride(
      @PathVariable Market market,
      @RequestHeader("Idempotency-Key") String idempotencyKey,
      @Valid @RequestBody CalendarOverrideRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    rateLimiter.validateOrThrow(request);
    CalendarCommandResult<CalendarOverrideResponse> result =
        overrides.create(
            market,
            body.date(),
            body.verdict(),
            body.earlyClose(),
            body.reason(),
            body.evidenceUrl(),
            currentUser.resolveUserId(authentication),
            idempotencyKey(idempotencyKey));
    CalendarOverrideResponse created = result.body();
    return (result.replayed() ? ResponseEntity.ok() : ResponseEntity.status(HttpStatus.CREATED))
        .eTag(etag(created.rowVersion()))
        .body(created);
  }

  @Operation(summary = "Revocar un ajuste de un día", description = "Requiere If-Match.")
  @PreAuthorize("hasAuthority('MARKET_CALENDAR_PUBLISH')")
  @PostMapping("/overrides/{overrideId}/revoke")
  public ResponseEntity<CalendarOverrideResponse> revokeOverride(
      @PathVariable Market market,
      @PathVariable UUID overrideId,
      @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) String ifMatch,
      @Valid @RequestBody CalendarReasonRequest body,
      Authentication authentication,
      HttpServletRequest request) {
    rateLimiter.validateOrThrow(request);
    CalendarOverrideResponse revoked =
        overrides.revoke(
            market,
            overrideId,
            expectedVersion(ifMatch),
            body.reason(),
            currentUser.resolveUserId(authentication));
    return ResponseEntity.ok().eTag(etag(revoked.rowVersion())).body(revoked);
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
