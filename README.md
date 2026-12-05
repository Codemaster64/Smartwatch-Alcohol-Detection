# SoberFlow — Pixel Watch 3 + Android Personalized BAC & Biometric Monitor

Complete multi-module Kotlin (Wear OS + Android) and Python (Particle Filter + Calibration) project built for the **Google Pixel Watch 3** and an **Android companion phone**.

> **Safety Notice:** Biometric estimates and Widmark pharmacokinetic curves are personal tracking and educational tools only—never use a smartwatch or calculator app to decide whether you are safe or legal to drive.

---

## Modules & Features

### 1. `:shared` — Shared Pharmacokinetic & Sync Engine (Kotlin)
- **`BacCalculator`**: Minute-by-minute two-compartment model (per-drink stomach absorption lag + single shared zero-order liver elimination) using exact button-tap timestamps and your saved weight (`kg`), Widmark `r`, and elimination slope `β (‰/hr)`.
- **Dual-Track Evaluator**: Combines the theoretical calculator curve with rolling 15-minute Pixel Watch 3 stationary HR deltas and gait/tremor metrics, flagging `Aligned`, `Hitting Harder`, `Mild Response`, or `Hangover Tail` automatically.
- **`SyncPaths` / `SyncCodec`**: JSON wire format shared across Wear Data Layer (`DataClient`).

### 2. `:wear` — Google Pixel Watch 3 App (Wear OS 6 / 7)
- **`WatchSensorService`**: Foreground `health` service reading `HEART_RATE_BPM` via Wear OS Health Services `MeasureClient` and 50 Hz `LINEAR_ACCELERATION` + `GYROSCOPE` via `SensorManager`. Summarizes 60-second feature windows on-watch (including stride peak `gaitCadenceCv`, `gyroJerkRms`, stationary gating, and automatic $t_0$ baseline lock) and drops high-rate IMU during **Wind-Down (`Done Drinking`)** to save battery.
- **Two Material 3 Wear OS Tiles (`Material3TileService`)**:
  - `BacMonitorTileService`: Live amber `Calc 0.45‰`, `Sober ~2h 15m`, teal `Watch +8 bpm`, and curved bottom `Start Session` / `Done Drinking` button.
  - `QuickAddTileService`: 2×2 grid (`+Beer`, `+Wine`, `+Shot`, `+Custom`) with instant haptic background logging + 12-second `Undo` edge button.
- **Two Watch Face Complications**:
  - `BacGaugeComplicationService`: Live ranged promille gauge (`0.0‰`–`1.5‰`) with teal→amber→red color ramp.
  - `QuickAddComplicationService`: Instant `+ Add` watch-face shortcut.
- **`CustomDrinkActivity`**: Dual rotary crown `PickerGroup` (`ml` + `ABV %`), compact `123` numpad toggle, one-tap **`Same`** repeat pill, **`-15m`** backdate toggle, and live ethanol gram preview.

### 3. `:mobile` — Android Phone Companion
- **4-Tab Jetpack Compose Material 3 Dark App**:
  - **Live**: Side-by-side Amber **Calc** and Teal **Watch** cards, `Start / Done` toggle, interactive **Dual-Curve Canvas Graph**, 4 quick-add buttons, and drink log with `-15m` / delete.
  - **Calibrate**: Log fuel-cell breathalyzer checkpoints + hard-negative confounder tags (`post_workout`, `caffeine`, `sick`), inspect overnight Health Connect recovery, and export `soberflow_export.json`.
  - **Presets**: Edit `+Beer`, `+Wine`, `+Shot` ml & ABV defaults (syncs automatically to the Pixel Watch 3).
  - **Settings**: Weight (`kg`) with optional one-tap Health Connect sync, Widmark `r`, elimination slope `β`, HR sensitivity, stomach default, and optional self-hosted backend URL.
- **Two Quick Settings Tiles**:
  - `BacStatusQsTileService`: Live `0.45‰ · HR +8` status tile in the pull-down shade.
  - `AddAlcoholQsTileService`: Launches `QuickAddBottomSheetActivity` directly (supports lock screen).
- **Resizable Jetpack Glance Home Screen Widgets (`SizeMode.Exact`)**:
  - `BacGlanceWidget`: Dynamically adapts across `1×1`, `2×1`, `4×1`, `2×2`, `4×2`, and `4×4+` (with pre-rendered dual-curve chart) and supports background preset logging without opening the app.
  - `QuickAddGlanceWidget`: Standalone `1×1` teal `+ Add` widget.
- **Room Database + Health Connect Backfill**: Persists `sensor_windows`, `drink_events`, `calibration_logs`, and next-morning `overnight_recovery` summaries.

### 4. `backend/` — Self-Hosted Python Particle Filter & Calibration Pipeline
- **`schema.sql`**: PostgreSQL / TimescaleDB schema.
- **`particle_filter.py`**: `PersonalizedBACFilter` supporting both logged drinks and drink-blind Start/Done sessions with stationary gating and hangover-tail protection.
- **`calibrate.py`**: Least-squares SciPy fitting of personal `r_factor` and `beta_promille_per_hr`, 24-hour circadian HR baselines, and quantile GBDT observation models evaluated with `GroupKFold` session cross-validation.
- **`server.py`**: FastAPI service ready for a local Ubuntu server or Raspberry Pi.

---

## Building & Installing

### Android Studio / Gradle (JDK 17, Android SDK 36)
1. Open the `soberflow/` folder in Android Studio (or run Gradle with Android SDK 36 installed).
2. Build & install the phone app:
   ```bash
   ./gradlew :mobile:installDebug
   ```
3. Enable Wireless ADB debugging on your **Pixel Watch 3**, connect via `adb connect <watch-ip>:<port>`, and install the watch app:
   ```bash
   ./gradlew :wear:installDebug
   ```
   *(Both modules share `applicationId = "com.soberflow.app"` so Wear Data Layer syncs automatically once signed with the same debug/release keystore.)*
4. Add the two **Quick Settings tiles** from your Android pull-down shade editor, add the **SoberFlow** widgets to your home screen (drag-resize to any shape), and add the two **Tiles** and **Complications** on your Pixel Watch 3.

### Python Calibration & Inference Server
```bash
cd backend
python3 -m venv .venv && source .venv/bin/activate
pip install -r requirements.txt

# Run automated verification suite
python test_pipeline.py

# Fit personal parameters from phone JSON export
python calibrate.py /path/to/soberflow_export.json

# Start local inference API
uvicorn server:app --host 0.0.0.0 --port 8080
```
