-- Record the specific threshold bound crossed when an alert opens or escalates (FR-17).
ALTER TABLE alerts ADD COLUMN threshold_value numeric;
ALTER TABLE alerts ADD COLUMN threshold_operator text
  CHECK (threshold_operator IN ('GTE', 'LTE'));

-- Best-effort backfill for episodes created before V9 using the rule's current bounds.
UPDATE alerts a
SET
  threshold_value = CASE
    WHEN t.direction = 'LOWER' THEN
      CASE WHEN a.level = 'ALERT' THEN t.alert_low ELSE t.warning_low END
    WHEN t.direction = 'UPPER' THEN
      CASE WHEN a.level = 'ALERT' THEN t.alert_high ELSE t.warning_high END
    ELSE
      CASE
        WHEN a.level = 'ALERT' AND t.alert_low IS NOT NULL AND a.peak_value <= t.alert_low THEN t.alert_low
        WHEN a.level = 'ALERT' THEN t.alert_high
        WHEN t.warning_low IS NOT NULL AND a.peak_value <= t.warning_low THEN t.warning_low
        ELSE t.warning_high
      END
  END,
  threshold_operator = CASE
    WHEN t.direction = 'LOWER' THEN 'LTE'
    WHEN t.direction = 'UPPER' THEN 'GTE'
    ELSE
      CASE
        WHEN a.level = 'ALERT' AND t.alert_low IS NOT NULL AND a.peak_value <= t.alert_low THEN 'LTE'
        WHEN a.level = 'ALERT' THEN 'GTE'
        WHEN t.warning_low IS NOT NULL AND a.peak_value <= t.warning_low THEN 'LTE'
        ELSE 'GTE'
      END
  END
FROM thresholds t
WHERE a.threshold_id = t.id
  AND a.threshold_value IS NULL;
