package com.mx.cryptomonitor.portfolio.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Sort;

import com.mx.cryptomonitor.asset.application.port.in.AssetCatalogQueryPort;
import com.mx.cryptomonitor.asset.application.port.in.AssetCatalogRefreshPort;
import com.mx.cryptomonitor.transaction.application.dto.request.BuyTransactionRequest;
import com.mx.cryptomonitor.transaction.application.dto.request.SellTransactionRequest;
import com.mx.cryptomonitor.transaction.application.dto.request.TransactionOrigin;
import com.mx.cryptomonitor.transaction.application.dto.request.TransactionRequest;
import com.mx.cryptomonitor.transaction.application.dto.request.TransferTransactionRequest;
import com.mx.cryptomonitor.transaction.application.dto.request.UpdateTransactionRequest;
import com.mx.cryptomonitor.transaction.application.dto.response.TransactionDetailsResponse;
import com.mx.cryptomonitor.transaction.application.dto.response.TransactionResponse;
import com.mx.cryptomonitor.transaction.application.mapper.TransactionMapper;
import com.mx.cryptomonitor.transaction.application.port.out.PortfolioProjectionSyncPort;
import com.mx.cryptomonitor.transaction.application.port.out.TransactionAuditPort;
import com.mx.cryptomonitor.transaction.application.port.out.TransactionRegistrationPort;
import com.mx.cryptomonitor.transaction.application.service.TransactionIdempotencyService;
import com.mx.cryptomonitor.transaction.application.service.TransactionRealizedPnlService;
import com.mx.cryptomonitor.transaction.application.service.TransactionService;
import com.mx.cryptomonitor.transaction.domain.exception.TransactionNotFoundException;
import com.mx.cryptomonitor.transaction.domain.friction.FrictionBreakdown;
import com.mx.cryptomonitor.transaction.domain.friction.FrictionSide;
import com.mx.cryptomonitor.transaction.domain.friction.GbmFrictionCalculator;
import com.mx.cryptomonitor.transaction.domain.model.AssetType;
import com.mx.cryptomonitor.transaction.domain.model.ImportSource;
import com.mx.cryptomonitor.transaction.domain.model.Transaction;
import com.mx.cryptomonitor.transaction.domain.repository.DividendDetailRepository;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;

@ExtendWith(MockitoExtension.class)
class TransactionServiceTest {

  private static final Sort RECENT_FIRST_SORT =
      Sort.by(Sort.Order.desc("transactionDate"), Sort.Order.desc("createdAt"));
  private static final String IDEMPOTENCY_KEY = "test-idempotency-key";

  @Mock private TransactionRepository transactionRepository;
  @Mock private TransactionRegistrationPort transactionRegistrationPort;
  @Mock private PortfolioProjectionSyncPort portfolioProjectionSyncPort;
  @Mock private TransactionIdempotencyService transactionIdempotencyService;
  @Mock private TransactionAuditPort transactionAuditPort;
  @Mock private TransactionRealizedPnlService transactionRealizedPnlService;
  @Mock private DividendDetailRepository dividendDetailRepository;
  @Mock private AssetCatalogQueryPort assetCatalogQueryPort;
  @Mock private AssetCatalogRefreshPort assetCatalogRefreshPort;
  @Mock private ApplicationEventPublisher eventPublisher;

  @Mock
  private com.mx.cryptomonitor.transaction.application.port.in.DividendReconciliationUseCase
      dividendReconciliationUseCase;

  private final TransactionMapper transactionMapper = Mappers.getMapper(TransactionMapper.class);

  @InjectMocks private TransactionService transactionService;

  private UUID userId;
  private TransactionResponse transactionResponse;
  private Transaction transaction;

