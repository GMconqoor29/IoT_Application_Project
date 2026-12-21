package com.airsense.alert;

import com.airsense.monitoring.MonitoringModels.Measurement;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AlertModels {
  private AlertModels() {}

  /** The open episode for one parameter, as far as the state machine needs to know it. */
  public record Active(
      UUID id, String parameter, String level, BigDecimal peakValue, UUID lastMeasurementId) {}

  /** The device's newest synchronized measurement together with its stored identity. */
  public record LatestReading(UUID measurementId, Measurement measurement, String location) {}

  /** API representation of one alert episode. Outbox bookkeeping stays internal. */
  public record Alert(
      String id,
      String deviceId,
      String location,
      String thresholdId,
      long thresholdRevision,
      BigDecimal thresholdValue,
      String thresholdOperator,
      String parameter,
      String unit,
      String level,
      String status,
      String resolution,
      String recommendation,
      String openedAt,
      BigDecimal openedValue,
      BigDecimal peakValue,
      BigDecimal lastValue,
      String lastMeasuredAt,
      String escalatedAt,
      String resolvedAt,
      String notifiedAt) {}

  public record AlertPage(List<Alert> items, String nextCursor) {}

  /** A pending outbox entry; {@code version} guards against marking a superseded event sent. */
  public record Notification(
      UUID id,
      int version,
      int attempts,
      String event,
      String deviceId,
      String location,
      String parameter,
      String unit,
      String level,
      BigDecimal value,
      BigDecimal thresholdValue,
      String thresholdOperator,
      Instant measuredAt,
      String recommendation) {}
}
