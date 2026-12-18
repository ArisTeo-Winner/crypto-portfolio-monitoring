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
import com.mx.cryptomonitor.user.domain.exception.AccountDeletionCancelLinkInvalidException;
import com.mx.cryptomonitor.user.domain.exception.AccountDeletionCodeInvalidException;
import com.mx.cryptomonitor.user.domain.exception.AccountDeletionConfirmationMismatchException;
import com.mx.cryptomonitor.user.domain.exception.AccountDeletionLinkInvalidException;
import com.mx.cryptomonitor.user.domain.exception.AccountDeletionNoActiveChallengeException;
import com.mx.cryptomonitor.user.domain.exception.AccountDeletionResendNotAllowedException;
import com.mx.cryptomonitor.user.domain.exception.AccountDeletionStateException;
import com.mx.cryptomonitor.user.domain.exception.EmailNotVerifiedException;
import com.mx.cryptomonitor.user.domain.exception.TooManyAccountDeletionRequestsException;
import com.mx.cryptomonitor.user.infrastructure.inbound.rest.AccountDeletionController;
import com.mx.cryptomonitor.user.infrastructure.inbound.rest.AccountDeletionLinkController;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;

/**
 * Errores RFC 9457 de la eliminación de cuenta (ADR-0058, lista cerrada de {@code errorCode} en
 * {@code account-deletion.v1}). El {@code detail} es genérico: el cliente decide por {@code
 * errorCode}.
 */
@RestControllerAdvice(
    assignableTypes = {AccountDeletionController.class, AccountDeletionLinkController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
public class AccountDeletionExceptionHandler {

  private static final String RATE_LIMITED = "ACCOUNT_DELETION_RATE_LIMIT_EXCEEDED";

  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<ProblemDetail> handleValidation(
      MethodArgumentNotValidException ex, HttpServletRequest request) {
    List<String> errors =
        ex.getBindingResult().getFieldErrors().stream()
            .map(fieldError -> fieldError.getField() + ": " + fieldError.getDefaultMessage())
            .toList();
    return problem(
        HttpStatus.BAD_REQUEST,
        "validation-error",
        "Validation Error",
        "One or more fields are invalid.",
        request,
        "VALIDATION_FAILED",
        errors);
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  public ResponseEntity<ProblemDetail> handleUnreadable(HttpServletRequest request) {
    return problem(
        HttpStatus.BAD_REQUEST,
        "validation-error",
        "Validation Error",
        "Request body is missing or malformed.",
        request,
        "VALIDATION_FAILED",
        List.of());
  }

  @ExceptionHandler(AccountDeletionConfirmationMismatchException.class)
  public ResponseEntity<ProblemDetail> handleMismatch(HttpServletRequest request) {
    return problem(
        HttpStatus.BAD_REQUEST,
        "account-deletion-confirmation-mismatch",
        "Confirmation Mismatch",
        "The confirmation phrase does not match.",
        request,
        "ACCOUNT_DELETION_CONFIRMATION_MISMATCH",
        List.of());
  }

  @ExceptionHandler(AccountDeletionCodeInvalidException.class)
  public ResponseEntity<ProblemDetail> handleInvalidCode(
      AccountDeletionCodeInvalidException ex, HttpServletRequest request) {
    return problem(
        HttpStatus.BAD_REQUEST,
        "account-deletion-code-invalid",
        "Invalid Code",
        "The code is invalid or has expired.",
        request,
        "ACCOUNT_DELETION_CODE_INVALID",
        List.of("attemptsRemaining=" + ex.getAttemptsRemaining()));
  }

  @ExceptionHandler(AccountDeletionLinkInvalidException.class)
  public ResponseEntity<ProblemDetail> handleInvalidLink(HttpServletRequest request) {
    return problem(
        HttpStatus.BAD_REQUEST,
        "account-deletion-link-invalid",
        "Invalid Link",
        "The link is invalid, expired or already used.",
        request,
        "ACCOUNT_DELETION_LINK_INVALID",
        List.of());
  }

  @ExceptionHandler(AccountDeletionCancelLinkInvalidException.class)
  public ResponseEntity<ProblemDetail> handleInvalidCancelLink(HttpServletRequest request) {
    return problem(
        HttpStatus.BAD_REQUEST,
        "account-deletion-cancel-link-invalid",
        "Invalid Link",
        "The link is invalid, expired or already used.",
        request,
        "ACCOUNT_DELETION_CANCEL_LINK_INVALID",
        List.of());
  }

  @ExceptionHandler(AccountDeletionNoActiveChallengeException.class)
  public ResponseEntity<ProblemDetail> handleNoChallenge(HttpServletRequest request) {
    return problem(
        HttpStatus.CONFLICT,
        "account-deletion-no-active-challenge",
        "No Active Code",
        "There is no active code. Request the deletion again.",
        request,
        "ACCOUNT_DELETION_NO_ACTIVE_CHALLENGE",
        List.of());
  }

  @ExceptionHandler(AccountDeletionStateException.class)
  public ResponseEntity<ProblemDetail> handleState(HttpServletRequest request) {
    return problem(
        HttpStatus.CONFLICT,
        "account-deletion-invalid-state",
        "Conflict",
        "The account deletion cannot proceed in the current state.",
        request,
        "ACCOUNT_DELETION_INVALID_STATE",
        List.of());
  }

  @ExceptionHandler(EmailNotVerifiedException.class)
  public ResponseEntity<ProblemDetail> handleEmailNotVerified(HttpServletRequest request) {
    return problem(
        HttpStatus.CONFLICT,
        "email-not-verified",
        "Email Not Verified",
        "Verify your email before deleting the account.",
        request,
        "EMAIL_NOT_VERIFIED",
        List.of());
  }

  @ExceptionHandler(TooManyAccountDeletionRequestsException.class)
  public ResponseEntity<ProblemDetail> handleRateLimited(
      TooManyAccountDeletionRequestsException ex, HttpServletRequest request) {
    return rateLimited(request, ex.getRetryAfterSeconds());
  }

  @ExceptionHandler(AccountDeletionResendNotAllowedException.class)
  public ResponseEntity<ProblemDetail> handleResendTooEarly(
      AccountDeletionResendNotAllowedException ex, HttpServletRequest request) {
    return rateLimited(request, ex.getRetryAfterSeconds());
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<ProblemDetail> handleUnexpected(Exception ex, HttpServletRequest request) {
    log.error("Error inesperado en eliminación de cuenta: {}", ex.getClass().getSimpleName());
    return problem(
        HttpStatus.INTERNAL_SERVER_ERROR,
        "internal-error",
        "Internal Server Error",
        "An unexpected error occurred. Contact support with the traceId.",
        request,
        "INTERNAL_ERROR",
        List.of());
  }

  private static ResponseEntity<ProblemDetail> rateLimited(
      HttpServletRequest request, long retryAfterSeconds) {
    return ApiProblemDetailsFactory.toRateLimitedResponse(
        ApiProblemDetailsFactory.create(
            HttpStatus.TOO_MANY_REQUESTS,
            "rate-limited",
            "Too Many Requests",
            "Too many requests. Please try again later.",
            request,
            RATE_LIMITED,
            List.of()),
        retryAfterSeconds);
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
