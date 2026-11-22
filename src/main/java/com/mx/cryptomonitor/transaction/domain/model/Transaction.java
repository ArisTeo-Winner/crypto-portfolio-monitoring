package com.mx.cryptomonitor.transaction.domain.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.mx.cryptomonitor.transaction.domain.friction.FrictionBreakdown;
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
  }
}
