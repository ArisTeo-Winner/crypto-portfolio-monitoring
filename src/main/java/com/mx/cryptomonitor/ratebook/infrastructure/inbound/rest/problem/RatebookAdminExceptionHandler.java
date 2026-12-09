package com.mx.cryptomonitor.ratebook.infrastructure.inbound.rest.problem;

import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

import com.mx.cryptomonitor.ratebook.application.port.out.RatebookAuditPort;
import com.mx.cryptomonitor.ratebook.domain.exception.RatebookApprovalRequiredException;
import com.mx.cryptomonitor.ratebook.domain.exception.RatebookBadRequestException;
import com.mx.cryptomonitor.ratebook.domain.exception.RatebookNotFoundException;
import com.mx.cryptomonitor.ratebook.domain.exception.RatebookStateException;
import com.mx.cryptomonitor.ratebook.domain.exception.RatebookValidationException;
import com.mx.cryptomonitor.ratebook.domain.exception.RatebookVersionMismatchException;
import com.mx.cryptomonitor.ratebook.domain.exception.TooManyRatebookAdminRequestsException;
import com.mx.cryptomonitor.ratebook.infrastructure.inbound.rest.RatebookAdminController;
import com.mx.cryptomonitor.shared.infrastructure.problem.ApiProblemDetailsFactory;
import com.mx.cryptomonitor.user.application.port.in.CurrentUserPort;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;

/**
 * Errores de la administración del tarifario en RFC 9457 (ADR-0047 D5). Los rechazos de negocio
 * quedan en la auditoría como best-effort; el 401/403 por permisos lo resuelven {@code
 * JwtAuthenticationEntryPoint} y {@code CustomAccessDeniedHandler}.
 */
@RestControllerAdvice(assignableTypes = RatebookAdminController.class)
@RequiredArgsConstructor
public class RatebookAdminExceptionHandler {

  // Opcionales: los slices @WebMvcTest cargan todos los @RestControllerAdvice.
  private final ObjectProvider<RatebookAuditPort> audit;
  private final ObjectProvider<CurrentUserPort> currentUser;

  @ExceptionHandler(RatebookValidationException.class)
  public ResponseEntity<ProblemDetail> invalid(
      RatebookValidationException ex, HttpServletRequest request, Authentication authentication) {
    rejected(authentication, request, "validación: " + ex.getErrors().size() + " violaciones");
    return problem(
        HttpStatus.valueOf(422),
        "ratebook-invalid",
        "Tarifario inválido",
        ex.getMessage(),
        request,
        "RATEBOOK_INVALID",
        ex.getErrors());
  }

  @ExceptionHandler(RatebookBadRequestException.class)
  public ResponseEntity<ProblemDetail> badContract(
      RatebookBadRequestException ex, HttpServletRequest request) {
    return problem(
        HttpStatus.BAD_REQUEST,
        "validation-error",
        "Solicitud inválida",
        ex.getMessage(),
        request,
        "RATEBOOK_BAD_REQUEST",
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
        "RATEBOOK_BAD_REQUEST",
        errors);
  }

  @ExceptionHandler(RatebookNotFoundException.class)
  public ResponseEntity<ProblemDetail> notFound(
      RatebookNotFoundException ex, HttpServletRequest request) {
    return problem(
        HttpStatus.NOT_FOUND,
        "not-found",
        "No encontrado",
        ex.getMessage(),
        request,
        "RATEBOOK_NOT_FOUND",
        null);
  }

  @ExceptionHandler({
    RatebookStateException.class,
    DataIntegrityViolationException.class,
    ObjectOptimisticLockingFailureException.class
  })
  public ResponseEntity<ProblemDetail> conflict(
      RuntimeException ex, HttpServletRequest request, Authentication authentication) {
    // Las excepciones de la base no se exponen: pueden traer nombres de tablas o valores.
    String detail =
        ex instanceof RatebookStateException
            ? ex.getMessage()
            : "Otra operación cambió el tarifario al mismo tiempo; vuelve a leerlo e intenta de nuevo";
    rejected(authentication, request, "conflicto: " + detail);
    return problem(
        HttpStatus.CONFLICT, "conflict", "Conflicto", detail, request, "RATEBOOK_CONFLICT", null);
  }

  @ExceptionHandler(RatebookVersionMismatchException.class)
  public ResponseEntity<ProblemDetail> stale(
      RatebookVersionMismatchException ex,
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
            "RATEBOOK_STALE_VERSION",
            null);
    return ResponseEntity.status(HttpStatus.PRECONDITION_FAILED)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .eTag("\"" + ex.getCurrentVersion() + "\"")
        .body(body);
  }

  @ExceptionHandler(RatebookApprovalRequiredException.class)
  public ResponseEntity<ProblemDetail> secondApprover(
      RatebookApprovalRequiredException ex,
      HttpServletRequest request,
      Authentication authentication) {
    rejected(authentication, request, "cuatro ojos: el autor intentó publicar su propio borrador");
    return problem(
        HttpStatus.FORBIDDEN,
        "forbidden",
        "Se requiere otro administrador",
        ex.getMessage(),
        request,
        "RATEBOOK_SECOND_APPROVER_REQUIRED",
        null);
  }

  @ExceptionHandler(TooManyRatebookAdminRequestsException.class)
  public ResponseEntity<ProblemDetail> rateLimited(
      TooManyRatebookAdminRequestsException ex, HttpServletRequest request) {
    ProblemDetail body =
        ApiProblemDetailsFactory.create(
            HttpStatus.TOO_MANY_REQUESTS,
            "rate-limited",
            "Too Many Requests",
            "Demasiadas operaciones de administración del tarifario; intenta más tarde.",
            request,
            "RATEBOOK_RATE_LIMIT_EXCEEDED",
            null);
    return ApiProblemDetailsFactory.toRateLimitedResponse(body, ex.getRetryAfterSeconds());
  }

  @ExceptionHandler({
    ResponseStatusException.class,
    MissingRequestHeaderException.class,
    MethodArgumentTypeMismatchException.class,
    HttpMessageNotReadableException.class
  })
  public ResponseEntity<ProblemDetail> badRequest(Exception ex, HttpServletRequest request) {
    HttpStatusCode status = HttpStatus.BAD_REQUEST;
    String detail;
    if (ex instanceof ResponseStatusException rse) {
      status = rse.getStatusCode();
      detail = rse.getReason();
    } else if (ex instanceof MissingRequestHeaderException missing) {
      detail = "Falta el header " + missing.getHeaderName();
    } else if (ex instanceof HttpMessageNotReadableException) {
      detail = "JSON inválido";
    } else {
      detail = "Identificador inválido";
    }
    return problem(
        HttpStatus.valueOf(status.value()),
        "bad-request",
        "Solicitud inválida",
        detail,
        request,
        "RATEBOOK_BAD_REQUEST",
        null);
  }

  private void rejected(Authentication authentication, HttpServletRequest request, String why) {
    try {
      RatebookAuditPort auditPort = audit.getIfAvailable();
      CurrentUserPort users = currentUser.getIfAvailable();
      if (auditPort == null) {
        return;
      }
      auditPort.record(
          RatebookAuditPort.Action.ACTION_FAILED,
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
