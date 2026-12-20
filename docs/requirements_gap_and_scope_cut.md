# AirSense — Requirements Audit & Final Scope Cut-Line

> [!IMPORTANT]
> **Good news first:** Your backend and frontend are **significantly further along** than Checkpoint 1 Slide 22 reported — thresholds, condition classification, recommendations, history charts/statistics, freshness detection, and admin authentication are **already implemented**.
> **Critical catch:** Inspecting the actual code uncovered **three integration gaps** that will break a live 4-sensor demo if not fixed before presentation.

---

## 1. Three Critical Integration Gaps Found in Code

1. **CO₂ (SCD40) is NOT transmitted to the backend or dashboard (`FR-01`, `FR-06`, `FR-14`)**
   - [environment_sensor.cpp](file:///d:/Code/IoT_Application_Project/firmware/src/sensors/environment_sensor.cpp) reads `co2Ppm` from the SCD40 and prints it to Serial, **but** [telemetry_builder.cpp](file:///d:/Code/IoT_Application_Project/firmware/src/telemetry/telemetry_builder.cpp) still hardcodes `values.gasRelative = null` and `quality.mq135 = "UNAVAILABLE"`.
   - Meanwhile, [telemetry.schema.json](file:///d:/Code/IoT_Application_Project/contracts/schemas/telemetry.schema.json), [V1__storage.sql](file:///d:/Code/IoT_Application_Project/backend/src/main/resources/db/migration/V1__storage.sql), [ConditionEvaluator.java](file:///d:/Code/IoT_Application_Project/backend/src/main/java/com/airsense/monitoring/ConditionEvaluator.java), and [Overview.jsx](file:///d:/Code/IoT_Application_Project/frontend/src/features/monitoring/Overview.jsx) still expect the legacy **`mq135` / `gasRelative`** channel.
   - **Side effect:** Because `quality.mq135 != "VALID"`, `ConditionEvaluator` forces the room's overall status to **`UNKNOWN`** whenever no other parameter is in `WARNING`/`ALERT`.

2. **GP2Y1010AU0F `dustId` will fail PostgreSQL Foreign Key check until provisioned (`FR-01`, `FR-13`)**
   - [V1__storage.sql](file:///d:/Code/IoT_Application_Project/backend/src/main/resources/db/migration/V1__storage.sql#L56) enforces `FOREIGN KEY (device_id, profile_id, dust_calibration_id) REFERENCES calibrations(...)`.
   - [simulator.sql](file:///d:/Code/IoT_Application_Project/backend/provision/simulator.sql) only provisions `dust-fit-001`, whereas the firmware sends `gp2y-bench-v1`. Without provisioning `gp2y-bench-v1` (and updating `dust-rule-001` if targeting `dustEstimateUgM3`), the backend will reject live GP2Y telemetry.

3. ~~**Alert History, Hysteresis, and Notification Delivery (`FR-16`–`FR-21`, `NFR-03`, `NFR-16`) are not implemented yet**~~ ✅ **Implemented on `feat/alerts`** (migration `V5__alerts.sql`, `com.airsense.alert`, `GET /api/devices/{id}/alerts`, dashboard Alerts page + Overview banner, Telegram outbox). Original finding kept below for context.
   - `ConditionEvaluator` computes live `WARNING` / `ALERT` status on `/api/devices/{id}/latest`, **but** there is no `alerts` table, no alert history endpoint/UI (`FR-21`), no oscillation/hysteresis state tracking (`FR-20` — `recovery_high`/`recovery_low` columns exist in DB but are unused), and no notification delivery (`FR-19`).

---

## 2. Full Requirements Status Matrix

### Functional Requirements (`FR-01` – `FR-26`)

| Group | IDs | Status | Evidence / Gap |
| :--- | :--- | :---: | :--- |
| **Measurement & Device** | `FR-01` | 🟡 Partial | DHT22 + SCD40 work on hardware; GP2Y1010 driver is ready on `feat/gp2y1010au0f` (needs soldered cable + DB calibration); **SCD40 CO₂ is not serialized in telemetry JSON yet**. |
| | `FR-02`, `FR-03`, `FR-04` | 🟢 Done | 30 s periodic reporting, NTP `measuredAt`, MQTT → Spring Boot → PostgreSQL. |
| | `FR-05` | 🟢 Done | DHT22→SCD40 fallback, GP2Y open/clip checks, backend `TelemetryValidator` + `ingestion_rejections`. |
| **Real-Time Monitoring** | `FR-06` | 🟡 Partial | Dashboard displays latest readings (`Overview.jsx`), blocked only by CO₂ + GP2Y provisioning. |
| | `FR-07`, `FR-08` | 🟢 Done | `FreshnessPolicy.java` computes `online` and `FRESH` / `STALE` / `UNKNOWN`; UI warns on stale data. |
| **Numerical & Thresholds** | `FR-09`, `FR-10`, `FR-11` | 🟢 Done | Min/Max/Mean stats (`/stats`), Recharts time-series with gap preservation, 1h / 24h / 7d / Custom ranges (`History.jsx`). |
| | `FR-12`, `FR-13`, `FR-14`, `FR-15` | 🟢 Done | Admin-editable thresholds (`Settings.jsx`, `ThresholdController.java`), backend evaluation, and per-parameter violation reasons (`ConditionEvaluator.java`). |
| **Alerts** | `FR-16`, `FR-17`, `FR-18` | 🟢 Done | Durable alert episodes (`alerts` table) with parameter, value, peak, device/location and timestamps; Overview banner + sidebar count. |
| | `FR-19`, `FR-20`, `FR-21` | 🟢 Done | Telegram notification on open/escalation via durable outbox; recovery-band hysteresis in `AlertPolicy`; alert history API + Alerts page. Needs `TELEGRAM_BOT_TOKEN`/`TELEGRAM_CHAT_ID` for live delivery. |
| **Recommendations** | `FR-22`, `FR-23`, `FR-24`, `FR-25` | 🟢 Done | Generated in `ConditionEvaluator.java` with `measurementIds`, ventilation guidance, and automatic withdrawal on recovery. |
| **User Roles** | `FR-26` | 🟢 Done | Cookie + CSRF admin auth (`AuthController.java`, `AdminGuard.java`); public monitoring vs. admin-only threshold edits. |

### Non-Functional Requirements (`NFR-01` – `NFR-23`)

| Category | IDs | Status | Evidence / Gap |
| :--- | :--- | :---: | :--- |
| **Performance** | `NFR-01`, `NFR-04` | 🟢 Done | 30 s report interval; 5 s frontend auto-poll without page reload (`useMonitoring.js`). |
| | `NFR-02` | 🟡 Unverified | Easy to verify: query `received_at - measured_at` in PostgreSQL and record in slides. |
| | `NFR-03` | 🟡 Unverified | Outbox is drained every 3 s; record `notifiedAt - openedAt` from `/api/devices/{id}/alerts` during the trial. |
| **Reliability** | `NFR-05` | 🟢 Done | `WiFiMulti` + automatic Wi-Fi & MQTT reconnect (`connectivity.cpp`). |
| | `NFR-06` | 🔴 Missing | No offline telemetry buffer on ESP32; readings are dropped while MQTT is disconnected. |
| | `NFR-07` | 🔴 Pending | 7-day continuous trial not yet completed (start immediately after soldering GP2Y1010!). |
| **Data Integrity** | `NFR-08`, `NFR-09` | 🟢 Done | Original payload + SHA-256 hash stored; `immutable_evidence()` DB triggers block updates/deletes (`V1__storage.sql`). |
| **Security** | `NFR-10` | 🟡 Partial | TLS + user/pass supported in code (EMQX Cloud ready), but local `mosquitto.conf` currently has `allow_anonymous true`. |
| | `NFR-11`, `NFR-12` | 🟢 Done | All threshold writes protected by `AdminGuard` + CSRF + Origin checks. |
| **Usability** | `NFR-13`, `NFR-14`, `NFR-15` | 🟢 Done | 4 cards on main view, distinct Normal/Warning/Alert badges, 1-click access to History. |
| | `NFR-16` | 🟢 Done | One self-contained message: device, location, parameter, value, time and advice (`AlertMessage`). |
| **Maintainability** | `NFR-17`, `NFR-18`, `NFR-19`, `NFR-20` | 🟢 Done | `deviceId` everywhere, runtime thresholds without reflashing, multi-node DB/API ready (demoable with `Simulator.java`). |
| **Environment / Ops** | `NFR-21`, `NFR-22`, `NFR-23` | 🟡 Pending | Needs soldered GP2Y1010 cable + stable 5 V USB adapter (fixes brownouts) + continuous trial log. |

---

## 3. Recommended Scope Cut-Line (Presentation Next Week)

```mermaid
flowchart TD
    A["MUST DO (Above the Cut Line)<br/>1. Solder GP2Y1010 cable + stable 5V power<br/>2. Provision gp2y-bench-v1 in DB<br/>3. Wire SCD40 CO2 end-to-end (fix UNKNOWN status)<br/>4. Alert History + Hysteresis + Simple Webhook/UI Alert<br/>5. Enable MQTT auth (EMQX Cloud or Mosquitto passwd)<br/>6. Start continuous trial & log latency"]
    B["CUT / DEFER (Below the Cut Line)<br/>1. ESP32 offline ring-buffer (NFR-06)<br/>2. Downlink MQTT commands (Assignment 5 optional)<br/>3. Firmware MQTT LWT on /state topic<br/>4. 2nd physical sensor node (use Simulator instead)<br/>5. Lab-grade PM2.5 calibration<br/>6. Full Email/SMS notification server"]
    A -. "=== SCOPE CUT LINE ===" .- B
```

### Group A — MUST DO (Core Features to Guarantee a Strong Final Demo)

| Priority | Task | Closes | Est. Effort |
| :---: | :--- | :--- | :---: |
| **P0** | **Solder GP2Y1010AU0F bare wires to male jumpers** & power ESP32 with a stable 5 V wall adapter + short USB cable | `FR-01`, `NFR-21/22/23` | 30 min |
| **P0** | **Provision `gp2y-bench-v1`** in `calibrations` + update dust threshold rule so live PM2.5 is accepted by PostgreSQL & evaluated | `FR-01`, `FR-06`, `FR-13` | 15 min |
| **P0** | **Wire SCD40 CO₂ end-to-end** (firmware → contract → backend → frontend) so all 4 real parameters show `VALID` and overall status transitions cleanly between `NORMAL` / `WARNING` / `ALERT` (not `UNKNOWN`) | `FR-01`, `FR-06`, `FR-14`, `NFR-13` | 2–3 hrs |
| **P1** | **Lightweight Alerts subsystem**: new Flyway migration (`alerts` table), hysteresis using existing `recovery_high`/`recovery_low` bounds, `GET /api/devices/{id}/alerts`, Alert History panel in UI, plus an optional 20-line Discord/Telegram webhook delivering `(parameter, value, location, recommendation)` in one message | `FR-16`–`FR-21`, `NFR-03`, `NFR-16` | 0.5–1 day |
| **P1** | **Enable authenticated MQTT**: connect both ESP32 and Backend to your EMQX Cloud broker (TLS + credentials) *or* enable Mosquitto password auth | `NFR-10` | 30 min |
| **P1** | **Start the continuous trial ASAP & capture verification evidence**: leave the node running continuously until presentation; export uptime log + `received_at - measured_at` latency stats | `NFR-02`, `NFR-07`, `NFR-22/23` | Ongoing (run immediately after P0) |

### Group B — CUT / DEFER (Document Honestly as Scope Trade-Offs / Future Work)

| Item | Requirement | Why It Is Safe to Cut |
| :--- | :--- | :--- |
| **ESP32 offline RAM/flash ring buffer** | `NFR-06` | Auto-reconnect (`NFR-05`) is already solid. Adding flash queuing + replay ordering on ESP32 risks crashes/corruption right before the demo. |
| **Downlink MQTT commands** (`SET_REPORT_INTERVAL`, `RESTART_DEVICE`) | Assignment 5 §2.4.4 | Explicitly marked non-essential in Assignment 5; Serial CLI + backend threshold config already satisfies `NFR-19`. |
| **Firmware MQTT LWT (`airsense/{deviceId}/state`)** | Architecture slide | Backend `FreshnessPolicy` already flags offline/stale nodes reliably after `3 × interval` (90 s), satisfying `FR-07` & `FR-08`. |
| **Second physical sensor node** | `NFR-20` | Verify extensibility using the existing [Simulator.java](file:///d:/Code/IoT_Application_Project/backend/src/main/java/com/airsense/operations/Simulator.java) as `AIRSENSE-002` instead of buying/wiring a second board. |
| **Reference-grade PM2.5 calibration** | Assignment 5 §2.3.3 | Already framed in your spec as an *estimated PM2.5 concentration* using bench `V_OC` + Sharp datasheet slope. |
| **Full Email / SMS notification stack** | `FR-19` | A single Telegram/Discord webhook (or in-app alert banner + history) satisfies `FR-19` & `NFR-16` without SMTP/SMS setup overhead. |

---

## 4. Suggested Order of Execution (Starting Today)

1. **Today (Software — no hardware meetup needed):**
   - Fix the **SCD40 CO₂ end-to-end mapping** and **provision `gp2y-bench-v1`** (we can implement and test this right now!).
   - Build the **lightweight Alerts + Hysteresis + History** feature (and optional Telegram/Discord webhook).
2. **At your hardware meetup:**
   - Solder the GP2Y1010AU0F 6 bare wires to male jumpers.
   - Flash the merged firmware, point to EMQX Cloud (or authenticated Mosquitto), verify **4/4 live parameters** on the dashboard.
   - Plug into a stable 5 V wall adapter and **leave it running continuously** for your trial log!
