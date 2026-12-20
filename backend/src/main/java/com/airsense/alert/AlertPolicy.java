package com.airsense.alert;

import com.airsense.alert.AlertModels.Active;
import com.airsense.threshold.ThresholdLevels;
import com.airsense.threshold.ThresholdModels.Rule;
import java.math.BigDecimal;

/**
 * Alert state machine with hysteresis. Pure: it sees one rule, the open episode (if any) and the
 * newest usable value, and never touches the database or the clock.
 */
public final class AlertPolicy {
  public enum Action {
    NONE,
    OPEN,
    ESCALATE,
    UPDATE,
    RESOLVE
  }

  public record Decision(Action action, String level, String resolution) {
    static final Decision NONE = new Decision(Action.NONE, null, null);
  }

  private AlertPolicy() {}

  /**
   * @param current the open episode for the rule's parameter, or null
   * @param value the newest usable value, or null when the reading cannot be evaluated
   */
  public static Decision decide(Active current, Rule rule, BigDecimal value) {
    if (!rule.enabled()) {
      if (current == null) {
        return Decision.NONE;
      }
      return new Decision(Action.RESOLVE, null, "RULE_DISABLED");
    }
    // Missing or untrustworthy data never proves recovery, so an open episode is held as is.
    if (value == null) {
      return Decision.NONE;
    }
    int level = ThresholdLevels.level(value, rule);
    if (current == null) {
      if (level == ThresholdLevels.NONE) {
        return Decision.NONE;
      }
      return new Decision(Action.OPEN, name(level), null);
    }
    if (ThresholdLevels.recovered(value, rule)) {
      return new Decision(Action.RESOLVE, null, "RECOVERED");
    }
    // Episodes only escalate; between the recovery and alert bounds the level is held.
    if (level == ThresholdLevels.ALERT && current.level().equals("WARNING")) {
      return new Decision(Action.ESCALATE, "ALERT", null);
    }
    return new Decision(Action.UPDATE, current.level(), null);
  }

  private static String name(int level) {
    return level == ThresholdLevels.ALERT ? "ALERT" : "WARNING";
  }
}
