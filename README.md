# AirSense IoT Application Project

An end-to-end, enterprise-grade IoT air quality monitoring system designed for real-time telemetry streaming, strict schema enforcement, and responsive data visualization.

---

## Table of Contents

- [Overview & Objectives](#overview--objectives)
- [System Architecture](#system-architecture)
- [Project Structure](#project-structure)
- [Hardware & Sensors](#hardware--sensors)
- [MQTT Topics & Data Contracts](#mqtt-topics--data-contracts)
- [Prerequisites](#prerequisites)
- [Quick Start](#quick-start)
- [Manual Step-by-Step Setup](#manual-step-by-step-setup)
  - [1. Infrastructure & Backend (Docker Compose)](#1-infrastructure--backend-docker-compose)
  - [2. Device Provisioning](#2-device-provisioning)
  - [3. Frontend Dashboard](#3-frontend-dashboard)
  - [4. ESP32-S3 Firmware](#4-esp32-s3-firmware)
- [Alerts & Notifications](#alerts--notifications)
- [Configuration & Runtime Serial CLI](#configuration--runtime-serial-cli)
- [Testing & Verification](#testing--verification)
- [Troubleshooting](#troubleshooting)

---

## Overview & Objectives

The primary objective of **AirSense** is to deliver a reliable, verifiable indoor air quality monitoring pipeline from low-level physical sensors to a browser-based dashboard.

### Key Objectives
1. **Accurate Environmental Sensing**: Continuous acquisition of Temperature and Humidity (DHT22) and True CO2 concentrations (Sensirion SCD40 NDIR sensor).
2. **Strict Contract & Data Integrity**: End-to-end schema validation using JSON Schema (Draft 2020-12) and OpenAPI 3.1. Telemetry records enforce immutable acquisition timestamps, boot identifiers, monotonically increasing sequences, and deduplication receipts.
3. **Resilient Edge Device Firmware**: Modular ESP32-S3 C++ firmware featuring WiFiMulti failover, automatic MQTT reconnection, flash-backed (NVS) runtime configuration, and Wi-Fi TX power management to prevent USB brownout resets.
4. **Interactive Dashboard**: Responsive React + Recharts frontend providing real-time telemetry polling, historical trending (up to 31 days with cursor pagination), sensor health metrics, and customizable threshold alert levels.

---

## System Architecture

```mermaid
flowchart LR
    subgraph Edge ["Edge Device (ESP32-S3)"]
        DHT["DHT22 (Temp & Hum)"] --> FW["Firmware (PlatformIO / C++)"]
        SCD["SCD40 (True CO2 / Temp / Hum)"] --> FW
        FW -->|MQTT QoS 1 / TLS| MQTT
    end

    subgraph Infrastructure ["Docker Services"]
        MQTT["Mosquitto Broker<br>:1883 TCP / :9001 WS (or :8883 mTLS)"]
        MQTT -->|airsense/+/telemetry| BE["Spring Boot Backend<br>:8080"]
        BE -->|Flyway Migrations| PG[("PostgreSQL 17<br>:5432")]
        BE -.->|airsense/+/receipts| MQTT
    end

    subgraph UI ["Client Dashboard"]
        FE["React Dashboard (Vite)<br>:5173"] -->|REST /api/v1| BE
    end
```

### Component Details
- **Firmware (`/firmware`)**: C++ / Arduino framework running on ESP32-S3. Handles sensor acquisition, I2C/GPIO communication, WiFiMulti connection management, and MQTT telemetry publishing.
- **Contracts (`/contracts`)**: Single source of truth containing JSON Schema specifications for MQTT payloads and OpenAPI 3.1 definitions for the REST API.
- **Backend (`/backend`)**: Java 21 / Spring Boot 3.5.7 service consuming MQTT messages, enforcing contract semantics, managing PostgreSQL persistence, and exposing REST endpoints for analytics and configuration.
- **Frontend (`/frontend`)**: React 18, Vite, and Recharts single-page application for real-time monitoring and administrative configuration.
- **Mosquitto (`/mosquitto`)**: Eclipse Mosquitto 2.x message broker supporting both local TCP/WebSockets (1883/9001) and opt-in mutual TLS with topic ACLs on port 8883 (`docker-compose.mtls.yml`).

---

## Project Structure

```text
├── backend/               # Spring Boot 3.5.7 + Java 21 application
│   ├── deploy/            # Deployment configurations & Mosquitto specs
│   ├── provision/         # Database init and simulator provisioning SQL scripts
│   ├── src/               # Feature packages (alert, auth, ingestion, monitoring, threshold, operations, common)
│   ├── pom.xml            # Maven build & Spotless configuration
│   └── Dockerfile         # Multi-stage container build
├── contracts/             # Shared contracts & API specifications
│   ├── fixtures/          # Valid and invalid JSON test fixtures
│   ├── schemas/           # JSON Schemas (telemetry, state, metadata, receipts, command, adc-profile)
│   ├── tools/             # Schema & semantic validators (validate.mjs, check.mjs)
│   ├── openapi.json       # OpenAPI 3.1 REST API specification
│   └── package.json       # Contract verification scripts
├── docs/                  # Project documentation & topic references
├── firmware/              # ESP32-S3 PlatformIO firmware
│   ├── include/           # Domain headers
│   │   ├── config/        # pins.h, device_constants.h, mqtt_ca.h, mqtt_identity.h (mTLS, ignored), secrets.example.h, secrets.h
│   │   ├── connectivity/  # Wi-Fi (WiFiMulti) + MQTT (Plain TCP 1883 / TLS 8883 / opt-in mTLS)
│   │   ├── sensors/       # EnvironmentSensor facade, SCD40 I2C driver, sensor_types.h
│   │   ├── system/        # DeviceConfig (NVS), dual Logger, SerialCommands CLI
│   │   ├── telemetry/     # Contract-compliant JSON TelemetryBuilder
│   │   └── config.h       # Umbrella configuration header
│   ├── src/               # Domain implementations and main.cpp entry point
│   ├── test/              # Host C++ unit tests (test_firmware.cpp, mocks/, run_tests.sh)
│   ├── README.md          # Firmware architecture, configuration, and testing guide
│   └── platformio.ini     # PlatformIO environment, board, and library definitions
├── frontend/              # React 18 + Vite dashboard
│   ├── src/               # Feature modules (app/, features/, shared/, fixtures/)
│   ├── tests/             # Node model unit tests
│   ├── package.json       # Frontend dependencies and scripts
│   └── vite.config.js     # Dev server proxy configuration
├── mosquitto/             # MQTT broker configuration and persistent storage
│   └── config/mosquitto.conf
├── AGENTS.md              # Project coding conventions and architectural rules
├── docker-compose.yml     # Compose manifest for Broker, PostgreSQL, and Backend
├── start-web.sh           # Automated boot script for local development
└── README.md              # Project documentation
```

---

## Hardware & Sensors

| Hardware Component | Interface | Default Pins / Connection | Description |
| :--- | :--- | :--- | :--- |
| **ESP32-S3 DevKit** | USB-C / UART | GPIO 19/20 (USB), GPIO 43/44 (UART) | Main microcontroller running firmware |
| **DHT22 (AM2302)** | Single-Bus (Digital) | `GPIO 4` | Ambient temperature and humidity sensor |
| **Sensirion SCD40** | I2C (Address `0x62`)| `SDA: GPIO 8`, `SCL: GPIO 9` | Photoacoustic NDIR CO2 sensor (400 - 2000+ ppm) |
| **Power Supply** | USB (5V) | Min 5V / 1A | Recommended: high-quality short USB cable |

---

## MQTT Topics & Data Contracts

All telemetry follows the contract specifications in `contracts/schemas/`:

| Topic | Direction | QoS | Description |
| :--- | :---: | :---: | :--- |
| `airsense/{deviceId}/telemetry` | Edge $\rightarrow$ Backend | 1 | Periodic sensor data package (JSON payload) |
| `airsense/{deviceId}/state` | Edge $\rightarrow$ Backend | 1 | Node online status, boot ID, and telemetry queue depth |
| `airsense/{deviceId}/metadata` | Edge $\rightarrow$ Backend | 1 | Hardware rev, firmware version, sensor profile info |
| `airsense/{deviceId}/receipts` | Backend $\rightarrow$ Edge | 1 | Ingestion receipt (`COMMITTED`, `REPLAY`, `ID_CONFLICT`) |

### Example Telemetry Payload
```json
{
  "schemaVersion": 1,
  "deviceId": "AIRSENSE-001",
  "messageId": "AIRSENSE-001:b7f3a901:100000",
  "bootId": "b7f3a901",
  "sequence": 100000,
  "uptimeMs": 45200,
  "timeQuality": "SYNCED",
  "measuredAt": "2026-11-08T06:30:00Z",
  "reportIntervalSec": 30,
  "values": {
    "temperatureC": 26.4,
    "humidityPct": 58.2,
    "gasRelative": null,
    "dustEstimateUgM3": null
  },
  "raw": {
    "gasAdcCounts": null,
    "gasAdcMv": null,
    "dustAdcCounts": null,
    "dustAdcMv": null
  },
  "quality": {
    "sht30": "VALID",
    "mq135": "UNAVAILABLE",
    "dust": "UNAVAILABLE"
  },
  "calibration": {
    "gasId": null,
    "dustId": null
  }
}
```

---

## Prerequisites

Before starting, ensure the following tools are installed:
- **Docker Engine & Docker Compose** (v24+)
- **Node.js** (v20.x or v22.x LTS) & **npm**
- **PlatformIO Core or VS Code PlatformIO IDE** (for flashing ESP32-S3 firmware)
- *(Optional)* **Java 21 JDK** & **Maven** (only if building the backend locally outside Docker)

---

## Quick Start

The fastest way to launch the entire stack (Mosquitto, PostgreSQL, Backend, and Frontend) is using the included automation script:

```bash
chmod +x start-web.sh
./start-web.sh
```

### What this script does:
1. Builds and launches the Mosquitto, PostgreSQL, and Spring Boot containers in background mode.
2. Waits for PostgreSQL and Flyway schema migrations to complete.
3. Automatically provisions test device `AIRSENSE-001` (matching `firmware/include/config/device_constants.h`).
4. Installs frontend npm packages (if needed) and launches the Vite dev server at **`http://localhost:5173`**.

---

## Manual Step-by-Step Setup

If you prefer to run each component independently:

### 1. Infrastructure & Backend (Docker Compose)
From the repository root, choose **local Mosquitto** (default), **EMQX Cloud (TLS)**, or **local Mosquitto mTLS**.

#### Option A: Local Mosquitto Broker (Default)
```bash
docker compose up -d --build
```

#### Option B: EMQX Cloud Broker (TLS)
Create a `.env` file in the repository root (already ignored by `.gitignore`):
```env
MQTT_URI=ssl://<your-emqx-host>:8883
MQTT_USERNAME=<your-emqx-username>
MQTT_PASSWORD=<your-emqx-password>
```
> Use the `ssl://` prefix for Eclipse Paho TLS connections (not `mqtts://` or `ssl:`). Ensure the backend account can **Subscribe** to `airsense/+/telemetry`, `airsense/+/state`, `airsense/+/metadata` and **Publish** to `airsense/+/receipts`.

Then start (or recreate) the stack so the backend picks up the `.env` variables:
```bash
docker compose up -d --build
# Or if containers are already running:
docker compose up -d --force-recreate backend
```

#### Option C: Local Mosquitto Broker with Mutual TLS (mTLS)
```bash
# First run only, replace with the LAN IPv4 address of the broker
python3 mosquitto/provision.py 192.168.1.94
docker compose -f docker-compose.yml -f docker-compose.mtls.yml up -d --build
```
See [mosquitto/README.md](mosquitto/README.md) for Linux file permissions, certificate renewal, and security notes.

Verify all 3 containers are healthy:
```bash
docker compose ps
curl -s http://127.0.0.1:8080/actuator/health
```
Services exposed:
- **Mosquitto MQTT (default mode)**: `localhost:1883` (TCP), `localhost:9001` (WebSockets)
- **Mosquitto MQTT (mTLS mode)**: `localhost:8883` (mTLS)
- **PostgreSQL 17**: `localhost:5432` (User/DB: `airsense`, Pass: `airsense_local_pass`)
- **Backend API**: `localhost:8080`

### 2. Device Provisioning
Register device `AIRSENSE-001` in the database:
```bash
docker compose exec -T database psql -U airsense -d airsense -v ON_ERROR_STOP=1 < backend/provision/simulator.sql
docker compose restart backend
```

### 3. Frontend Dashboard
Navigate to the `frontend` directory:
```bash
cd frontend
npm ci
npm run dev
```
Open **`http://localhost:5173`** in your browser.
- **Live API mode**: Connects to the local backend at `http://localhost:8080/api`.
- **Fixture preview mode**: Toggle in the UI header to test without running a backend.

### 4. ESP32-S3 Firmware
1. Open the `/firmware` directory in VS Code with PlatformIO, or open a terminal:
   ```bash
   cd firmware
   ```
2. Copy `include/config/secrets.example.h` to `include/config/secrets.h` and configure your Wi-Fi SSID and MQTT broker host:
   ```cpp
   #define DEFAULT_WIFI_SSID   "Your_WiFi_SSID"
   #define DEFAULT_WIFI_PASS   "Your_WiFi_Password"
   #define DEFAULT_MQTT_HOST   "192.168.1.94" // Or EMQX Cloud host; mTLS uses MQTT_BROKER_HOST
   #define DEFAULT_MQTT_PORT   1883           // Use 8883 for TLS / mTLS
   ```
3. Build and upload firmware to the ESP32-S3:
   ```bash
   # Default (plain TCP 1883 or EMQX Cloud TLS 8883 with user/pass)
   pio run -t upload
   # Optional mutual TLS build (requires firmware/include/config/mqtt_identity.h)
   pio run -e esp32-s3-mtls -t upload
   ```
4. Open the Serial Monitor to observe boot logs:
   ```bash
   pio device monitor -b 115200
   ```

---

## Alerts & Notifications

The backend turns threshold violations into durable **alert episodes** (one per device and parameter at a time):

| Newest reading | No open episode | Open WARNING | Open ALERT |
| :--- | :--- | :--- | :--- |
| At or beyond the alert bound | Open as ALERT | Escalate to ALERT (notify) | Hold, track peak |
| At or beyond the warning bound | Open as WARNING (notify) | Hold | Hold (never de-escalates) |
| Between recovery and warning bounds | Nothing | **Hold** (hysteresis) | **Hold** |
| Strictly inside the recovery band | Nothing | Resolve `RECOVERED` | Resolve `RECOVERED` |
| Missing, not VALID, or other calibration | Nothing | Hold | Hold |

Disabling a rule resolves its open episode as `RULE_DISABLED`. The dashboard shows open episodes as a banner on Overview and a count in the sidebar; the **Alerts** page lists the full history (`GET /api/devices/{id}/alerts`).

To receive a Telegram message when an episode opens or escalates, create a bot with @BotFather, send it a message from the target chat, and set these before starting the backend (for example in a root `.env` used by `docker compose`):

```env
TELEGRAM_BOT_TOKEN=123456:your-bot-token
TELEGRAM_CHAT_ID=your-chat-id
ALERT_TIME_ZONE=Asia/Ho_Chi_Minh
```

Leave them empty for dashboard-only alerts. See [backend/README.md](backend/README.md) for delivery, retry and simulator details.

---

## Configuration & Runtime Serial CLI

The firmware supports real-time configuration directly through the Serial Monitor at `115200 baud` without having to reflash the chip:

| Serial Command | Syntax | Description |
| :--- | :--- | :--- |
| `status` | `status` | Display current device ID, Wi-Fi IP, and MQTT connection state |
| `wifi` | `wifi <SSID> <PASSWORD>` | Update Wi-Fi credentials and persist to Flash NVS |
| `mqtt` | `mqtt <HOST> [PORT] [USER] [PASS]` | Update MQTT broker details and reconnect immediately (`mqtt <HOST> [PORT]` in `esp32-s3-mtls` builds) |
| `reset` | `reset` | Clear NVS settings and restore defaults from `include/config/secrets.h` |
| `help` | `help` or `?` | Print available command syntax |

---

## Testing & Verification

### 1. Check MQTT
See [mTLS provisioning and tests](mosquitto/README.md).

### 2. Validate Contracts & Schemas
Ensure all schemas and mock fixtures adhere to draft 2020-12 specifications:
```bash
cd contracts
npm ci --ignore-scripts
npm test
```

### 3. Run Backend Test Suite
Run unit tests for ingestion, replay handling, and rule boundaries:
```bash
mvn -f backend/pom.xml test
```

### 4. Run Frontend Tests
```bash
cd frontend
npm test
```

### 5. Run Firmware Unit Tests & Contract Verification
Compile and run the host C++ unit tests for all firmware modules (`Logger`, `Scd40`, `EnvironmentSensor`, `DeviceConfig`, `Connectivity`, `SerialCommands`, `TelemetryBuilder`) and validate generated JSON payloads against `contracts/schemas/telemetry.schema.json`:
```bash
./firmware/test/run_tests.sh
```

---

## Troubleshooting

### 1. ESP32-S3 Brownout Loop (`Brownout detector was triggered`)
- **Cause**: Current spikes when the ESP32 Wi-Fi radio transmits under weak USB power.
- **Solution 1**: Ensure `WIFI_TX_POWER` is defined in `firmware/include/config/device_constants.h`:
  ```cpp
  #define WIFI_TX_POWER WIFI_POWER_8_5dBm
  ```
- **Solution 2**: Use a shorter, higher-gauge USB cable or connect via a powered USB hub.
- **Solution 3**: Add an electrolytic capacitor (470 µF - 1000 µF) between the `3V3` and `GND` pins.

### 2. MQTT Broker Refusing Connections
- Verify the CA, client certificate, broker SAN and NTP clock. See [mTLS setup](mosquitto/README.md).
- Check broker container logs:
  ```bash
  docker logs iot-mosquitto --tail 50
  ```

### 3. Telemetry Discarded by Backend (`ID_CONFLICT` or missing device)
- Ensure the device ID and boot ID match `backend/provision/simulator.sql` (`AIRSENSE-001` and `b7f3a901`).
- Check backend logs:
  ```bash
  docker logs iot-backend --tail 50
  ```

### 4. Port `5432` Already in Use (`iot-postgres`)
If a system PostgreSQL service is already bound to `5432`:
```bash
sudo systemctl stop postgresql
```
Or remap the host port in `docker-compose.yml` (for example `"5433:5432"`); the backend still connects internally to `database:5432`.

### 5. Backend Health is `DOWN` or Dashboard Shows No New Data
- Confirm the backend and ESP32 use the **same** MQTT broker (both local Mosquitto, or both EMQX Cloud).
- Check the effective URI inside the container (must include `//`, e.g. `ssl://<host>:8883`):
  ```bash
  docker exec iot-backend printenv MQTT_URI
  curl -s http://127.0.0.1:8080/actuator/health
  ```
- Inspect ingested vs. rejected rows in PostgreSQL:
  ```bash
  docker compose exec -T database psql -U airsense -d airsense -c "SELECT count(*), max(measured_at) FROM measurements;" -c "SELECT code, detail, count(*) FROM ingestion_rejections GROUP BY code, detail;"
  ```

---

## License

This project is licensed under the MIT License. See [LICENSE](LICENSE) for details if applicable.
