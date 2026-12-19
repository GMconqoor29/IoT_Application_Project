#pragma once

#include "WiFi.h"

class WiFiClientSecure : public WiFiClient {
public:
  void setCACert(const char *rootCA) { caCert = rootCA; }
  void setCertificate(const char *value) { cert = value; }
  void setPrivateKey(const char *value) { key = value; }
  bool isSecureClient() const override { return caCert && cert && key; }
  const char *cert = nullptr;
  const char *key = nullptr;

  const char *caCert = nullptr;
};
