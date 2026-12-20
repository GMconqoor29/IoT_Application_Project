package com.airsense;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

import com.airsense.common.ContractValidator;
import com.airsense.common.JsonSupport;
import com.airsense.ingestion.MqttClientConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.web.client.RestTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/** Real authenticated MQTT, the running application, and a disposable PostgreSQL database. */
@EnabledIfEnvironmentVariable(named = "RUN_MQTT_TESTS", matches = "true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MqttTest {
  private PostgreSQLContainer<?> postgres;
  private GenericContainer<?> broker;
  private ConfigurableApplicationContext application;
  private JdbcTemplate db;
  private ContractValidator contracts;
  @org.junit.jupiter.api.io.TempDir static java.nio.file.Path pki;
  private String uri;
  private String http;
  private long sequence = System.currentTimeMillis();

  private static String pythonCommand() {
    for (String candidate : java.util.List.of("python3", "python")) {
      try {
        if (new ProcessBuilder(candidate, "--version").start().waitFor() == 0) {
          return candidate;
        }
      } catch (java.io.IOException e) {
        // Try the next interpreter name.
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        break;
      }
    }
    return "python";
  }

  @BeforeAll
  void startServices() throws Exception {
    assertEquals(
        0,
        new ProcessBuilder(
                pythonCommand(),
                "../mosquitto/provision.py",
                "127.0.0.1",
                "--test-dir",
                pki.toString())
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .start()
            .waitFor());
    postgres = new PostgreSQLContainer<>("postgres:17.6");
    postgres.start();
    var source =
        new DriverManagerDataSource(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    Flyway.configure().dataSource(source).load().migrate();
    try (var connection = source.getConnection()) {
      ScriptUtils.executeSqlScript(connection, new FileSystemResource("provision/simulator.sql"));
    }
    db = new JdbcTemplate(source);
    var conf = pki.resolve("mosquitto.conf");
    java.nio.file.Files.writeString(
        conf,
        java.nio.file.Files.readString(
                java.nio.file.Path.of("../mosquitto/config/mosquitto-mtls.conf"))
            + "\nlog_type all\n");
    broker =
        new GenericContainer<>("eclipse-mosquitto:2.0.22")
            .withExposedPorts(8883)
            .withCopyFileToContainer(
                MountableFile.forHostPath(conf), "/mosquitto/config/mosquitto.conf")
            .withCopyFileToContainer(
                MountableFile.forHostPath("deploy/acl"), "/mosquitto/config/acl")
            .withCopyFileToContainer(
                MountableFile.forHostPath(pki.resolve("broker")), "/mosquitto/certs")
            .waitingFor(Wait.forLogMessage(".*mosquitto version .* running.*\\n", 1));
    broker.start();
    uri = "ssl://" + broker.getHost() + ":" + broker.getMappedPort(8883);
    application =
        new SpringApplicationBuilder(Application.class)
            .run(
                "--server.port=0",
                "--TOTP_DIR=" + pki,
                "--airsense.origin=https://localhost",
                "--spring.datasource.url=" + postgres.getJdbcUrl(),
                "--spring.datasource.username=" + postgres.getUsername(),
                "--spring.datasource.password=" + postgres.getPassword(),
                "--airsense.mqtt.uri=" + uri,
                "--airsense.mqtt.tls-dir=" + pki.resolve("backend"),
                "--airsense.mqtt.enabled=true");
    await()
        .atMost(Duration.ofSeconds(20))
        .until(
            () ->
                application
                    .getBean(MqttClientConfig.class)
                    .health()
                    .getStatus()
                    .getCode()
                    .equals("UP"));
    http = "http://localhost:" + application.getEnvironment().getProperty("local.server.port");
    contracts = new ContractValidator();
  }

  @AfterAll
  void stopServices() {
    if (application != null) application.close();
    if (broker != null) broker.stop();
    if (postgres != null) postgres.stop();
  }

  @Test
  void retainedDeliveryAndFutureTimeCannotInsertMeasurements() throws Exception {
    var service = application.getBean(com.airsense.ingestion.IngestionService.class);
    var p = telemetry();
    String topic = "airsense/AIRSENSE-001/telemetry";
    var bytes = JsonSupport.MAPPER.writeValueAsBytes(p);
    assertNull(service.accept(topic, bytes, true, Instant.now()).receipt());
    assertEquals(0, count(p));
    var now = Instant.now();
    p.put("measuredAt", now.plusSeconds(180).truncatedTo(ChronoUnit.MILLIS).toString());
    var rejected = service.accept(topic, JsonSupport.MAPPER.writeValueAsBytes(p), false, now);
    assertEquals("FUTURE_TIMESTAMP", rejected.receipt().code());
    assertEquals(0, count(p));
  }

  @Test
  void committedReceiptAndIdenticalReplayPreserveOneRow() throws Exception {
    var p = telemetry();
    try (var client = device()) {
      var receipts = subscribe(client);
      publish(client, p);
      JsonNode first = receipt(receipts, p);
      assertEquals("STORED", first.path("status").asText());
      assertEquals("COMMITTED", first.path("code").asText());
      assertEquals(1, count(p));
      // A separate connection sees committed data before the receipt is used.
      assertEquals(
          first.path("receivedAt").asText(),
          db.queryForObject(
                  "select received_at from measurements where message_id=?",
                  java.sql.Timestamp.class,
                  p.path("messageId").asText())
              .toInstant()
              .toString());
      publish(client, p);
      assertEquals(first, receipt(receipts, p));
      var reordered = JsonSupport.MAPPER.createObjectNode();
      var names = new java.util.ArrayList<String>();
      p.fieldNames().forEachRemaining(names::add);
      java.util.Collections.reverse(names);
      for (String name : names) reordered.set(name, p.get(name));
      client.publish(
          "airsense/AIRSENSE-001/telemetry",
          JsonSupport.MAPPER.writerWithDefaultPrettyPrinter().writeValueAsBytes(reordered),
          1,
          false);
      assertEquals(first, receipt(receipts, p));
      assertEquals(1, count(p));
      var latest =
          JsonSupport.parse(
              new RestTemplate()
                  .getForObject(http + "/api/devices/AIRSENSE-001/latest", String.class));
      assertEquals(
          p.path("messageId"), latest.path("measurement").path("telemetry").path("messageId"));
      client.disconnect();
    }
  }

  @Test
  void conflictingDuplicateIsRejectedWithoutOverwritingOriginal() throws Exception {
    var p = telemetry();
    try (var client = device()) {
      var receipts = subscribe(client);
      publish(client, p);
      receipt(receipts, p);
      ((ObjectNode) p.path("values")).put("temperatureC", 99);
      publish(client, p);
      var rejection = receipt(receipts, p);
      assertEquals("REJECTED", rejection.path("status").asText());
      assertEquals("ID_CONFLICT", rejection.path("code").asText());
      assertEquals(1, count(p));
      assertEquals(
          27.1,
          db.queryForObject(
              "select temperature_c from measurements where message_id=?",
              Double.class,
              p.path("messageId").asText()));
      publish(client, p);
      assertEquals(rejection, receipt(receipts, p));
      client.disconnect();
    }
  }

  @Test
  void missedReceiptIsRecoveredByReplay() throws Exception {
    var p = telemetry();
    try (var client = device()) {
      // Publish without a receipt subscription to simulate a lost application receipt.
      publish(client, p);
      await().atMost(Duration.ofSeconds(10)).until(() -> count(p) == 1);
      var receipts = subscribe(client);
      publish(client, p);
      var recovered = receipt(receipts, p);
      assertEquals("STORED", recovered.path("status").asText());
      assertEquals(1, count(p));
      client.disconnect();
    }
  }

  @Test
  void aclRejectsOtherDevicesAndUnassignedTopics() throws Exception {
    try (var client = device()) {
      for (var topic :
          java.util.List.of("airsense/AIRSENSE-002/telemetry", "airsense/AIRSENSE-001/commands")) {
        client.publish(topic, new byte[] {1}, 1, false);
        await()
            .atMost(Duration.ofSeconds(5))
            .until(
                () ->
                    broker
                        .getLogs()
                        .lines()
                        .anyMatch(line -> line.contains("Denied PUBLISH") && line.contains(topic)));
      }
      client.disconnect();
    }
  }

  @Test
  void viewerAndAdminPermissions() throws Exception {
    var client = java.net.http.HttpClient.newHttpClient();
    var body = java.net.http.HttpResponse.BodyHandlers.ofString();
    var endpoint = java.net.URI.create(http + "/api/thresholds/co2-rule-001");
    var revision =
        db.queryForObject("select revision from thresholds where id='co2-rule-001'", Long.class);
    var update =
        java.net.http.HttpRequest.BodyPublishers.ofString(
            """
      {"expectedRevision":%d,"direction":"UPPER","warning":{"low":null,"high":1000},"alert":{"low":null,"high":1500},"recovery":{"low":null,"high":900},"enabled":true}
      """
                .formatted(revision));
    for (var role : java.util.List.of("VIEWER", "ADMIN")) {
      var username = role.toLowerCase(java.util.Locale.ROOT);
      var password = UUID.randomUUID().toString();
      db.update(
          "insert into users(id,username,password_hash,role) values(?,?,?,?)",
          UUID.randomUUID(),
          username,
          new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode(password),
          role);
      var request =
          java.net.http.HttpRequest.newBuilder()
              .header("Origin", "https://localhost")
              .header("Content-Type", "application/json");
      var credentials =
          JsonSupport.MAPPER.createObjectNode().put("username", username).put("password", password);
      request.uri(java.net.URI.create(http + "/api/auth/login"));
      if (role.equals("ADMIN")) {
        byte[] key = new byte[20];
        new java.security.SecureRandom().nextBytes(key);
        Files.write(com.airsense.auth.Totp.file(pki, username), key);
        assertEquals(
            401,
            client
                .send(
                    request
                        .POST(
                            java.net.http.HttpRequest.BodyPublishers.ofString(
                                credentials.toString()))
                        .build(),
                    body)
                .statusCode());
        credentials.put(
            "otp", com.airsense.auth.Totp.code(key, Instant.now().getEpochSecond() / 30));
      }
      var login =
          client.send(
              request
                  .uri(java.net.URI.create(http + "/api/auth/login"))
                  .POST(java.net.http.HttpRequest.BodyPublishers.ofString(credentials.toString()))
                  .build(),
              body);
      assertEquals(200, login.statusCode());
      if (role.equals("ADMIN")) assertEquals(401, client.send(request.build(), body).statusCode());
      var session = JsonSupport.parse(login.body());
      assertEquals(role, session.path("role").asText());
      request.header(
          "Cookie", login.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0]);
      assertEquals(403, client.send(request.uri(endpoint).PUT(update).build(), body).statusCode());
      request.header("X-CSRF-Token", session.path("csrfToken").asText());
      assertEquals(
          role.equals("ADMIN") ? 200 : 403,
          client.send(request.uri(endpoint).PUT(update).build(), body).statusCode());
      assertEquals(
          204,
          client
              .send(
                  request
                      .uri(java.net.URI.create(http + "/api/auth/logout"))
                      .POST(java.net.http.HttpRequest.BodyPublishers.noBody())
                      .build(),
                  body)
              .statusCode());
      assertEquals(401, client.send(request.uri(endpoint).PUT(update).build(), body).statusCode());
    }
  }

  @Test
  void deviceCannotForgeBackendReceipts() throws Exception {
    try (var client = device()) {
      var messages = new ArrayBlockingQueue<String>(4);
      String topic = "airsense/AIRSENSE-001/receipts";
      client.subscribe(topic, 1, (name, message) -> messages.add(message.toString()));
      client.publish(topic, "forged".getBytes(java.nio.charset.StandardCharsets.UTF_8), 1, false);
      assertNull(messages.poll(1, TimeUnit.SECONDS));
      assertTrue(client.isConnected());
      client.disconnect();
    }
  }

  @Test
  void brokerRequiresCredentials() throws Exception {
    try (var anonymous =
        new MqttClient(uri, "unauthorized-" + UUID.randomUUID(), new MemoryPersistence())) {
      assertThrows(org.eclipse.paho.client.mqttv3.MqttException.class, anonymous::connect);
    }
  }

  private ObjectNode telemetry() throws Exception {
    var p =
        (ObjectNode)
            JsonSupport.parse(
                Files.readString(Path.of("../contracts/fixtures/valid/telemetry-normal.json")));
    p.put("sequence", ++sequence);
    p.put("messageId", "AIRSENSE-001:b7f3a901:" + sequence);
    p.put("measuredAt", Instant.now().truncatedTo(ChronoUnit.MILLIS).toString());
    return p;
  }

  private MqttClient device() throws Exception {
    var client = new MqttClient(uri, "device-test-" + UUID.randomUUID(), new MemoryPersistence());
    client.connect(
        com.airsense.common.MqttTls.options(uri, pki.resolve("AIRSENSE-001").toString()));
    return client;
  }

  private ArrayBlockingQueue<JsonNode> subscribe(MqttClient client) throws Exception {
    var receipts = new ArrayBlockingQueue<JsonNode>(16);
    client.subscribe(
        "airsense/AIRSENSE-001/receipts",
        1,
        (topic, message) -> {
          assertFalse(message.isRetained());
          receipts.offer(
              JsonSupport.parse(new String(message.getPayload(), StandardCharsets.UTF_8)));
        });
    return receipts;
  }

  private void publish(MqttClient client, ObjectNode p) throws Exception {
    client.publish(
        "airsense/AIRSENSE-001/telemetry", JsonSupport.MAPPER.writeValueAsBytes(p), 1, false);
  }

  private JsonNode receipt(ArrayBlockingQueue<JsonNode> receipts, ObjectNode p) throws Exception {
    JsonNode receipt = receipts.poll(10, TimeUnit.SECONDS);
    assertNotNull(receipt, "Missing application receipt");
    contracts.validate("receipt", receipt);
    assertEquals(p.path("messageId"), receipt.path("messageId"));
    return receipt;
  }

  private int count(ObjectNode p) {
    return db.queryForObject(
        "select count(*) from measurements where message_id=?",
        Integer.class,
        p.path("messageId").asText());
  }
}
