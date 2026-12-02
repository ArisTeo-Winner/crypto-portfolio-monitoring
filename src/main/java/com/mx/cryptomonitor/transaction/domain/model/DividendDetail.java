package com.mx.cryptomonitor.transaction.domain.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "dividend_detail")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DividendDetail {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  @Column(name = "id", nullable = false, updatable = false)
  private UUID id;

  @OneToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "transaction_id", nullable = false, unique = true)
  @OnDelete(action = OnDeleteAction.CASCADE)
  private Transaction transaction;

  @Column(name = "ex_dividend_date")
  private LocalDate exDividendDate;

  @Enumerated(EnumType.STRING)
  @Column(name = "dividend_type", nullable = false, length = 10)
  private DividendType dividendType;

  @Column(name = "tax_withheld", precision = 18, scale = 8)
  private BigDecimal taxWithheld;

  @Column(name = "amount_per_share", precision = 18, scale = 8)
  private BigDecimal amountPerShare;

  @Enumerated(EnumType.STRING)
  @Column(name = "origin", nullable = false, length = 10)
  @Builder.Default
  private DividendOrigin origin = DividendOrigin.ACCRUED;

  @Column(name = "created_at", nullable = false)
  private OffsetDateTime createdAt;

  // ADR-0047 D6: con qué reglas calculó el sistema la retención de este pago.
  @Column(name = "withholding_condition", length = 16)
  private String withholdingCondition;

  @Column(name = "source_withholding_rate", precision = 9, scale = 6)
  private BigDecimal sourceWithholdingRate;

  @Column(name = "local_withholding_rate", precision = 9, scale = 6)
  private BigDecimal localWithholdingRate;

  @Column(name = "source_rule_publication_id")
  private UUID sourceRulePublicationId;

  @Column(name = "local_rule_publication_id")
  private UUID localRulePublicationId;

  /** Sella las tasas de retención usadas en este pago. */
  public void stampWithholding(
      String condition,
      BigDecimal sourceRate,
      BigDecimal localRate,
      UUID sourcePublicationId,
      UUID localPublicationId) {
    this.withholdingCondition = condition;
    this.sourceWithholdingRate = sourceRate;
    this.localWithholdingRate = localRate;
    this.sourceRulePublicationId = sourcePublicationId;
    this.localRulePublicationId = localPublicationId;
  }
}
