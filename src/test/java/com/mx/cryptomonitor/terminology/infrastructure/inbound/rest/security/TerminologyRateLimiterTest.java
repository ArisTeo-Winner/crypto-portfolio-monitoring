package com.mx.cryptomonitor.terminology.infrastructure.inbound.rest.security;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import com.mx.cryptomonitor.terminology.domain.exception.TooManyTerminologyRequestsException;

class TerminologyRateLimiterTest {

  private final AtomicLong clock = new AtomicLong(1_000_000L);

  @Test
  void blocksAfterTheLimitAndRecoversInTheNextWindow() {
    TerminologyRateLimiter limiter = new TerminologyRateLimiter(true, 2, 60, clock::get);
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setRemoteAddr("10.0.0.1");

    limiter.validateOrThrow(request);
    limiter.validateOrThrow(request);
    assertThatThrownBy(() -> limiter.validateOrThrow(request))
        .isInstanceOf(TooManyTerminologyRequestsException.class);

    clock.addAndGet(61_000L);
    assertThatCode(() -> limiter.validateOrThrow(request)).doesNotThrowAnyException();
  }

  @Test
  void disabledLimiterNeverBlocks() {
    TerminologyRateLimiter limiter = new TerminologyRateLimiter(false, 1, 60, clock::get);
    MockHttpServletRequest request = new MockHttpServletRequest();

    for (int i = 0; i < 5; i++) {
      limiter.validateOrThrow(request);
    }
  }
}
