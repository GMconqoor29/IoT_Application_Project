package com.airsense.alert;

import com.airsense.alert.AlertModels.Notification;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/** Builds the single plain-text message that carries everything an occupant needs (NFR-16). */
public final class AlertMessage {
  private static final Map<String, String> LABELS =
      Map.of(
          "temperatureC", "Temperature",
          "humidityPct", "Humidity",
          "co2Ppm", "CO2",
          "dustAdcMv", "Dust sensor response",
          "dustEstimateUgM3", "Estimated dust");
  private static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx");

  private AlertMessage() {}

  public static String format(Notification n, ZoneId zone) {
    String marker = n.level().equals("ALERT") ? "🔴" : "🟠";
    String headline = n.event().equals("ESCALATED") ? "escalated to ALERT" : n.level();
    String thresholdNote = "";
    if (n.thresholdValue() != null) {
      String op = "LTE".equals(n.thresholdOperator()) ? "≤" : "≥";
      thresholdNote =
          " (threshold "
              + op
              + " "
              + n.thresholdValue().stripTrailingZeros().toPlainString()
              + " "
              + n.unit()
              + ")";
    }
    return marker
        + " AirSense "
        + headline
        + "\n"
        + "Device: "
        + n.deviceId()
        + " ("
        + n.location()
        + ")\n"
        + LABELS.getOrDefault(n.parameter(), n.parameter())
        + ": "
        + n.value().stripTrailingZeros().toPlainString()
        + " "
        + n.unit()
        + thresholdNote
        + "\n"
        + "Measured: "
        + TIME.format(n.measuredAt().atZone(zone))
        + "\n"
        + "Advice: "
        + n.recommendation();
  }
}
