package com.airsense.threshold;

import com.airsense.threshold.ThresholdModels.Bounds;
import com.airsense.threshold.ThresholdModels.Rule;
import java.math.BigDecimal;

/** Pure boundary arithmetic shared by live condition evaluation and durable alerts. */
public final class ThresholdLevels {
  public static final int NONE = 0;
  public static final int WARNING = 1;
  public static final int ALERT = 2;

  public record CrossedBound(BigDecimal value, String operator) {}

  private ThresholdLevels() {}

  /** Severity of a value against a rule's warning and alert bounds (bounds are inclusive). */
  public static int level(BigDecimal value, Rule rule) {
    if (violates(value, rule.alert())) {
      return ALERT;
    }
    if (violates(value, rule.warning())) {
      return WARNING;
    }
    return NONE;
  }

  /** The specific bound crossed by {@code value} at its highest triggered severity, or null. */
  public static CrossedBound crossedBound(BigDecimal value, Rule rule) {
    CrossedBound alert = bound(value, rule.alert());
    if (alert != null) {
      return alert;
    }
    return bound(value, rule.warning());
  }

  private static CrossedBound bound(BigDecimal value, Bounds bounds) {
    if (bounds.low() != null && value.compareTo(bounds.low()) <= 0) {
      return new CrossedBound(bounds.low(), "LTE");
    }
    if (bounds.high() != null && value.compareTo(bounds.high()) >= 0) {
      return new CrossedBound(bounds.high(), "GTE");
    }
    return null;
  }

  /**
   * Whether a value has recovered: strictly beyond the recovery boundary, or strictly inside the
   * band for RANGE rules (contracts/README.md). The band sits inside the warning band (migration
   * V2), so values between recovery and warning keep an open alert active instead of oscillating.
   */
  public static boolean recovered(BigDecimal value, Rule rule) {
    Bounds recovery = rule.recovery();
    boolean aboveLow = recovery.low() == null || value.compareTo(recovery.low()) > 0;
    boolean belowHigh = recovery.high() == null || value.compareTo(recovery.high()) < 0;
    return aboveLow && belowHigh;
  }

  /** Whether {@code candidate} is further from acceptable conditions than {@code current}. */
  public static boolean worse(BigDecimal candidate, BigDecimal current, Rule rule) {
    switch (rule.direction()) {
      case "UPPER":
        return candidate.compareTo(current) > 0;
      case "LOWER":
        return candidate.compareTo(current) < 0;
      default:
        BigDecimal middle =
            rule.recovery().low().add(rule.recovery().high()).divide(BigDecimal.valueOf(2));
        return candidate.subtract(middle).abs().compareTo(current.subtract(middle).abs()) > 0;
    }
  }

  private static boolean violates(BigDecimal value, Bounds bounds) {
    boolean low = bounds.low() != null && value.compareTo(bounds.low()) <= 0;
    boolean high = bounds.high() != null && value.compareTo(bounds.high()) >= 0;
    return low || high;
  }
}
