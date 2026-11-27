package com.mx.cryptomonitor.marketdata.infrastructure.inbound.rest.problem;

import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

import com.mx.cryptomonitor.marketdata.application.port.out.CalendarAuditPort;
import com.mx.cryptomonitor.marketdata.domain.exception.CalendarApprovalRequiredException;
import com.mx.cryptomonitor.marketdata.domain.exception.CalendarPublicationNotFoundException;
import com.mx.cryptomonitor.marketdata.domain.exception.CalendarPublicationStateException;
import com.mx.cryptomonitor.marketdata.domain.exception.CalendarPublicationValidationException;
import com.mx.cryptomonitor.marketdata.domain.exception.CalendarVersionMismatchException;
import com.mx.cryptomonitor.marketdata.domain.exception.TooManyCalendarAdminRequestsException;
import com.mx.cryptomonitor.marketdata.infrastructure.inbound.rest.MarketCalendarAdminController;
import com.mx.cryptomonitor.shared.infrastructure.problem.ApiProblemDetailsFactory;
import com.mx.cryptomonitor.user.application.port.in.CurrentUserPort;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;

/**
 * Errores de la administración del calendario en RFC 9457 (ADR-0043 D5). Los rechazos de negocio
 * (validación, estado, versión, aprobador) quedan en la auditoría como best-effort; el 401/403 por
 * permisos lo resuelven {@code JwtAuthenticationEntryPoint} y {@code CustomAccessDeniedHandler}.
 */
@RestControllerAdvice(assignableTypes = MarketCalendarAdminController.class)
@RequiredArgsConstructor
public class MarketCalendarAdminExceptionHandler {

  // Opcionales: los slices @WebMvcTest cargan todos los @RestControllerAdvice, y con dependencias
  // obligatorias este handler rompería el contexto de cualquier slice que no las declare.
  private final ObjectProvider<CalendarAuditPort> audit;
  private final ObjectProvider<CurrentUserPort> currentUser;

  @ExceptionHandler(CalendarPublicationValidationException.class)
  public ResponseEntity<ProblemDetail> invalid(
      CalendarPublicationValidationException ex,
      HttpServletRequest request,
      Authentication authentication) {
    rejected(authentication, request, "validación: " + String.join("; ", ex.getErrors()));
    return problem(
        HttpStatus.valueOf(422),
        "calendar-invalid",
        "Calendario inválido",
        ex.getMessage(),
        request,
        "MARKET_CALENDAR_INVALID",
        ex.getErrors());
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<ProblemDetail> invalidBody(
      MethodArgumentNotValidException ex, HttpServletRequest request) {
    List<String> errors =
        ex.getBindingResult().getFieldErrors().stream()
            .map(e -> e.getField() + ": " + e.getDefaultMessage())
            .toList();
    return problem(
        HttpStatus.BAD_REQUEST,
        "validation-error",
        "Solicitud inválida",
        "El cuerpo no cumple el contrato",
        request,
        "MARKET_CALENDAR_BAD_REQUEST",
        errors);
  }

  @ExceptionHandler(CalendarPublicationNotFoundException.class)
  public ResponseEntity<ProblemDetail> notFound(
      CalendarPublicationNotFoundException ex, HttpServletRequest request) {
    return problem(
        HttpStatus.NOT_FOUND,
        "not-found",
        "No encontrado",
        ex.getMessage(),
        request,
        "MARKET_CALENDAR_NOT_FOUND",
        null);
  }

  @ExceptionHandler({
    CalendarPublicationStateException.class,
    DataIntegrityViolationException.class,
    ObjectOptimisticLockingFailureException.class
  })
  public ResponseEntity<ProblemDetail> conflict(
      RuntimeException ex, HttpServletRequest request, Authentication authentication) {
    // Las excepciones de la base no se exponen: pueden traer nombres de tablas o valores.
    String detail =
        ex instanceof CalendarPublicationStateException
            ? ex.getMessage()
            : "Otra operación cambió el calendario al mismo tiempo; vuelve a leerlo e intenta de nuevo";
    rejected(authentication, request, "conflicto: " + detail);
    return problem(
        HttpStatus.CONFLICT,
        "conflict",
        "Conflicto",
        detail,
        request,
        "MARKET_CALENDAR_CONFLICT",
        null);
  }

  @ExceptionHandler(CalendarVersionMismatchException.class)
  public ResponseEntity<ProblemDetail> stale(
      CalendarVersionMismatchException ex,
      HttpServletRequest request,
      Authentication authentication) {
    rejected(authentication, request, "versión desactualizada");
    ProblemDetail body =
        ApiProblemDetailsFactory.create(
            HttpStatus.PRECONDITION_FAILED,
            "precondition-failed",
            "Versión desactualizada",
            ex.getMessage(),
            request,
            "MARKET_CALENDAR_STALE_VERSION",
            null);
    return ResponseEntity.status(HttpStatus.PRECONDITION_FAILED)
        .contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON)
        .eTag("\"" + ex.getCurrentVersion() + "\"")
        .body(body);
  }

