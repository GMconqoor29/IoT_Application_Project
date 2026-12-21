import { channels } from '../monitoring/model.js';
import { number } from '../../shared/format.js';

export const statusFilters = ['ALL', 'ACTIVE', 'RESOLVED'];

export function parameterLabel(parameter) {
  const channel = channels.find((c) => c.key === parameter);
  return channel ? channel.label : parameter;
}

export function parameterUnit(alert) {
  const channel = channels.find((c) => c.key === alert.parameter);
  return channel ? channel.unit : alert.unit;
}

/** Formats the threshold bound crossed when the episode opened or escalated (FR-17). */
export function formatThreshold(alert) {
  if (alert.thresholdValue == null || !Number.isFinite(alert.thresholdValue)) {
    return '—';
  }
  const op = alert.thresholdOperator === 'LTE' ? '≤' : '≥';
  return `${op} ${number(alert.thresholdValue)} ${parameterUnit(alert)}`;
}

/** Builds the alerts query; the cursor already encodes the ordering position. */
export function alertsPath(deviceId, { status = 'ALL', cursor = null, limit = 50 } = {}) {
  const query = new URLSearchParams({ limit: String(limit) });
  if (status !== 'ALL') {
    query.set('status', status);
  }
  if (cursor) {
    query.set('cursor', cursor);
  }
  return `/api/devices/${encodeURIComponent(deviceId)}/alerts?${query}`;
}

/** Elapsed episode time: until resolution, or until `now` while still active. */
export function alertDuration(alert, now = Date.now()) {
  const start = Date.parse(alert.openedAt);
  const end = alert.resolvedAt ? Date.parse(alert.resolvedAt) : now;
  if (!Number.isFinite(start) || !Number.isFinite(end) || end < start) {
    return null;
  }
  return end - start;
}

export function formatDuration(milliseconds) {
  if (milliseconds == null) {
    return '—';
  }
  const seconds = Math.floor(milliseconds / 1000);
  const days = Math.floor(seconds / 86400);
  const hours = Math.floor((seconds % 86400) / 3600);
  const minutes = Math.floor((seconds % 3600) / 60);
  if (days > 0) {
    return `${days}d ${hours}h`;
  }
  if (hours > 0) {
    return `${hours}h ${String(minutes).padStart(2, '0')}m`;
  }
  if (minutes > 0) {
    return `${minutes}m ${String(seconds % 60).padStart(2, '0')}s`;
  }
  return `${seconds}s`;
}

/** Active alerts first by severity, then newest first, for the overview banner. */
export function bannerAlerts(items) {
  const rank = { ALERT: 0, WARNING: 1 };
  return items
    .filter((a) => a.status === 'ACTIVE')
    .sort((a, b) => {
      if (rank[a.level] !== rank[b.level]) {
        return rank[a.level] - rank[b.level];
      }
      return Date.parse(b.openedAt) - Date.parse(a.openedAt);
    });
}

/** Appends a further page without duplicating episodes already shown. */
export function appendPage(items, page) {
  const seen = new Set(items.map((a) => a.id));
  return [...items, ...page.items.filter((a) => !seen.has(a.id))];
}
