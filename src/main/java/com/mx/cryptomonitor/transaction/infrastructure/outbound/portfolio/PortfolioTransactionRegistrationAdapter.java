package com.mx.cryptomonitor.transaction.infrastructure.outbound.portfolio;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.marketdata.application.port.out.MarketZoneQueryPort;
import com.mx.cryptomonitor.portfolio.application.port.in.PortfolioEntryPort;
import com.mx.cryptomonitor.portfolio.application.port.in.PortfolioLookupPort;
import com.mx.cryptomonitor.portfolio.application.port.in.PortfolioTransactionCommand;
import com.mx.cryptomonitor.shared.identity.ListingMarkets;
import com.mx.cryptomonitor.transaction.application.dto.request.TransactionRequest;
import com.mx.cryptomonitor.transaction.application.dto.response.TransactionResponse;
import com.mx.cryptomonitor.transaction.application.mapper.TransactionMapper;
import com.mx.cryptomonitor.transaction.application.port.out.TransactionRegistrationPort;
import com.mx.cryptomonitor.transaction.application.service.TransactionListingIdentityService;
import com.mx.cryptomonitor.transaction.domain.exception.InvalidTransactionException;
import com.mx.cryptomonitor.transaction.domain.model.AssetType;
import com.mx.cryptomonitor.transaction.domain.model.OperationTimestamps;
import com.mx.cryptomonitor.transaction.domain.model.Transaction;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;
import com.mx.cryptomonitor.user.domain.exception.UserNotFoundException;
import com.mx.cryptomonitor.user.domain.model.User;
import com.mx.cryptomonitor.user.domain.repository.UserRepository;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
public class PortfolioTransactionRegistrationAdapter implements TransactionRegistrationPort {

  private final UserRepository userRepository;
  private final PortfolioEntryPort portfolioEntryPort;
  private final TransactionRepository transactionRepository;
  private final TransactionMapper transactionMapper;
  private final MarketZoneQueryPort marketZoneQuery;
  private final TransactionListingIdentityService listingIdentity;
  private final PortfolioLookupPort portfolioLookupPort;

  @Autowired
  public PortfolioTransactionRegistrationAdapter(
      UserRepository userRepository,
      PortfolioEntryPort portfolioEntryPort,
      TransactionRepository transactionRepository,
      TransactionMapper transactionMapper,
      MarketZoneQueryPort marketZoneQuery,
      TransactionListingIdentityService listingIdentity,
      ObjectProvider<PortfolioLookupPort> portfolioLookupPort) {
    this(
        userRepository,
        portfolioEntryPort,
        transactionRepository,
        transactionMapper,
        marketZoneQuery,
        listingIdentity,
        portfolioLookupPort == null ? null : portfolioLookupPort.getIfAvailable());
  }

  public PortfolioTransactionRegistrationAdapter(
      UserRepository userRepository,
      PortfolioEntryPort portfolioEntryPort,
      TransactionRepository transactionRepository,
      TransactionMapper transactionMapper,
      MarketZoneQueryPort marketZoneQuery,
      TransactionListingIdentityService listingIdentity) {
    this(
        userRepository,
        portfolioEntryPort,
        transactionRepository,
        transactionMapper,
        marketZoneQuery,
        listingIdentity,
        (PortfolioLookupPort) null);
  }

  private PortfolioTransactionRegistrationAdapter(
      UserRepository userRepository,
      PortfolioEntryPort portfolioEntryPort,
      TransactionRepository transactionRepository,
      TransactionMapper transactionMapper,
      MarketZoneQueryPort marketZoneQuery,
      TransactionListingIdentityService listingIdentity,
      PortfolioLookupPort portfolioLookupPort) {
    this.userRepository = userRepository;
    this.portfolioEntryPort = portfolioEntryPort;
    this.transactionRepository = transactionRepository;
    this.transactionMapper = transactionMapper;
    this.marketZoneQuery = marketZoneQuery;
    this.listingIdentity = listingIdentity;
    this.portfolioLookupPort = portfolioLookupPort;
  }

  @Override
  @Transactional
  public TransactionResponse registerTransaction(UUID userId, TransactionRequest request) {

    validateTransactionRequest(request);

    User user =
        userRepository
            .findById(userId)
            .orElseThrow(() -> new UserNotFoundException("Usuario no encontrado: " + userId));

    UUID portfolioId =
        portfolioLookupPort != null
            ? portfolioLookupPort.resolveTargetPortfolioId(userId, request.portfolioId(), false)
            : request.portfolioId();

    UUID portfolioEntryId =
        portfolioEntryPort.applyTransaction(
            userId, toPortfolioTransactionCommand(request, portfolioId));

    Transaction transaction = createTransaction(request, user, portfolioEntryId, portfolioId);
    listingIdentity.stampOnRegistration(transaction);
    transactionRepository.save(transaction);
    listingIdentity.requestAfterRegistration(transaction);

    return transactionMapper.toResponse(transaction);
  }

