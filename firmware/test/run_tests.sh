#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
FIRMWARE_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
BUILD_BIN="/tmp/airsense_firmware_tests"

run_suite() {
  local label="$1"
  shift
  echo "[1/3] Compiling firmware components and unit tests ($label)..."
  g++ "$@" -std=c++17 -Wall -Wextra -Werror -fsyntax-only -x c++ \
    -include "$FIRMWARE_DIR/include/config/device_constants.h" \
    -include "$FIRMWARE_DIR/include/config/pins.h" \
    -include "$FIRMWARE_DIR/include/config/secrets.example.h" \
    /dev/null

  g++ "$@" -std=c++17 -Wall -Wextra -fsyntax-only \
    -I"$SCRIPT_DIR/mocks" \
    -I"$FIRMWARE_DIR/include" \
    "$FIRMWARE_DIR/src/main.cpp"

  g++ "$@" -std=c++17 -Wall -Wextra \
    -I"$SCRIPT_DIR/mocks" \
    -I"$FIRMWARE_DIR/include" \
    "$FIRMWARE_DIR/src/system/logger.cpp" \
    "$FIRMWARE_DIR/src/system/device_config.cpp" \
    "$FIRMWARE_DIR/src/system/serial_commands.cpp" \
    "$FIRMWARE_DIR/src/sensors/scd40.cpp" \
    "$FIRMWARE_DIR/src/sensors/gp2y1010.cpp" \
    "$FIRMWARE_DIR/src/sensors/environment_sensor.cpp" \
    "$FIRMWARE_DIR/src/connectivity/connectivity.cpp" \
    "$FIRMWARE_DIR/src/telemetry/telemetry_builder.cpp" \
    "$SCRIPT_DIR/test_firmware.cpp" \
    -o "$BUILD_BIN"

  echo "[2/3] Running C++ unit tests ($label)..."
  "$BUILD_BIN"
}

run_suite "default MQTT" -DAIRSENSE_HOST_TEST
run_suite "mTLS MQTT" -DAIRSENSE_HOST_TEST -DAIRSENSE_MQTT_MTLS

echo "[3/3] Validating TelemetryBuilder JSON output against contracts/schemas/telemetry.schema.json..."
SYNCED_JSON="$("$BUILD_BIN" --dump-synced-json)"
UNSYNCED_JSON="$("$BUILD_BIN" --dump-unsynced-json)"

SYNCED_JSON="$SYNCED_JSON" UNSYNCED_JSON="$UNSYNCED_JSON" node --input-type=module -e '
  import assert from "node:assert/strict";

  function assertConformsToTelemetryContract(rawJson, expectedSynced, expectedValidSensor) {
    const p = JSON.parse(rawJson);
    const requiredRoot = [
      "schemaVersion", "deviceId", "messageId", "bootId", "sequence",
      "measuredAt", "uptimeMs", "timeQuality", "reportIntervalSec",
      "values", "raw", "quality", "calibration"
    ];
    assert.deepEqual(Object.keys(p).sort(), [...requiredRoot].sort());
    assert.equal(p.schemaVersion, 1);
    assert.match(p.deviceId, /^[A-Z0-9][A-Z0-9_-]{0,63}$/);
    assert.match(p.bootId, /^[a-f0-9]{8,32}$/);
    assert.equal(p.messageId, `${p.deviceId}:${p.bootId}:${p.sequence}`);
    assert.equal(typeof p.sequence, "number");
    assert.equal(typeof p.uptimeMs, "number");
    assert.equal(typeof p.reportIntervalSec, "number");

    if (expectedSynced) {
      assert.equal(p.timeQuality, "SYNCED");
      assert.match(p.measuredAt, /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,3})?Z$/);
    } else {
      assert.equal(p.timeQuality, "UNSYNCED");
      assert.equal(p.measuredAt, null);
    }

    if (expectedValidSensor) {
      assert.equal(p.quality.sht30, "VALID");
      assert.equal(typeof p.values.temperatureC, "number");
      assert.ok(p.values.temperatureC >= -40 && p.values.temperatureC <= 125);
      assert.equal(typeof p.values.humidityPct, "number");
      assert.ok(p.values.humidityPct >= 0 && p.values.humidityPct <= 100);
    } else {
      assert.equal(p.quality.sht30, "INVALID");
      assert.equal(p.values.temperatureC, null);
      assert.equal(p.values.humidityPct, null);
    }

    if (expectedValidSensor) {
      assert.equal(p.quality.scd40, "VALID");
      assert.equal(typeof p.values.co2Ppm, "number");
      assert.ok(p.values.co2Ppm >= 0 && p.values.co2Ppm <= 40000);
      assert.equal(p.quality.dust, "VALID");
      assert.equal(typeof p.values.dustEstimateUgM3, "number");
      assert.ok(p.values.dustEstimateUgM3 >= 0);
      assert.equal(typeof p.raw.dustAdcCounts, "number");
      assert.equal(typeof p.raw.dustAdcMv, "number");
      assert.equal(typeof p.calibration.dustId, "string");
      assert.ok(p.calibration.dustId.length >= 1);
    } else {
      assert.equal(p.quality.scd40, "UNAVAILABLE");
      assert.equal(p.values.co2Ppm, null);
      assert.equal(p.quality.dust, "UNAVAILABLE");
      assert.equal(p.values.dustEstimateUgM3, null);
      assert.equal(p.raw.dustAdcCounts, null);
      assert.equal(p.raw.dustAdcMv, null);
      assert.equal(p.calibration.dustId, null);
    }
  }

  assertConformsToTelemetryContract(process.env.SYNCED_JSON, true, true);
  console.log("[PASS] Contract validation: SYNCED + valid reading payload conforms to telemetry.schema.json");

  assertConformsToTelemetryContract(process.env.UNSYNCED_JSON, false, false);
  console.log("[PASS] Contract validation: UNSYNCED + sensor fault payload conforms to telemetry.schema.json");
'

rm -f "$BUILD_BIN"
