package com.mx.cryptomonitor.transaction.infrastructure.inbound.rest.problem;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.mx.cryptomonitor.portfolio.domain.exception.InsufficientFundsException;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioNotFoundException;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioRequiredException;
import com.mx.cryptomonitor.portfolio.domain.exception.PortfolioScopeInvalidException;
import com.mx.cryptomonitor.shared.infrastructure.problem.ApiProblemDetailsFactory;
import com.mx.cryptomonitor.transaction.domain.exception.IdempotencyConflictException;
import com.mx.cryptomonitor.transaction.domain.exception.ImportedTransactionNotEditableException;
import com.mx.cryptomonitor.transaction.domain.exception.InvalidTransactionException;
import com.mx.cryptomonitor.transaction.domain.exception.TransactionNotFoundException;
import com.mx.cryptomonitor.transaction.infrastructure.inbound.rest.TransactionController;
import com.mx.cryptomonitor.transaction.infrastructure.inbound.rest.UserDividendController;

import jakarta.servlet.http.HttpServletRequest;

@RestControllerAdvice(assignableTypes = {TransactionController.class, UserDividendController.class})
public class TransactionExceptionHandler {

  @ExceptionHandler(TransactionNotFoundException.class)
  ProblemDetail handleTransactionNotFound(TransactionNotFoundException ex) {
    ProblemDetail problemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
    problemDetail.setTitle("Transaction Not Found");
    return problemDetail;
  }

  @ExceptionHandler(InvalidTransactionException.class)
  ProblemDetail handleInvalidTransaction(InvalidTransactionException ex) {
    ProblemDetail problemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    problemDetail.setTitle("Invalid Transaction");
    return problemDetail;
  }

  @ExceptionHandler(ImportedTransactionNotEditableException.class)
  ProblemDetail handleImportedReadOnly(ImportedTransactionNotEditableException ex) {
    ProblemDetail problemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
    problemDetail.setTitle("Imported Transaction Read-Only");
    return problemDetail;
  }

  @ExceptionHandler(IdempotencyConflictException.class)
  ProblemDetail handleIdempotencyConflict(IdempotencyConflictException ex) {
    ProblemDetail problemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
    problemDetail.setTitle("Idempotency Conflict");
    return problemDetail;
  }

  @ExceptionHandler(IllegalArgumentException.class)
  ProblemDetail handleIllegalArgument(IllegalArgumentException ex) {
    ProblemDetail problemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    problemDetail.setTitle("Invalid Request");
    return problemDetail;
  }

  @ExceptionHandler(PortfolioNotFoundException.class)
  ResponseEntity<ProblemDetail> handlePortfolioNotFound(
      PortfolioNotFoundException ex, HttpServletRequest request) {
    ProblemDetail problem =
        ApiProblemDetailsFactory.create(
            HttpStatus.NOT_FOUND,
            "portfolio-not-found",
            "Portfolio Not Found",
            ex.getMessage(),
            request,
            "PORTFOLIO_NOT_FOUND",
            null);
    return ApiProblemDetailsFactory.toProblemResponse(problem);
  }

  @ExceptionHandler(PortfolioScopeInvalidException.class)
  ResponseEntity<ProblemDetail> handlePortfolioScopeInvalid(
      PortfolioScopeInvalidException ex, HttpServletRequest request) {
    ProblemDetail problem =
        ApiProblemDetailsFactory.create(
            HttpStatus.BAD_REQUEST,
            "portfolio-scope-invalid",
            "Invalid Portfolio Scope",
            ex.getMessage(),
            request,
            "PORTFOLIO_SCOPE_INVALID",
            null);
    return ApiProblemDetailsFactory.toProblemResponse(problem);
  }

  @ExceptionHandler(PortfolioRequiredException.class)
  ResponseEntity<ProblemDetail> handlePortfolioRequired(
      PortfolioRequiredException ex, HttpServletRequest request) {
    ProblemDetail problem =
        ApiProblemDetailsFactory.create(
            HttpStatus.BAD_REQUEST,
            "portfolio-required",
            "Portfolio Required",
            ex.getMessage(),
            request,
            "PORTFOLIO_REQUIRED",
            null);
    return ApiProblemDetailsFactory.toProblemResponse(problem);
  }

  @ExceptionHandler(InsufficientFundsException.class)
  ResponseEntity<ProblemDetail> handleInsufficientPosition(
      InsufficientFundsException ex, HttpServletRequest request) {
    ProblemDetail problem =
        ApiProblemDetailsFactory.create(
            HttpStatus.valueOf(422),
            "insufficient-position",
            "Insufficient Position",
            ex.getMessage(),
            request,
            "INSUFFICIENT_POSITION",
            null);
    if (ex.getAvailable() != null) {
      problem.setProperty("extensions", Map.of("available", ex.getAvailable()));
    }
    return ApiProblemDetailsFactory.toProblemResponse(problem);
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ResponseEntity<ProblemDetail> handleUnreadablePayload(
      HttpMessageNotReadableException ex, HttpServletRequest request) {
    String message = ex.getMessage();
    if (message != null && message.contains("UUID")) {
      ProblemDetail problem =
          ApiProblemDetailsFactory.create(
              HttpStatus.BAD_REQUEST,
              "portfolio-scope-invalid",
              "Invalid Portfolio Scope",
              "El portfolioId debe ser un UUID válido",
              request,
              "PORTFOLIO_SCOPE_INVALID",
              null);
      return ApiProblemDetailsFactory.toProblemResponse(problem);
    }
    ProblemDetail problem =
        ApiProblemDetailsFactory.create(
            HttpStatus.BAD_REQUEST,
            "invalid-request-body",
            "Invalid Request Body",
            "No se pudo interpretar el cuerpo de la solicitud",
            request,
            "INVALID_REQUEST",
            null);
    return ApiProblemDetailsFactory.toProblemResponse(problem);
  }
}