  @BeforeEach
  void setUp() {
    transactionService =
        new TransactionService(
            transactionRepository,
            transactionRegistrationPort,
            portfolioProjectionSyncPort,
            transactionMapper,
            transactionIdempotencyService,
            transactionAuditPort,
            transactionRealizedPnlService,
            dividendDetailRepository,
            assetCatalogQueryPort,
            new com.mx.cryptomonitor.transaction.domain.friction.GbmFrictionCalculator(),
            assetCatalogRefreshPort,
            eventPublisher,
            dividendReconciliationUseCase,
            org.mockito.Mockito.mock(
                com.mx.cryptomonitor.transaction.application.service.RatebookFrictionService
                    .class));
    lenient()
        .when(assetCatalogQueryPort.findNameBySymbol(anyString()))
        .thenReturn(Optional.empty());
    lenient().when(assetCatalogQueryPort.findLogosBySymbols(any())).thenReturn(Map.of());
    lenient()
        .doAnswer(invocation -> invocation.<Supplier<TransactionResponse>>getArgument(4).get())
        .when(transactionIdempotencyService)
        .executeForTransactionResponse(any(UUID.class), anyString(), anyString(), any(), any());
    lenient()
        .doAnswer(
            invocation -> {
              invocation.<Runnable>getArgument(4).run();
              return null;
            })
        .when(transactionIdempotencyService)
        .executeForVoid(any(UUID.class), anyString(), anyString(), any(), any());
    userId = UUID.randomUUID();
    transactionResponse =
        new TransactionResponse(
            UUID.randomUUID(),
            "BTC",
            AssetType.CRYPTO.toString(),
            "BUY",
            new BigDecimal("0.50"),
            new BigDecimal("95000.00"),
            new BigDecimal("47500.00"),
            OffsetDateTime.of(2026, 3, 10, 1, 0, 0, 0, ZoneOffset.UTC),
            null,
            null,
            null,
            new BigDecimal("10.00"),
            "buy btc",
            OffsetDateTime.of(2026, 3, 10, 1, 0, 0, 0, ZoneOffset.UTC),
            OffsetDateTime.of(2026, 3, 10, 1, 0, 0, 0, ZoneOffset.UTC),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    transaction = new Transaction();
    transaction.setTransactionId(UUID.randomUUID());
    transaction.setUser(com.mx.cryptomonitor.user.domain.model.User.builder().id(userId).build());
    transaction.setAssetSymbol("BTC");
    transaction.setAssetType(AssetType.CRYPTO);
    transaction.setTransactionType("BUY");
    transaction.setQuantity(new BigDecimal("0.50"));
    transaction.setPricePerUnit(new BigDecimal("95000.00"));
    transaction.setTotalValue(new BigDecimal("47500.00"));
    transaction.setFee(new BigDecimal("10.00"));
    transaction.setTransactionDate(OffsetDateTime.of(2026, 3, 10, 1, 0, 0, 0, ZoneOffset.UTC));
    transaction.setNotes("buy btc");
    transaction.setCreatedAt(OffsetDateTime.of(2026, 3, 10, 1, 0, 0, 0, ZoneOffset.UTC));
    transaction.setUpdatedAt(OffsetDateTime.of(2026, 3, 10, 1, 0, 0, 0, ZoneOffset.UTC));
  }

  @Test
  @DisplayName("registerTransaction: delegates to transaction registration port")
  void registerTransactionDelegates() {
    TransactionRequest request =
        new TransactionRequest(
            "BTC",
            AssetType.CRYPTO,
            "BUY",
            BigDecimal.ONE,
            new BigDecimal("10"),
            new BigDecimal("10"),
            OffsetDateTime.now(ZoneOffset.UTC),
            BigDecimal.ONE,
            "Notes");

    when(transactionRegistrationPort.registerTransaction(userId, request))
        .thenReturn(transactionResponse);

    TransactionResponse result =
        transactionService.registerTransaction(userId, request, IDEMPOTENCY_KEY);

    assertThat(result).isEqualTo(transactionResponse);
    verify(transactionRegistrationPort).registerTransaction(userId, request);
  }

  @Test
  @DisplayName(
      "registerTransaction: reconciles portfolio after create so MXN cost is FX-normalized (not left"
          + " crude)")
  void registerTransactionReconcilesPortfolioAfterCreate() {
    TransactionRequest request =
        new TransactionRequest(
            "MELI",
            AssetType.STOCK,
            "BUY",
            BigDecimal.ONE,
            new BigDecimal("31562.38"),
            new BigDecimal("31562.38"),
            OffsetDateTime.of(2026, 9, 17, 7, 18, 0, 0, ZoneOffset.UTC),
            BigDecimal.ZERO,
            "compra MXN");

    when(transactionRegistrationPort.registerTransaction(userId, request))
        .thenReturn(transactionResponse);

    transactionService.registerTransaction(userId, request, IDEMPOTENCY_KEY);

    // El registro incremental no normaliza FX; el reconcile (fuente de verdad) lo hace. Sin este
    // reconcile, una compra MXN quedaba con el costo crudo en base USD (P&L falso).
    verify(transactionRegistrationPort).registerTransaction(userId, request);
    verify(portfolioProjectionSyncPort).reconcileUserPortfolio(userId);
  }

  @Test
  @DisplayName("registerBuyTransaction: computes gross amount in backend")
  void registerBuyTransactionComputesGrossAmount() {
    BuyTransactionRequest request =
        new BuyTransactionRequest(
            "btc",
            "CRYPTO",
            new BigDecimal("0.25"),
            new BigDecimal("89208.14"),
            new BigDecimal("0.50"),
            OffsetDateTime.of(2026, 1, 24, 17, 55, 0, 0, ZoneOffset.UTC),
            "Compra manual",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);

    when(transactionRegistrationPort.registerTransaction(eq(userId), any(TransactionRequest.class)))
        .thenReturn(transactionResponse);

    transactionService.registerBuyTransaction(userId, request, IDEMPOTENCY_KEY);

    ArgumentCaptor<TransactionRequest> captor = ArgumentCaptor.forClass(TransactionRequest.class);
    verify(transactionRegistrationPort).registerTransaction(eq(userId), captor.capture());
    TransactionRequest mapped = captor.getValue();
    assertThat(mapped.assetSymbol()).isEqualTo("BTC");
    assertThat(mapped.assetType()).isEqualTo(AssetType.CRYPTO);
    assertThat(mapped.transactionType()).isEqualTo("BUY");
    assertThat(mapped.totalValue()).isEqualByComparingTo("22302.0350");
    assertThat(mapped.transferType()).isNull();
  }

  @Test
  @DisplayName("registerSellTransaction: computes gross amount in backend")
  void registerSellTransactionComputesGrossAmount() {
    SellTransactionRequest request =
        new SellTransactionRequest(
            "btc",
            "CRYPTO",
            new BigDecimal("0.10"),
            new BigDecimal("70392.39"),
            new BigDecimal("1.25"),
            OffsetDateTime.of(2026, 3, 10, 2, 11, 0, 0, ZoneOffset.UTC),
            "Venta parcial",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);

    when(transactionRegistrationPort.registerTransaction(eq(userId), any(TransactionRequest.class)))
        .thenReturn(transactionResponse);

    transactionService.registerSellTransaction(userId, request, IDEMPOTENCY_KEY);

    ArgumentCaptor<TransactionRequest> captor = ArgumentCaptor.forClass(TransactionRequest.class);
    verify(transactionRegistrationPort).registerTransaction(eq(userId), captor.capture());
    TransactionRequest mapped = captor.getValue();
    assertThat(mapped.transactionType()).isEqualTo("SELL");
    assertThat(mapped.totalValue()).isEqualByComparingTo("7039.2390");
    assertThat(mapped.fee()).isEqualByComparingTo("1.25");
  }

  @Test
  @DisplayName("registerTransferTransaction: maps transfer type without price input")
  void registerTransferTransactionMapsTransferType() {
    TransferTransactionRequest request =
        new TransferTransactionRequest(
            "btc",
            "CRYPTO",
            "TRANSFER_IN",
            new BigDecimal("0.25"),
            new BigDecimal("0.0002"),
            OffsetDateTime.of(2026, 3, 10, 2, 11, 0, 0, ZoneOffset.UTC),
            "Transferencia desde Bitget");

    when(transactionRegistrationPort.registerTransaction(eq(userId), any(TransactionRequest.class)))
        .thenReturn(transactionResponse);

    transactionService.registerTransferTransaction(userId, request, IDEMPOTENCY_KEY);

    ArgumentCaptor<TransactionRequest> captor = ArgumentCaptor.forClass(TransactionRequest.class);
    verify(transactionRegistrationPort).registerTransaction(eq(userId), captor.capture());
    TransactionRequest mapped = captor.getValue();
    assertThat(mapped.transactionType()).isEqualTo("TRANSFER");
    assertThat(mapped.transferType()).isEqualTo("TRANSFER_IN");
    assertThat(mapped.pricePerUnit()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(mapped.totalValue()).isEqualByComparingTo(BigDecimal.ZERO);
  }

  @Test
  @DisplayName("getTransactionDetails: returns buy details with net amount")
  void getTransactionDetailsForBuy() {
    when(transactionRepository.findByTransactionIdAndUserId(transaction.getTransactionId(), userId))
        .thenReturn(Optional.of(transaction));

    TransactionDetailsResponse result =
        transactionService.getTransactionDetails(userId, transaction.getTransactionId());

    assertThat(result.amountLabel()).isEqualTo("Total Spent");
    assertThat(result.grossAmount()).isEqualByComparingTo("47500.00");
    assertThat(result.netAmount()).isEqualByComparingTo("47510.00");
    assertThat(result.transferType()).isNull();
    assertThat(result.source()).isEqualTo("MANUAL");

    assertThat(result.frictionBreakdown()).isNotNull();
    assertThat(result.frictionBreakdown().grossAmount()).isEqualByComparingTo("47500.00");
    assertThat(result.frictionBreakdown().totalFrictionCost()).isEqualByComparingTo("10.00");
    assertThat(result.frictionBreakdown().finalNetCost()).isEqualByComparingTo("47510.00");
    assertThat(result.frictionBreakdown().adjustedUnitPrice()).isEqualByComparingTo("95020.00");
    assertThat(result.frictionBreakdown().brokerCommission()).isNull();
    assertThat(result.frictionBreakdown().reviewStatus()).isNull();
  }

  @Test
  @DisplayName("getTransactionDetails: exposes broker friction breakdown when present")
  void getTransactionDetailsExposesFrictionBreakdown() {
    FrictionBreakdown breakdown =
        new GbmFrictionCalculator()
            .driveWealth(
                FrictionSide.BUY,
                new BigDecimal("0.95368698"),
                new BigDecimal("103.76"),
                new BigDecimal("0.25"),
                new BigDecimal("0.00"),
                new BigDecimal("0.00"),
                new BigDecimal("104.01"));
    UUID txId = UUID.randomUUID();
    Transaction tx =
        Transaction.builder()
            .transactionId(txId)
            .assetSymbol("CRCL")
            .assetType(AssetType.STOCK)
            .transactionType("BUY")
            .quantity(new BigDecimal("0.95368698"))
            .pricePerUnit(new BigDecimal("108.7988"))
            .totalValue(new BigDecimal("103.76"))
            .build();
    tx.applyFriction(breakdown);
    when(transactionRepository.findByTransactionIdAndUserId(txId, userId))
        .thenReturn(Optional.of(tx));

    TransactionDetailsResponse result = transactionService.getTransactionDetails(userId, txId);

    assertThat(result.frictionBreakdown().brokerCommission()).isEqualByComparingTo("0.25");
    assertThat(result.frictionBreakdown().brokerIva()).isEqualByComparingTo("0.00");
    assertThat(result.frictionBreakdown().otherFees()).isEqualByComparingTo("0.00");
    assertThat(result.frictionBreakdown().totalFrictionCost()).isEqualByComparingTo("0.25");
    assertThat(result.frictionBreakdown().finalNetCost()).isEqualByComparingTo("104.01");
    assertThat(result.frictionBreakdown().reviewStatus())
        .isEqualTo(com.mx.cryptomonitor.transaction.domain.friction.ReviewStatus.OK);
  }

  @Test
  @DisplayName("getTransactionDetails: returns real import source instead of hardcoded MANUAL")
  void getTransactionDetailsReturnsRealImportSource() {
    UUID txId = UUID.randomUUID();
    Transaction tx =
        Transaction.builder()
            .transactionId(txId)
            .assetSymbol("CRCL")
            .assetType(AssetType.STOCK)
            .transactionType("BUY")
            .quantity(new BigDecimal("1"))
            .pricePerUnit(new BigDecimal("100"))
            .totalValue(new BigDecimal("100"))
            .importSource(ImportSource.DRIVEWEALTH)
            .build();
    when(transactionRepository.findByTransactionIdAndUserId(txId, userId))
        .thenReturn(Optional.of(tx));

    TransactionDetailsResponse result = transactionService.getTransactionDetails(userId, txId);

    assertThat(result.source()).isEqualTo("DRIVEWEALTH");
  }

  @Test
  @DisplayName("tagImportSource: sets provenance on an existing transaction")
  void tagImportSourceSetsProvenance() {
    UUID txId = UUID.randomUUID();
    Transaction tx = Transaction.builder().transactionId(txId).build();
    when(transactionRepository.findByTransactionIdAndUserId(txId, userId))
        .thenReturn(Optional.of(tx));

    transactionService.tagImportSource(userId, txId, TransactionOrigin.GBM_STATEMENT);

    assertThat(tx.getImportSource()).isEqualTo(ImportSource.GBM_STATEMENT);
    verify(transactionRepository).save(tx);
  }

  @Test
  @DisplayName("getTransactionsUser: filter all parameters")
  void getTransactionsUserAllParams() {
    when(transactionRepository.findByUserIdAndAssetSymbolAndAssetTypeAndTransactionType(
            userId, "BTC", AssetType.CRYPTO, "BUY"))
        .thenReturn(Collections.singletonList(transaction));

    List<TransactionResponse> result =
        transactionService.getTransactionsUser(userId, "BTC", "CRYPTO", "BUY");

    assertThat(result).hasSize(1);
  }

  @Test
  @DisplayName("getTransactionsUser: filter by symbol only")
  void getTransactionsUserSymbolOnly() {
    when(transactionRepository.findByUserIdAndAssetSymbol(userId, "BTC", RECENT_FIRST_SORT))
        .thenReturn(Collections.singletonList(transaction));

    List<TransactionResponse> result =
        transactionService.getTransactionsUser(userId, "BTC", null, null);

    assertThat(result).hasSize(1);
  }

  @Test
  @DisplayName("getTransactionsUser: filter by asset type only")
  void getTransactionsUserAssetTypeOnly() {
    when(transactionRepository.findByUserIdAndAssetType(
            userId, AssetType.CRYPTO, RECENT_FIRST_SORT))
        .thenReturn(Collections.singletonList(transaction));

    List<TransactionResponse> result =
        transactionService.getTransactionsUser(userId, null, "CRYPTO", "");

    assertThat(result).hasSize(1);
  }

  @Test
  @DisplayName("getTransactionsUser: filter by transaction type only")
  void getTransactionsUserTransactionTypeOnly() {
    when(transactionRepository.findByUserIdAndTransactionType(userId, "BUY", RECENT_FIRST_SORT))
        .thenReturn(Collections.singletonList(transaction));

    List<TransactionResponse> result =
        transactionService.getTransactionsUser(userId, "", "", "BUY");

    assertThat(result).hasSize(1);
  }

  @Test
  @DisplayName("getTransactionsUser: sin filtros devuelve solo operaciones, excluye DIVIDEND")
  void getTransactionsUserNoFiltersExcludesIncome() {
    Transaction dividend = new Transaction();
    dividend.setTransactionId(UUID.randomUUID());
    dividend.setUser(com.mx.cryptomonitor.user.domain.model.User.builder().id(userId).build());
    dividend.setAssetSymbol("GOOGL");
    dividend.setAssetType(AssetType.STOCK);
    dividend.setTransactionType("DIVIDEND");
    dividend.setQuantity(BigDecimal.ZERO);
    dividend.setPricePerUnit(BigDecimal.ZERO);
    dividend.setTotalValue(new BigDecimal("0.22"));
    dividend.setFee(BigDecimal.ZERO);
    dividend.setTransactionDate(OffsetDateTime.of(2026, 6, 15, 4, 0, 0, 0, ZoneOffset.UTC));
    dividend.setCreatedAt(OffsetDateTime.of(2026, 6, 15, 4, 0, 0, 0, ZoneOffset.UTC));
    dividend.setUpdatedAt(OffsetDateTime.of(2026, 6, 15, 4, 0, 0, 0, ZoneOffset.UTC));

    when(transactionRepository.findByUserId(userId, RECENT_FIRST_SORT))
        .thenReturn(List.of(transaction, dividend));

    List<TransactionResponse> result =
        transactionService.getTransactionsUser(userId, null, null, null);

    assertThat(result).hasSize(1);
    assertThat(result.get(0).transactionType()).isEqualTo("BUY");
  }

  @Test
  @DisplayName("getTransactionsUser: transactionType=DIVIDEND explícito sí devuelve ingresos")
  void getTransactionsUserExplicitDividendReturnsIncome() {
    Transaction dividend = new Transaction();
    dividend.setTransactionId(UUID.randomUUID());
    dividend.setUser(com.mx.cryptomonitor.user.domain.model.User.builder().id(userId).build());
    dividend.setAssetSymbol("GOOGL");
    dividend.setAssetType(AssetType.STOCK);
    dividend.setTransactionType("DIVIDEND");
    dividend.setQuantity(BigDecimal.ZERO);
    dividend.setPricePerUnit(BigDecimal.ZERO);
    dividend.setTotalValue(new BigDecimal("0.22"));
    dividend.setFee(BigDecimal.ZERO);
    dividend.setTransactionDate(OffsetDateTime.of(2026, 6, 15, 4, 0, 0, 0, ZoneOffset.UTC));
    dividend.setCreatedAt(OffsetDateTime.of(2026, 6, 15, 4, 0, 0, 0, ZoneOffset.UTC));
    dividend.setUpdatedAt(OffsetDateTime.of(2026, 6, 15, 4, 0, 0, 0, ZoneOffset.UTC));

    when(transactionRepository.findByUserIdAndTransactionType(
            userId, "DIVIDEND", RECENT_FIRST_SORT))
        .thenReturn(List.of(dividend));

    List<TransactionResponse> result =
        transactionService.getTransactionsUser(userId, null, null, "DIVIDEND");

    assertThat(result).hasSize(1);
    assertThat(result.get(0).transactionType()).isEqualTo("DIVIDEND");
  }

  @Test
  @DisplayName("deleteTransactionById: success")
  void deleteTransactionByIdSuccess() {
    UUID txId = UUID.randomUUID();
    when(transactionRepository.findByTransactionIdAndUserId(txId, userId))
        .thenReturn(Optional.of(transaction));

    transactionService.deleteTransactionById(userId, txId, IDEMPOTENCY_KEY);

    verify(transactionRepository).deleteById(transaction.getTransactionId());
    verify(transactionIdempotencyService)
        .forgetByResultTransactionId(transaction.getTransactionId());
    verify(portfolioProjectionSyncPort).reconcileUserPortfolio(userId);
  }

  @Test
  @DisplayName("updateTransaction: recomputes total value and reconciles portfolio")
  void updateTransactionRecomputesTotalValueAndReconcilesPortfolio() {
    UUID txId = transaction.getTransactionId();
    UpdateTransactionRequest request =
        new UpdateTransactionRequest(
            "eth",
            "CRYPTO",
            new BigDecimal("1.25"),
            new BigDecimal("3200.50"),
            OffsetDateTime.of(2026, 3, 12, 8, 45, 0, 0, ZoneOffset.UTC),
            new BigDecimal("1.10"),
            "updated tx",
            null);

    when(transactionRepository.findByTransactionIdAndUserId(txId, userId))
        .thenReturn(Optional.of(transaction));
    when(transactionRepository.save(any(Transaction.class)))
        .thenAnswer(invocation -> invocation.getArgument(0, Transaction.class));
    when(portfolioProjectionSyncPort.resolvePortfolioEntryId(eq(userId), any(), eq("ETH"), any()))
        .thenReturn(Optional.of(UUID.randomUUID()));

    TransactionResponse response =
        transactionService.updateTransaction(userId, txId, request, IDEMPOTENCY_KEY);

    assertThat(response.assetSymbol()).isEqualTo("ETH");
    assertThat(response.totalValue()).isEqualByComparingTo("4000.6250");
    verify(portfolioProjectionSyncPort).reconcileUserPortfolio(userId);
    verify(portfolioProjectionSyncPort)
        .resolvePortfolioEntryId(eq(userId), any(), eq("ETH"), any());
  }

  @Test
  @DisplayName("updateTransaction: la fecha editada es la de operación; la de registro no cambia")
  void updateTransactionMovesTheOperationDateAndKeepsTheRegistrationDate() {
    OffsetDateTime registered = OffsetDateTime.of(2026, 11, 22, 20, 58, 43, 0, ZoneOffset.UTC);
    givenOperation("2026-11-22T18:00:00Z", "2026-11-22T12:00", "America/Mexico_City");
    transaction.setCreatedAt(registered);

    editDate("2026-08-28T18:00:00Z");

    assertThat(transaction.getLocalExecutionTime())
        .isEqualTo(java.time.LocalDateTime.parse("2026-08-28T12:00"));
    assertThat(transaction.getExecutionZoneId()).isEqualTo("America/Mexico_City");
    assertThat(transaction.getExecutedAtUtc())
        .isEqualTo(OffsetDateTime.parse("2026-08-28T18:00:00Z"));
    assertThat(transaction.getTransactionDate()).isEqualTo(transaction.getExecutedAtUtc());
    assertThat(transaction.getCreatedAt()).isEqualTo(registered);
  }

  @Test
  @DisplayName("updateTransaction: la hora local usa el horario de verano de la fecha nueva")
  void updateTransactionResolvesTheZoneRulesOfTheNewDate() {
    givenOperation("2026-12-15T15:00:00Z", "2026-12-15T10:00", "America/New_York");

    editDate("2026-07-15T14:00:00Z");

    assertThat(transaction.getLocalExecutionTime())
        .isEqualTo(java.time.LocalDateTime.parse("2026-07-15T10:00"));
  }

  @Test
  @DisplayName("updateTransaction: guardar de nuevo corrige una fecha que se quedó atrás")
  void updateTransactionRepairsAnOperationDateLeftBehindByAPreviousEdit() {
    givenOperation("2026-08-28T18:00:00Z", "2026-11-22T12:00", "America/Mexico_City");

    editDate("2026-08-28T18:00:00Z");

    assertThat(transaction.getLocalExecutionTime())
        .isEqualTo(java.time.LocalDateTime.parse("2026-08-28T12:00"));
  }

  @Test
  @DisplayName("updateTransaction: editar otro campo no recorre el día de una operación sin hora")
  void updateTransactionKeepsTheDayOfADateOnlyOperation() {
    givenOperation("2025-06-10T00:00:00Z", "2025-06-10T00:00", "America/Mexico_City");

    editDate("2025-06-10T00:00:00Z");

    assertThat(transaction.getLocalExecutionTime())
        .isEqualTo(java.time.LocalDateTime.parse("2025-06-10T00:00"));
  }

  @Test
  @DisplayName(
      "updateTransaction: localExecutionTime es la hora de la plaza y gana sobre el instante")
  void updateTransactionTakesTheVenueWallClock() {
    givenOperation("2023-10-02T22:36:00Z", "2023-10-02T18:36", "America/New_York");

    editWallClock("2023-10-02T10:30", "2030-01-01T00:00:00Z");

    assertThat(transaction.getLocalExecutionTime())
        .isEqualTo(java.time.LocalDateTime.parse("2023-10-02T10:30"));
    assertThat(transaction.getExecutedAtUtc())
        .isEqualTo(OffsetDateTime.parse("2023-10-02T14:30:00Z"));
    assertThat(transaction.getTransactionDate()).isEqualTo(transaction.getExecutedAtUtc());
  }

  @Test
  @DisplayName("updateTransaction: cambiar la hora de una operación sin hora no la recorre de día")
  void updateTransactionKeepsTheDayWhenAnHourIsAddedToADateOnlyOperation() {
    givenOperation("2025-06-10T00:00:00Z", "2025-06-10T00:00", "America/Mexico_City");

    editWallClock("2025-06-10T09:15", null);

    assertThat(transaction.getLocalExecutionTime())
        .isEqualTo(java.time.LocalDateTime.parse("2025-06-10T09:15"));
  }

  @Test
  @DisplayName("updateTransaction: reenviar la misma hora en minutos conserva los segundos")
  void updateTransactionKeepsTheSecondsWhenTheMinuteDidNotChange() {
    givenOperation("2026-08-28T18:00:43Z", "2026-08-28T12:00:43", "America/Mexico_City");

    editWallClock("2026-08-28T12:00", null);

    assertThat(transaction.getLocalExecutionTime())
        .isEqualTo(java.time.LocalDateTime.parse("2026-08-28T12:00:43"));
  }

  @Test
  @DisplayName("updateTransaction: sin ninguna fecha se rechaza")
  void updateTransactionRejectsAMissingOperationDate() {
    when(transactionRepository.findByTransactionIdAndUserId(transaction.getTransactionId(), userId))
        .thenReturn(Optional.of(transaction));

    assertThatThrownBy(() -> editWallClock(null, null))
        .isInstanceOf(
            com.mx.cryptomonitor.transaction.domain.exception.InvalidTransactionException.class)
        .hasMessageContaining("fecha de operacion");
  }

  @Test
  @DisplayName("updateTransaction: un importado acepta notas con la misma hora local, sin instante")
  void updateTransactionImportedAcceptsNotesWithTheSameWallClock() {
    transaction.setImportSource(
        com.mx.cryptomonitor.transaction.domain.model.ImportSource.DRIVEWEALTH);
    transaction.setAssetSymbol("BIMBOA");
    transaction.setAssetType(AssetType.STOCK);
    transaction.setQuantity(new BigDecimal("15"));
    transaction.setPricePerUnit(new BigDecimal("59.18"));
    transaction.setFee(new BigDecimal("2.56"));
    transaction.setTransactionType("BUY");
    givenOperation("2026-08-28T18:00:43Z", "2026-08-28T12:00:43", "America/Mexico_City");

    editWallClock("2026-08-28T12:00", null);

    verify(portfolioProjectionSyncPort, org.mockito.Mockito.never()).reconcileUserPortfolio(any());
  }

  @Test
  @DisplayName(
      "updateTransaction: mover la fecha recalcula los dividendos y acredita los que falten")
  void updateTransactionReconcilesDividendsWhenTheDateMoves() {
    givenHolding();

    editWallClock("2026-08-28T12:00", null);

    verify(dividendReconciliationUseCase).reconcileAccruedDividends(userId, "BIMBOA");
    verify(eventPublisher)
        .publishEvent(any(com.mx.cryptomonitor.shared.event.TransactionRegisteredEvent.class));
  }

  @Test
  @DisplayName("updateTransaction: editar solo las notas no toca los dividendos")
  void updateTransactionLeavesDividendsAloneWhenTheHoldingDidNotChange() {
    givenHolding();

    editWallClock("2026-11-22T12:00", null);

    verify(dividendReconciliationUseCase, org.mockito.Mockito.never())
        .reconcileAccruedDividends(any(), any());
    verify(eventPublisher, org.mockito.Mockito.never()).publishEvent(any(Object.class));
  }

  private void givenHolding() {
    transaction.setAssetSymbol("BIMBOA");
    transaction.setAssetType(AssetType.STOCK);
    transaction.setTransactionType("BUY");
    transaction.setQuantity(new BigDecimal("15"));
    givenOperation("2026-11-22T18:00:00Z", "2026-11-22T12:00", "America/Mexico_City");
  }

  private void editWallClock(String local, String instant) {
    transactionService.updateTransaction(
        userId,
        transaction.getTransactionId(),
        new UpdateTransactionRequest(
            "BIMBOA",
            "STOCK",
            new BigDecimal("15"),
            new BigDecimal("59.18"),
            instant == null ? null : OffsetDateTime.parse(instant),
            new BigDecimal("2.56"),
            "nota",
            null,
            null,
            null,
            null,
            local == null ? null : java.time.LocalDateTime.parse(local)),
        IDEMPOTENCY_KEY);
  }

  private void givenOperation(String instant, String local, String zone) {
    transaction.setTransactionDate(OffsetDateTime.parse(instant));
    com.mx.cryptomonitor.transaction.domain.model.OperationTimestamps.apply(
        transaction, java.time.LocalDateTime.parse(local), zone);
    when(transactionRepository.findByTransactionIdAndUserId(transaction.getTransactionId(), userId))
        .thenReturn(Optional.of(transaction));
    when(transactionRepository.save(any(Transaction.class)))
        .thenAnswer(invocation -> invocation.getArgument(0, Transaction.class));
  }

  private void editDate(String instant) {
    transactionService.updateTransaction(
        userId,
        transaction.getTransactionId(),
        new UpdateTransactionRequest(
            "BIMBOA",
            "STOCK",
            new BigDecimal("15"),
            new BigDecimal("59.18"),
            OffsetDateTime.parse(instant),
            new BigDecimal("2.56"),
            null,
            null),
        IDEMPOTENCY_KEY);
  }

  @Test
  @DisplayName("updateTransaction: throws on missing price for non-transfer")
  void updateTransactionRejectsMissingPriceForBuySell() {
    UUID txId = transaction.getTransactionId();
    UpdateTransactionRequest request =
        new UpdateTransactionRequest(
            "BTC",
            "CRYPTO",
            new BigDecimal("0.50"),
            null,
            OffsetDateTime.of(2026, 3, 12, 8, 45, 0, 0, ZoneOffset.UTC),
            BigDecimal.ZERO,
            "updated tx",
            null);

    when(transactionRepository.findByTransactionIdAndUserId(txId, userId))
        .thenReturn(Optional.of(transaction));

    assertThatThrownBy(
            () -> transactionService.updateTransaction(userId, txId, request, IDEMPOTENCY_KEY))
        .isInstanceOf(
            com.mx.cryptomonitor.transaction.domain.exception.InvalidTransactionException.class)
        .hasMessageContaining("precio por unidad");
  }

  @Test
  @DisplayName("updateTransaction: rejects financial edit on imported transaction (notes only)")
  void updateTransactionRejectsFinancialEditOnImported() {
    UUID txId = UUID.randomUUID();
    Transaction imported =
        Transaction.builder()
            .transactionId(txId)
            .assetSymbol("CRCL")
            .assetType(AssetType.STOCK)
            .transactionType("BUY")
            .quantity(new BigDecimal("0.95368698"))
            .pricePerUnit(new BigDecimal("108.7988"))
            .totalValue(new BigDecimal("103.76"))
            .fee(new BigDecimal("0.25"))
            .transactionDate(OffsetDateTime.of(2025, 6, 11, 0, 0, 0, 0, ZoneOffset.UTC))
            .importSource(ImportSource.DRIVEWEALTH)
            .build();
    when(transactionRepository.findByTransactionIdAndUserId(txId, userId))
        .thenReturn(Optional.of(imported));

    UpdateTransactionRequest changePrice =
        new UpdateTransactionRequest(
            "CRCL",
            "STOCK",
            new BigDecimal("0.95368698"),
            new BigDecimal("200.00"),
            OffsetDateTime.of(2025, 6, 11, 0, 0, 0, 0, ZoneOffset.UTC),
            new BigDecimal("0.25"),
            "nota",
            null);

    assertThatThrownBy(
            () -> transactionService.updateTransaction(userId, txId, changePrice, IDEMPOTENCY_KEY))
        .isInstanceOf(
            com.mx.cryptomonitor.transaction.domain.exception
                .ImportedTransactionNotEditableException.class);
    verify(transactionRepository, never()).save(any());
  }

  @Test
  @DisplayName("updateTransaction: allows notes-only edit on imported transaction")
  void updateTransactionAllowsNotesOnlyOnImported() {
    UUID txId = UUID.randomUUID();
    Transaction imported =
        Transaction.builder()
            .transactionId(txId)
            .assetSymbol("CRCL")
            .assetType(AssetType.STOCK)
            .transactionType("BUY")
            .quantity(new BigDecimal("0.95368698"))
            .pricePerUnit(new BigDecimal("108.7988"))
            .totalValue(new BigDecimal("103.76"))
            .fee(new BigDecimal("0.25"))
            .transactionDate(OffsetDateTime.of(2025, 6, 11, 0, 0, 0, 0, ZoneOffset.UTC))
            .importSource(ImportSource.DRIVEWEALTH)
            .build();
    when(transactionRepository.findByTransactionIdAndUserId(txId, userId))
        .thenReturn(Optional.of(imported));
    when(transactionRepository.save(any(Transaction.class))).thenAnswer(inv -> inv.getArgument(0));

    UpdateTransactionRequest notesOnly =
        new UpdateTransactionRequest(
            "CRCL",
            "STOCK",
            new BigDecimal("0.95368698"),
            new BigDecimal("108.7988"),
            OffsetDateTime.of(2025, 6, 11, 0, 0, 0, 0, ZoneOffset.UTC),
            new BigDecimal("0.25"),
            "nueva anotacion",
            null);

    transactionService.updateTransaction(userId, txId, notesOnly, IDEMPOTENCY_KEY);

    assertThat(imported.getNotes()).isEqualTo("nueva anotacion");
    verify(transactionRepository).save(imported);
    verify(portfolioProjectionSyncPort, never()).reconcileUserPortfolio(any());
    verify(transactionRealizedPnlService, never()).rebuildUserRealizedPnl(any());
  }

  @Test
  @DisplayName("updateTransaction: split desglosado deriva fee y persiste comision/IVA (ADR-0005)")
  void updateTransactionWithSplitDerivesFeeAndPersistsBreakdown() {
    UUID txId = transaction.getTransactionId();
    when(transactionRepository.findByTransactionIdAndUserId(txId, userId))
        .thenReturn(Optional.of(transaction));
    when(transactionRepository.save(any(Transaction.class)))
        .thenAnswer(inv -> inv.getArgument(0, Transaction.class));
    when(portfolioProjectionSyncPort.resolvePortfolioEntryId(eq(userId), any(), eq("NVDA"), any()))
        .thenReturn(Optional.of(UUID.randomUUID()));

    UpdateTransactionRequest withSplit =
        new UpdateTransactionRequest(
            "NVDA",
            "STOCK",
            new BigDecimal("2"),
            new BigDecimal("3307.00"),
            OffsetDateTime.of(2025, 11, 21, 15, 31, 0, 0, ZoneOffset.UTC),
            null,
            "GBM",
            null,
            new BigDecimal("16.53"),
            new BigDecimal("2.64"),
            null);

    transactionService.updateTransaction(userId, txId, withSplit, IDEMPOTENCY_KEY);

    assertThat(transaction.getFee()).isEqualByComparingTo("19.17");
    assertThat(transaction.getBrokerCommission()).isEqualByComparingTo("16.53");
    assertThat(transaction.getBrokerIva()).isEqualByComparingTo("2.64");
    assertThat(transaction.getOtherFees()).isEqualByComparingTo("0.00");
  }

  @Test
  @DisplayName("updateTransaction: solo fee y el monto cambio -> limpia el desglose viejo")
  void updateTransactionFeeOnlyChangedClearsStaleSplit() {
    UUID txId = transaction.getTransactionId();
    transaction.setFee(new BigDecimal("19.17"));
    transaction.setBrokerCommission(new BigDecimal("16.53"));
    transaction.setBrokerIva(new BigDecimal("2.64"));
    transaction.setOtherFees(new BigDecimal("0.00"));
    transaction.setReviewStatus(com.mx.cryptomonitor.transaction.domain.friction.ReviewStatus.OK);
    when(transactionRepository.findByTransactionIdAndUserId(txId, userId))
        .thenReturn(Optional.of(transaction));
    when(transactionRepository.save(any(Transaction.class)))
        .thenAnswer(inv -> inv.getArgument(0, Transaction.class));
    when(portfolioProjectionSyncPort.resolvePortfolioEntryId(eq(userId), any(), eq("BTC"), any()))
        .thenReturn(Optional.of(UUID.randomUUID()));

    UpdateTransactionRequest feeOnly =
        new UpdateTransactionRequest(
            "BTC",
            "CRYPTO",
            new BigDecimal("0.50"),
            new BigDecimal("95000.00"),
            OffsetDateTime.of(2026, 3, 10, 1, 0, 0, 0, ZoneOffset.UTC),
            new BigDecimal("25.00"),
            "nota",
            null);

    transactionService.updateTransaction(userId, txId, feeOnly, IDEMPOTENCY_KEY);

    assertThat(transaction.getFee()).isEqualByComparingTo("25.00");
    assertThat(transaction.getBrokerCommission()).isNull();
    assertThat(transaction.getBrokerIva()).isNull();
    assertThat(transaction.getOtherFees()).isNull();
  }

  @Test
  @DisplayName("updateTransaction: solo fee y el monto NO cambio -> conserva el desglose")
  void updateTransactionFeeOnlyUnchangedPreservesSplit() {
    UUID txId = transaction.getTransactionId();
    transaction.setFee(new BigDecimal("19.17"));
    transaction.setBrokerCommission(new BigDecimal("16.53"));
    transaction.setBrokerIva(new BigDecimal("2.64"));
    transaction.setOtherFees(new BigDecimal("0.00"));
    transaction.setReviewStatus(com.mx.cryptomonitor.transaction.domain.friction.ReviewStatus.OK);
    when(transactionRepository.findByTransactionIdAndUserId(txId, userId))
        .thenReturn(Optional.of(transaction));
    when(transactionRepository.save(any(Transaction.class)))
        .thenAnswer(inv -> inv.getArgument(0, Transaction.class));
    when(portfolioProjectionSyncPort.resolvePortfolioEntryId(eq(userId), any(), eq("BTC"), any()))
        .thenReturn(Optional.of(UUID.randomUUID()));

    UpdateTransactionRequest feeUnchanged =
        new UpdateTransactionRequest(
            "BTC",
            "CRYPTO",
            new BigDecimal("0.50"),
            new BigDecimal("95000.00"),
            OffsetDateTime.of(2026, 3, 10, 1, 0, 0, 0, ZoneOffset.UTC),
            new BigDecimal("19.17"),
            "edito solo la cantidad",
            null);

    transactionService.updateTransaction(userId, txId, feeUnchanged, IDEMPOTENCY_KEY);

    assertThat(transaction.getFee()).isEqualByComparingTo("19.17");
    assertThat(transaction.getBrokerCommission()).isEqualByComparingTo("16.53");
    assertThat(transaction.getBrokerIva()).isEqualByComparingTo("2.64");
  }

  @Test
  @DisplayName("updateTransaction: importada rechaza cambio de comision/IVA (ADR-0007)")
  void updateTransactionRejectsSplitChangeOnImported() {
    UUID txId = UUID.randomUUID();
    Transaction imported =
        Transaction.builder()
            .transactionId(txId)
            .assetSymbol("NVDA")
            .assetType(AssetType.STOCK)
            .transactionType("BUY")
            .quantity(new BigDecimal("2"))
            .pricePerUnit(new BigDecimal("3307.00"))
            .totalValue(new BigDecimal("6614.00"))
            .fee(new BigDecimal("19.17"))
            .brokerCommission(new BigDecimal("16.53"))
            .brokerIva(new BigDecimal("2.64"))
            .transactionDate(OffsetDateTime.of(2025, 11, 21, 15, 31, 0, 0, ZoneOffset.UTC))
            .importSource(ImportSource.GBM_EQUITY)
            .build();
    when(transactionRepository.findByTransactionIdAndUserId(txId, userId))
        .thenReturn(Optional.of(imported));

    UpdateTransactionRequest changeSplit =
        new UpdateTransactionRequest(
            "NVDA",
            "STOCK",
            new BigDecimal("2"),
            new BigDecimal("3307.00"),
            OffsetDateTime.of(2025, 11, 21, 15, 31, 0, 0, ZoneOffset.UTC),
            new BigDecimal("19.17"),
            "nota",
            null,
            new BigDecimal("5.00"),
            new BigDecimal("0.80"),
            null);

    assertThatThrownBy(
            () -> transactionService.updateTransaction(userId, txId, changeSplit, IDEMPOTENCY_KEY))
        .isInstanceOf(
            com.mx.cryptomonitor.transaction.domain.exception
                .ImportedTransactionNotEditableException.class);
    verify(transactionRepository, never()).save(any());
  }

  @Test
  @DisplayName("updateTransaction: rechaza desglose en transaccion no BUY/SELL")
  void updateTransactionRejectsSplitOnNonBuySell() {
    UUID txId = transaction.getTransactionId();
    transaction.setTransactionType("TRANSFER");
    when(transactionRepository.findByTransactionIdAndUserId(txId, userId))
        .thenReturn(Optional.of(transaction));

    UpdateTransactionRequest transferWithSplit =
        new UpdateTransactionRequest(
            "BTC",
            "CRYPTO",
            new BigDecimal("0.50"),
            null,
            OffsetDateTime.of(2026, 3, 12, 8, 45, 0, 0, ZoneOffset.UTC),
            null,
            "nota",
            "TRANSFER_OUT",
            new BigDecimal("1.00"),
            null,
            null);

    assertThatThrownBy(
            () ->
                transactionService.updateTransaction(
                    userId, txId, transferWithSplit, IDEMPOTENCY_KEY))
        .isInstanceOf(
            com.mx.cryptomonitor.transaction.domain.exception.InvalidTransactionException.class)
        .hasMessageContaining("BUY o SELL");
    verify(transactionRepository, never()).save(any());
  }

  @Test
  @DisplayName("updateTransaction: transfer keeps zero price and transfer type")
  void updateTransactionTransferUsesZeroPriceAndTotal() {
    UUID txId = transaction.getTransactionId();
    transaction.setTransactionType("TRANSFER");
    transaction.setPricePerUnit(BigDecimal.ZERO);
    transaction.setTotalValue(BigDecimal.ZERO);

    UpdateTransactionRequest request =
        new UpdateTransactionRequest(
            "btc",
            "CRYPTO",
            new BigDecimal("0.75"),
            null,
            OffsetDateTime.of(2026, 3, 12, 8, 45, 0, 0, ZoneOffset.UTC),
            new BigDecimal("0.0002"),
            "updated transfer",
            "transfer_out");

    when(transactionRepository.findByTransactionIdAndUserId(txId, userId))
        .thenReturn(Optional.of(transaction));
    when(transactionRepository.save(any(Transaction.class)))
        .thenAnswer(invocation -> invocation.getArgument(0, Transaction.class));
    when(portfolioProjectionSyncPort.resolvePortfolioEntryId(eq(userId), any(), eq("BTC"), any()))
        .thenReturn(Optional.of(UUID.randomUUID()));

    TransactionResponse response =
        transactionService.updateTransaction(userId, txId, request, IDEMPOTENCY_KEY);

    assertThat(response.assetSymbol()).isEqualTo("BTC");
    assertThat(response.transactionType()).isEqualTo("TRANSFER");
    assertThat(response.pricePerUnit()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(response.totalValue()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(transaction.getTransferType()).isEqualTo("TRANSFER_OUT");
  }

  @Test
  @DisplayName("updateTransaction: throws when transfer type is missing for transfer")
  void updateTransactionTransferRejectsMissingTransferType() {
    UUID txId = transaction.getTransactionId();
    transaction.setTransactionType("TRANSFER");

    UpdateTransactionRequest request =
        new UpdateTransactionRequest(
            "BTC",
            "CRYPTO",
            new BigDecimal("0.50"),
            null,
            OffsetDateTime.of(2026, 3, 12, 8, 45, 0, 0, ZoneOffset.UTC),
            BigDecimal.ZERO,
            "updated transfer",
            null);

    when(transactionRepository.findByTransactionIdAndUserId(txId, userId))
        .thenReturn(Optional.of(transaction));

    assertThatThrownBy(
            () -> transactionService.updateTransaction(userId, txId, request, IDEMPOTENCY_KEY))
        .isInstanceOf(
            com.mx.cryptomonitor.transaction.domain.exception.InvalidTransactionException.class)
        .hasMessageContaining("tipo de transferencia");

    verify(transactionRepository, never()).save(any(Transaction.class));
    verify(portfolioProjectionSyncPort, never()).reconcileUserPortfolio(any(UUID.class));
  }

  @Test
  @DisplayName("updateTransaction: throws when transaction does not exist")
  void updateTransactionNotFound() {
    UUID txId = UUID.randomUUID();
    UpdateTransactionRequest request =
        new UpdateTransactionRequest(
            "BTC",
            "CRYPTO",
            new BigDecimal("0.50"),
            new BigDecimal("95000.00"),
            OffsetDateTime.of(2026, 3, 12, 8, 45, 0, 0, ZoneOffset.UTC),
            BigDecimal.ZERO,
            "updated tx",
            null);

    when(transactionRepository.findByTransactionIdAndUserId(txId, userId))
        .thenReturn(Optional.empty());

    assertThatThrownBy(
            () -> transactionService.updateTransaction(userId, txId, request, IDEMPOTENCY_KEY))
        .isInstanceOf(TransactionNotFoundException.class);
  }

  @Test
  @DisplayName("updateTransaction: succeeds even when reconciled portfolio entry is absent")
  void updateTransactionAllowsMissingPortfolioEntryAfterReconcile() {
    UUID txId = transaction.getTransactionId();
    UpdateTransactionRequest request =
        new UpdateTransactionRequest(
            "ETH",
            "CRYPTO",
            new BigDecimal("1.00"),
            new BigDecimal("2500.00"),
            OffsetDateTime.of(2026, 3, 12, 8, 45, 0, 0, ZoneOffset.UTC),
            BigDecimal.ZERO,
            "updated tx",
            null);

    when(transactionRepository.findByTransactionIdAndUserId(txId, userId))
        .thenReturn(Optional.of(transaction));
    when(transactionRepository.save(any(Transaction.class)))
        .thenAnswer(invocation -> invocation.getArgument(0, Transaction.class));
    when(portfolioProjectionSyncPort.resolvePortfolioEntryId(eq(userId), any(), eq("ETH"), any()))
        .thenReturn(Optional.empty());

    TransactionResponse response =
        transactionService.updateTransaction(userId, txId, request, IDEMPOTENCY_KEY);

    assertThat(response.assetSymbol()).isEqualTo("ETH");
    verify(portfolioProjectionSyncPort).reconcileUserPortfolio(userId);
  }

  @Test
  @DisplayName("deleteTransactionById: throws when not found")
  void deleteTransactionByIdNotFound() {
    UUID txId = UUID.randomUUID();
    when(transactionRepository.findByTransactionIdAndUserId(txId, userId))
        .thenReturn(Optional.empty());

    assertThatThrownBy(
            () -> transactionService.deleteTransactionById(userId, txId, IDEMPOTENCY_KEY))
        .isInstanceOf(TransactionNotFoundException.class);
  }
}
