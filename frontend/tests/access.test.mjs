import { test } from 'node:test';
import assert from 'node:assert/strict';
import { canEditThresholds } from '../src/features/settings/model.js';

test('threshold editing requires a live ADMIN session', () => {
  assert.equal(canEditThresholds(null, false), false);
  assert.equal(canEditThresholds(undefined, false), false);
  assert.equal(canEditThresholds({ role: 'VIEWER' }, false), false);
  assert.equal(canEditThresholds({ role: 'ADMIN' }, true), false);
  assert.equal(canEditThresholds({ role: 'VIEWER' }, true), false);
  assert.equal(canEditThresholds({ role: 'ADMIN' }, false), true);
});
