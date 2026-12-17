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
import com.mx.cryptomonitor.user.domain.exception.EmailVerificationCodeInvalidException;
import com.mx.cryptomonitor.user.domain.exception.EmailVerificationLinkInvalidException;
import com.mx.cryptomonitor.user.domain.exception.TooManyEmailVerifyRequestsException;
import com.mx.cryptomonitor.user.infrastructure.inbound.rest.EmailVerificationController;
import com.mx.cryptomonitor.user.infrastructure.inbound.rest.EmailVerificationLinkController;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;

/** Errores RFC 9457 de la verificación de correo (ADR-0057). */
@RestControllerAdvice(
    assignableTypes = {EmailVerificationController.class, EmailVerificationLinkController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
public class EmailVerificationExceptionHandler {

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

  @ExceptionHandler(EmailVerificationCodeInvalidException.class)
  public ResponseEntity<ProblemDetail> handleInvalidCode(HttpServletRequest request) {
    return ApiProblemDetailsFactory.toProblemResponse(
        ApiProblemDetailsFactory.create(
            HttpStatus.BAD_REQUEST,
            "email-verification-code-invalid",
            "Invalid Verification Code",
            "The verification code is invalid or has expired. Request a new one.",
            request,
            "EMAIL_VERIFICATION_CODE_INVALID",
            List.of()));
  }

  @ExceptionHandler(EmailVerificationLinkInvalidException.class)
  public ResponseEntity<ProblemDetail> handleInvalidLink(HttpServletRequest request) {
    return ApiProblemDetailsFactory.toProblemResponse(
        ApiProblemDetailsFactory.create(
            HttpStatus.BAD_REQUEST,
            "email-verification-link-invalid",
            "Invalid Verification Link",
            "The verification link is invalid, expired or already used. Request a new one.",
            request,
            "EMAIL_VERIFICATION_LINK_INVALID",
            List.of()));
  }

  @ExceptionHandler(TooManyEmailVerifyRequestsException.class)
  public ResponseEntity<ProblemDetail> handleRateLimited(
      TooManyEmailVerifyRequestsException ex, HttpServletRequest request) {
    return ApiProblemDetailsFactory.toRateLimitedResponse(
        ApiProblemDetailsFactory.create(
            HttpStatus.TOO_MANY_REQUESTS,
            "rate-limited",
            "Too Many Requests",
            "Too many email verification attempts. Please try again later.",
            request,
            "EMAIL_VERIFY_RATE_LIMIT_EXCEEDED",
            List.of()),
        ex.getRetryAfterSeconds());
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<ProblemDetail> handleUnexpected(Exception ex, HttpServletRequest request) {
    log.error("Error inesperado en verificación de correo: {}", ex.getClass().getSimpleName());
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
