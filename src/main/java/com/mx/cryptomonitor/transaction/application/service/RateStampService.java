package com.mx.cryptomonitor.transaction.application.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mx.cryptomonitor.ratebook.api.RateAppliedEvent;
import com.mx.cryptomonitor.transaction.domain.model.RateStamp;
import com.mx.cryptomonitor.transaction.domain.repository.DividendDetailRepository;
import com.mx.cryptomonitor.transaction.domain.repository.TransactionRepository;

import lombok.RequiredArgsConstructor;

/**
 * Sella las tasas aplicadas y avisa a {@code ratebook} de su uso (ADR-0047 D6, pasos 4 y 5). El
 * sello y el {@link RateAppliedEvent} van en la misma transacción: el evento queda en el outbox con
 * el commit y Modulith lo entrega después. Si el sello no se guarda, el evento tampoco sale.
 */
@Service
@RequiredArgsConstructor
public class RateStampService {

  private final TransactionRepository transactions;
  private final DividendDetailRepository dividends;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  @Transactional
  public void stampTransaction(UUID userId, UUID transactionId, RateStamp stamp) {
    if (stamp == null) {
      return;
    }
    transactions
        .findByTransactionIdAndUserId(transactionId, userId)
        .ifPresent(
            transaction -> {
              transaction.stampRates(stamp);
              transactions.save(transaction);
              publishUsage(stamp.rules(), stamp.appliedOn());
            });
  }

  /**
   * Sello de la retención de un pago de dividendo. Un pago ya sellado con las mismas tasas no se
   * vuelve a contar (reintento del registro idempotente).
   */
  @Transactional
  public void stampDividend(
      UUID dividendTransactionId,
      String condition,
      BigDecimal sourceRate,
      BigDecimal localRate,
      UUID sourcePublicationId,
      UUID localPublicationId,
      List<RateStamp.AppliedRule> rules,
      LocalDate paymentDate) {
    dividends
        .findByTransactionTransactionId(dividendTransactionId)
        .ifPresent(
            detail -> {
              boolean alreadyStamped =
                  same(detail.getSourceWithholdingRate(), sourceRate)
                      && same(detail.getLocalWithholdingRate(), localRate)
                      && condition != null
                      && condition.equals(detail.getWithholdingCondition());
              detail.stampWithholding(
                  condition, sourceRate, localRate, sourcePublicationId, localPublicationId);
              dividends.save(detail);
              if (!alreadyStamped) {
                publishUsage(rules, paymentDate);
              }
            });
  }

  private void publishUsage(List<RateStamp.AppliedRule> rules, LocalDate appliedOn) {
    Set<RateStamp.AppliedRule> distinct = new LinkedHashSet<>(rules);
    for (RateStamp.AppliedRule rule : distinct) {
      if (rule.publicationId() == null || rule.ruleKey() == null) {
        continue;
      }
      events.publishEvent(
          new RateAppliedEvent(
              UUID.randomUUID(),
              clock.instant(),
              RateAppliedEvent.CURRENT_SCHEMA_VERSION,
              rule.publicationId(),
              rule.ruleKey(),
              appliedOn));
    }
  }

  private static boolean same(BigDecimal a, BigDecimal b) {
    return a == null ? b == null : b != null && a.compareTo(b) == 0;
  }
}
