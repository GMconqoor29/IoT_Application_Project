package com.airsense.alert;

import static com.airsense.common.JsonSupport.parse;

import com.airsense.alert.AlertModels.Active;
import com.airsense.alert.AlertModels.Alert;
import com.airsense.alert.AlertModels.LatestReading;
import com.airsense.alert.AlertModels.Notification;
import com.airsense.monitoring.MonitoringModels.Measurement;
import com.airsense.threshold.ThresholdLevels.CrossedBound;
import com.airsense.threshold.ThresholdModels.Rule;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AlertRepository {
  private final JdbcTemplate db;

  public AlertRepository(JdbcTemplate db) {
    this.db = db;
  }

  public boolean deviceExists(String device) {
    return Boolean.TRUE.equals(
        db.queryForObject(
            "select exists(select 1 from devices where device_id=?)", Boolean.class, device));
  }

  /** Serializes alert evaluation with ingestion, which takes the same row lock. */
  public void lock(String device) {
    db.queryForObject(
        "select device_id from devices where device_id=? for update", String.class, device);
  }

  public Optional<LatestReading> latest(String device) {
    return db
        .query(
            "select m.id,m.canonical_payload,m.received_at,m.measured_at,m.report_interval_sec,"
                + "m.profile_id,m.gas_calibration_id,m.dust_calibration_id,m.location_snapshot "
                + "from device_state s join measurements m "
                + "on m.device_id=s.device_id and m.id=s.latest_measurement_id "
                + "where s.device_id=? and m.measured_at is not null",
            (r, n) ->
                new LatestReading(
                    r.getObject("id", UUID.class),
                    new Measurement(
                        parse(r.getString("canonical_payload")),
                        instant(r, "received_at"),
                        instant(r, "measured_at"),
                        r.getInt("report_interval_sec"),
                        r.getString("profile_id"),
                        r.getString("gas_calibration_id"),
                        r.getString("dust_calibration_id")),
                    r.getString("location_snapshot")),
            device)
        .stream()
        .findFirst();
  }

  public List<Active> active(String device) {
    return db.query(
        "select id,parameter,level,peak_value,last_measurement_id from alerts "
            + "where device_id=? and status='ACTIVE'",
        (r, n) ->
            new Active(
                r.getObject("id", UUID.class),
                r.getString("parameter"),
                r.getString("level"),
                r.getBigDecimal("peak_value"),
                r.getObject("last_measurement_id", UUID.class)),
        device);
  }

  public void open(
      UUID id,
      Rule rule,
      CrossedBound crossed,
      String location,
      String level,
      String recommendation,
      BigDecimal value,
      Instant measuredAt,
      UUID measurementId,
      Instant now) {
    db.update(
        "insert into alerts(id,device_id,threshold_id,threshold_revision,threshold_value,"
            + "threshold_operator,parameter,unit,location_snapshot,level,status,recommendation,"
            + "opened_at,opened_value,opened_measurement_id,peak_value,last_value,"
            + "last_measured_at,last_measurement_id,notify_pending,notify_event,notify_value,"
            + "notify_measured_at,notify_version,notify_next_at) "
            + "values(?,?,?,?,?,?,?,?,?,?,'ACTIVE',?,?,?,?,?,?,?,?,true,'OPENED',?,?,1,?)",
        id,
        rule.deviceId(),
        rule.id(),
        rule.revision(),
        crossed == null ? null : crossed.value(),
        crossed == null ? null : crossed.operator(),
        rule.parameter(),
        rule.unit(),
        location,
        level,
        recommendation,
        timestamp(measuredAt),
        value,
        measurementId,
        value,
        value,
        timestamp(measuredAt),
        measurementId,
        value,
        timestamp(measuredAt),
        timestamp(now));
  }

  public void escalate(
      UUID id,
      CrossedBound crossed,
      BigDecimal value,
      BigDecimal peak,
      Instant measuredAt,
      UUID measurementId,
      Instant now) {
    db.update(
        "update alerts set level='ALERT',threshold_value=?,threshold_operator=?,escalated_at=?,"
            + "peak_value=?,last_value=?,last_measured_at=?,last_measurement_id=?,"
            + "notify_pending=true,notify_event='ESCALATED',notify_value=?,notify_measured_at=?,"
            + "notify_version=notify_version+1,notify_attempts=0,notify_next_at=?,"
            + "notify_error=null,updated_at=now() where id=? and status='ACTIVE'",
        crossed == null ? null : crossed.value(),
        crossed == null ? null : crossed.operator(),
        timestamp(measuredAt),
        peak,
        value,
        timestamp(measuredAt),
        measurementId,
        value,
        timestamp(measuredAt),
        timestamp(now),
        id);
  }

  public void track(
      UUID id, BigDecimal value, BigDecimal peak, Instant measuredAt, UUID measurementId) {
    db.update(
        "update alerts set peak_value=?,last_value=?,last_measured_at=?,last_measurement_id=?,"
            + "updated_at=now() where id=? and status='ACTIVE'",
        peak,
        value,
        timestamp(measuredAt),
        measurementId,
        id);
  }

  /** Closing an episode also drops an undelivered notification: it would describe the past. */
  public void resolve(UUID id, String resolution, Instant measuredAt, UUID measurementId) {
    db.update(
        "update alerts set status='RESOLVED',resolution=?,resolved_at=greatest(?,opened_at),"
            + "resolved_measurement_id=?,notify_pending=false,updated_at=now() "
            + "where id=? and status='ACTIVE'",
        resolution,
        timestamp(measuredAt),
        measurementId,
        id);
  }

  /** Closes an open episode for a disabled rule without requiring a new measurement. */
  public void resolveRuleDisabled(String device, String parameter, Instant now) {
    db.update(
        "update alerts set status='RESOLVED',resolution='RULE_DISABLED',"
            + "resolved_at=greatest(?,opened_at),resolved_measurement_id=null,"
            + "notify_pending=false,updated_at=now() "
            + "where device_id=? and parameter=? and status='ACTIVE'",
        timestamp(now),
        device,
        parameter);
  }

  /**
   * One page ordered newest first. The keyset is (opened_at, id), so pages stay stable while new
   * episodes open.
   */
  public List<Alert> page(
      String device,
      String status,
      Instant from,
      Instant to,
      Instant afterOpenedAt,
      UUID afterId,
      int limit) {
    var sql = new StringBuilder("select * from alerts where device_id=?");
    var args = new ArrayList<Object>();
    args.add(device);
    if (status != null) {
      sql.append(" and status=?");
      args.add(status);
    }
    if (from != null) {
      sql.append(" and opened_at>=? and opened_at<?");
      args.add(timestamp(from));
      args.add(timestamp(to));
    }
    if (afterOpenedAt != null) {
      sql.append(" and (opened_at,id)<(?,?)");
      args.add(timestamp(afterOpenedAt));
      args.add(afterId);
    }
    sql.append(" order by opened_at desc,id desc limit ?");
    args.add(limit);
    return db.query(sql.toString(), (r, n) -> alert(r), args.toArray());
  }

  public List<Notification> due(Instant now, int limit) {
    return db.query(
        "select * from alerts where notify_pending and notify_next_at<=? "
            + "order by notify_next_at limit ?",
        (r, n) ->
            new Notification(
                r.getObject("id", UUID.class),
                r.getInt("notify_version"),
                r.getInt("notify_attempts"),
                r.getString("notify_event"),
                r.getString("device_id"),
                r.getString("location_snapshot"),
                r.getString("parameter"),
                r.getString("unit"),
                r.getString("level"),
                r.getBigDecimal("notify_value"),
                r.getBigDecimal("threshold_value"),
                r.getString("threshold_operator"),
                instant(r, "notify_measured_at"),
                r.getString("recommendation")),
        timestamp(now),
        limit);
  }

  public void delivered(Notification n, Instant now) {
    db.update(
        "update alerts set notify_pending=false,notified_at=?,notify_error=null,updated_at=now() "
            + "where id=? and notify_version=? and notify_pending",
        timestamp(now),
        n.id(),
        n.version());
  }

  public void retry(Notification n, int attempts, Instant next, String error) {
    db.update(
        "update alerts set notify_attempts=?,notify_next_at=?,notify_error=?,updated_at=now() "
            + "where id=? and notify_version=? and notify_pending",
        attempts,
        timestamp(next),
        error,
        n.id(),
        n.version());
  }

  public void abandon(Notification n, int attempts, String error) {
    db.update(
        "update alerts set notify_pending=false,notify_attempts=?,notify_error=?,updated_at=now() "
            + "where id=? and notify_version=? and notify_pending",
        attempts,
        error,
        n.id(),
        n.version());
  }

  private static Alert alert(ResultSet r) throws SQLException {
    return new Alert(
        r.getObject("id", UUID.class).toString(),
        r.getString("device_id"),
        r.getString("location_snapshot"),
        r.getString("threshold_id"),
        r.getLong("threshold_revision"),
        r.getBigDecimal("threshold_value"),
        r.getString("threshold_operator"),
        r.getString("parameter"),
        r.getString("unit"),
        r.getString("level"),
        r.getString("status"),
        r.getString("resolution"),
        r.getString("recommendation"),
        text(r, "opened_at"),
        r.getBigDecimal("opened_value"),
        r.getBigDecimal("peak_value"),
        r.getBigDecimal("last_value"),
        text(r, "last_measured_at"),
        text(r, "escalated_at"),
        text(r, "resolved_at"),
        text(r, "notified_at"));
  }

  private static Timestamp timestamp(Instant value) {
    return Timestamp.from(value.truncatedTo(ChronoUnit.MILLIS));
  }

  private static Instant instant(ResultSet r, String column) throws SQLException {
    Timestamp value = r.getTimestamp(column);
    return value == null ? null : value.toInstant().truncatedTo(ChronoUnit.MILLIS);
  }

  private static String text(ResultSet r, String column) throws SQLException {
    Instant value = instant(r, column);
    return value == null ? null : value.toString();
  }
}
