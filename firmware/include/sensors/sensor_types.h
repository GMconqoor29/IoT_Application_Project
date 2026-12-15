#pragma once

#include <Arduino.h>

#include "sensors/gp2y1010.h"

enum class EnvironmentSource : uint8_t {
  NONE,
  DHT22,
  SCD40
};

struct EnvironmentReading {
  float temperatureC = NAN;
  float humidityPct = NAN;
  uint16_t co2Ppm = 0;

  bool temperatureHumidityValid = false;
  bool co2Valid = false;

  EnvironmentSource temperatureHumiditySource = EnvironmentSource::NONE;

  float dustEstimateUgM3 = NAN;
  uint16_t dustAdcCounts = 0;
  uint16_t dustAdcMv = 0;
  bool dustRawValid = false;
  DustQuality dustQuality = DustQuality::UNAVAILABLE;
};