  private void validateTransactionRequest(TransactionRequest request) {
    validateOperationDate(request);
    boolean isDividend = "DIVIDEND".equalsIgnoreCase(request.transactionType());
    if (!isDividend
        && request.assetType() != null
        && com.mx.cryptomonitor.transaction.domain.model.AssetType.INDEX == request.assetType()) {
      throw new InvalidTransactionException(
          "El tipo de activo INDEX no puede ser transaccionado directamente");
    }
    if (!isDividend && request.quantity().compareTo(BigDecimal.ZERO) <= 0) {
      throw new InvalidTransactionException("La cantidad debe ser mayor que cero");
    }
    if (!"BUY".equalsIgnoreCase(request.transactionType())
        && !"SELL".equalsIgnoreCase(request.transactionType())
        && !"TRANSFER".equalsIgnoreCase(request.transactionType())
        && !isDividend) {
      throw new InvalidTransactionException(
          "Tipo de transaccion invalido: " + request.transactionType());
    }
    if ("TRANSFER".equalsIgnoreCase(request.transactionType())
        && request.transferType() != null
        && !"TRANSFER_IN".equalsIgnoreCase(request.transferType())
        && !"TRANSFER_OUT".equalsIgnoreCase(request.transferType())) {
      throw new InvalidTransactionException(
          "Tipo de transferencia invalido: " + request.transferType());
    }
  }

  private void validateOperationDate(TransactionRequest request) {
    if (request.localExecutionTime() == null) {
      if (request.transactionDate() == null) {
        throw new InvalidTransactionException(
            "La fecha de operacion es obligatoria: envia localExecutionTime o transactionDate");
      }
      return;
    }
    // Sin bolsa no hay zona, y suponer una guardaria otra hora que la del comprobante.
    if (request.assetType() == AssetType.CRYPTO) {
      throw new InvalidTransactionException(
          "Una cripto no tiene bolsa: envia transactionDate en lugar de localExecutionTime");
    }
    if (zoneOfListing(request).isEmpty()) {
      throw new InvalidTransactionException(
          "No se pudo determinar la bolsa de la operacion: envia currency o exchange");
    }
  }

  private PortfolioTransactionCommand toPortfolioTransactionCommand(
      TransactionRequest request, UUID portfolioId) {

    return new PortfolioTransactionCommand(
        request.assetSymbol(),
        request.assetType().toString(),
        request.transactionType(),
        request.transferType(),
        request.quantity(),
        request.totalValue(),
        request.pricePerUnit(),
        request.currency(),
        portfolioId);
  }

  private Transaction createTransaction(
      TransactionRequest request, User user, UUID portfolioEntryId, UUID portfolioId) {
    Transaction transaction = transactionMapper.toEntity(request);
    transaction.setUser(user);
    transaction.setPortfolioEntryId(portfolioEntryId);
    transaction.setPortfolioId(portfolioId);
    transaction.setTransactionDate(request.transactionDate());
    transaction.setTotalValue(request.totalValue());
    transaction.setTransferType(request.transferType());
    applyOperationBinomial(transaction, request);
    return transaction;
  }

  /**
   * ADR-0040 F4: la zona sale de la bolsa del listado cuando se puede saber (una operación de
   * NASDAQ sin moneda ya es de Nueva York); si no, de la moneda/exchange como antes (ADR-0013).
   */
  private java.util.Optional<String> zoneOfListing(TransactionRequest request) {
    return ListingMarkets.mic(request.exchange(), request.currency())
        .flatMap(marketZoneQuery::zoneIdForMic)
        .or(() -> marketZoneQuery.zoneIdFor(request.currency(), request.exchange()));
  }

  /**
   * ADR-0013: fija el binomio de operacion (wall-clock + zona IANA) para altas manuales y
   * statements (crypto -> UTC; lo demas por mercado del activo). El path importado
   * DriveWealth/GBM-equity lo sobreescribe despues con la hora de ejecucion real del comprobante.
   */
  private void applyOperationBinomial(Transaction transaction, TransactionRequest request) {
    if (request.localExecutionTime() != null) {
      OperationTimestamps.apply(
          transaction, request.localExecutionTime(), zoneOfListing(request).orElseThrow());
      transaction.setTransactionDate(transaction.getExecutedAtUtc());
      return;
    }
    OffsetDateTime transactionDate = request.transactionDate();
    String zoneId =
        request.assetType() == AssetType.CRYPTO ? "UTC" : zoneOfListing(request).orElse("UTC");
    LocalDateTime localExecutionTime =
        transactionDate.atZoneSameInstant(ZoneId.of(zoneId)).toLocalDateTime();
    OperationTimestamps.apply(transaction, localExecutionTime, zoneId);
  }
}
