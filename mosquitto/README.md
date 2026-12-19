# AirSense MQTT mutual TLS

Run from the repository root with Python 3, OpenSSL 3 (Git for Windows also works) and Docker Desktop.

1. On first setup run `python mosquitto/provision.py 192.168.1.94`, replacing the example with the broker's LAN IPv4 address. Existing identities are never overwritten by initial setup.
2. Run `docker compose up -d --build`. Only MQTT port 8883 is exposed by Mosquitto. The broker certificate covers localhost, 127.0.0.1, mosquitto and the selected IPv4 address.
3. Copy firmware/include/config/secrets.example.h to secrets.h beside it, enter Wi-Fi settings and flash the ESP32-S3. Use the generated MQTT_BROKER_HOST and port 8883. Override stale NVS settings via serial with `mqtt 192.168.1.94 8883` using your actual IP. Allow NTP before MQTT. Register the device and boot profile in the application separately.
4. For a new LAN address run `python mosquitto/provision.py NEW_IP --renew-server`, restart with `docker compose restart mosquitto` and update the serial setting. This retains the CA and client identities.

## Credentials and permissions

Mosquitto uses the verified certificate CN for both username and client ID. Only one connection per identity is possible. Stop the real node before using the simulator. The ACL in backend/deploy/acl permits AIRSENSE-001 to write its own telemetry, state and metadata and read its receipts. The backend has the inverse permissions across devices. Commands are disabled. Provision separate client keys and ACL entries before adding more devices.

The local CA key stays outside both containers. Keep .mqtt-pki, firmware/include/config/mqtt_identity.h and compiled firmware private. The ESP32 demo embeds its key in flash. Use protected device storage for deployment. Restrict host file access and store the CA key offline. On native Linux grant read access to the appropriate container users (Mosquitto and backend UID 10001) for their own mounted directories only. Leaf certificates expire after 365 days. Replace them before expiry. If a key leaks, disable its ACL entry, disconnect the client and replace the compromised identity before restoring access.

## Integration test

From backend in PowerShell run

```powershell
$env:RUN_MQTT_TESTS='true'
$env:JAVA_TOOL_OPTIONS='-Duser.timezone=UTC'
mvn "-Dtest=MqttTest" test
```

The suite creates a temporary CA, Mosquitto and PostgreSQL containers. It checks ingestion, replay, receipt delivery, refusal of anonymous connections and blocking of forged receipts. It uses no keys from .mqtt-pki.
