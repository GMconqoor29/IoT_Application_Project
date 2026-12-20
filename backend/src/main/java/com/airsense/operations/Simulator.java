package com.airsense.operations;

import com.airsense.common.JsonSupport;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.*;
import java.time.Instant;
import java.util.concurrent.*;
import org.eclipse.paho.client.mqttv3.*;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;

/**
 * Sends one record, waits for its application receipt, then replays the exact bytes.
 *
 * <p>With extra arguments, sends one fresh record per CO2 value instead (for example {@code 800
 * 1100 950 1600 1200 880}), so an alert episode can be demonstrated opening, being held by
 * hysteresis, escalating and recovering without hardware. SIMULATOR_STEP_MS sets the pause.
 */
public final class Simulator {
  public static void main(String[] args) throws Exception {
    if (args.length < 1) {
      throw new IllegalArgumentException(
          "Provide a telemetry fixture path, then optional CO2 ppm.");
    }
    if (args.length > 1) {
      scenario(args);
      return;
    }
    ObjectNode p = (ObjectNode) JsonSupport.parse(Files.readString(Path.of(args[0])));
    long sequence = System.currentTimeMillis();
    p.put("sequence", sequence);
    p.put(
        "messageId",
        p.path("deviceId").asText() + ":" + p.path("bootId").asText() + ":" + sequence);
    p.put("measuredAt", Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS).toString());
    p.put("timeQuality", "SYNCED");
    byte[] bytes = JsonSupport.MAPPER.writeValueAsBytes(p);
    String device = p.path("deviceId").asText();
    var receipts = new ArrayBlockingQueue<String>(8);
    try (var client =
        new MqttClient(
            System.getenv().getOrDefault("MQTT_URI", "tcp://localhost:1883"),
            "simulator-" + sequence,
            new MemoryPersistence())) {
      var options = new MqttConnectOptions();
      options.setUserName(device);
      String password = System.getenv("SIMULATOR_MQTT_PASSWORD");
      if (password == null) throw new IllegalArgumentException("Set SIMULATOR_MQTT_PASSWORD.");
      options.setPassword(password.toCharArray());
      options.setHttpsHostnameVerificationEnabled(true);
      client.connect(options);
      client.subscribe(
          "airsense/" + device + "/receipts",
          1,
          (topic, message) -> {
            var r =
                JsonSupport.parse(
                    new String(message.getPayload(), java.nio.charset.StandardCharsets.UTF_8));
            if (r.path("messageId").asText().equals(p.path("messageId").asText()))
              receipts.offer(r.toString());
          });
      String first = null;
      for (int i = 0; i < 2; i++) {
        client.publish("airsense/" + device + "/telemetry", bytes, 1, false);
        String receipt = receipts.poll(15, TimeUnit.SECONDS);
        if (receipt == null)
          throw new IllegalStateException("No application receipt; keep this record pending.");
        if (!JsonSupport.parse(receipt).path("status").asText().equals("STORED"))
          throw new IllegalStateException("Record rejected: " + receipt);
        if (first != null
            && !JsonSupport.canonical(JsonSupport.parse(first))
                .equals(JsonSupport.canonical(JsonSupport.parse(receipt))))
          throw new IllegalStateException("Replay receipt changed.");
        first = receipt;
        System.out.println(receipt);
      }
      client.disconnect();
    }
  }

  private static void scenario(String[] args) throws Exception {
    ObjectNode template = (ObjectNode) JsonSupport.parse(Files.readString(Path.of(args[0])));
    String device = template.path("deviceId").asText();
    long pause = Long.parseLong(System.getenv().getOrDefault("SIMULATOR_STEP_MS", "2000"));
    long base = System.currentTimeMillis();
    var receipts = new ArrayBlockingQueue<String>(8);
    try (var client = connect(device, "simulator-scenario-" + base)) {
      client.subscribe(
          "airsense/" + device + "/receipts",
          1,
          (topic, message) ->
              receipts.offer(
                  new String(message.getPayload(), java.nio.charset.StandardCharsets.UTF_8)));
      for (int i = 1; i < args.length; i++) {
        ObjectNode p = template.deepCopy();
        long sequence = base + i;
        p.put("sequence", sequence);
        p.put("messageId", device + ":" + p.path("bootId").asText() + ":" + sequence);
        p.put(
            "measuredAt",
            Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS).toString());
        p.put("timeQuality", "SYNCED");
        ((ObjectNode) p.path("values")).put("co2Ppm", Integer.parseInt(args[i]));
        ((ObjectNode) p.path("quality")).put("scd40", "VALID");
        client.publish(
            "airsense/" + device + "/telemetry", JsonSupport.MAPPER.writeValueAsBytes(p), 1, false);
        String receipt = receipts.poll(15, TimeUnit.SECONDS);
        if (receipt == null) {
          throw new IllegalStateException("No application receipt for CO2 " + args[i] + ".");
        }
        System.out.println("co2Ppm=" + args[i] + " " + receipt);
        Thread.sleep(pause);
      }
      client.disconnect();
    }
  }

  private static MqttClient connect(String device, String clientId) throws MqttException {
    var client =
        new MqttClient(
            System.getenv().getOrDefault("MQTT_URI", "tcp://localhost:1883"),
            clientId,
            new MemoryPersistence());
    var options = new MqttConnectOptions();
    options.setUserName(device);
    String password = System.getenv("SIMULATOR_MQTT_PASSWORD");
    if (password == null) {
      throw new IllegalArgumentException("Set SIMULATOR_MQTT_PASSWORD.");
    }
    options.setPassword(password.toCharArray());
    options.setHttpsHostnameVerificationEnabled(true);
    client.connect(options);
    return client;
  }
}
