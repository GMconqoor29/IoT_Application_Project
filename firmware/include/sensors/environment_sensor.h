#pragma once

#include <Arduino.h>
#include <DHT.h>

#include "config.h"
#include "sensors/gp2y1010.h"
#include "sensors/scd40.h"
#include "sensors/sensor_types.h"

class EnvironmentSensor {
public:
  EnvironmentSensor();

  // Initialize DHT22, I2C/SCD40, and GP2Y1010AU0F.
  void begin();

  // Acquire readings and apply temperature/humidity fallback.
  EnvironmentReading read();

private:
  DHT dht;
  Scd40 scd40;
  Gp2y1010 gp2y;

  bool readDht(float &temperatureC, float &humidityPct);
  bool readScd40(Scd40Reading &reading);
  void readDust(EnvironmentReading &result);

  static bool isValidTemperature(float value);
  static bool isValidHumidity(float value);
};
