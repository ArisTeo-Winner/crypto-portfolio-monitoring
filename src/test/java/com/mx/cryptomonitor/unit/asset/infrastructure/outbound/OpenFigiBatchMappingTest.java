package com.mx.cryptomonitor.unit.asset.infrastructure.outbound;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.IdType;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.MappingOutcome;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.MappingQuery;
import com.mx.cryptomonitor.asset.application.port.out.InstrumentIdentityPort.MappingStatus;
import com.mx.cryptomonitor.asset.infrastructure.outbound.openfigi.OpenFigiAdapter;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

/** Mapeo en lote de OpenFIGI (ADR-0040 F2). Respuestas tomadas de la API real el 2026-11-20. */
class OpenFigiBatchMappingTest {

  private MockWebServer server;

  @BeforeEach
  void start() throws Exception {
    server = new MockWebServer();
    server.start();
  }

  @AfterEach
  void stop() throws Exception {
    server.shutdown();
  }

  @Test
  void answersOneOutcomePerQueryInOrder() throws Exception {
    json(
        200,
        """
        [{"data":[{"figi":"BBG000GQPB11","name":"MERCADOLIBRE INC","ticker":"MELI","exchCode":"US",
           "compositeFIGI":"BBG000GQPB11","shareClassFIGI":"BBG001SM32G3"}]},
         {"warning":"No identifier found."},
         {"data":[{"figi":"BBG000BF6RK5","name":"SYNTHOMER PLC","ticker":"SYNT","exchCode":"LN",
           "compositeFIGI":"BBG000BF6R70","shareClassFIGI":"BBG001S63S53"}]}]
        """);

    List<MappingOutcome> outcomes =
        adapter(10)
            .map(
                List.of(
                    new MappingQuery(IdType.TICKER, "meli", "US"),
                    new MappingQuery(IdType.TICKER, "MELI", "MM"),
                    new MappingQuery(IdType.TICKER, "SYNT", "LN")));

    assertThat(outcomes)
        .extracting(MappingOutcome::status)
        .containsExactly(MappingStatus.FOUND, MappingStatus.NOT_FOUND, MappingStatus.FOUND);
    assertThat(outcomes.get(0).identity().shareClassFigi()).isEqualTo("BBG001SM32G3");
    assertThat(outcomes.get(2).identity().compositeFigi()).isEqualTo("BBG000BF6R70");

    RecordedRequest request = server.takeRequest();
    assertThat(request.getPath()).isEqualTo("/v3/mapping");
    assertThat(request.getBody().readUtf8())
        .contains("\"idValue\":\"MELI\"")
        .contains("\"exchCode\":\"LN\"");
  }

  @Test
  void shareClassQueryUsesTheBloombergIdTypeAndPrefersTheRequestedExchange() throws Exception {
    json(
        200,
        """
        [{"data":[{"ticker":"MELIN","exchCode":"MF","compositeFIGI":"BBG000K2KZP5",
                   "shareClassFIGI":"BBG001SM32G3"},
                  {"ticker":"MELIN","exchCode":"MM","compositeFIGI":"BBG000K2KZP5",
                   "shareClassFIGI":"BBG001SM32G3","name":"MERCADOLIBRE INC"}]}]
        """);

    MappingOutcome outcome =
        adapter(10)
            .map(List.of(new MappingQuery(IdType.SHARE_CLASS_FIGI, "BBG001SM32G3", "MM")))
            .get(0);

    assertThat(outcome.status()).isEqualTo(MappingStatus.FOUND);
    assertThat(outcome.identity().ticker()).isEqualTo("MELIN");
    assertThat(outcome.identity().exchCode()).isEqualTo("MM");
    assertThat(server.takeRequest().getBody().readUtf8())
        .contains("\"idType\":\"ID_BB_GLOBAL_SHARE_CLASS_LEVEL\"");
  }

  @Test
  void splitsLargeBatchesIntoSeveralRequests() {
    json(200, "[{\"warning\":\"No identifier found.\"},{\"warning\":\"No identifier found.\"}]");
    json(200, "[{\"warning\":\"No identifier found.\"}]");

    List<MappingOutcome> outcomes =
        adapter(2)
            .map(
                List.of(
                    new MappingQuery(IdType.TICKER, "A", "US"),
                    new MappingQuery(IdType.TICKER, "B", "US"),
                    new MappingQuery(IdType.TICKER, "C", "US")));

    assertThat(outcomes).hasSize(3).allMatch(o -> o.status() == MappingStatus.NOT_FOUND);
    assertThat(server.getRequestCount()).isEqualTo(2);
  }

  @Test
  void rateLimitIsAnErrorNotANotFound() {
    json(429, "{\"error\":\"Too Many Requests\"}");

    List<MappingOutcome> outcomes =
        adapter(10).map(List.of(new MappingQuery(IdType.TICKER, "MELI", "US")));

    assertThat(outcomes).extracting(MappingOutcome::status).containsExactly(MappingStatus.ERROR);
  }

  @Test
  void aResponseThatDoesNotMatchTheBatchIsAnError() {
    json(200, "[]");

    List<MappingOutcome> outcomes =
        adapter(10).map(List.of(new MappingQuery(IdType.TICKER, "MELI", "US")));

    assertThat(outcomes).extracting(MappingOutcome::status).containsExactly(MappingStatus.ERROR);
  }

  @Test
  void perQueryValidationErrorCountsAsNotFound() {
    json(200, "[{\"error\":\"Invalid idValue format.\"}]");

    assertThat(adapter(10).map(List.of(new MappingQuery(IdType.TICKER, "???", "US"))))
        .extracting(MappingOutcome::status)
        .containsExactly(MappingStatus.NOT_FOUND);
  }

  private OpenFigiAdapter adapter(int batchSize) {
    return new OpenFigiAdapter(
        WebClient.builder().baseUrl(server.url("/").toString()).build(), "", batchSize, 0);
  }

  private void json(int status, String body) {
    server.enqueue(
        new MockResponse()
            .setResponseCode(status)
            .addHeader("Content-Type", "application/json")
            .setBody(body));
  }
}
