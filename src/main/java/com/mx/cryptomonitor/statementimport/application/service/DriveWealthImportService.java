package com.mx.cryptomonitor.statementimport.application.service;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.statementimport.application.dto.response.StatementImportResult;
import com.mx.cryptomonitor.statementimport.application.port.in.ImportDriveWealthConfirmationsUseCase;
import com.mx.cryptomonitor.statementimport.application.port.out.DriveWealthConfirmationParserPort;
import com.mx.cryptomonitor.statementimport.domain.exception.InvalidStatementDocumentException;
import com.mx.cryptomonitor.statementimport.domain.exception.UnrecognizedBrokerDocumentException;
import com.mx.cryptomonitor.statementimport.domain.model.ParsedConfirmationRow;
import com.mx.cryptomonitor.statementimport.domain.model.UploadedDocument;
import com.mx.cryptomonitor.transaction.application.dto.request.ImportedBrokerKind;
import com.mx.cryptomonitor.transaction.application.dto.request.ImportedStockTransactionRequest;
import com.mx.cryptomonitor.transaction.application.dto.response.TransactionResponse;
import com.mx.cryptomonitor.transaction.application.port.in.TransactionCommandUseCase;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class DriveWealthImportService implements ImportDriveWealthConfirmationsUseCase {

  private static final String BROKER = "DriveWealth";
  private static final String EXCHANGE_GLOBAL = "SIC";
  private static final String CURRENCY_USD = "USD";
  // ADR-0013: la plaza de ejecucion de DriveWealth es el mercado US.
  private static final String EXECUTION_ZONE = "America/New_York";

  private final DriveWealthConfirmationParserPort confirmationParser;
  private final TransactionCommandUseCase transactionCommandUseCase;

  @Override
  public List<StatementImportResult> importConfirmations(
      UUID userId, List<UploadedDocument> documents) {
    return importConfirmations(userId, documents, null);
  }

  @Override
  public List<StatementImportResult> importConfirmations(
      UUID userId, List<UploadedDocument> documents, UUID portfolioId) {
    return documents.stream().map(document -> importOne(userId, portfolioId, document)).toList();
  }

  private StatementImportResult importOne(
      UUID userId, UUID portfolioId, UploadedDocument document) {
    ParsedConfirmationRow row;
    try {
      row = confirmationParser.parse(document.content());
    } catch (UnrecognizedBrokerDocumentException | InvalidStatementDocumentException ex) {
      return new StatementImportResult(
          document.fileName(), 0, 0, 0, 1, List.of("Documento invalido: " + ex.getMessage()));
    }

    String idempotencyKey =
        StatementIdempotencyKeys.sha256(
            "drivewealth-confirmation",
            row.tradeDate().toString(),
            row.symbol(),
            row.quantity().toPlainString(),
            row.netAmount().toPlainString());

    boolean isBuy = "Buy".equalsIgnoreCase(row.action());
    OffsetDateTime transactionDate =
        row.tradeDate().atStartOfDay(ZoneOffset.UTC).toOffsetDateTime();
    // ADR-0013: wall-clock real de la plaza; si falta la hora, centinela 00:00 del Trade Date.
    LocalDateTime localExecutionTime =
        row.executionTime() != null
            ? LocalDateTime.of(row.tradeDate(), row.executionTime())
            : row.tradeDate().atStartOfDay();
    OffsetDateTime before = OffsetDateTime.now(ZoneOffset.UTC);
    String assetSymbol = row.symbol().toUpperCase(Locale.ROOT);

    try {
      ImportedStockTransactionRequest request =
          new ImportedStockTransactionRequest(
              assetSymbol,
              row.securityName(),
              isBuy,
              row.quantity(),
              row.price(),
              transactionDate,
              localExecutionTime,
              EXECUTION_ZONE,
              null,
              EXCHANGE_GLOBAL,
              BROKER,
              CURRENCY_USD,
              row.principalAmount(),
              row.commission(),
              row.transactionFee(),
              row.otherFees(),
              row.netAmount(),
              ImportedBrokerKind.DRIVEWEALTH,
              row.settleDate(),
              null,
              portfolioId);
      TransactionResponse response =
          transactionCommandUseCase.registerImportedStockTransaction(
              userId, request, idempotencyKey);

      boolean isNew = !response.createdAt().isBefore(before.minusSeconds(2));
      return isNew
          ? new StatementImportResult(document.fileName(), 1, 0, 0, 0, List.of())
          : new StatementImportResult(
              document.fileName(), 0, 1, 0, 0, List.of("Ya existente (omitido): " + assetSymbol));
    } catch (RuntimeException ex) {
      log.warn("Fallo al registrar confirmacion DriveWealth symbol={}", assetSymbol, ex);
      return new StatementImportResult(
          document.fileName(), 0, 0, 0, 1, List.of("Error al registrar: " + ex.getMessage()));
    }
  }
}
