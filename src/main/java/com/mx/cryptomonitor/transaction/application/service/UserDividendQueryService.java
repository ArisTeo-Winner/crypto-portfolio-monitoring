package com.mx.cryptomonitor.transaction.application.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.mx.cryptomonitor.asset.application.port.in.AssetCatalogQueryPort;
import com.mx.cryptomonitor.asset.application.port.in.AssetCatalogQueryPort.AssetDisplay;
import com.mx.cryptomonitor.portfolio.application.port.in.PortfolioLookupPort;
import com.mx.cryptomonitor.transaction.application.dto.response.UserDividendResponse;
import com.mx.cryptomonitor.transaction.application.port.in.GetUserDividendsUseCase;
import com.mx.cryptomonitor.transaction.domain.model.DividendDetail;
import com.mx.cryptomonitor.transaction.domain.model.Transaction;
import com.mx.cryptomonitor.transaction.domain.repository.DividendDetailRepository;

/**
 * Read-model de ingresos por dividendo del usuario (ADR-0029). Lee los dividendos ya recibidos
 * (fecha de pago &lt;= hoy) del usuario y los presenta como "Mis Dividendos", con nombre/logo del
 * catalogo. No recalcula nada: el accrual (ADR-0024/0027) ya dejo el monto por usuario.
 */
@Service
public class UserDividendQueryService implements GetUserDividendsUseCase {

  private static final int SHARES_SCALE = 8;

  private final DividendDetailRepository dividendDetailRepository;
  private final AssetCatalogQueryPort assetCatalogQueryPort;
  private final PortfolioLookupPort portfolioLookupPort;

  @org.springframework.beans.factory.annotation.Autowired
  public UserDividendQueryService(
      DividendDetailRepository dividendDetailRepository,
      AssetCatalogQueryPort assetCatalogQueryPort,
      org.springframework.beans.factory.ObjectProvider<PortfolioLookupPort> portfolioLookupPort) {
    this(
        dividendDetailRepository,
        assetCatalogQueryPort,
        portfolioLookupPort == null ? null : portfolioLookupPort.getIfAvailable());
  }

  public UserDividendQueryService(
      DividendDetailRepository dividendDetailRepository,
      AssetCatalogQueryPort assetCatalogQueryPort) {
    this(dividendDetailRepository, assetCatalogQueryPort, (PortfolioLookupPort) null);
  }

  private UserDividendQueryService(
      DividendDetailRepository dividendDetailRepository,
      AssetCatalogQueryPort assetCatalogQueryPort,
      PortfolioLookupPort portfolioLookupPort) {
    this.dividendDetailRepository = dividendDetailRepository;
    this.assetCatalogQueryPort = assetCatalogQueryPort;
    this.portfolioLookupPort = portfolioLookupPort;
  }

  @Override
  public List<UserDividendResponse> getUserDividends(UUID userId) {
    return getUserDividends(userId, null);
  }

  @Override
  public List<UserDividendResponse> getUserDividends(UUID userId, String portfolioId) {
    List<DividendDetail> details;
    if (portfolioLookupPort != null) {
      List<UUID> portfolioIds =
          portfolioLookupPort.resolveReadScope(userId, portfolioId).portfolioIds();
      details =
          portfolioIds.isEmpty()
              ? List.of()
              : dividendDetailRepository.findUserDividendsByPortfolioIds(
                  userId, portfolioIds, now());
    } else {
      details = dividendDetailRepository.findUserDividends(userId, now());
    }
    if (details.isEmpty()) {
      return List.of();
    }
    Map<String, AssetDisplay> display =
        assetCatalogQueryPort.findDisplayBySymbols(
            details.stream()
                .map(d -> d.getTransaction().getAssetSymbol())
                .collect(Collectors.toSet()));
    return details.stream().map(d -> toResponse(d, display)).toList();
  }

  private UserDividendResponse toResponse(
      DividendDetail detail, Map<String, AssetDisplay> display) {
    Transaction tx = detail.getTransaction();
    String symbol = tx.getAssetSymbol();
    AssetDisplay d = symbol == null ? null : display.get(symbol.toUpperCase());

    BigDecimal gross = orZero(tx.getTotalValue());
    BigDecimal tax = orZero(detail.getTaxWithheld());
    BigDecimal amountPerShare = detail.getAmountPerShare();
    BigDecimal shares =
        (amountPerShare != null && amountPerShare.signum() > 0)
            ? gross.divide(amountPerShare, SHARES_SCALE, RoundingMode.HALF_UP)
            : null;

    return new UserDividendResponse(
        symbol,
        d != null ? d.name() : null,
        d != null ? d.logoUrl() : null,
        detail.getExDividendDate(),
        tx.getTransactionDate(),
        shares,
        amountPerShare,
        gross,
        tax,
        // ADR-0045 F3: lo recibido es el neto del comprobante si existe; si no, bruto − retención.
        tx.settledCash(detail.getTaxWithheld()),
        detail.getDividendType() == null ? null : detail.getDividendType().name(),
        tx.pricingCurrency(),
        tx.getPortfolioId());
  }

  private static BigDecimal orZero(BigDecimal value) {
    return value == null ? BigDecimal.ZERO : value;
  }

  protected OffsetDateTime now() {
    return OffsetDateTime.now(ZoneOffset.UTC);
  }
}
