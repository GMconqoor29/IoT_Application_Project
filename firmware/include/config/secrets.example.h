#pragma once

// =======================================================
// secrets.h file template
// Create your own secrets.h file and fill in the details
// =======================================================

// Default Wi-Fi
#define DEFAULT_WIFI_SSID   "???"
#define DEFAULT_WIFI_PASS   "!!!"

// Backup Wi-Fi networks
#define BACKUP_WIFI_1_SSID  ""
#define BACKUP_WIFI_1_PASS  ""

#define BACKUP_WIFI_2_SSID  ""
#define BACKUP_WIFI_2_PASS  ""

// Default MQTT broker
#ifdef AIRSENSE_MQTT_MTLS
#define DEFAULT_MQTT_HOST   MQTT_BROKER_HOST
#define DEFAULT_MQTT_PORT   8883
#define DEFAULT_MQTT_USER   ""
#define DEFAULT_MQTT_PASS   ""
#else
#define DEFAULT_MQTT_HOST   "192.168.1.94"
#define DEFAULT_MQTT_PORT   1883
#define DEFAULT_MQTT_USER   ""
#define DEFAULT_MQTT_PASS   ""
#endif
