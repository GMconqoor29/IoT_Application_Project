import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import {
  alertDuration,
  alertsPath,
  appendPage,
  bannerAlerts,
  formatDuration,
  formatThreshold,
  parameterLabel,
  parameterUnit,
} from '../src/features/alerts/model.js';

const page = JSON.parse(
  fs.readFileSync(new URL('../../contracts/fixtures/api/AlertPage.json', import.meta.url)),
);
const [active, resolved] = page.items;

test('alerts query encodes the device and omits the ALL filter', () => {
  assert.equal(alertsPath('AIRSENSE-001'), '/api/devices/AIRSENSE-001/alerts?limit=50');
  assert.equal(
    alertsPath('A B', { status: 'ACTIVE', cursor: 'abc', limit: 20 }),
    '/api/devices/A%20B/alerts?limit=20&status=ACTIVE&cursor=abc',
  );
});

test('duration runs to resolution, or to now while the episode is open', () => {
  assert.equal(alertDuration(resolved), 20 * 60 * 1000);
  const now = Date.parse(active.openedAt) + 90 * 1000;
  assert.equal(alertDuration(active, now), 90 * 1000);
  assert.equal(alertDuration({ ...active, openedAt: 'bad' }), null);
  assert.equal(alertDuration(active, Date.parse(active.openedAt) - 1), null);
});

test('durations read compactly at every scale', () => {
  assert.equal(formatDuration(null), '—');
  assert.equal(formatDuration(42 * 1000), '42s');
  assert.equal(formatDuration(65 * 1000), '1m 05s');
  assert.equal(formatDuration((3600 + 5 * 60) * 1000), '1h 05m');
  assert.equal(formatDuration((2 * 86400 + 3 * 3600) * 1000), '2d 3h');
});

test('banner keeps only open episodes, most severe and newest first', () => {
  const warning = {
    ...active,
    id: 'w',
    level: 'WARNING',
    openedAt: '2026-11-06T08:00:00Z',
    escalatedAt: null,
  };
  const older = { ...active, id: 'old', openedAt: '2026-11-05T08:00:00Z' };
  const ordered = bannerAlerts([resolved, warning, older, active]).map((a) => a.id);
  assert.deepEqual(ordered, [active.id, 'old', 'w']);
});

test('appending a page never duplicates an episode already shown', () => {
  const merged = appendPage([active], { items: [active, resolved], nextCursor: null });
  assert.deepEqual(
    merged.map((a) => a.id),
    [active.id, resolved.id],
  );
});

test('parameters use the dashboard channel labels and units', () => {
  assert.equal(parameterLabel('co2Ppm'), 'Carbon dioxide (CO₂)');
  assert.equal(parameterUnit(active), 'ppm');
  assert.equal(parameterLabel('unknownParameter'), 'unknownParameter');
});

test('threshold formatting renders operator, value, and unit', () => {
  assert.equal(formatThreshold(active), '≥ 1,500 ppm');
  assert.equal(
    formatThreshold({
      ...active,
      parameter: 'temperatureC',
      unit: 'degC',
      thresholdValue: 18,
      thresholdOperator: 'LTE',
    }),
    '≤ 18 °C',
  );
  assert.equal(formatThreshold({ ...active, thresholdValue: null }), '—');
});
