package com.mx.cryptomonitor.user.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.mx.cryptomonitor.shared.event.AuditOutcome;

class AuditEventTypeTest {

  @ParameterizedTest
  @EnumSource(AuditEventType.class)
  void failuresAreNeverDurable(AuditEventType type) {
    if (type.outcome() == AuditOutcome.FAILURE) {
      assertThat(type.durable()).isFalse();
    }
  }

  @ParameterizedTest
  @EnumSource(AuditEventType.class)
  void outcomeMatchesTheNamingConvention(AuditEventType type) {
    boolean failureName = type.name().endsWith("_FAILED") || type.name().endsWith("_CONFLICT");
    assertThat(type.outcome()).isEqualTo(failureName ? AuditOutcome.FAILURE : AuditOutcome.SUCCESS);
  }

  @Test
  void onlyRefreshSuccessIsDowngradedToBestEffort() {
    EnumSet<AuditEventType> bestEffortSuccesses = EnumSet.noneOf(AuditEventType.class);
    for (AuditEventType type : AuditEventType.values()) {
      if (type.outcome() == AuditOutcome.SUCCESS && !type.durable()) {
        bestEffortSuccesses.add(type);
      }
    }
    assertThat(bestEffortSuccesses).containsExactly(AuditEventType.TOKEN_REFRESH_SUCCESS);
  }
}
