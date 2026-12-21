package com.airsense.monitoring;

import static com.airsense.monitoring.MonitoringModels.*;
import static com.airsense.threshold.ThresholdModels.*;

import com.airsense.threshold.ThresholdLevels;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
public class ConditionEvaluator {
  public Evaluation evaluate(Measurement reading, boolean fresh, List<Rule> rules) {
    if (reading == null || !fresh) return new Evaluation("UNKNOWN", List.of(), List.of());
    var p = reading.telemetry();
    List<String> reasons = new ArrayList<>();
    List<Recommendation> recommendations = new ArrayList<>();
    boolean unknown = false;
    int severity = 0;
    Set<String> covered = new HashSet<>();
    for (String sensor : List.of("sht30", "scd40", "dust"))
      if (!p.path("quality").path(sensor).asText().equals("VALID")) unknown = true;
    for (var rule : rules) {
      if (!rule.enabled() || !rule.deviceId().equals(p.path("deviceId").asText())) continue;
      String parameter = rule.parameter();
      covered.add(parameter);
      BigDecimal value = usableValue(reading, rule);
      if (value == null) {
        unknown = true;
        continue;
      }
      int level = ThresholdLevels.level(value, rule);
      severity = Math.max(severity, level);
      if (level > 0) {
        var crossed = ThresholdLevels.crossedBound(value, rule);
        String boundText = "";
        if (crossed != null) {
          String op = "LTE".equals(crossed.operator()) ? "<=" : ">=";
          boundText =
              " (threshold "
                  + op
                  + " "
                  + crossed.value().stripTrailingZeros().toPlainString()
                  + " "
                  + rule.unit()
                  + ")";
        }
        reasons.add(
            parameter
                + " is "
                + (level == 2 ? "ALERT" : "WARNING")
                + " at "
                + p.path(parameter.equals("dustAdcMv") ? "raw" : "values").path(parameter)
                + " "
                + rule.unit()
                + boundText);
        recommendations.add(
            new Recommendation(
                rule.id(), advice(parameter), List.of(p.path("messageId").asText()), "ACTIVE"));
      }
    }
    if (!covered.containsAll(List.of("temperatureC", "humidityPct", "co2Ppm"))
        || (!covered.contains("dustAdcMv") && !covered.contains("dustEstimateUgM3")))
      unknown = true;
    return new Evaluation(
        severity == 2 ? "ALERT" : severity == 1 ? "WARNING" : unknown ? "UNKNOWN" : "NORMAL",
        List.copyOf(reasons),
        List.copyOf(recommendations));
  }

  /**
   * The reading's value for a rule, or null when it cannot be evaluated: missing, poor sensor
   * quality, or produced under a different acquisition profile or calibration than the rule's.
   */
  public static BigDecimal usableValue(Measurement reading, Rule rule) {
    var p = reading.telemetry();
    String parameter = rule.parameter();
    var value = p.path(parameter.equals("dustAdcMv") ? "raw" : "values").path(parameter);
    String binding =
        switch (parameter) {
          case "dustEstimateUgM3" -> reading.dustCalibrationId();
          case "dustAdcMv" -> reading.profileId();
          default -> null;
        };
    boolean bound = List.of("dustEstimateUgM3", "dustAdcMv").contains(parameter);
    if (!value.isNumber()
        || !validQuality(p, parameter)
        || (bound
            && !Objects.equals(
                binding,
                parameter.equals("dustAdcMv") ? rule.profileId() : rule.calibrationId()))) {
      return null;
    }
    return value.decimalValue();
  }

  public static String advice(String parameter) {
    if (parameter.equals("co2Ppm")) {
      return "CO2 is elevated; open windows or increase room ventilation.";
    }
    if (parameter.startsWith("dust")) {
      return "Check dust sources, filtration and outdoor conditions before ventilating.";
    }
    return "Check room conditions and adjust ventilation or comfort settings.";
  }

  private static boolean validQuality(JsonNode p, String parameter) {
    return p.path("quality")
        .path(
            parameter.startsWith("dust") ? "dust" : parameter.equals("co2Ppm") ? "scd40" : "sht30")
        .asText()
        .equals("VALID");
  }
}
