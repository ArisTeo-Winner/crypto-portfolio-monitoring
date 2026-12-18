package com.mx.cryptomonitor.user.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.user.domain.exception.AccountDeletionStateException;

class AccountDeletionRequestTest {

  private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");
  private static final Duration GRACE = Duration.ofDays(14);

  private AccountDeletionRequest pending() {
    return AccountDeletionRequest.schedule(UUID.randomUUID(), "es", NOW, GRACE, "hash");
  }

  @Test
  void scheduleStartsTheGracePeriod() {
    AccountDeletionRequest request = pending();

    assertThat(request.getStatus()).isEqualTo(AccountDeletionStatus.DELETION_PENDING);
    assertThat(request.getScheduledFor()).isEqualTo(NOW.plus(GRACE));
    assertThat(request.getCancelTokenHash()).isEqualTo("hash");
  }

  @Test
  void scheduleRejectsAnEmptyGracePeriodOrMissingToken() {
    UUID userId = UUID.randomUUID();
    assertThatThrownBy(
            () -> AccountDeletionRequest.schedule(userId, "es", NOW, Duration.ZERO, "hash"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> AccountDeletionRequest.schedule(userId, "es", NOW, GRACE, " "))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void cancelDuringGraceIsSingleUse() {
    AccountDeletionRequest request = pending();

    request.cancel(NOW.plus(Duration.ofDays(1)));

    assertThat(request.getStatus()).isEqualTo(AccountDeletionStatus.CANCELLED);
    assertThat(request.getCancelTokenHash()).isNull();
    assertThatThrownBy(() -> request.cancel(NOW.plus(Duration.ofDays(2))))
        .isInstanceOf(AccountDeletionStateException.class);
  }

  @Test
  void cancelAfterTheGracePeriodIsRejected() {
    AccountDeletionRequest request = pending();

    assertThat(request.isCancellable(NOW.plus(GRACE))).isFalse();
    assertThatThrownBy(() -> request.cancel(NOW.plus(GRACE)))
        .isInstanceOf(AccountDeletionStateException.class);
  }

  @Test
  void erasureOnlyStartsWhenTheGraceEndsAndThenCannotBeCancelled() {
    AccountDeletionRequest request = pending();

    assertThatThrownBy(() -> request.startErasure(NOW.plus(Duration.ofDays(13))))
        .isInstanceOf(AccountDeletionStateException.class);

    request.startErasure(NOW.plus(GRACE));

    assertThat(request.getStatus()).isEqualTo(AccountDeletionStatus.ERASING);
    assertThat(request.getCancelTokenHash()).isNull();
    assertThat(request.isCancellable(NOW.plus(GRACE))).isFalse();
  }

  @Test
  void markErasedRequiresErasing() {
    AccountDeletionRequest request = pending();

    assertThatThrownBy(() -> request.markErased(NOW))
        .isInstanceOf(AccountDeletionStateException.class);

    request.startErasure(NOW.plus(GRACE));
    request.markErased(NOW.plus(GRACE).plusSeconds(60));

    assertThat(request.getStatus()).isEqualTo(AccountDeletionStatus.ERASED);
    assertThat(request.getCompletedAt()).isEqualTo(NOW.plus(GRACE).plusSeconds(60));
  }

  @Test
  void dispatchCountsRetriesPerModuleAndResetsOnTheNextOne() {
    AccountDeletionRequest request = pending();
    Instant start = NOW.plus(GRACE);
    request.startErasure(start);

    request.dispatch("transaction", start);
    request.dispatch("transaction", start.plus(Duration.ofHours(24)));
    assertThat(request.getDispatchAttempts()).isEqualTo(2);

    request.dispatch("portfolio", start.plus(Duration.ofHours(25)));
    assertThat(request.getDispatchedModule()).isEqualTo("portfolio");
    assertThat(request.getDispatchAttempts()).isEqualTo(1);
  }

  @Test
  void stalledOnlyAfterTheTimeout() {
    AccountDeletionRequest request = pending();
    Instant start = NOW.plus(GRACE);
    request.startErasure(start);
    request.dispatch("transaction", start);

    assertThat(request.isStalled(start.plus(Duration.ofHours(23)), Duration.ofHours(24))).isFalse();
    assertThat(request.isStalled(start.plus(Duration.ofHours(24)), Duration.ofHours(24))).isTrue();
  }

  @Test
  void dispatchRequiresErasing() {
    AccountDeletionRequest request = pending();

    assertThatThrownBy(() -> request.dispatch("transaction", NOW))
        .isInstanceOf(AccountDeletionStateException.class);
  }
}
