package com.mx.cryptomonitor.transaction.domain.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.mx.cryptomonitor.transaction.domain.friction.FrictionBreakdown;
import com.mx.cryptomonitor.transaction.domain.friction.ReviewReason;
import com.mx.cryptomonitor.transaction.domain.friction.ReviewStatus;
import com.mx.cryptomonitor.user.domain.model.User;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Entity
@org.hibernate.annotations.SQLRestriction("deleted_at IS NULL")
@Table(name = "transaction")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Transaction {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  @Column(name = "transaction_id", nullable = false, updatable = false)
  private UUID transactionId;

  @ManyToOne
  @JoinColumn(name = "user_id", nullable = false)
  private User user;

  @Column(name = "portfolio_entry_id", nullable = false)
  private UUID portfolioEntryId;

  // ADR-0052: espacio de trabajo dueño de la operación (NOT NULL en Flyway).
  @Column(name = "portfolio_id")
  private UUID portfolioId;

  // ADR-0052 R8: borrado lógico coordinado con el portafolio; excluido de toda lectura.
  @Column(name = "deleted_at")
  private OffsetDateTime deletedAt;

  @Column(name = "asset_symbol", nullable = false, length = 10)
  private String assetSymbol;

  @Column(name = "asset_type", nullable = false, length = 20)
  @Enumerated(EnumType.STRING)
  private AssetType assetType;

  @Column(name = "transaction_type", nullable = false, length = 10)
  private String transactionType;

  @Column(name = "transfer_type", length = 20)
  private String transferType;

  @Column(name = "quantity", nullable = false, precision = 18, scale = 8)
  private BigDecimal quantity;

  @Column(name = "price_per_unit", nullable = false, precision = 18, scale = 8)
  private BigDecimal pricePerUnit;

  @Column(name = "total_value", nullable = false, precision = 18, scale = 8)
  private BigDecimal totalValue;

  @Column(name = "transaction_date")
  private OffsetDateTime transactionDate = OffsetDateTime.now(ZoneOffset.UTC);

  // ADR-0013: binomio inmutable del evento de operacion bursatil (wall-clock de la plaza + nombre
  // IANA de la zona). Es la fuente de verdad; executedAtUtc es el instante derivado para orden.
  @Column(name = "local_execution_time")
  private LocalDateTime localExecutionTime;

  @Column(name = "execution_zone_id", length = 64)
  private String executionZoneId;

  @Column(name = "executed_at_utc")
  private OffsetDateTime executedAtUtc;

  @Column(name = "fee", precision = 18, scale = 8)
  private BigDecimal fee = BigDecimal.ZERO;

  @Column(name = "broker_commission", precision = 18, scale = 8)
  private BigDecimal brokerCommission;

  @Column(name = "broker_iva", precision = 18, scale = 8)
  private BigDecimal brokerIva;

  @Column(name = "other_fees", precision = 18, scale = 8)
  private BigDecimal otherFees;

  @Column(name = "review_status", length = 20)
  @Enumerated(EnumType.STRING)
  private ReviewStatus reviewStatus;

  @Column(name = "review_reason", length = 30)
  @Enumerated(EnumType.STRING)
  private ReviewReason reviewReason;

  // ADR-0045 D1: lo que dice el comprobante. settledAmount, si existe, ES el costo o lo recibido.
  @Column(name = "settled_amount", precision = 19, scale = 4)
  private BigDecimal settledAmount;

  @Column(name = "reported_gross_amount", precision = 19, scale = 4)
  private BigDecimal reportedGrossAmount;

  @Column(name = "settlement_adjustment", precision = 19, scale = 4)
  private BigDecimal settlementAdjustment;

  @Column(name = "settled_amount_source", length = 20)
  @Enumerated(EnumType.STRING)
  private SettledAmountSource settledAmountSource;

  @Column(name = "settlement_date")
  private LocalDate settlementDate;

  // ADR-0047 D6: tasas con las que el sistema calculó la fricción. Nulas si los montos los capturó
  // el usuario.
  @Column(name = "applied_commission_rate", precision = 12, scale = 8)
  private BigDecimal appliedCommissionRate;

  @Column(name = "applied_vat_rate", precision = 9, scale = 6)
  private BigDecimal appliedVatRate;

  @Column(name = "applied_fee_publication_id")
  private UUID appliedFeePublicationId;

  @Column(name = "applied_tax_publication_id")
  private UUID appliedTaxPublicationId;

  @Builder.Default
  @Column(name = "import_source", length = 20, nullable = false)
  @Enumerated(EnumType.STRING)
  private ImportSource importSource = ImportSource.MANUAL;

  @Builder.Default
  @Column(name = "realized_pnl", precision = 18, scale = 8)
  private BigDecimal realizedPnl = BigDecimal.ZERO;

  @Column(name = "asset_name", length = 255)
  private String assetName;

  @Column(name = "exchange", length = 20)
  private String exchange;

  @Column(name = "broker", length = 50)
  private String broker;

  @Column(name = "currency", length = 3)
  private String currency;

  // ADR-0040 F2: identidad del listado. Se llenan al registrar si el listado ya se conoce, o
  // después, cuando asset lo resuelve.
  @Column(name = "share_class_figi", length = 12)
  private String shareClassFigi;

  @Column(name = "composite_figi", length = 12)
  private String compositeFigi;

  @Column(name = "mic", length = 4)
  private String mic;

  @Column(name = "quote_currency", length = 3)
  private String quoteCurrency;

  @Column(name = "face_value", precision = 18, scale = 8)
  private BigDecimal faceValue;

  @Column(name = "maturity_date")
  private LocalDate maturityDate;

  @Column(name = "coupon_rate", precision = 8, scale = 4)
  private BigDecimal couponRate;

  @Column(name = "auto_reinvestment", nullable = false)
  private boolean autoReinvestment;

  @Column(name = "notes")
  private String notes;

  @Column(name = "created_at", nullable = false, updatable = false)
  private OffsetDateTime createdAt = OffsetDateTime.now(ZoneOffset.UTC);

  @Column(name = "updated_at", nullable = false)
  private OffsetDateTime updatedAt = OffsetDateTime.now(ZoneOffset.UTC);

  @JsonCreator
  public Transaction(@JsonProperty("transactionDate") OffsetDateTime transactionDate) {
    this.transactionDate =
        (transactionDate != null) ? transactionDate : OffsetDateTime.now(ZoneOffset.UTC);
  }

  /**
   * Moneda en que está expresado el precio de la operación (ADR-0040 F4): la que dice la operación;
   * si no dice ninguna, la moneda de cotización de su listado (F2), solo para EUA (USD) y México
   * (MXN). Un precio en peniques (GBX) no se asume: queda null, como antes.
   */
  public String pricingCurrency() {
    if (currency != null && !currency.isBlank()) {
      return currency;
    }
    if ("USD".equalsIgnoreCase(quoteCurrency) || "MXN".equalsIgnoreCase(quoteCurrency)) {
      return quoteCurrency.toUpperCase(java.util.Locale.ROOT);
    }
    return currency;
  }

  public void applyFriction(FrictionBreakdown breakdown) {
    this.fee = breakdown.totalFrictionCost();
    this.brokerCommission = breakdown.brokerCommission();
    this.brokerIva = breakdown.brokerIva();
    this.otherFees = breakdown.otherFees();
    this.reviewStatus = breakdown.reviewStatus();
    this.reviewReason = null;
    // Montos nuevos: el sello anterior ya no los describe. Quien los calculó con el tarifario
    // vuelve a sellar enseguida (stampRates).
    clearRateStamp();
  }

  /** Guarda con qué tasas calculó el sistema la fricción (ADR-0047 D6). */
  public void stampRates(RateStamp stamp) {
    this.appliedCommissionRate = stamp.commissionRate();
    this.appliedVatRate = stamp.vatRate();
    this.appliedFeePublicationId = stamp.feePublicationId();
    this.appliedTaxPublicationId = stamp.taxPublicationId();
  }

  public void clearRateStamp() {
    this.appliedCommissionRate = null;
    this.appliedVatRate = null;
    this.appliedFeePublicationId = null;
    this.appliedTaxPublicationId = null;
  }

  /**
   * Un IVA en una operación fuera de México se acepta, porque manda el comprobante, pero queda en
   * revisión con su motivo (ADR-0005 rev. 2026-11-29). Si ya no aplica, se quita ese motivo.
   */
  public void flagIvaOutsideMexico() {
    String currency = pricingCurrency();
    boolean outsideMexico =
        brokerIva != null
            && brokerIva.signum() > 0
            && (currency == null || !"MXN".equalsIgnoreCase(currency.trim()));
    if (outsideMexico) {
      this.reviewStatus = ReviewStatus.REQUIERE_REVISION;
      this.reviewReason = ReviewReason.IVA_OUTSIDE_MX;
    } else if (reviewReason == ReviewReason.IVA_OUTSIDE_MX) {
      this.reviewReason = null;
      this.reviewStatus = ReviewStatus.OK;
    }
  }

  /**
   * Descarta el desglose fino de friccion (comision/IVA/otros/estado) dejando solo el {@code fee}
   * plano. Se usa al editar una MANUAL con fee plano cuyo monto cambio: el desglose viejo ya no
   * cuadra con el nuevo fee (ver ADR-0005, semantica de edicion).
   */
  public void clearFrictionBreakdown() {
    this.brokerCommission = null;
    this.brokerIva = null;
    this.otherFees = null;
    this.reviewStatus = null;
    this.reviewReason = null;
    clearRateStamp();
  }

  /**
   * El efectivo de la operación, la única regla del costo (ADR-0045 D2): lo que salió en una compra
   * y lo que entró en una venta, rescate o dividendo. Con neto del comprobante es ese neto; sin él,
   * el camino de siempre ({@code total_value ± fee}). Nunca null; una transferencia no mueve
   * efectivo y da cero.
   *
   * <p>Un dividendo derivado no descuenta la retención, que vive en {@code DividendDetail}: para
   * eso está {@link #settledCash(BigDecimal)}.
   */
  public BigDecimal settledCash() {
    return settledCash(null);
  }

  /**
   * @param dividendTaxWithheld retención del dividendo ({@code DividendDetail.taxWithheld}); solo
   *     se usa en un DIVIDEND sin neto del comprobante
   */
  public BigDecimal settledCash(BigDecimal dividendTaxWithheld) {
    String type = transactionType == null ? "" : transactionType.trim().toUpperCase(Locale.ROOT);
    if (!CASH_TYPES.contains(type)) {
      return BigDecimal.ZERO;
    }
    if (settledAmount != null) {
      return settledAmount;
    }
    BigDecimal total = totalValue != null ? totalValue : BigDecimal.ZERO;
    if (total.signum() <= 0 && ("BUY".equals(type) || "SELL".equals(type))) {
      // Registros viejos sin total_value: el bruto es cantidad × precio, como antes de ADR-0045.
      total = orZero(quantity).multiply(orZero(pricePerUnit));
    }
    BigDecimal charges = fee != null ? fee : BigDecimal.ZERO;
    return switch (type) {
      case "BUY" -> total.add(charges);
      case "DIVIDEND" -> total
          .subtract(charges)
          .subtract(dividendTaxWithheld != null ? dividendTaxWithheld : BigDecimal.ZERO);
      default -> total.subtract(charges);
    };
  }

  /**
   * Guarda el neto del comprobante (ADR-0045 D1, D4). En una compra o venta la comisión pasa a ser
   * {@code |neto − bruto|} para que {@code bruto ± fee} dé el neto exacto, y lo que el desglose no
   * explique queda en {@code settlementAdjustment}. Los montos se guardan en valor absoluto: el
   * sentido lo da el tipo de operación.
   *
   * <p>El bruto es, en este orden:
   *
   * <ol>
   *   <li>el que reporta el comprobante;
   *   <li>{@code total_value}, si ya está en centavos exactos (BMV: precio a centavos × títulos
   *       enteros): ese es el bruto del broker, y una comisión distinta va al ajuste;
   *   <li>con fracciones de centavo (títulos fraccionarios), el que se deduce del neto y el
   *       desglose: {@code neto − cargos} en una compra, {@code neto + cargos} en una venta. Es lo
   *       que el broker redondeó: WETO 377.13248 × 0.11 = 41.4845728, comprobante 41.48 + 0.10 =
   *       41.58.
   * </ol>
   *
   * @param reportedGross bruto o principal del comprobante; null si no lo trae
   * @param date fecha de liquidación; null si el comprobante no la trae
   */
  public void applySettlement(
      BigDecimal settled, BigDecimal reportedGross, SettledAmountSource source, LocalDate date) {
    if (settled == null || source == null) {
      return;
    }
    this.settledAmount = settled.abs().setScale(SETTLED_SCALE, RoundingMode.HALF_UP);
    this.reportedGrossAmount =
        reportedGross != null
            ? reportedGross.abs().setScale(SETTLED_SCALE, RoundingMode.HALF_UP)
            : null;
    this.settledAmountSource = source;
    if (date != null) {
      this.settlementDate = date;
    }
    this.settlementAdjustment = null;
    String type = transactionType == null ? "" : transactionType.trim().toUpperCase(Locale.ROOT);
    if (!"BUY".equals(type) && !"SELL".equals(type)) {
      return;
    }
    boolean hasBreakdown = brokerCommission != null || brokerIva != null || otherFees != null;
    BigDecimal explained = orZero(brokerCommission).add(orZero(brokerIva)).add(orZero(otherFees));
    BigDecimal computedGross = totalValue != null ? totalValue : BigDecimal.ZERO;
    if (reportedGrossAmount == null && hasBreakdown && !inExactCents(computedGross)) {
      BigDecimal deduced =
          "BUY".equals(type) ? settledAmount.subtract(explained) : settledAmount.add(explained);
      if (deduced.signum() > 0) {
        this.reportedGrossAmount = deduced.setScale(SETTLED_SCALE, RoundingMode.HALF_UP);
      }
    }
    BigDecimal gross = reportedGrossAmount != null ? reportedGrossAmount : computedGross;
    this.fee = settledAmount.subtract(gross).abs();
    if (!hasBreakdown) {
      return;
    }
    BigDecimal residual = fee.subtract(explained);
    this.settlementAdjustment =
        residual.signum() == 0 ? null : residual.setScale(SETTLED_SCALE, RoundingMode.HALF_UP);
  }

  /**
   * Quita el neto del comprobante: la operación vuelve al camino derivado (ADR-0045 D6). La fecha
   * de liquidación se va con él, porque describía ese comprobante.
   */
  public void clearSettlement() {
    this.settledAmount = null;
    this.reportedGrossAmount = null;
    this.settlementAdjustment = null;
    this.settledAmountSource = null;
    this.settlementDate = null;
  }

  public boolean hasSettledAmount() {
    return settledAmount != null;
  }

  private static BigDecimal orZero(BigDecimal value) {
    return value != null ? value : BigDecimal.ZERO;
  }

  private static boolean inExactCents(BigDecimal amount) {
    return amount.stripTrailingZeros().scale() <= 2;
  }

  private static final int SETTLED_SCALE = 4;
  private static final java.util.Set<String> CASH_TYPES =
      java.util.Set.of("BUY", "SELL", "REDEEM", "DIVIDEND");
}
