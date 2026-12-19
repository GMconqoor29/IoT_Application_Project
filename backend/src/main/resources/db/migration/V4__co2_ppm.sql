-- Migrate gas channel from legacy MQ-135 (gas_relative) to true SCD40 CO2 (co2_ppm).
-- Preserve existing columns for append-only history compatibility.

ALTER TABLE measurements ADD COLUMN co2_ppm numeric;
ALTER TABLE measurements ADD COLUMN scd40_quality text NOT NULL DEFAULT 'UNAVAILABLE';
ALTER TABLE measurements ALTER COLUMN mq135_quality SET DEFAULT 'UNAVAILABLE';

DO $$
DECLARE
  c record;
BEGIN
  FOR c IN
    SELECT conname
    FROM pg_constraint
    WHERE conrelid = 'measurements'::regclass
      AND contype = 'c'
      AND (
        pg_get_constraintdef(oid) LIKE '%mq135_quality%'
        OR pg_get_constraintdef(oid) LIKE '%gas_relative%'
      )
  LOOP
    EXECUTE format('ALTER TABLE measurements DROP CONSTRAINT %I', c.conname);
  END LOOP;
END $$;

ALTER TABLE measurements ADD CONSTRAINT measurements_scd40_quality_check
  CHECK (scd40_quality IN ('VALID','WARMING_UP','UNCALIBRATED','INVALID','UNAVAILABLE'));

ALTER TABLE measurements ADD CONSTRAINT measurements_co2_ppm_check
  CHECK (
    (scd40_quality = 'VALID' AND co2_ppm IS NOT NULL AND co2_ppm >= 0 AND co2_ppm <= 40000)
    OR (scd40_quality <> 'VALID' AND co2_ppm IS NULL)
  );

DO $$
DECLARE
  c record;
BEGIN
  FOR c IN
    SELECT conname
    FROM pg_constraint
    WHERE conrelid = 'thresholds'::regclass
      AND contype = 'c'
      AND pg_get_constraintdef(oid) LIKE '%gasRelative%'
  LOOP
    EXECUTE format('ALTER TABLE thresholds DROP CONSTRAINT %I', c.conname);
  END LOOP;
END $$;

ALTER TABLE thresholds ADD CONSTRAINT thresholds_parameter_check
  CHECK (parameter IN ('temperatureC','humidityPct','co2Ppm','dustAdcMv','dustEstimateUgM3'));

ALTER TABLE thresholds ADD CONSTRAINT thresholds_parameter_unit_check
  CHECK (
    (parameter = 'temperatureC' AND unit = 'degC')
    OR (parameter = 'humidityPct' AND unit = '%RH')
    OR (parameter = 'co2Ppm' AND unit = 'ppm')
    OR (parameter = 'dustAdcMv' AND unit = 'mV' AND profile_id IS NOT NULL)
    OR (parameter = 'dustEstimateUgM3' AND unit = 'ug/m3' AND calibration_id IS NOT NULL)
  );

CREATE OR REPLACE FUNCTION check_threshold_binding() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.parameter = 'dustEstimateUgM3' AND NOT EXISTS (
    SELECT 1 FROM calibrations
    WHERE calibration_id = NEW.calibration_id
      AND device_id = NEW.device_id
      AND sensor = 'dust'
  ) THEN
    RAISE EXCEPTION 'Invalid threshold calibration binding';
  END IF;
  IF NEW.parameter = 'dustAdcMv' AND NOT EXISTS (
    SELECT 1 FROM acquisition_profiles
    WHERE profile_id = NEW.profile_id
      AND device_id = NEW.device_id
  ) THEN
    RAISE EXCEPTION 'Invalid threshold profile binding';
  END IF;
  RETURN NEW;
END $$;
