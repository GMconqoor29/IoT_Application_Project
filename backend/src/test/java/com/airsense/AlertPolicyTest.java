package com.airsense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.airsense.alert.AlertMessage;
import com.airsense.alert.AlertModels.Active;
import com.airsense.alert.AlertModels.Notification;
import com.airsense.alert.AlertPolicy;
import com.airsense.alert.AlertPolicy.Action;
import com.airsense.alert.AlertService;
import com.airsense.alert.TelegramNotifier;
import com.airsense.common.ApiException;
import com.airsense.common.JsonSupport;
import com.airsense.monitoring.FreshnessPolicy;
import com.airsense.monitoring.MonitoringModels.Measurement;
import com.airsense.threshold.ThresholdLevels;
import com.airsense.threshold.ThresholdModels.Bounds;
import com.airsense.threshold.ThresholdModels.Rule;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class AlertPolicyTest {
  // Mirrors the provisioned CO2 rule: warning 1000, alert 1500, recovery 900 ppm.
  final Rule co2 = upper(true);

  static Rule upper(boolean enabled) {
    return new Rule(
        "co2-rule-001",
        "AIRSENSE-001",
        "co2Ppm",
        "ppm",
        null,
        1,
        "UPPER",
        new Bounds(null, new BigDecimal("1000")),
        new Bounds(null, new BigDecimal("1500")),
        new Bounds(null, new BigDecimal("900")),
        enabled,
        null);
  }

  static Rule range() {
    return new Rule(
        "temperature-range",
        "AIRSENSE-001",
        "temperatureC",
        "degC",
        null,
        1,
        "RANGE",
        new Bounds(new BigDecimal("18"), new BigDecimal("30")),
        new Bounds(new BigDecimal("15"), new BigDecimal("35")),
        new Bounds(new BigDecimal("19"), new BigDecimal("29")),
        true,
        null);
  }

  static Active open(String level) {
    return new Active(
        UUID.randomUUID(), "co2Ppm", level, new BigDecimal("1200"), UUID.randomUUID());
  }

  static BigDecimal ppm(String value) {
    return new BigDecimal(value);
  }

  @Test
  void opensAtTheWarningOrAlertBoundAndNotBelow() {
    assertEquals(Action.NONE, AlertPolicy.decide(null, co2, ppm("999")).action());
    var warning = AlertPolicy.decide(null, co2, ppm("1000"));
    assertEquals(Action.OPEN, warning.action());
    assertEquals("WARNING", warning.level());
    var alert = AlertPolicy.decide(null, co2, ppm("1500"));
    assertEquals(Action.OPEN, alert.action());
    assertEquals("ALERT", alert.level());
  }

  @Test
  void hysteresisHoldsTheEpisodeUntilTheRecoveryBand() {
    // Between recovery (900) and warning (1000) the episode neither closes nor re-opens.
    var held = AlertPolicy.decide(open("WARNING"), co2, ppm("950"));
    assertEquals(Action.UPDATE, held.action());
    assertEquals("WARNING", held.level());
    assertEquals(Action.NONE, AlertPolicy.decide(null, co2, ppm("950")).action());
    // Recovery is strict: exactly at the recovery boundary the episode is still held.
    assertEquals(Action.UPDATE, AlertPolicy.decide(open("WARNING"), co2, ppm("900")).action());
    var recovered = AlertPolicy.decide(open("WARNING"), co2, ppm("899.9"));
    assertEquals(Action.RESOLVE, recovered.action());
    assertEquals("RECOVERED", recovered.resolution());
  }

  @Test
  void escalatesOnceAndNeverDeEscalatesWhileOpen() {
    var escalation = AlertPolicy.decide(open("WARNING"), co2, ppm("1600"));
    assertEquals(Action.ESCALATE, escalation.action());
    assertEquals("ALERT", escalation.level());
    assertEquals(Action.UPDATE, AlertPolicy.decide(open("ALERT"), co2, ppm("1700")).action());
    var lower = AlertPolicy.decide(open("ALERT"), co2, ppm("1100"));
    assertEquals(Action.UPDATE, lower.action());
    assertEquals("ALERT", lower.level());
    assertEquals(Action.RESOLVE, AlertPolicy.decide(open("ALERT"), co2, ppm("850")).action());
  }

  @Test
  void missingDataNeverProvesRecovery() {
    assertEquals(Action.NONE, AlertPolicy.decide(open("ALERT"), co2, null).action());
    assertEquals(Action.NONE, AlertPolicy.decide(null, co2, null).action());
  }

  @Test
  void disablingARuleClosesItsOpenEpisodeOnly() {
    var disabled = upper(false);
    var closed = AlertPolicy.decide(open("WARNING"), disabled, ppm("1800"));
    assertEquals(Action.RESOLVE, closed.action());
    assertEquals("RULE_DISABLED", closed.resolution());
    assertEquals(Action.NONE, AlertPolicy.decide(null, disabled, ppm("1800")).action());
  }

  @Test
  void rangeRulesWatchBothSidesAndRecoverInsideTheBand() {
    var rule = range();
    assertEquals("WARNING", AlertPolicy.decide(null, rule, ppm("18")).level());
    assertEquals("ALERT", AlertPolicy.decide(null, rule, ppm("35.2")).level());
    assertEquals(Action.NONE, AlertPolicy.decide(null, rule, ppm("24")).action());
    var low =
        new Active(UUID.randomUUID(), "temperatureC", "WARNING", ppm("17"), UUID.randomUUID());
    assertEquals(Action.UPDATE, AlertPolicy.decide(low, rule, ppm("18.5")).action());
    assertEquals(Action.UPDATE, AlertPolicy.decide(low, rule, ppm("19")).action());
    assertEquals(Action.RESOLVE, AlertPolicy.decide(low, rule, ppm("19.5")).action());
    assertTrue(ThresholdLevels.worse(ppm("16"), ppm("17"), rule));
    assertTrue(ThresholdLevels.worse(ppm("33"), ppm("17"), rule));
    assertFalse(ThresholdLevels.worse(ppm("25"), ppm("17"), rule));
  }

  @Test
  void peakTracksTheValueFurthestFromAcceptable() {
    assertTrue(ThresholdLevels.worse(ppm("1700"), ppm("1600"), co2));
    assertFalse(ThresholdLevels.worse(ppm("1100"), ppm("1600"), co2));
  }

  @Test
  void crossedBoundIdentifiesWarningAlertAndRangeSides() {
    var warn = ThresholdLevels.crossedBound(ppm("1100"), co2);
    assertEquals(ppm("1000"), warn.value());
    assertEquals("GTE", warn.operator());

    var alert = ThresholdLevels.crossedBound(ppm("1600"), co2);
    assertEquals(ppm("1500"), alert.value());
    assertEquals("GTE", alert.operator());

    assertNull(ThresholdLevels.crossedBound(ppm("900"), co2));

    Rule range =
        new Rule(
            "temp-rule",
            "AIRSENSE-001",
            "temperatureC",
            "degC",
            null,
            1,
            "RANGE",
            new Bounds(ppm("18"), ppm("30")),
            new Bounds(ppm("12"), ppm("35")),
            new Bounds(ppm("19"), ppm("29")),
            true,
            null);
    var low = ThresholdLevels.crossedBound(ppm("17.5"), range);
    assertEquals(ppm("18"), low.value());
    assertEquals("LTE", low.operator());
  }

  @Test
  void notificationIsOneSelfContainedMessage() {
    var n =
        new Notification(
            UUID.randomUUID(),
            1,
            0,
            "ESCALATED",
            "AIRSENSE-001",
            "D9-405",
            "co2Ppm",
            "ppm",
            "ALERT",
            new BigDecimal("1640.0"),
            new BigDecimal("1500.0"),
            "GTE",
            Instant.parse("2026-11-06T07:01:00Z"),
            "CO2 is elevated; open windows or increase room ventilation.");
    String text = AlertMessage.format(n, ZoneId.of("Asia/Ho_Chi_Minh"));
    assertTrue(text.contains("escalated to ALERT"), text);
    assertTrue(text.contains("AIRSENSE-001 (D9-405)"), text);
    assertTrue(text.contains("CO2: 1640 ppm (threshold ≥ 1500 ppm)"), text);
    assertTrue(text.contains("2026-11-06 14:01:00 +07:00"), text);
    assertTrue(text.contains("open windows"), text);
  }

  @Test
  void telegramReceivesTheMessageAndFailuresHideTheToken() throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    var path = new AtomicReference<String>();
    var body = new AtomicReference<String>();
    var status = new AtomicReference<>(200);
    server.createContext(
        "/",
        exchange -> {
          path.set(exchange.getRequestURI().getPath());
          body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          exchange.sendResponseHeaders(status.get(), -1);
          exchange.close();
        });
    server.start();
    try {
      String base = "http://127.0.0.1:" + server.getAddress().getPort();
      var notifier = new TelegramNotifier("secret-token", "12345", base + "/");
      assertTrue(notifier.enabled());
      notifier.send("hello");
      assertEquals("/botsecret-token/sendMessage", path.get());
      var sent = JsonSupport.parse(body.get());
      assertEquals("12345", sent.path("chat_id").asText());
      assertEquals("hello", sent.path("text").asText());
      status.set(500);
      var failure = assertThrows(IOException.class, () -> notifier.send("again"));
      assertFalse(failure.getMessage().contains("secret-token"));
    } finally {
      server.stop(0);
    }
    var closed =
        new TelegramNotifier(
            "secret-token", "12345", "http://127.0.0.1:" + server.getAddress().getPort());
    var transportFailure = assertThrows(IOException.class, () -> closed.send("after-stop"));
    assertFalse(transportFailure.getMessage().contains("secret-token"));
    assertTrue(transportFailure.getMessage().startsWith("Telegram "));
    assertFalse(new TelegramNotifier("", "12345", "http://unused").enabled());
    assertFalse(new TelegramNotifier("token", " ", "http://unused").enabled());
  }

  @Test
  void freshAcquisitionRejectsMissingStaleAndFutureReadings() {
    Instant now = Instant.parse("2026-11-06T07:00:00Z");
    Measurement fresh =
        new Measurement(JsonSupport.parse("{}"), now, now.minusSeconds(90), 30, "p", null, null);
    Measurement stale =
        new Measurement(JsonSupport.parse("{}"), now, now.minusSeconds(91), 30, "p", null, null);
    Measurement future =
        new Measurement(JsonSupport.parse("{}"), now, now.plusSeconds(1), 30, "p", null, null);
    Measurement unsynced = new Measurement(JsonSupport.parse("{}"), now, null, 30, "p", null, null);
    assertTrue(FreshnessPolicy.freshAcquisition(fresh, now));
    assertFalse(FreshnessPolicy.freshAcquisition(stale, now));
    assertFalse(FreshnessPolicy.freshAcquisition(future, now));
    assertFalse(FreshnessPolicy.freshAcquisition(unsynced, now));
    assertFalse(FreshnessPolicy.freshAcquisition(null, now));
  }

  @Test
  void alertCursorRoundTripsAndRejectsFilterMismatches() {
    Instant from = Instant.parse("2026-11-01T00:00:00Z");
    Instant to = Instant.parse("2026-11-02T00:00:00Z");
    String openedAt = "2026-11-01T12:00:00Z";
    UUID id = UUID.fromString("6f1c2a9e-4b7d-4c3a-9e21-8d5f0b7a1c34");
    String cursor =
        AlertService.encodeCursor(openedAt, id.toString(), "AIRSENSE-001", "RESOLVED", from, to);
    AlertService.Cursor decoded =
        AlertService.decodeCursor(cursor, "AIRSENSE-001", "RESOLVED", from, to);
    assertEquals(Instant.parse(openedAt), decoded.openedAt());
    assertEquals(id, decoded.id());
    assertEquals(
        400,
        assertThrows(
                ApiException.class,
                () -> AlertService.decodeCursor(cursor, "AIRSENSE-002", "RESOLVED", from, to))
            .status);
    assertEquals(
        400,
        assertThrows(
                ApiException.class,
                () -> AlertService.decodeCursor(cursor, "AIRSENSE-001", "ACTIVE", from, to))
            .status);
    assertEquals(
        400,
        assertThrows(
                ApiException.class,
                () ->
                    AlertService.decodeCursor(
                        cursor, "AIRSENSE-001", "RESOLVED", from.plusSeconds(1), to))
            .status);
    assertEquals(
        400,
        assertThrows(
                ApiException.class,
                () ->
                    AlertService.decodeCursor(
                        cursor, "AIRSENSE-001", "RESOLVED", from, to.plusSeconds(1)))
            .status);
    assertEquals(
        400,
        assertThrows(
                ApiException.class,
                () ->
                    AlertService.decodeCursor("not-a-cursor", "AIRSENSE-001", "RESOLVED", from, to))
            .status);
  }

  @Test
  void conditionEvaluatorStillUsesTheSharedBoundaries() {
    assertEquals(ThresholdLevels.NONE, ThresholdLevels.level(ppm("999.9"), co2));
    assertEquals(ThresholdLevels.WARNING, ThresholdLevels.level(ppm("1000"), co2));
    assertEquals(ThresholdLevels.ALERT, ThresholdLevels.level(ppm("1500"), co2));
    assertTrue(ThresholdLevels.recovered(ppm("899.9"), co2));
    assertFalse(ThresholdLevels.recovered(ppm("900"), co2));
    assertNull(AlertPolicy.decide(null, co2, ppm("10")).level());
  }
}
