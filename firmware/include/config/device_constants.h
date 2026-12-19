#pragma once

// ================= DEVICE IDENTITY =================
#define DEVICE_ID           "AIRSENSE-001"
#define DEFAULT_BOOT_ID      "b7f3a901"

// ================= OPERATION =================
#define REPORT_INTERVAL_SEC  30

// ================= WIFI =================
#define WIFI_TX_POWER              WIFI_POWER_8_5dBm

// ================= GP2Y1010AU0F CALIBRATION =================
// Bench-measured clean-air Voc (~775 mV) and datasheet slope (0.5 V per 0.1 mg/m3 = 0.2 ug/m3 per mV).
#define DUST_CALIBRATION_ID        "gp2y-bench-v1"
#define DUST_VOC_MV                775.0f
#define DUST_SENSITIVITY_UG_PER_MV 0.2f
#define DUST_MIN_VALID_MV          150
#define DUST_CLIP_MV               3100
