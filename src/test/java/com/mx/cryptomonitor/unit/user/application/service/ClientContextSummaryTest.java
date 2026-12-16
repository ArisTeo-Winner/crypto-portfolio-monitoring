package com.mx.cryptomonitor.unit.user.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.mx.cryptomonitor.user.application.service.ClientContextSummary;

class ClientContextSummaryTest {

  @Test
  void masksTheLastTwoOctetsOfAnIpv4() {
    assertThat(ClientContextSummary.maskIp("189.203.10.4")).isEqualTo("189.203.*.*");
  }

  @Test
  void keepsOnlyTheFirstTwoGroupsOfAnIpv6() {
    assertThat(ClientContextSummary.maskIp("2806:10a6:1:2::5")).isEqualTo("2806:10a6:*");
  }

  @Test
  void blankOrMalformedIpsNeverLeakTheirValue() {
    assertThat(ClientContextSummary.maskIp(null)).isEmpty();
    assertThat(ClientContextSummary.maskIp("not-an-ip")).isEqualTo("*");
  }

  @Test
  void summarizesBrowserAndSystemWithoutTheFullUserAgent() {
    String chromeOnWindows =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko)"
            + " Chrome/131.0.0.0 Safari/537.36";
    String edge = chromeOnWindows + " Edg/131.0.0.0";
    String safariOnIphone =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15"
            + " (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1";

    assertThat(ClientContextSummary.summarizeUserAgent(chromeOnWindows))
        .isEqualTo("Chrome · Windows");
    assertThat(ClientContextSummary.summarizeUserAgent(edge)).isEqualTo("Edge · Windows");
    assertThat(ClientContextSummary.summarizeUserAgent(safariOnIphone)).isEqualTo("Safari · iOS");
    assertThat(ClientContextSummary.summarizeUserAgent("")).isEmpty();
  }

  @Test
  void resolvesTheLocaleFromAClosedList() {
    assertThat(ClientContextSummary.resolveLocale("EN", null)).isEqualTo("en");
    assertThat(ClientContextSummary.resolveLocale("fr", "en-US,en;q=0.9")).isEqualTo("en");
    assertThat(ClientContextSummary.resolveLocale(null, "de-DE,fr;q=0.8")).isEqualTo("es");
    assertThat(ClientContextSummary.resolveLocale(null, null)).isEqualTo("es");
  }
}
