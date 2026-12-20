#pragma once

#include <Arduino.h>
#include <DHT.h>
#include <WiFi.h>

// Public configuration
#include "config/pins.h"
#include "config/device_constants.h"
#ifdef AIRSENSE_MQTT_MTLS
#ifdef AIRSENSE_HOST_TEST
#define MQTT_BROKER_HOST "localhost"
#define MQTT_ROOT_CA "mock-ca"
#define MQTT_CLIENT_CERT "mock-certificate"
#define MQTT_CLIENT_KEY "mock-key"
#include "config/secrets.example.h"
#else
#include "config/mqtt_identity.h"
#include "config/secrets.h"
#endif
#else
#include "config/mqtt_ca.h"
#ifdef AIRSENSE_HOST_TEST
#include "config/secrets.example.h"
#else
#include "config/secrets.h"
#endif
#endif
