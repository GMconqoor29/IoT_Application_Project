package com.airsense.alert;

import com.airsense.alert.AlertModels.Active;
import com.airsense.alert.AlertModels.Alert;
import com.airsense.alert.AlertModels.AlertPage;
import com.airsense.alert.AlertModels.LatestReading;
import com.airsense.alert.AlertPolicy.Decision;
import com.airsense.common.ApiException;
import com.airsense.common.JsonSupport;
import com.airsense.monitoring.ConditionEvaluator;
import com.airsense.monitoring.FreshnessPolicy;
import com.airsense.monitoring.MonitoringService;
import com.airsense.threshold.ThresholdLevels;
import com.airsense.threshold.ThresholdModels.Rule;
import com.airsense.threshold.ThresholdRepository;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AlertService {
  public record Cursor(Instant openedAt, UUID id) {}

  private static final List<String> STATUSES = List.of("ACTIVE", "RESOLVED");

  private final AlertRepository repository;
  private final ThresholdRepository thresholds;
  private final Clock clock;

  public AlertService(AlertRepository repository, ThresholdRepository thresholds, Clock clock) {
    this.repository = repository;
    this.thresholds = thresholds;
    this.clock = clock;
  }

  /**
   * Advances every rule's episode using the device's newest synchronized measurement. Runs after
   * the measurement has committed, so a failure here never loses telemetry; evaluating the same
   * measurement twice changes nothing, and the next measurement re-evaluates from stored state.
   */
  @Transactional
  public void evaluateLatest(String device) {
    repository.lock(device);
    var latest = repository.latest(device);
    if (latest.isEmpty()) {
      return;
    }
    var reading = latest.get();
    if (!FreshnessPolicy.freshAcquisition(reading.measurement(), clock.instant())) {
      return;
    }
    Map<String, Active> open = new HashMap<>();
    for (Active active : repository.active(device)) {
      open.put(active.parameter(), active);
    }
    for (Rule rule : thresholds.list(device)) {
      apply(rule, open.get(rule.parameter()), reading);
    }
  }

  /** Closes any open episode immediately when an administrator disables its rule. */
  @Transactional
  public void resolveDisabledRule(String device, String parameter) {
    repository.lock(device);
    repository.resolveRuleDisabled(device, parameter, clock.instant());
  }

  private void apply(Rule rule, Active current, LatestReading latest) {
    if (current != null
        && rule.enabled()
        && current.lastMeasurementId().equals(latest.measurementId())) {
      return;
    }
    var reading = latest.measurement();
    BigDecimal value = ConditionEvaluator.usableValue(reading, rule);
    Decision decision = AlertPolicy.decide(current, rule, value);
    Instant measuredAt = reading.measuredAt();
    UUID measurementId = latest.measurementId();
    switch (decision.action()) {
      case OPEN ->
          repository.open(
              UUID.randomUUID(),
              rule,
              ThresholdLevels.crossedBound(value, rule),
              latest.location(),
              decision.level(),
              ConditionEvaluator.advice(rule.parameter()),
              value,
              measuredAt,
              measurementId,
              clock.instant());
      case ESCALATE ->
          repository.escalate(
              current.id(),
              ThresholdLevels.crossedBound(value, rule),
              value,
              peak(value, current, rule),
              measuredAt,
              measurementId,
              clock.instant());
      case UPDATE ->
          repository.track(
              current.id(), value, peak(value, current, rule), measuredAt, measurementId);
      case RESOLVE -> {
        // Record the reading that closed the episode, when it is a usable value.
        if (value != null) {
          repository.track(
              current.id(), value, peak(value, current, rule), measuredAt, measurementId);
        }
        repository.resolve(current.id(), decision.resolution(), measuredAt, measurementId);
      }
      case NONE -> {}
    }
  }

  private static BigDecimal peak(BigDecimal value, Active current, Rule rule) {
    if (ThresholdLevels.worse(value, current.peakValue(), rule)) {
      return value;
    }
    return current.peakValue();
  }

  public AlertPage page(
      String device, String status, String from, String to, int limit, String cursor) {
    if (!repository.deviceExists(device)) {
      throw new ApiException(404, "NOT_FOUND", "Device not found.");
    }
    if (status != null && !STATUSES.contains(status)) {
      throw new ApiException(400, "INVALID_REQUEST", "Status must be ACTIVE or RESOLVED.");
    }
    if (limit < 1 || limit > 200) {
      throw new ApiException(400, "INVALID_REQUEST", "Limit must be 1 through 200.");
    }
    Instant fromAt = null;
    Instant toAt = null;
    if (from != null || to != null) {
      fromAt = MonitoringService.utc(from);
      toAt = MonitoringService.utc(to);
      if (!fromAt.isBefore(toAt)
          || Duration.between(fromAt, toAt).compareTo(Duration.ofDays(31)) > 0) {
        throw new ApiException(
            400, "INVALID_REQUEST", "Range must be positive and at most 31 days.");
      }
    }
    Instant afterOpenedAt = null;
    UUID afterId = null;
    if (cursor != null) {
      Cursor decoded = decodeCursor(cursor, device, status, fromAt, toAt);
      afterOpenedAt = decoded.openedAt();
      afterId = decoded.id();
    }
    List<Alert> rows =
        repository.page(device, status, fromAt, toAt, afterOpenedAt, afterId, limit + 1);
    String next = null;
    if (rows.size() > limit) {
      rows = rows.subList(0, limit);
      Alert last = rows.getLast();
      next = encodeCursor(last.openedAt(), last.id(), device, status, fromAt, toAt);
    }
    return new AlertPage(List.copyOf(rows), next);
  }

  public static String encodeCursor(
      String openedAt, String id, String device, String status, Instant from, Instant to) {
    String tag = filterTag(device, status, from, to);
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString((openedAt + "|" + id + "|" + tag).getBytes(StandardCharsets.UTF_8));
  }

  public static Cursor decodeCursor(
      String cursor, String device, String status, Instant from, Instant to) {
    try {
      var parts =
          new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8)
              .split("\\|", -1);
      if (parts.length != 3) {
        throw new IllegalArgumentException();
      }
      Instant openedAt = Instant.parse(parts[0]);
      UUID id = UUID.fromString(parts[1]);
      String expected = filterTag(device, status, from, to);
      if (!MessageDigest.isEqual(
          parts[2].getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8))) {
        throw new IllegalArgumentException();
      }
      return new Cursor(openedAt, id);
    } catch (RuntimeException e) {
      throw new ApiException(400, "INVALID_REQUEST", "Invalid cursor.");
    }
  }

  private static String filterTag(String device, String status, Instant from, Instant to) {
    String raw =
        device
            + "|"
            + (status == null ? "" : status)
            + "|"
            + (from == null ? "" : from)
            + "|"
            + (to == null ? "" : to);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(JsonSupport.hash(raw));
  }
}
