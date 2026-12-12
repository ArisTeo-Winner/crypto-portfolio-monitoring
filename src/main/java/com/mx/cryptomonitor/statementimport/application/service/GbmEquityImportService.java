package com.mx.cryptomonitor.statementimport.application.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.statementimport.application.dto.response.StatementImportResult;
import com.mx.cryptomonitor.statementimport.application.port.in.ImportGbmEquityConfirmationsUseCase;
import com.mx.cryptomonitor.statementimport.application.port.out.GbmEquityConfirmationParserPort;
import com.mx.cryptomonitor.statementimport.domain.exception.InvalidStatementDocumentException;
import com.mx.cryptomonitor.statementimport.domain.exception.UnrecognizedBrokerDocumentException;
import com.mx.cryptomonitor.statementimport.domain.model.GbmIssuer;
import com.mx.cryptomonitor.statementimport.domain.model.ParsedGbmEquityConfirmationRow;
import com.mx.cryptomonitor.statementimport.domain.model.UploadedDocument;
import com.mx.cryptomonitor.transaction.application.dto.request.ImportedBrokerKind;
import com.mx.cryptomonitor.transaction.application.dto.request.ImportedStockTransactionRequest;
import com.mx.cryptomonitor.transaction.application.dto.response.TransactionResponse;
import com.mx.cryptomonitor.transaction.application.port.in.TransactionCommandUseCase;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Importa comprobantes de renta variable de GBM casa de bolsa (MXN). Opcion 2 del wiring de
 * friccion: el modulo transaction recalcula comision e IVA (16%) desde qty*precio y valida contra
 * el total reportado (netAmount), por eso aqui no se envian comision/IVA crudos. La tasa de
 * comision es la impresa en el comprobante (ADR-0047 F0); sin ella, la configurada.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GbmEquityImportService implements ImportGbmEquityConfirmationsUseCase {

  private static final String BROKER = "GBM";
  private static final String EXCHANGE_BMV = "BMV";
  private static final String CURRENCY_MXN = "MXN";
  // ADR-0013: la casa de bolsa nacional reporta en hora oficial de la plaza mexicana.
  private static final String EXECUTION_ZONE = "America/Mexico_City";
  private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
  // Tope de una tasa de corretaje leída del comprobante: más de 1 % es un error de lectura.
  private static final BigDecimal MAX_COMMISSION_PERCENT = BigDecimal.ONE;
  private static final int RATE_SCALE = 8;

  private final GbmEquityConfirmationParserPort confirmationParser;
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
    ParsedGbmEquityConfirmationRow row;
    try {
      row = confirmationParser.parse(document.content());
    } catch (UnrecognizedBrokerDocumentException | InvalidStatementDocumentException ex) {
      return new StatementImportResult(
          document.fileName(), 0, 0, 0, 1, List.of("Documento invalido: " + ex.getMessage()));
    }

    if (row.tradeDate() == null) {
      return new StatementImportResult(
          document.fileName(), 0, 0, 0, 1, List.of("Sin fecha de operacion en el comprobante GBM"));
    }

    // "MELI N" se registra como MELIN, el ticker de la BMV del comprobante (ADR-0032 D1).
    String assetSymbol = GbmIssuer.parse(row.symbol()).positionSymbol();
    boolean isBuy = "Compra".equalsIgnoreCase(row.action());
    OffsetDateTime transactionDate =
        row.tradeDate().atStartOfDay(ZoneOffset.UTC).toOffsetDateTime();
    // ADR-0013: el comprobante GBM no trae hora; centinela 00:00 del Trade Date en zona MX.
    LocalDateTime localExecutionTime = row.tradeDate().atStartOfDay();
    OffsetDateTime before = OffsetDateTime.now(ZoneOffset.UTC);

    String idempotencyKey =
        StatementIdempotencyKeys.sha256(
            "gbm-equity-confirmation",
            row.tradeDate().toString(),
            // El texto del comprobante, no el símbolo derivado: la llave no cambia si cambia la
            // regla.
            row.symbol().toUpperCase(Locale.ROOT),
            row.quantity().toPlainString(),
            row.totalAmount().toPlainString());

    try {
      ImportedStockTransactionRequest request =
          new ImportedStockTransactionRequest(
              assetSymbol,
              row.symbol(),
              isBuy,
              row.quantity(),
              row.unitPrice(),
              transactionDate,
              localExecutionTime,
              EXECUTION_ZONE,
              null,
              EXCHANGE_BMV,
              BROKER,
              CURRENCY_MXN,
              null,
              null,
              null,
              null,
              row.totalAmount(),
              ImportedBrokerKind.GBM_MX_EQUITY,
              null,
              commissionRateOf(row),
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
      log.warn("Fallo al registrar comprobante GBM symbol={}", assetSymbol, ex);
      return new StatementImportResult(
          document.fileName(), 0, 0, 0, 1, List.of("Error al registrar: " + ex.getMessage()));
    }
  }

  /**
   * ADR-0047 F0: la tasa impresa ("Comisión 0.20%") como fracción (0.0020). GBM cobra 0.10 % a 0.25
   * % según lo operado en 3 meses; sin esta tasa el sistema suponía siempre 0.25 %. Fuera de (0, 1
   * %] se descarta como lectura errónea y se usa la configurada.
   */
  static BigDecimal commissionRateOf(ParsedGbmEquityConfirmationRow row) {
    BigDecimal percent = row.commissionRatePercent();
    if (percent == null) {
      return null;
    }
    if (percent.signum() <= 0 || percent.compareTo(MAX_COMMISSION_PERCENT) > 0) {
      log.warn(
          "Tasa de comision fuera de rango en comprobante GBM: {}%; se usa la configurada",
          percent.toPlainString());
      return null;
    }
    return percent.divide(ONE_HUNDRED, RATE_SCALE, RoundingMode.HALF_UP);
  }
}
