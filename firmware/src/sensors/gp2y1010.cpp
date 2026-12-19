#include "sensors/gp2y1010.h"

#include <math.h>

#include "config/device_constants.h"

namespace {

constexpr uint32_t kSamplingDelayUs = 280;
constexpr uint32_t kPostSampleOnUs = 40;
constexpr uint32_t kOffTimeUs = 9680;
constexpr uint8_t kSampleCount = 10;

}  // namespace

Gp2y1010::Gp2y1010(uint8_t ledPin, uint8_t adcPin)
    : ledPin(ledPin),
      adcPin(adcPin) {}

void Gp2y1010::begin() {
  pinMode(ledPin, OUTPUT);
  digitalWrite(ledPin, HIGH);  // Active-LOW: HIGH keeps IR LED off

  analogReadResolution(12);
  analogSetPinAttenuation(adcPin, ADC_11db);

  initialized = true;
}

float Gp2y1010::computeEstimateUgM3(uint16_t adcMv) {
  const float deltaMv = static_cast<float>(adcMv) - DUST_VOC_MV;
  if (deltaMv <= 0.0f) {
    return 0.0f;
  }

  const float rawUgM3 = deltaMv * DUST_SENSITIVITY_UG_PER_MV;
  // Round to one decimal place to avoid noisy floating-point tails in JSON.
  return floorf(rawUgM3 * 10.0f + 0.5f) / 10.0f;
}

DustReading Gp2y1010::read() {
  DustReading result;
  if (!initialized) {
    return result;
  }

  uint32_t sumCounts = 0;
  uint32_t sumMv = 0;
  uint32_t sumOffMv = 0;
  uint16_t minCounts = 65535;
  uint16_t maxCounts = 0;
  uint16_t minMv = 65535;
  uint16_t maxMv = 0;

  for (uint8_t i = 0; i < kSampleCount; ++i) {
    const uint16_t offMv = static_cast<uint16_t>(analogReadMilliVolts(adcPin));
    sumOffMv += offMv;

    digitalWrite(ledPin, LOW);
    delayMicroseconds(kSamplingDelayUs);

    const uint16_t counts = static_cast<uint16_t>(analogRead(adcPin));
    const uint16_t mv = static_cast<uint16_t>(analogReadMilliVolts(adcPin));

    delayMicroseconds(kPostSampleOnUs);
    digitalWrite(ledPin, HIGH);
    delayMicroseconds(kOffTimeUs);

    sumCounts += counts;
    sumMv += mv;
    if (counts < minCounts) {
      minCounts = counts;
    }
    if (counts > maxCounts) {
      maxCounts = counts;
    }
    if (mv < minMv) {
      minMv = mv;
    }
    if (mv > maxMv) {
      maxMv = mv;
    }
  }

  // Trimmed mean (drop min and max of 10 samples) to reject single-pulse spikes.
  const uint8_t trimmedCount = kSampleCount - 2;
  result.adcCounts = static_cast<uint16_t>((sumCounts - minCounts - maxCounts) / trimmedCount);
  result.adcMv = static_cast<uint16_t>((sumMv - minMv - maxMv) / trimmedCount);
  result.offMv = static_cast<uint16_t>(sumOffMv / kSampleCount);
  result.rawValid = true;

  if (result.adcCounts == 0 || result.adcMv < DUST_MIN_VALID_MV) {
    result.quality = DustQuality::UNAVAILABLE;
    result.estimateUgM3 = NAN;
    return result;
  }

  if (result.adcCounts >= 4095 || result.adcMv > DUST_CLIP_MV) {
    result.quality = DustQuality::INVALID;
    result.estimateUgM3 = NAN;
    return result;
  }

  result.quality = DustQuality::VALID;
  if (static_cast<float>(result.adcMv) < DUST_VOC_MV) {
    result.estimateUgM3 = NAN;
  } else {
    result.estimateUgM3 = computeEstimateUgM3(result.adcMv);
  }
  return result;
}