  @ExceptionHandler(CalendarApprovalRequiredException.class)
  public ResponseEntity<ProblemDetail> secondApprover(
      CalendarApprovalRequiredException ex,
      HttpServletRequest request,
      Authentication authentication) {
    rejected(authentication, request, "cuatro ojos: el autor intentó publicar su propio borrador");
    return problem(
        HttpStatus.FORBIDDEN,
        "forbidden",
        "Se requiere otro administrador",
        ex.getMessage(),
        request,
        "MARKET_CALENDAR_SECOND_APPROVER_REQUIRED",
        null);
  }

  @ExceptionHandler(TooManyCalendarAdminRequestsException.class)
  public ResponseEntity<ProblemDetail> rateLimited(
      TooManyCalendarAdminRequestsException ex, HttpServletRequest request) {
    ProblemDetail body =
        ApiProblemDetailsFactory.create(
            HttpStatus.TOO_MANY_REQUESTS,
            "rate-limited",
            "Too Many Requests",
            "Demasiadas operaciones de administración del calendario; intenta más tarde.",
            request,
            "MARKET_CALENDAR_RATE_LIMIT_EXCEEDED",
            null);
    return ApiProblemDetailsFactory.toRateLimitedResponse(body, ex.getRetryAfterSeconds());
  }

  @ExceptionHandler({
    ResponseStatusException.class,
    MissingRequestHeaderException.class,
    MethodArgumentTypeMismatchException.class
  })
  public ResponseEntity<ProblemDetail> badRequest(Exception ex, HttpServletRequest request) {
    HttpStatusCode status = HttpStatus.BAD_REQUEST;
    String detail;
    if (ex instanceof ResponseStatusException rse) {
      status = rse.getStatusCode();
      detail = rse.getReason();
    } else if (ex instanceof MissingRequestHeaderException missing) {
      detail = "Falta el header " + missing.getHeaderName();
    } else {
      detail = "Mercado o identificador inválido";
    }
    return problem(
        HttpStatus.valueOf(status.value()),
        "bad-request",
        "Solicitud inválida",
        detail,
        request,
        "MARKET_CALENDAR_BAD_REQUEST",
        null);
  }

  private void rejected(Authentication authentication, HttpServletRequest request, String why) {
    try {
      CalendarAuditPort auditPort = audit.getIfAvailable();
      CurrentUserPort users = currentUser.getIfAvailable();
      if (auditPort == null) {
        return;
      }
      auditPort.record(
          CalendarAuditPort.Action.ACTION_FAILED,
          authentication == null || users == null ? null : users.resolveUserId(authentication),
          request.getMethod() + " " + request.getRequestURI() + " rechazado por " + why);
    } catch (RuntimeException ignored) {
      // La auditoría de un rechazo es best-effort: nunca cambia la respuesta al cliente.
    }
  }

  private static ResponseEntity<ProblemDetail> problem(
      HttpStatus status,
      String type,
      String title,
      String detail,
      HttpServletRequest request,
      String code,
      List<String> errors) {
    return ApiProblemDetailsFactory.toProblemResponse(
        ApiProblemDetailsFactory.create(status, type, title, detail, request, code, errors));
  }
}
