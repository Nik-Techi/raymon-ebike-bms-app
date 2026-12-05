# Raymon E-Nine — JBD Smart BMS App

[![Platform](https://img.shields.io/badge/Platform-Android%208%2B-30D158?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/)
[![Protocol](https://img.shields.io/badge/Protocol-JBD%20V4%20BLE%20UART-FF7A18?style=flat-square)](#protocol--architecture)
[![Battery](https://img.shields.io/badge/Battery-10S%2036V%20400Wh-0A84FF?style=flat-square)](#key-specs--values)
[![Status](https://img.shields.io/badge/Status-In%20Development-FF9F0A?style=flat-square)](#status)

A clean, modern Android companion app for my **Raymon E-Nine TrailRay 9.0** e-bike with a **Yamaha PW-SE** drive system and a custom **10S (36V / 400Wh) JBD Smart BMS** battery rebuild (paired with my [Yamaha E-Bike BMS Emulator](https://github.com/Nik-Techi/yamaha-ebike-bms-emulator)).

> [!NOTE]
> **Status:** Currently **in development**. The core APK (`v2.1`) already works end-to-end with real-time Bluetooth LE telemetry, auto-connect, cell monitoring, bilingual UI, and the hidden EEPROM Service menu.

---

## Screenshots

<p align="center">
  <img src="docs/images/01_start_connect.png" alt="JBD-Only Battery Picker & Auto-Connect" width="205">
  <img src="docs/images/02_dashboard.png" alt="Minimalist Dashboard with Raymon E-Nine & Yamaha PW-SE Range" width="205">
  <img src="docs/images/03_cells.png" alt="10S Cell Voltages & Balance" width="205">
  <img src="docs/images/04_bms_system.png" alt="BMS Control, Language Switch & Service Menu" width="205">
</p>

---

## Key Specs & Values

| Parameter | Value / Spec | Details |
| :--- | :--- | :--- |
| **Bike & Motor** | Raymon E-Nine TrailRay 9.0 · Yamaha PW-SE | 70 Nm mid-drive, 4 assist modes |
| **Battery Pack** | 10S Li-Ion · 36V nominal (30V – 42V) | ~400 Wh (`11.0 Ah` nominal) |
| **BMS Hardware** | JBD Smart BMS (`JBD-SP10S009`) | BLE UART (`0xFF00` / `0xFFE0`) |
| **Polling Rate** | `~780 ms` alternating `0x03` / `0x04` | Live voltage, current, SoC & 10 cells |
| **Temp Sensors** | 2× NTC (`0.1 K` resolution) | `1. MOSFET` & `2. Cells` |
| **PW-SE Range (100%)** | `100 km` / `75 km` / `55 km` / `35 km` | `ECO+` (50%) / `ECO` (100%) / `STD` (190%) / `HIGH` (280%) |
| **Android Support** | Android 8.0+ (API 26+) | No location permission needed on Android 12+ |
| **Languages** | Deutsch / English | Instant switch in the BMS System tab |

---

## Features & Functions

### 1. JBD-Only Battery Picker & Auto-Connect
- **Strict BLE Filter:** Scans only for genuine JBD Smart BMS modules (`0xFF00` / `0xFFE0` service UUIDs and JBD model prefixes) so nearby headphones, watches, or random beacons don't clutter the list.
- **Auto-Connect:** Once you connect to your Yamaha battery, the app saves its MAC address and connects automatically on launch whenever the battery is powered on in range.
- **Offline Preview:** Includes a *Continue without connection* option to inspect the UI even when the bike is out of reach.

### 2. Minimalist Dashboard
- **Original Bike Stage:** Clean dark layout with subtle Raymon-orange accents and the actual **Raymon E-Nine TrailRay 9.0** cutout.
- **Yamaha PW-SE Range Calculator:** Estimates remaining kilometers dynamically from the live battery percentage across `ECO+`, `ECO`, `Standard`, and `High`.
- **2×2 Telemetry Grid:**
  - **Battery Level:** Percentage (`%`), progress bar, and remaining/nominal capacity (`Ah`).
  - **Current & Load:** Live current (`A`) and power (`W`) stacked cleanly at equal size.
  - **Total Voltage:** Centered pack voltage (`V`) at a glance.
  - **Temperature:** Separate readouts for **1. MOSFET** and **2. Cells**.

### 3. Cells 1–10 Monitor
- **Live Equalizer & List:** Shows all 10 series cells in `V` and `mV` with per-cell deviation from the pack average.
- **Imbalance Tracking:** Displays `ΔV` (in `mV`), average cell voltage, min/max cell highlights, and active balancer status.

### 4. BMS System & Hidden Service Menu
- **MOSFET Gate Control:** Toggle Charge and Discharge MOSFETs (`0xE1` — Unlock / Lock) and view total charge cycles.
- **Compact Protections:** Summarizes the 6 core safety states (Overvoltage, Undervoltage, Overtemperature, Undertemperature, Overcurrent, Short Circuit) without visual clutter.
- **Language Switcher:** Toggle between **Deutsch** and **English** at any time.
- **BLE Diagnostic Log & Service Menu:** Live hex frame log plus a password-protected **Service** menu (`service`) that shows all 13 raw protection bits, individual gate controls (`0x00`–`0x03`), and a **JBD EEPROM Parameter Editor** (`0x5678` / `0x2828`) to read and adjust capacity, `COVP`/`CUVP` cell cutoffs, charge/discharge overcurrent, temperature limits, and balancer thresholds.

---

## Protocol & Architecture

- **Native Android BLE Bridge ([MainActivity.kt](app/src/main/kotlin/dev/t3chi/raymonbms/MainActivity.kt)):** Uses Android `BluetoothGatt` directly with 20-byte chunked TX writes (`35 ms` pacing) and `BLUETOOTH_SCAN` (`neverForLocation`) on Android 12+.
- **JBD V4 Parser ([index.html](app/src/main/assets/index.html)):** Reassembles fragmented 20-byte BLE notifications, verifies checksums, and decodes `0x03` (basic info), `0x04` (cell voltages), `0x05` (hardware model), and `0x10`–`0x2B` (EEPROM parameters).

---

<p align="center">
  Built by <strong>Nik (Techi)</strong> · <a href="https://t3chi.dev">t3chi.dev</a> · <a href="https://github.com/Nik-Techi">GitHub</a>
</p>
