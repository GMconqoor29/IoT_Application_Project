-- Durable alert episodes (FR-16..FR-21). One row spans the time a parameter stays outside its
-- configured bounds: it opens at WARNING or ALERT, may escalate, and resolves only after the
-- value returns inside the recovery band (hysteresis) or the rule is disabled.
-- Rows are mutable state, unlike measurements; the evidence they cite stays append-only.
-- Notification delivery uses the notify_* columns as a transactional outbox.

CREATE TABLE alerts (
  id uuid PRIMARY KEY,
  device_id varchar(64) NOT NULL REFERENCES devices,
  threshold_id varchar(64) NOT NULL REFERENCES thresholds,
  threshold_revision bigint NOT NULL CHECK (threshold_revision > 0),
  parameter text NOT NULL
    CHECK (parameter IN ('temperatureC','humidityPct','co2Ppm','dustAdcMv','dustEstimateUgM3')),
  unit text NOT NULL,
  location_snapshot varchar(128) NOT NULL,
  level text NOT NULL CHECK (level IN ('WARNING','ALERT')),
  status text NOT NULL CHECK (status IN ('ACTIVE','RESOLVED')),
  resolution text CHECK (resolution IN ('RECOVERED','RULE_DISABLED')),
  recommendation varchar(1024) NOT NULL,
  opened_at timestamptz NOT NULL,
  opened_value numeric NOT NULL,
  opened_measurement_id uuid NOT NULL,
  peak_value numeric NOT NULL,
  last_value numeric NOT NULL,
  last_measured_at timestamptz NOT NULL,
  last_measurement_id uuid NOT NULL,
  escalated_at timestamptz,
  resolved_at timestamptz,
  resolved_measurement_id uuid,
  notify_pending boolean NOT NULL DEFAULT false,
  notify_event text CHECK (notify_event IN ('OPENED','ESCALATED')),
  notify_value numeric,
  notify_measured_at timestamptz,
  notify_version integer NOT NULL DEFAULT 0 CHECK (notify_version >= 0),
  notify_attempts integer NOT NULL DEFAULT 0 CHECK (notify_attempts >= 0),
  notify_next_at timestamptz,
  notified_at timestamptz,
  notify_error varchar(256),
  updated_at timestamptz NOT NULL DEFAULT now(),
  FOREIGN KEY (device_id, opened_measurement_id) REFERENCES measurements(device_id, id),
  FOREIGN KEY (device_id, last_measurement_id) REFERENCES measurements(device_id, id),
  FOREIGN KEY (device_id, resolved_measurement_id) REFERENCES measurements(device_id, id),
  CHECK ((status = 'ACTIVE') = (resolved_at IS NULL)),
  CHECK ((status = 'ACTIVE') = (resolution IS NULL)),
  CHECK (resolved_at IS NULL OR resolved_at >= opened_at),
  CHECK (last_measured_at >= opened_at),
  CHECK (escalated_at IS NULL OR (level = 'ALERT' AND escalated_at >= opened_at)),
  CHECK (NOT notify_pending OR (notify_event IS NOT NULL AND notify_value IS NOT NULL
    AND notify_measured_at IS NOT NULL AND notify_next_at IS NOT NULL))
);

-- At most one open episode per device and parameter.
CREATE UNIQUE INDEX alerts_one_active ON alerts(device_id, parameter) WHERE status = 'ACTIVE';
CREATE INDEX alerts_history ON alerts(device_id, opened_at DESC, id DESC);
CREATE INDEX alerts_outbox ON alerts(notify_next_at) WHERE notify_pending;
