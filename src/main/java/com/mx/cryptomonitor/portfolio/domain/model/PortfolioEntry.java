package com.mx.cryptomonitor.portfolio.domain.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.UpdateTimestamp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Entity
// ADR-0040 F2: solo escribe las columnas que cambiaron. Sin esto, guardar la posición desde el
// recálculo de precios pisaría con null la identidad que transaction selló entre la lectura y la
// escritura.
@DynamicUpdate
@Table(
    name = "portfolio_entry",
    uniqueConstraints =
        @UniqueConstraint(columnNames = {"portfolio_id", "asset_symbol", "position_currency"}))
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PortfolioEntry {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  @Column(name = "portfolio_entry_id", nullable = false, updatable = false)
  private UUID portfolioEntryId;

  @Column(name = "user_id", nullable = false)
  private UUID userId;

  // ADR-0052: espacio de trabajo dueño de la posición. NOT NULL en Flyway; nullable en el mapeo
  // hasta que toda la proyección sea por portafolio (F1b).
  @Column(name = "portfolio_id")
  private UUID portfolioId;

  @Column(name = "asset_symbol", nullable = false, length = 10)
  private String assetSymbol;

  @Column(name = "asset_type", nullable = false, length = 20)
  private String assetType;

  // ADR-0032 D2: moneda de las operaciones de la posición. Costo, valor y P&L de la fila están en
  // esta moneda; la conversión a la moneda del usuario se hace al presentar.
  @Builder.Default
  @Column(name = "position_currency", nullable = false, length = 3)
  private String positionCurrency = "USD";

  @Column(name = "total_quantity", nullable = false, precision = 18, scale = 8)
  private BigDecimal totalQuantity = BigDecimal.ZERO;

  @Column(name = "total_invested", nullable = false, precision = 18, scale = 2)
  private BigDecimal totalInvested = BigDecimal.ZERO;

  @Column(name = "average_price_per_unit", nullable = false, precision = 18, scale = 8)
  private BigDecimal averagePricePerUnit = BigDecimal.ZERO;

  @Column(name = "last_transaction_price", precision = 18, scale = 8)
  private BigDecimal lastTransactionPrice;

  @Column(name = "current_value", precision = 18, scale = 2)
  private BigDecimal currentValue;

  @Column(name = "total_profit_loss", precision = 18, scale = 2)
  private BigDecimal totalProfitLoss;

  // ADR-0040 F2: identidad del listado. La sella transaction según las operaciones de la posición.
  @Column(name = "share_class_figi", length = 12)
  private String shareClassFigi;

  @Column(name = "composite_figi", length = 12)
  private String compositeFigi;

  @Column(name = "mic", length = 4)
  private String mic;

  @Column(name = "quote_currency", length = 3)
  private String quoteCurrency;

  @UpdateTimestamp
  @Column(name = "last_updated", nullable = false)
  private LocalDateTime lastUpdated;

  @Column(name = "created_at", nullable = false, updatable = false)
  private final LocalDateTime createdAt = LocalDateTime.now();

  @Column(name = "updated_at", nullable = false)
  private LocalDateTime updatedAt = LocalDateTime.now();

  @Version private Long version;
}
