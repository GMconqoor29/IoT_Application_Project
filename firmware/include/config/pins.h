#pragma once

// ================= DHT22 =================
#define DHT_PIN             4
#define DHT_TYPE            DHT22

// ================= SCD40 / I2C =================
#define I2C_SDA_PIN         8
#define I2C_SCL_PIN         9
#define SCD40_ADDR           0x62

// ================= GP2Y1010AU0F (PM2.5 Dust) =================
#define DUST_ADC_PIN        5
#define DUST_LED_PIN        6

// ================= Future sensors =================
// MQ135 pins will be added after confirming
// the actual wiring. Do not assign speculative GPIOs.
