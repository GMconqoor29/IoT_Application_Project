#pragma once

#include <Arduino.h>

enum class DustQuality : uint8_t {
  UNAVAILABLE,
  INVALID,
  VALID
};

struct DustReading {
  uint16_t adcCounts = 0;
  uint16_t adcMv = 0;
  uint16_t offMv = 0;
  float estimateUgM3 = NAN;
  DustQuality quality = DustQuality::UNAVAILABLE;
  bool rawValid = false;
};

// Driver for the Sharp GP2Y1010AU0F optical dust sensor.
// Uses datasheet pulse timing (0.28 ms sample, 0.32 ms pulse width, 10 ms cycle).
class Gp2y1010 {
public:
  Gp2y1010(uint8_t ledPin, uint8_t adcPin);

  void begin();
  DustReading read();

private:
  uint8_t ledPin;
  uint8_t adcPin;
  bool initialized = false;

  static float computeEstimateUgM3(uint16_t adcMv);
};
