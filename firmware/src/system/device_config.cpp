#include "system/device_config.h"

#include <Preferences.h>

#include "config.h"

namespace {
constexpr const char *NVS_NAMESPACE = "airsense";
}  // namespace

DeviceConfig DeviceConfig::defaults() {
  return DeviceConfig{
      DEFAULT_WIFI_SSID,
      DEFAULT_WIFI_PASS,
      DEFAULT_MQTT_HOST,
      DEFAULT_MQTT_PORT,
  };
}

void DeviceConfig::saveWifi(const String &ssid, const String &pass) {
  Preferences prefs;
  prefs.begin(NVS_NAMESPACE, false);
  prefs.putString("wifi_ssid", ssid);
  prefs.putString("wifi_pass", pass);
  prefs.end();

  wifiSsid = ssid;
  wifiPass = pass;
}

void DeviceConfig::saveMqtt(const String &host, uint16_t port) {
  Preferences prefs;
  prefs.begin(NVS_NAMESPACE, false);
  prefs.putString("mqtt_host", host);
  prefs.putUShort("mqtt_port", port);
  prefs.end();

  mqttHost = host;
  mqttPort = port;
}

void DeviceConfig::resetToDefaults() {
  Preferences prefs;
  prefs.begin(NVS_NAMESPACE, false);
  prefs.clear();
  prefs.end();

  *this = defaults();
}

DeviceConfig DeviceConfig::load() {
  DeviceConfig config = defaults();

  Preferences prefs;
  if (!prefs.begin(NVS_NAMESPACE, true)) {
    return config;
  }

  config.wifiSsid = prefs.getString("wifi_ssid", config.wifiSsid);
  config.wifiPass = prefs.getString("wifi_pass", config.wifiPass);

  config.mqttHost = prefs.getString("mqtt_host", config.mqttHost);
  config.mqttPort = prefs.getUShort("mqtt_port", config.mqttPort);
  if (config.mqttPort == 1883) {
    config.mqttPort = 8883;
  }

  prefs.end();
  return config;
}
