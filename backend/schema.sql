-- SoberFlow PostgreSQL / TimescaleDB Schema
-- Stores 1-minute Pixel Watch 3 windows, drink taps, fuel-cell calibration logs,
-- and next-morning Health Connect overnight recovery summaries.

CREATE TABLE IF NOT EXISTS sensor_windows (
    ts               TIMESTAMPTZ PRIMARY KEY,
    session_id       TEXT,
    hr_bpm_mean      REAL,
    hr_bpm_min       REAL,
    is_stationary    BOOLEAN NOT NULL DEFAULT TRUE,
    accel_var        REAL,
    gait_cadence_cv  REAL,
    gyro_jerk_rms    REAL,
    hr_delta_vs_t0   REAL,
    hr_circadian_z   REAL
);

CREATE INDEX IF NOT EXISTS idx_sensor_windows_session ON sensor_windows (session_id, ts);

CREATE TABLE IF NOT EXISTS drink_events (
    id                 TEXT PRIMARY KEY,
    session_id         TEXT,
    ts                 TIMESTAMPTZ NOT NULL,
    label              TEXT NOT NULL,
    volume_ml          INT NOT NULL,
    abv_percent        REAL NOT NULL,
    ethanol_grams      REAL NOT NULL,
    stomach_state      TEXT NOT NULL CHECK (stomach_state IN ('EMPTY', 'LIGHT', 'FULL')),
    weight_snapshot_kg REAL NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_drink_events_session ON drink_events (session_id, ts);

CREATE TABLE IF NOT EXISTS calibration_logs (
    id               SERIAL PRIMARY KEY,
    session_id       TEXT,
    ts               TIMESTAMPTZ NOT NULL,
    bac_promille     REAL NOT NULL,
    phase            TEXT NOT NULL CHECK (phase IN ('sober', 'rising', 'peak', 'falling')),
    confounder_tag   TEXT
);

CREATE INDEX IF NOT EXISTS idx_calibration_session ON calibration_logs (session_id, ts);

CREATE TABLE IF NOT EXISTS overnight_recovery (
    sleep_date       DATE PRIMARY KEY,
    peak_est_promille REAL,
    sleep_rhr_bpm    REAL,
    hrv_rmssd_ms     REAL,
    spo2_min_pct     REAL,
    respiratory_rate REAL,
    rem_minutes      INT,
    skin_temp_delta  REAL
);
