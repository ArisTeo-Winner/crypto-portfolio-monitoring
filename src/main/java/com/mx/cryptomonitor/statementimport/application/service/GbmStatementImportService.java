package com.mx.cryptomonitor.statementimport.application.service;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.statementimport.application.dto.response.StatementImportResult;
import com.mx.cryptomonitor.statementimport.application.port.in.ImportGbmStatementUseCase;
import com.mx.cryptomonitor.statementimport.application.port.out.GbmStatementParserPort;
import com.mx.cryptomonitor.statementimport.domain.model.GbmIssuer;
import com.mx.cryptomonitor.statementimport.domain.model.GbmStatementParseResult;
import com.mx.cryptomonitor.statementimport.domain.model.ParsedStatementRow;
import com.mx.cryptomonitor.statementimport.domain.model.UploadedDocument;
import com.mx.cryptomonitor.transaction.application.dto.request.BuyTransactionRequest;
import com.mx.cryptomonitor.transaction.application.dto.request.SellTransactionRequest;
import com.mx.cryptomonitor.transaction.application.dto.request.TransactionOrigin;
import com.mx.cryptomonitor.transaction.application.dto.response.TransactionResponse;
import com.mx.cryptomonitor.transaction.application.port.in.TransactionCommandUseCase;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class GbmStatementImportService implements ImportGbmStatementUseCase {

  private static final String BROKER = "GBM";
  private static final String EXCHANGE_LOCAL = "BMV";
  private static final String CURRENCY_MXN = "MXN";
  private static final String FOREX_SYMBOL = "USDMXN";
  private static final BigDecimal REPORTO_FACE_VALUE_PER_TITULO = BigDecimal.valueOf(100);
  private static final int MAX_ASSET_SYMBOL_LENGTH = 10;

  private final GbmStatementParserPort statementParser;
  private final TransactionCommandUseCase transactionCommandUseCase;

  @Override
  public StatementImportResult importStatement(UUID userId, UploadedDocument document) {
    return importStatement(userId, document, null);
  }

  @Override
  public StatementImportResult importStatement(
      UUID userId, UploadedDocument document, UUID portfolioId) {
    GbmStatementParseResult parseResult = statementParser.parse(document.content());

    int accepted = 0;
    int duplicate = 0;
    int skipped = 0;
    int rejected = 0;
    List<String> messages = new ArrayList<>();

    for (ParsedStatementRow row : parseResult.rows()) {
      RowOutcome outcome = processRow(userId, portfolioId, parseResult.contractNumber(), row);
      switch (outcome.category()) {
        case ACCEPTED -> accepted++;
        case DUPLICATE -> duplicate++;
        case SKIPPED -> skipped++;
        case REJECTED -> rejected++;
      }
      if (outcome.message() != null) {
        messages.add(outcome.message());
      }
    }

    return new StatementImportResult(
        document.fileName(), accepted, duplicate, skipped, rejected, messages);
  }

  private RowOutcome processRow(
      UUID userId, UUID portfolioId, String contractNumber, ParsedStatementRow row) {
    return switch (row.kind()) {
      case NOISE -> new RowOutcome(
          Category.SKIPPED, "Omitido (%s) folio=%s".formatted(row.description(), row.folio()));
      case REPORTO_SNAPSHOT -> registerReportoSnapshot(userId, portfolioId, contractNumber, row);
      case FOREX_BUY, FOREX_SELL -> registerForex(userId, portfolioId, contractNumber, row);
      case EQUITY_BUY, EQUITY_SELL -> registerEquity(userId, portfolioId, contractNumber, row);
    };
  }

  private RowOutcome registerReportoSnapshot(
      UUID userId, UUID portfolioId, String contractNumber, ParsedStatementRow row) {
    String idempotencyKey =
        StatementIdempotencyKeys.sha256(
            "gbm-statement-reporto", contractNumber, row.emisora(), row.operationDate().toString());
    String assetSymbol = truncateSymbol(row.emisora().replace(" ", ""));

    BuyTransactionRequest request =
        new BuyTransactionRequest(
            assetSymbol,
            "GOVERNMENT_BOND",
            row.quantity(),
            row.pricePerUnit(),
            BigDecimal.ZERO,
            toTransactionDate(row.operationDate()),
            null,
            "GBM Reporto " + row.emisora(),
            EXCHANGE_LOCAL,
            BROKER,
            CURRENCY_MXN,
            row.quantity().multiply(REPORTO_FACE_VALUE_PER_TITULO),
            row.maturityDate(),
            row.couponRate(),
            Boolean.FALSE);

    return registerBuy(userId, portfolioId, idempotencyKey, request, row.emisora());
  }

  private RowOutcome registerForex(
      UUID userId, UUID portfolioId, String contractNumber, ParsedStatementRow row) {
    String idempotencyKey =
        StatementIdempotencyKeys.sha256(
            "gbm-statement-movement", contractNumber, String.valueOf(row.folio()));

    if (row.kind() == ParsedStatementRow.RowKind.FOREX_BUY) {
      BuyTransactionRequest request =
          new BuyTransactionRequest(
              FOREX_SYMBOL,
              "FOREX",
              row.quantity(),
              row.pricePerUnit(),
              row.commission(),
              toTransactionDate(row.operationDate()),
              null,
              "Dolar estadounidense",
              null,
              BROKER,
              CURRENCY_MXN,
              null,
              null,
              null,
              Boolean.FALSE);
      return registerBuy(userId, portfolioId, idempotencyKey, request, FOREX_SYMBOL);
    }

    SellTransactionRequest request =
        new SellTransactionRequest(
            FOREX_SYMBOL,
            "FOREX",
            row.quantity(),
            row.pricePerUnit(),
            row.commission(),
            toTransactionDate(row.operationDate()),
            "import:gbm-statement:folio:" + row.folio(),
            "Dolar estadounidense",
            null,
            BROKER,
            CURRENCY_MXN,
            null,
            null,
            null,
            Boolean.FALSE);
    return registerSell(userId, portfolioId, idempotencyKey, request, FOREX_SYMBOL);
  }

  private RowOutcome registerEquity(
      UUID userId, UUID portfolioId, String contractNumber, ParsedStatementRow row) {
    String idempotencyKey =
        StatementIdempotencyKeys.sha256(
            "gbm-statement-movement", contractNumber, String.valueOf(row.folio()));
    String assetSymbol = truncateSymbol(GbmIssuer.parse(row.emisora()).positionSymbol());

    if (row.kind() == ParsedStatementRow.RowKind.EQUITY_BUY) {
      BuyTransactionRequest request =
          new BuyTransactionRequest(
              assetSymbol,
              "STOCK",
              row.quantity(),
              row.pricePerUnit(),
              row.commission(),
              toTransactionDate(row.operationDate()),
              null,
              null,
              EXCHANGE_LOCAL,
              BROKER,
              CURRENCY_MXN,
              null,
              null,
              null,
              Boolean.FALSE);
      return registerBuy(userId, portfolioId, idempotencyKey, request, assetSymbol);
    }

    SellTransactionRequest request =
        new SellTransactionRequest(
            assetSymbol,
            "STOCK",
            row.quantity(),
            row.pricePerUnit(),
            row.commission(),
            toTransactionDate(row.operationDate()),
            "import:gbm-statement:folio:" + row.folio(),
            null,
            EXCHANGE_LOCAL,
            BROKER,
            CURRENCY_MXN,
            null,
            null,
            null,
            Boolean.FALSE);
    return registerSell(userId, portfolioId, idempotencyKey, request, assetSymbol);
  }

  private RowOutcome registerBuy(
      UUID userId,
      UUID portfolioId,
      String idempotencyKey,
      BuyTransactionRequest request,
      String assetSymbol) {
    OffsetDateTime before = OffsetDateTime.now(ZoneOffset.UTC);
    BuyTransactionRequest scoped = withPortfolio(request, portfolioId);
    try {
      TransactionResponse response =
          transactionCommandUseCase.registerBuyTransaction(userId, scoped, idempotencyKey);
      transactionCommandUseCase.tagImportSource(
          userId, response.transactionId(), TransactionOrigin.GBM_STATEMENT);
      return classifyOutcome(response, before, assetSymbol);
    } catch (RuntimeException ex) {
      log.warn("Fallo al registrar transaccion de estado de cuenta GBM asset={}", assetSymbol, ex);
      return new RowOutcome(
          Category.REJECTED, "Error al registrar " + assetSymbol + ": " + ex.getMessage());
    }
  }

  private RowOutcome registerSell(
      UUID userId,
      UUID portfolioId,
      String idempotencyKey,
      SellTransactionRequest request,
      String assetSymbol) {
    OffsetDateTime before = OffsetDateTime.now(ZoneOffset.UTC);
    SellTransactionRequest scoped = withPortfolio(request, portfolioId);
    try {
      TransactionResponse response =
          transactionCommandUseCase.registerSellTransaction(userId, scoped, idempotencyKey);
      transactionCommandUseCase.tagImportSource(
          userId, response.transactionId(), TransactionOrigin.GBM_STATEMENT);
      return classifyOutcome(response, before, assetSymbol);
    } catch (RuntimeException ex) {
      log.warn("Fallo al registrar transaccion de estado de cuenta GBM asset={}", assetSymbol, ex);
      return new RowOutcome(
          Category.REJECTED, "Error al registrar " + assetSymbol + ": " + ex.getMessage());
    }
  }

  private static BuyTransactionRequest withPortfolio(BuyTransactionRequest r, UUID portfolioId) {
    return portfolioId == null
        ? r
        : new BuyTransactionRequest(
            r.assetSymbol(),
            r.assetType(),
            r.quantity(),
            r.pricePerUnit(),
            r.fee(),
            r.transactionDate(),
            r.notes(),
            r.assetName(),
            r.exchange(),
            r.broker(),
            r.currency(),
            r.faceValue(),
            r.maturityDate(),
            r.couponRate(),
            r.autoReinvestment(),
            r.brokerCommission(),
            r.brokerIva(),
            r.otherFees(),
            r.localExecutionTime(),
            r.settledAmount(),
            portfolioId);
  }

  private static SellTransactionRequest withPortfolio(SellTransactionRequest r, UUID portfolioId) {
    return portfolioId == null
        ? r
        : new SellTransactionRequest(
            r.assetSymbol(),
            r.assetType(),
            r.quantity(),
            r.pricePerUnit(),
            r.fee(),
            r.transactionDate(),
            r.notes(),
            r.assetName(),
            r.exchange(),
            r.broker(),
            r.currency(),
            r.faceValue(),
            r.maturityDate(),
            r.couponRate(),
            r.autoReinvestment(),
            r.brokerCommission(),
            r.brokerIva(),
            r.otherFees(),
            r.localExecutionTime(),
            r.settledAmount(),
            portfolioId);
  }

  private RowOutcome classifyOutcome(
      TransactionResponse response, OffsetDateTime before, String assetSymbol) {
    boolean isNew = !response.createdAt().isBefore(before.minusSeconds(2));
    return isNew
        ? new RowOutcome(Category.ACCEPTED, null)
        : new RowOutcome(Category.DUPLICATE, "Ya existente (omitido): " + assetSymbol);
  }

  private OffsetDateTime toTransactionDate(java.time.LocalDate date) {
    // ADR-0013: el estado de cuenta nacional reporta en hora de la plaza mexicana; se guarda el
    // instante de la medianoche local de BMV para que el binomio de operacion recupere el dia real.
    return date.atStartOfDay(java.time.ZoneId.of("America/Mexico_City")).toOffsetDateTime();
  }

  private String truncateSymbol(String symbol) {
    String normalized = symbol.trim().toUpperCase(java.util.Locale.ROOT);
    return normalized.length() > MAX_ASSET_SYMBOL_LENGTH
        ? normalized.substring(0, MAX_ASSET_SYMBOL_LENGTH)
        : normalized;
  }

  private enum Category {
    ACCEPTED,
    DUPLICATE,
    SKIPPED,
    REJECTED
  }

  private record RowOutcome(Category category, String message) {}
}
