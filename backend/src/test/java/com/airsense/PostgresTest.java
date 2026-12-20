package com.airsense;

import static org.junit.jupiter.api.Assertions.*;

import com.airsense.alert.*;
import com.airsense.auth.*;
import com.airsense.common.*;
import com.airsense.ingestion.*;
import com.airsense.monitoring.*;
import com.airsense.threshold.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.mock.web.*;

@EnabledIfEnvironmentVariable(named = "TEST_DATABASE_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PostgresTest {
  @org.junit.jupiter.api.io.TempDir static java.nio.file.Path totpDir;
  JdbcTemplate db;
  IngestionService ingestion;
  AlertRepository alertRepository;
  AlertService alerts;
  MonitoringService measurements;
  MonitoringRepository monitoringRepository;
  AuthController authController;
  AdminGuard guard;

  AuthService admin;
  ThresholdService thresholds;
  ContractValidator contracts;
  long sequence = 1000;
  String testSchema;
  DriverManagerDataSource source;

  @BeforeAll
  void setup() throws Exception {
    var ds =
        new DriverManagerDataSource(
            System.getenv("TEST_DATABASE_URL"),
            System.getenv().getOrDefault("TEST_DATABASE_USER", "airsense"),
            System.getenv().getOrDefault("TEST_DATABASE_PASSWORD", ""));
    testSchema = "test_" + UUID.randomUUID().toString().replace("-", "");
    new JdbcTemplate(ds).execute("create schema " + testSchema);
    ds.setUrl(
        System.getenv("TEST_DATABASE_URL")
            + (System.getenv("TEST_DATABASE_URL").contains("?") ? "&" : "?")
            + "currentSchema="
            + testSchema);
    source = ds;
    Flyway.configure().dataSource(ds).load().migrate();
    db = new JdbcTemplate(ds);
    if (db.queryForObject("select count(*) from devices", Integer.class) == 0)
      try (var connection = ds.getConnection()) {
        ScriptUtils.executeSqlScript(connection, new FileSystemResource("provision/simulator.sql"));
      }
    contracts = new ContractValidator();
    var manager = new DataSourceTransactionManager(ds);
    var clock = Clock.systemUTC();
    alertRepository = new AlertRepository(db);
    alerts = new AlertService(alertRepository, new ThresholdRepository(db), clock);
    ingestion =
        new IngestionService(
            new IngestionRepository(db), new TelemetryValidator(contracts), manager, alerts);
    thresholds =
        new ThresholdService(new ThresholdRepository(db), new ThresholdValidator(), alerts);
    monitoringRepository = new MonitoringRepository(db);
    measurements =
        new MonitoringService(
            monitoringRepository,
            thresholds,
            new FreshnessPolicy(clock),
            new ConditionEvaluator(),
            clock);
    admin =
        new AuthService(
            new AuthRepository(db), manager, "http://localhost:8080", clock, totpDir.toString());
    guard = new AdminGuard(admin);
    authController = new AuthController(admin, contracts, false);
  }

  @AfterAll
  void cleanup() {
    if (source != null && testSchema.matches("test_[a-f0-9]{32}"))
      new JdbcTemplate(source).execute("drop schema " + testSchema + " cascade");
  }

  ObjectNode payload() throws Exception {
    var p =
        (ObjectNode)
            JsonSupport.parse(
                Files.readString(Path.of("../contracts/fixtures/valid/telemetry-normal.json")));
    long seq = ++sequence;
    p.put("sequence", seq);
    p.put("messageId", "AIRSENSE-001:b7f3a901:" + seq);
    p.put(
        "measuredAt",
        Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS).minusSeconds(1).toString());
    return p;
  }

  IngestionModels.Result ingest(ObjectNode p) {
    return ingestion.accept(
        "airsense/AIRSENSE-001/telemetry",
        p.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8),
        false,
        Instant.now());
  }

  @Test
  void commitReplayConflictAndImmutableEvidence() throws Exception {
    var p = payload();
    var first = ingest(p);
    assertTrue(first.inserted());
    contracts.validate("receipt", JsonSupport.MAPPER.valueToTree(first.receipt()));
    assertEquals(first.receipt(), ingest(p).receipt());
    assertEquals(
        1,
        db.queryForObject(
            "select count(*) from measurements where message_id=?",
            Integer.class,
            p.path("messageId").asText()));
    ((ObjectNode) p.path("values")).put("temperatureC", 28);
    assertEquals("ID_CONFLICT", ingest(p).receipt().code());
    assertEquals("ID_CONFLICT", ingest(p).receipt().code());
    assertThrows(
        Exception.class,
        () ->
            db.update(
                "update measurements set temperature_c=0 where message_id=?",
                p.path("messageId").asText()));
  }

  @Test
  void concurrentDuplicatesCommitOnce() throws Exception {
    var p = payload();
    try (var pool = Executors.newFixedThreadPool(4)) {
      var calls = new ArrayList<Callable<IngestionModels.Result>>();
      for (int i = 0; i < 8; i++) calls.add(() -> ingest(p));
      var results = pool.invokeAll(calls);
      int inserted = 0;
      for (var future : results) if (future.get().inserted()) inserted++;
      assertEquals(1, inserted);
    }
  }

  @Test
  void missingProfileRemainsRetryable() throws Exception {
    var p = payload();
    p.put("bootId", "abcdef00");
    p.put("messageId", "AIRSENSE-001:abcdef00:" + p.path("sequence").asLong());
    var error = assertThrows(ApiException.class, () -> ingest(p));
    assertEquals("CONFIGURATION_ERROR", error.code);
    assertEquals(
        0,
        db.queryForObject(
            "select count(*) from measurements where message_id=?",
            Integer.class,
            p.path("messageId").asText()));
  }

  @Test
  void rejectsRailsRatiosAndFutureClock() throws Exception {
    var p = payload();
    ((ObjectNode) p.path("raw")).put("dustAdcCounts", 4095);
    assertEquals("OUT_OF_RANGE", ingest(p).receipt().code());
    p = payload();
    ((ObjectNode) p.path("calibration")).put("dustId", "gp2y-bench-v1");
    ((ObjectNode) p.path("values")).put("dustEstimateUgM3", 99.0);
    assertEquals("INVALID_CALIBRATION", ingest(p).receipt().code());
    p = payload();
    p.put(
        "measuredAt",
        Instant.now()
            .plusSeconds(300)
            .truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
            .toString());
    assertEquals("FUTURE_TIMESTAMP", ingest(p).receipt().code());
  }

  @Test
  void unsyncedStoredButExcluded() throws Exception {
    var p = payload();
    p.putNull("measuredAt");
    p.put("timeQuality", "UNSYNCED");
    assertTrue(ingest(p).inserted());
    assertNotEquals(
        p.path("messageId").asText(),
        monitoringRepository.latest("AIRSENSE-001", Instant.now()) == null
            ? null
            : monitoringRepository
                .latest("AIRSENSE-001", Instant.now())
                .telemetry()
                .path("messageId")
                .asText());
  }

  @Test
  void historySnapshotExcludesLaterInsert() throws Exception {
    var a = payload();
    a.put("measuredAt", "2026-10-01T01:00:00Z");
    ingest(a);
    var b = payload();
    b.put("measuredAt", "2026-10-01T02:00:00Z");
    ingest(b);
    var first =
        measurements.history(
            "AIRSENSE-001", "2026-10-01T00:00:00Z", "2026-10-02T00:00:00Z", 1, null);
    assertNotNull(first.nextCursor());
    var late = payload();
    late.put("measuredAt", "2026-10-01T01:30:00Z");
    ingest(late);
    var second =
        measurements.history(
            "AIRSENSE-001",
            "2026-10-01T00:00:00Z",
            "2026-10-02T00:00:00Z",
            1,
            first.nextCursor().toString());
    assertNull(second.nextCursor());
    assertTrue(
        JsonSupport.MAPPER
            .valueToTree(second)
            .path("items")
            .get(0)
            .path("telemetry")
            .path("messageId")
            .asText()
            .equals(b.path("messageId").asText()));
    assertThrows(
        ApiException.class,
        () ->
            measurements.history(
                "AIRSENSE-001",
                "2026-10-01T00:00:01Z",
                "2026-10-02T00:00:00Z",
                1,
                first.nextCursor().toString()));
  }

  @Test
  void emptyStatisticsAndImmediateCondition() throws Exception {
    var stats =
        JsonSupport.MAPPER.valueToTree(
            measurements.stats("AIRSENSE-001", "2020-01-01T00:00:00Z", "2020-01-02T00:00:00Z"));
    assertEquals(0, stats.path("parameters").path("co2Ppm").path("validCount").asInt());
    assertTrue(stats.path("parameters").path("co2Ppm").path("mean").isNull());
    var p = payload();
    p.put("measuredAt", Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS).toString());
    ((ObjectNode) p.path("values")).put("co2Ppm", 1600);
    ingest(p);
    assertEquals("ALERT", measurements.latest("AIRSENSE-001").condition());
  }

  @Test
  void invalidDustNeverTriggersEnvironmentalAlert() throws Exception {
    var p = payload();
    p.put("measuredAt", Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS).toString());
    ((ObjectNode) p.path("raw")).put("dustAdcMv", 3100);
    ((ObjectNode) p.path("raw")).put("dustAdcCounts", 4095);
    ((ObjectNode) p.path("quality")).put("dust", "INVALID");
    assertTrue(ingest(p).inserted());
    assertEquals("UNKNOWN", measurements.latest("AIRSENSE-001").condition());
  }

  @Test
  void mixedBaselinesRejectStatistics() throws Exception {
    db.update(
        "insert into calibrations(calibration_id,device_id,profile_id,sensor,method,definition,evidence_reference) values('dust-test-2','AIRSENSE-001','simulator-s3-001','dust','test','{\"equation\":\"linear-adc-mv\",\"slope\":0.2,\"intercept\":-130.0,\"minMv\":650,\"maxMv\":3000,\"maxUgM3\":470.0}','synthetic test')");
    var a = payload();
    a.put("measuredAt", "2026-09-01T01:00:00Z");
    ((ObjectNode) a.path("raw")).put("dustAdcMv", 775);
    ((ObjectNode) a.path("values")).put("dustEstimateUgM3", 25.0);
    ((ObjectNode) a.path("calibration")).put("dustId", "gp2y-bench-v1");
    ingest(a);
    var b = payload();
    b.put("measuredAt", "2026-09-01T02:00:00Z");
    ((ObjectNode) b.path("raw")).put("dustAdcMv", 775);
    ((ObjectNode) b.path("values")).put("dustEstimateUgM3", 25.0);
    ((ObjectNode) b.path("calibration")).put("dustId", "dust-test-2");
    ingest(b);
    assertEquals(
        "CALIBRATION_CONFLICT",
        assertThrows(
                ApiException.class,
                () ->
                    measurements.stats(
                        "AIRSENSE-001", "2026-09-01T00:00:00Z", "2026-09-02T00:00:00Z"))
            .code);
  }

  @Test
  void persistedSessionCsrfRevisionAndLogout() throws Exception {
    String username = "test-" + UUID.randomUUID();
    db.update(
        "insert into users(id,username,password_hash,role) values(?,?,?,'ADMIN')",
        UUID.randomUUID(),
        username,
        new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(12)
            .encode("long-test-password"));
    var request = new MockHttpServletRequest();
    request.addHeader("Origin", "http://localhost:8080");
    var response = new MockHttpServletResponse();
    byte[] key = new byte[20];
    new java.security.SecureRandom().nextBytes(key);
    java.nio.file.Files.write(com.airsense.auth.Totp.file(totpDir, username), key);
    var session =
        authController.login(
            JsonSupport.MAPPER.writeValueAsString(
                new AuthModels.Login(
                    username,
                    "long-test-password",
                    com.airsense.auth.Totp.code(key, Instant.now().getEpochSecond() / 30))),
            request,
            response);
    String token = response.getHeader("Set-Cookie").split(";", 2)[0].split("=", 2)[1];
    request.setCookies(new jakarta.servlet.http.Cookie("airsense_session", token));
    assertEquals(403, assertThrows(ApiException.class, () -> guard.authorize(request)).status);
    request.addHeader("X-CSRF-Token", session.csrfToken());
    assertNotNull(guard.authorize(request));
    long revision =
        db.queryForObject("select revision from thresholds where id='co2-rule-001'", Long.class);
    var update =
        JsonSupport.MAPPER.convertValue(
            JsonSupport.parse(
                "{\"expectedRevision\":"
                    + revision
                    + ",\"direction\":\"UPPER\",\"warning\":{\"low\":null,\"high\":1000},\"alert\":{\"low\":null,\"high\":1500},\"recovery\":{\"low\":null,\"high\":900},\"enabled\":true}"),
            ThresholdModels.Update.class);
    assertEquals(
        revision + 1,
        thresholds.update("co2-rule-001", update, guard.authorize(request)).revision());
    assertEquals(
        409,
        assertThrows(
                ApiException.class,
                () -> thresholds.update("co2-rule-001", update, guard.authorize(request)))
            .status);
    authController.logout(request, response);
    assertEquals(401, assertThrows(ApiException.class, () -> guard.authorize(request)).status);
  }

  /**
   * Alerts follow only the newest measurement, and other tests store readings stamped "now", so
   * each step here is stamped strictly after everything already stored.
   */
  ObjectNode newestPayload() throws Exception {
    var p = payload();
    var stored =
        db.queryForObject(
            "select max(measured_at) from measurements where device_id='AIRSENSE-001'",
            java.sql.Timestamp.class);
    var at = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
    if (stored != null && !at.isAfter(stored.toInstant())) {
      at = stored.toInstant().truncatedTo(java.time.temporal.ChronoUnit.MILLIS).plusMillis(1);
    }
    while (at.isAfter(Instant.now())) {
      Thread.sleep(2);
    }
    p.put("measuredAt", at.toString());
    return p;
  }

  IngestionModels.Result ingestCo2(Integer ppm) throws Exception {
    var p = newestPayload();
    if (ppm == null) {
      ((ObjectNode) p.path("values")).putNull("co2Ppm");
      ((ObjectNode) p.path("quality")).put("scd40", "WARMING_UP");
    } else {
      ((ObjectNode) p.path("values")).put("co2Ppm", ppm);
    }
    var result = ingest(p);
    assertTrue(result.inserted(), String.valueOf(result.receipt()));
    return result;
  }

  AlertModels.Alert newestCo2Alert() {
    return alerts.page("AIRSENSE-001", null, null, null, 200, null).items().stream()
        .filter(a -> a.parameter().equals("co2Ppm"))
        .findFirst()
        .orElseThrow();
  }

  @Test
  void alertEpisodesFollowHysteresisAndNotifyOncePerTransition() throws Exception {
    // Close any CO2 episode an earlier test opened, and drain its notification without sending.
    ingestCo2(850);
    var quiet =
        new AlertDispatcher(
            alertRepository, new TelegramNotifier("", "", "x"), Clock.systemUTC(), "UTC");
    quiet.dispatch();

    var messages = new CopyOnWriteArrayList<String>();
    var server =
        com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          messages.add(
              new String(
                  exchange.getRequestBody().readAllBytes(),
                  java.nio.charset.StandardCharsets.UTF_8));
          exchange.sendResponseHeaders(200, -1);
          exchange.close();
        });
    server.start();
    try {
      var dispatcher =
          new AlertDispatcher(
              alertRepository,
              new TelegramNotifier(
                  "token", "42", "http://127.0.0.1:" + server.getAddress().getPort()),
              Clock.systemUTC(),
              "UTC");
      ingestCo2(1100);
      var opened = newestCo2Alert();
      assertEquals("ACTIVE", opened.status());
      assertEquals("WARNING", opened.level());
      assertEquals(0, opened.openedValue().compareTo(new java.math.BigDecimal("1100")));
      dispatcher.dispatch();
      assertEquals(1, messages.size());
      assertTrue(messages.get(0).contains("WARNING"), messages.get(0));
      assertNotNull(newestCo2Alert().notifiedAt());

      // Inside the hysteresis band (900..1000): held open, no new message.
      ingestCo2(950);
      var held = newestCo2Alert();
      assertEquals(opened.id(), held.id());
      assertEquals("ACTIVE", held.status());
      assertEquals(0, held.lastValue().compareTo(new java.math.BigDecimal("950")));
      dispatcher.dispatch();
      assertEquals(1, messages.size());

      ingestCo2(1600);
      var escalated = newestCo2Alert();
      assertEquals(opened.id(), escalated.id());
      assertEquals("ALERT", escalated.level());
      assertNotNull(escalated.escalatedAt());
      dispatcher.dispatch();
      assertEquals(2, messages.size());
      assertTrue(messages.get(1).contains("escalated to ALERT"), messages.get(1));

      // Lower but not recovered keeps ALERT; missing data changes nothing.
      ingestCo2(1200);
      ingestCo2(null);
      var still = newestCo2Alert();
      assertEquals("ALERT", still.level());
      assertEquals(0, still.peakValue().compareTo(new java.math.BigDecimal("1600")));
      assertEquals(0, still.lastValue().compareTo(new java.math.BigDecimal("1200")));

      var closing = newestPayload();
      ((ObjectNode) closing.path("values")).put("co2Ppm", 880);
      assertTrue(ingest(closing).inserted());
      var resolved = newestCo2Alert();
      assertEquals(opened.id(), resolved.id());
      assertEquals("RESOLVED", resolved.status());
      assertEquals("RECOVERED", resolved.resolution());
      assertEquals(0, resolved.lastValue().compareTo(new java.math.BigDecimal("880")));
      assertNotNull(resolved.resolvedAt());
      // A replayed record is not re-evaluated and recovery sends no message.
      assertFalse(ingest(closing).inserted());
      dispatcher.dispatch();
      assertEquals(2, messages.size());
      assertEquals(
          0,
          db.queryForObject(
              "select count(*) from alerts where device_id='AIRSENSE-001' and status='ACTIVE' and parameter='co2Ppm'",
              Integer.class));
    } finally {
      server.stop(0);
    }
  }

  @Test
  void alertPagesAreStableAndValidated() throws Exception {
    ingestCo2(1700);
    ingestCo2(800);
    ingestCo2(1700);
    ingestCo2(800);
    var first = alerts.page("AIRSENSE-001", "RESOLVED", null, null, 1, null);
    assertEquals(1, first.items().size());
    assertNotNull(first.nextCursor());
    var second = alerts.page("AIRSENSE-001", "RESOLVED", null, null, 1, first.nextCursor());
    assertEquals(1, second.items().size());
    assertNotEquals(first.items().get(0).id(), second.items().get(0).id());
    assertTrue(first.items().get(0).openedAt().compareTo(second.items().get(0).openedAt()) >= 0);
    contracts.validate("receipt", JsonSupport.MAPPER.valueToTree(ingestCo2(800).receipt()));
    assertEquals(
        400,
        assertThrows(
                ApiException.class,
                () -> alerts.page("AIRSENSE-001", "ACTIVE", null, null, 1, first.nextCursor()))
            .status);
    assertEquals(
        400,
        assertThrows(
                ApiException.class,
                () -> alerts.page("AIRSENSE-001", null, null, null, 1, first.nextCursor()))
            .status);
    assertEquals(
        400,
        assertThrows(
                ApiException.class, () -> alerts.page("AIRSENSE-001", "OPEN", null, null, 10, null))
            .status);
    assertEquals(
        400,
        assertThrows(
                ApiException.class, () -> alerts.page("AIRSENSE-001", null, null, null, 0, null))
            .status);
    assertEquals(
        400,
        assertThrows(
                ApiException.class, () -> alerts.page("AIRSENSE-001", null, null, null, 10, "bad"))
            .status);
    assertEquals(
        400,
        assertThrows(
                ApiException.class,
                () -> alerts.page("AIRSENSE-001", null, "2026-11-01T00:00:00Z", null, 10, null))
            .status);
    assertEquals(
        404,
        assertThrows(ApiException.class, () -> alerts.page("UNKNOWN", null, null, null, 10, null))
            .status);
    // The database itself refuses a second open episode for the same parameter.
    ingestCo2(1700);
    assertThrows(
        Exception.class,
        () ->
            db.update(
                "insert into alerts select (md5(random()::text))::uuid,device_id,threshold_id,threshold_revision,parameter,unit,location_snapshot,level,status,resolution,recommendation,opened_at,opened_value,opened_measurement_id,peak_value,last_value,last_measured_at,last_measurement_id from alerts where status='ACTIVE' and parameter='co2Ppm' limit 1"));
    ingestCo2(800);
  }

  @Test
  void disablingRuleImmediatelyResolvesActiveAlertWithoutNewMeasurement() throws Exception {
    UUID actor = UUID.randomUUID();
    db.update(
        "insert into users(id,username,password_hash,role) values(?,?,?,'ADMIN')",
        actor,
        "alert-admin-" + actor,
        new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(12)
            .encode("long-test-password"));
    ingestCo2(1700);
    var opened = newestCo2Alert();
    assertEquals("ACTIVE", opened.status());
    long revision =
        db.queryForObject("select revision from thresholds where id='co2-rule-001'", Long.class);
    var bounds = new ThresholdModels.Bounds(null, new java.math.BigDecimal("1000"));
    var alertBounds = new ThresholdModels.Bounds(null, new java.math.BigDecimal("1500"));
    var recovery = new ThresholdModels.Bounds(null, new java.math.BigDecimal("900"));
    try {
      var disable =
          new ThresholdModels.Update(revision, "UPPER", bounds, alertBounds, recovery, false);
      thresholds.update("co2-rule-001", disable, actor);
      var resolved = newestCo2Alert();
      assertEquals(opened.id(), resolved.id());
      assertEquals("RESOLVED", resolved.status());
      assertEquals("RULE_DISABLED", resolved.resolution());
      assertNotNull(resolved.resolvedAt());
    } finally {
      long currentRevision =
          db.queryForObject("select revision from thresholds where id='co2-rule-001'", Long.class);
      var enable =
          new ThresholdModels.Update(currentRevision, "UPPER", bounds, alertBounds, recovery, true);
      thresholds.update("co2-rule-001", enable, actor);
    }
  }
}
