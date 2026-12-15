package com.mx.cryptomonitor.user.infrastructure.inbound.rest.problem;

import java.util.List;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.mx.cryptomonitor.shared.infrastructure.problem.ApiProblemDetailsFactory;
import com.mx.cryptomonitor.user.domain.exception.PasswordResetTokenInvalidException;
import com.mx.cryptomonitor.user.domain.exception.TooManyPasswordResetRequestsException;
import com.mx.cryptomonitor.user.infrastructure.inbound.rest.PasswordRecoveryController;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;

/** Errores RFC 9457 de la recuperación de contraseña (ADR-0055). */
@RestControllerAdvice(assignableTypes = PasswordRecoveryController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
public class PasswordRecoveryExceptionHandler {

  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<ProblemDetail> handleValidation(
      MethodArgumentNotValidException ex, HttpServletRequest request) {
    List<String> errors =
        ex.getBindingResult().getFieldErrors().stream()
            .map(fieldError -> fieldError.getField() + ": " + fieldError.getDefaultMessage())
            .toList();
    return ApiProblemDetailsFactory.toProblemResponse(
        ApiProblemDetailsFactory.create(
            HttpStatus.BAD_REQUEST,
            "validation-error",
            "Validation Error",
            "One or more fields are invalid.",
            request,
            "VALIDATION_ERROR",
            errors));
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  public ResponseEntity<ProblemDetail> handleUnreadable(HttpServletRequest request) {
    return ApiProblemDetailsFactory.toProblemResponse(
        ApiProblemDetailsFactory.create(
            HttpStatus.BAD_REQUEST,
            "validation-error",
            "Validation Error",
            "Request body is missing or malformed.",
            request,
            "VALIDATION_ERROR",
            List.of()));
  }

  @ExceptionHandler(PasswordResetTokenInvalidException.class)
  public ResponseEntity<ProblemDetail> handleInvalidToken(HttpServletRequest request) {
    return ApiProblemDetailsFactory.toProblemResponse(
        ApiProblemDetailsFactory.create(
            HttpStatus.BAD_REQUEST,
            "password-reset-token-invalid",
            "Invalid Reset Token",
            "The password reset link is invalid or has expired. Request a new one.",
            request,
            "PASSWORD_RESET_TOKEN_INVALID",
            List.of()));
  }

  @ExceptionHandler(TooManyPasswordResetRequestsException.class)
  public ResponseEntity<ProblemDetail> handleRateLimited(
      TooManyPasswordResetRequestsException ex, HttpServletRequest request) {
    return ApiProblemDetailsFactory.toRateLimitedResponse(
        ApiProblemDetailsFactory.create(
            HttpStatus.TOO_MANY_REQUESTS,
            "rate-limited",
            "Too Many Requests",
            "Too many password reset attempts. Please try again later.",
            request,
            "PASSWORD_RESET_RATE_LIMIT_EXCEEDED",
            List.of()),
        ex.getRetryAfterSeconds());
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<ProblemDetail> handleUnexpected(Exception ex, HttpServletRequest request) {
    log.error("Error inesperado en recuperación de contraseña: {}", ex.getClass().getSimpleName());
    return ApiProblemDetailsFactory.toProblemResponse(
        ApiProblemDetailsFactory.create(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "internal-error",
            "Internal Server Error",
            "An unexpected error occurred. Contact support with the traceId.",
            request,
            "INTERNAL_ERROR",
            List.of()));
  }
}
