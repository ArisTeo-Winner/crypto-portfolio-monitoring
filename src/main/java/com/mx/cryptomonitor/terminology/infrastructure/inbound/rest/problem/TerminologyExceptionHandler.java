package com.mx.cryptomonitor.terminology.infrastructure.inbound.rest.problem;

import java.util.List;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.mx.cryptomonitor.shared.infrastructure.problem.ApiProblemDetailsFactory;
import com.mx.cryptomonitor.terminology.domain.exception.InvalidTerminologyConceptIdException;
import com.mx.cryptomonitor.terminology.domain.exception.InvalidTerminologyContextException;
import com.mx.cryptomonitor.terminology.domain.exception.TerminologyConceptNotFoundException;
import com.mx.cryptomonitor.terminology.domain.exception.TerminologyConceptRetiredException;
import com.mx.cryptomonitor.terminology.domain.exception.TooManyTerminologyRequestsException;
import com.mx.cryptomonitor.terminology.infrastructure.inbound.rest.TerminologyController;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;

/**
 * Errores de terminología en RFC 9457 con {@code errorCode} y {@code traceId}, que el frontend ya
 * parsea en {@code problem-details.ts} (FDR-06).
 */
@Slf4j
@RestControllerAdvice(assignableTypes = TerminologyController.class)
public class TerminologyExceptionHandler {

  @ExceptionHandler(InvalidTerminologyContextException.class)
  public ResponseEntity<ProblemDetail> invalidContext(
      InvalidTerminologyContextException ex, HttpServletRequest request) {
    return problem(
        HttpStatus.BAD_REQUEST,
        "validation-error",
        "Contexto de terminología inválido",
        ex.getMessage(),
        request,
        "TERMINOLOGY_INVALID_CONTEXT",
        ex.getErrors());
  }

  @ExceptionHandler(InvalidTerminologyConceptIdException.class)
  public ResponseEntity<ProblemDetail> invalidConceptId(
      InvalidTerminologyConceptIdException ex, HttpServletRequest request) {
    return problem(
        HttpStatus.BAD_REQUEST,
        "validation-error",
        "ID de concepto inválido",
        ex.getMessage(),
        request,
        "TERMINOLOGY_INVALID_CONCEPT_ID",
        null);
  }

  @ExceptionHandler(TerminologyConceptNotFoundException.class)
  public ResponseEntity<ProblemDetail> notFound(
      TerminologyConceptNotFoundException ex, HttpServletRequest request) {
    return problem(
        HttpStatus.NOT_FOUND,
        "not-found",
        "Concepto no encontrado",
        ex.getMessage(),
        request,
        "TERMINOLOGY_CONCEPT_NOT_FOUND",
        null);
  }

  @ExceptionHandler(TerminologyConceptRetiredException.class)
  public ResponseEntity<ProblemDetail> retired(
      TerminologyConceptRetiredException ex, HttpServletRequest request) {
    ProblemDetail body =
        ApiProblemDetailsFactory.create(
            HttpStatus.GONE,
            "gone",
            "Concepto retirado",
            ex.getMessage(),
            request,
            "TERMINOLOGY_CONCEPT_RETIRED",
            null);
    body.setProperty("replacedBy", ex.getReplacedBy());
    return ApiProblemDetailsFactory.toProblemResponse(body);
  }

  @ExceptionHandler(TooManyTerminologyRequestsException.class)
  public ResponseEntity<ProblemDetail> rateLimited(
      TooManyTerminologyRequestsException ex, HttpServletRequest request) {
    ProblemDetail body =
        ApiProblemDetailsFactory.create(
            HttpStatus.TOO_MANY_REQUESTS,
            "rate-limited",
            "Too Many Requests",
            "Demasiadas consultas de terminología; intenta más tarde.",
            request,
            "TERMINOLOGY_RATE_LIMIT_EXCEEDED",
            null);
    return ApiProblemDetailsFactory.toRateLimitedResponse(body, ex.getRetryAfterSeconds());
  }

  /** Sin detalles de la base (nombres de tablas o valores); el BFF sigue con su caché (FT-10). */
  @ExceptionHandler(DataAccessException.class)
  public ResponseEntity<ProblemDetail> unavailable(
      DataAccessException ex, HttpServletRequest request) {
    log.warn("Terminología no disponible: {}", ex.getClass().getSimpleName());
    return problem(
        HttpStatus.SERVICE_UNAVAILABLE,
        "service-unavailable",
        "Terminología no disponible",
        "El servicio de terminología no está disponible; intenta más tarde.",
        request,
        "TERMINOLOGY_UNAVAILABLE",
        null);
  }

  /**
   * Cualquier otra falla: 500 con texto fijo. La excepción solo va al log del servidor; el cuerpo
   * nunca lleva SQL, nombres de clases ni stack (S5 acordado con el frontend).
   */
  @ExceptionHandler(Exception.class)
  public ResponseEntity<ProblemDetail> unexpected(Exception ex, HttpServletRequest request) {
    log.error("Falla inesperada en terminología: {}", request.getRequestURI(), ex);
    return problem(
        HttpStatus.INTERNAL_SERVER_ERROR,
        "internal-error",
        "Error interno",
        "Ocurrió un error inesperado en el servicio de terminología.",
        request,
        "TERMINOLOGY_INTERNAL_ERROR",
        null);
  }

  private static ResponseEntity<ProblemDetail> problem(
      HttpStatus status,
      String type,
      String title,
      String detail,
      HttpServletRequest request,
      String errorCode,
      List<String> errors) {
    return ApiProblemDetailsFactory.toProblemResponse(
        ApiProblemDetailsFactory.create(status, type, title, detail, request, errorCode, errors));
  }
}
