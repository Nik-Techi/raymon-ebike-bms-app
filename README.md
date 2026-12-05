# Raymon E-Nine — JBD Smart BMS App

[![Platform](https://img.shields.io/badge/Platform-Android%208%2B-30D158?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/)
[![Protocol](https://img.shields.io/badge/Protocol-JBD%20V4%20BLE%20UART-FF7A18?style=flat-square)](#protocol--architecture)
[![Battery](https://img.shields.io/badge/Battery-10S%2036V%20400Wh-0A84FF?style=flat-square)](#features)
[![Status](https://img.shields.io/badge/Status-In%20Development-FF9F0A?style=flat-square)](#status)

A clean, modern Android companion app for my **Raymon E-Nine TrailRay 9.0** e-bike with a **Yamaha PW-SE** drive system and a custom **10S (36V / 400Wh) JBD Smart BMS** battery rebuild (paired with my [Yamaha E-Bike BMS Emulator](https://github.com/Nik-Techi/yamaha-ebike-bms-emulator)).

> [!NOTE]
> **Status:** Currently **in development**. Core Bluetooth LE telemetry, auto-connect, cell monitoring, and the hidden Service/EEPROM menu are already working and tested as an APK, with final UI/UX refinements coming next.

---

## Screenshots

<p align="center">
  <img src="docs/images/01_start_connect.png" alt="Battery Selection & Auto-Connect" width="205">
  <img src="docs/images/02_dashboard.png" alt="Dashboard with Raymon E-Nine & Yamaha PW-SE Range" width="205">
  <img src="docs/images/03_cells.png" alt="10S Cell Voltages & Balance" width="205">
  <img src="docs/images/04_bms_system.png" alt="BMS Control, Protections & Service Menu" width="205">
</p>

---

## Features

- **JBD-Only BLE Picker & Auto-Connect:** Strictly filters Bluetooth LE scans to genuine JBD Smart BMS modules (`0xFF00` / `0xFFE0`), remembers the MAC address after first pairing, and reconnects automatically when in range.
- **Minimalist Dark UI with Raymon Orange Accents:** Clean monochrome dark interface featuring the original **Raymon E-Nine TrailRay 9.0** cutout without redundant labels or visual clutter.
- **Yamaha PW-SE Range Estimator:** Live range estimate calculated from the real battery percentage across all four Yamaha assist modes (`ECO+`, `ECO`, `Standard`, `High`).
- **Live Telemetry Grid:** State of charge (`%` and `Ah`), equally sized current & power (`A` and `W`), centered pack voltage (`V`), and both temperature sensors (**1. MOSFET** and **2. Cells**).
- **Cells 1–10 Monitor:** Real-time per-cell voltage list, bar equalizer, min/max/average, cell delta (`ΔV` in `mV`), and active balancer indicator.
- **Bilingual (Deutsch / English):** Built-in language switcher right inside the BMS System tab.
- **BMS System & Hidden Service Menu:**
  - Lock / unlock Charge & Discharge MOSFETs (`0xE1`), cycle counter, compact protection flags, and live BLE hex log.
  - Password-protected **Service** menu (`service`) showing all raw BMS registers, all 13 protection bits, and a JBD **EEPROM parameter editor** (`0x5678` / `0x2828`) to read and adjust limits like overcurrent, cell voltage cutoffs, and temperature thresholds.

---

## Protocol & Architecture

- **Native Android BLE Bridge (`MainActivity.kt`):** Uses Android's `BluetoothGatt` directly (`0xFF00` / `0xFF01` / `0xFF02`, plus `0xFFE0` fallback) with 20-byte chunked writes and no location permission required on Android 12+.
- **JBD V4 Parser (`index.html`):** Reassembles fragmented 20-byte BLE notifications, verifies checksums, and polls `0x03` (basic info), `0x04` (cell voltages), and `0x05` (hardware model).

---

<p align="center">
  Built by <strong>Nik (Techi)</strong> · <a href="https://t3chi.dev">t3chi.dev</a> · <a href="https://github.com/Nik-Techi">GitHub</a>
</p>
