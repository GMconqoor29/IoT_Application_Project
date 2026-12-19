/*
 * GP2Y1010AU0F Hardware Sanity Test (ESP32-S3)
 *
 * Wiring:
 *   Pin 1 (V-LED)   -> 5V via 150 Ohm resistor + 220 uF cap (+ to Pin 1, - to GND)
 *   Pin 2 (LED-GND) -> GND
 *   Pin 3 (LED)     -> GPIO 6 (active-LOW pulse)
 *   Pin 4 (S-GND)   -> GND
 *   Pin 5 (Vo)      -> GPIO 5 (ADC1_CH4)
 *   Pin 6 (Vcc)     -> 5V
 *
 * Datasheet timing (Sharp GP2Y1010AU0F, p. 4-5):
 *   - Pulse cycle T      = 10 ms
 *   - Pulse width Pw     = 320 us (0.32 ms)
 *   - Sample after ON    = 280 us (0.28 ms)
 *   - Remaining ON time  = 40 us
 *   - OFF time           = 9680 us
 *
 * Flash & monitor:
 *   pio run -e gp2y_test -t upload
 *   pio device monitor -b 115200
 */

#include <Arduino.h>
#include <stdarg.h>

#include "config/pins.h"

namespace {

constexpr uint32_t kSamplingDelayUs = 280;
constexpr uint32_t kPostSampleOnUs = 40;
constexpr uint32_t kOffTimeUs = 9680;
constexpr uint8_t kSamplesPerReport = 10;
constexpr uint32_t kReportIntervalMs = 1000;

void dualPrintf(const char *fmt, ...) {
  char buf[256];
  va_list args;
  va_start(args, fmt);
  vsnprintf(buf, sizeof(buf), fmt, args);
  va_end(args);
  Serial.print(buf);
  Serial0.print(buf);
}

const char *diagnoseVoltage(uint32_t onMv, int32_t deltaMv) {
  if (onMv < 150) {
    return "[CHECK] Near 0 mV -> verify Pin 6 (Vcc=5V), Pin 4 (S-GND), Pin 5 (Vo->GPIO5)";
  }
  if (onMv >= 3100) {
    return "[WARN] Saturated (>=3.1V) -> check wiring or add voltage divider on Vo";
  }
  if (onMv > 1600) {
    return "[ACTIVE] Strong reflection detected (object/smoke in hole)!";
  }
  if (deltaMv < 5) {
    return "[INFO] Voltage present (Voc range), small ON/OFF delta -> test by blocking hole";
  }
  return "[OK] Clean-air baseline (typ 600-1500 mV) -> insert pen/cotton swab in hole to test";
}

}  // namespace

void setup() {
  Serial.begin(115200);
  Serial0.begin(115200);
  delay(1500);

  pinMode(DUST_LED_PIN, OUTPUT);
  digitalWrite(DUST_LED_PIN, HIGH);  // Active-LOW: HIGH = LED OFF

  analogReadResolution(12);
  analogSetPinAttenuation(DUST_ADC_PIN, ADC_11db);

  dualPrintf("\n==================================================\n");
  dualPrintf("       GP2Y1010AU0F Hardware Sanity Test\n");
  dualPrintf("  LED Pin: GPIO %d (active-LOW) | Vo Pin: GPIO %d\n",
             DUST_LED_PIN, DUST_ADC_PIN);
  dualPrintf("==================================================\n");
  dualPrintf("Expected in clean indoor air: Vo ~ 500-1500 mV.\n");
  dualPrintf("Test: gently insert a pen/cotton swab into the hole\n");
  dualPrintf("      -> Vo should jump sharply (toward 2500-3200 mV).\n\n");
}

void loop() {
  uint32_t sumOffMv = 0;
  uint32_t sumOnCounts = 0;
  uint32_t sumOnMv = 0;

  for (uint8_t i = 0; i < kSamplesPerReport; ++i) {
    // Baseline read while LED is OFF
    sumOffMv += analogReadMilliVolts(DUST_ADC_PIN);

    // Turn IR LED ON (active-LOW)
    digitalWrite(DUST_LED_PIN, LOW);
    delayMicroseconds(kSamplingDelayUs);

    // Sample Vo at 0.28 ms into the pulse
    sumOnCounts += analogRead(DUST_ADC_PIN);
    sumOnMv += analogReadMilliVolts(DUST_ADC_PIN);

    // Finish 0.32 ms pulse width, then turn LED OFF
    delayMicroseconds(kPostSampleOnUs);
    digitalWrite(DUST_LED_PIN, HIGH);

    // Complete 10 ms cycle
    delayMicroseconds(kOffTimeUs);
  }

  const uint32_t avgOffMv = sumOffMv / kSamplesPerReport;
  const uint32_t avgOnCounts = sumOnCounts / kSamplesPerReport;
  const uint32_t avgOnMv = sumOnMv / kSamplesPerReport;
  const int32_t deltaMv = static_cast<int32_t>(avgOnMv) - static_cast<int32_t>(avgOffMv);

  // Rough uncalibrated estimate from datasheet slope (0.5 V per 100 ug/m3 = 0.2 ug/m3 per mV)
  // assuming nominal clean-air Voc = 900 mV (just for relative observation during test).
  const float roughUgM3 = (avgOnMv > 900) ? ((avgOnMv - 900.0f) * 0.2f) : 0.0f;

  dualPrintf(
      "ADC: %4lu | Vo(ON): %4lu mV | Vo(OFF): %4lu mV | dV: %+4ld mV | Rough: %5.1f ug/m3 | %s\n",
      static_cast<unsigned long>(avgOnCounts),
      static_cast<unsigned long>(avgOnMv),
      static_cast<unsigned long>(avgOffMv),
      static_cast<long>(deltaMv),
      roughUgM3,
      diagnoseVoltage(avgOnMv, deltaMv));

  delay(kReportIntervalMs);
}
