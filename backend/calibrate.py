from __future__ import annotations

import json
import math
from dataclasses import dataclass
from pathlib import Path
from typing import Any

import numpy as np
import pandas as pd
from scipy.optimize import least_squares
from sklearn.ensemble import GradientBoostingRegressor
from sklearn.model_selection import GroupKFold

from particle_filter import STOMACH_KA


@dataclass
class PersonalCalibrationResult:
    r_factor: float
    beta_promille_per_hr: float
    hr_bpm_per_promille: float
    pk_rmse_promille: float
    ml_cv_mae_promille: float
    circadian_hr_baseline: dict[int, tuple[float, float]]


def simulate_deterministic_curve(
    drinks: list[dict[str, Any]],
    query_ts_ms: list[int],
    weight_kg: float,
    r_factor: float,
    beta_promille_per_hr: float,
) -> np.ndarray:
    """Exact deterministic match to shared/BacCalculator.kt for least-squares parameter fitting."""
    if not drinks or not query_ts_ms:
        return np.zeros(len(query_ts_ms), dtype=np.float64)

    sorted_drinks = sorted(drinks, key=lambda d: int(d["ts_ms"]))
    ms_per_min = 60_000
    start_min = int(sorted_drinks[0]["ts_ms"]) // ms_per_min
    end_min = max(max(int(q) // ms_per_min for q in query_ts_ms), start_min)

    body_water = weight_kg * r_factor
    elim_per_min = beta_promille_per_hr / 60.0
    gut = np.zeros(len(sorted_drinks), dtype=np.float64)
    kas = [STOMACH_KA.get(str(d.get("stomach_state", "LIGHT")).upper(), 0.045) for d in sorted_drinks]

    next_idx = 0
    bac = 0.0
    timeline: dict[int, float] = {}

    for t in range(start_min, end_min + 1):
        while next_idx < len(sorted_drinks) and (int(sorted_drinks[next_idx]["ts_ms"]) // ms_per_min) <= t:
            gut[next_idx] = float(sorted_drinks[next_idx]["ethanol_grams"])
            next_idx += 1

        absorbed = 0.0
        for i in range(next_idx):
            if gut[i] > 1e-4:
                step = gut[i] * (1.0 - math.exp(-kas[i]))
                gut[i] -= step
                absorbed += step

        bac = max(0.0, bac + (absorbed / body_water) - elim_per_min)
        timeline[t] = bac

    return np.array([timeline.get(int(q) // ms_per_min, 0.0) for q in query_ts_ms], dtype=np.float64)


def fit_personal_pharmacokinetics(
    drinks: list[dict[str, Any]],
    calibrations: list[dict[str, Any]],
    weight_kg: float,
) -> tuple[float, float, float]:
    """
    Fit personal Widmark r_factor and elimination slope beta_promille_per_hr
    against fuel-cell breathalyzer readings across one or more sessions.
    """
    # Group drinks and calibrations by session_id
    by_session_drinks: dict[str, list[dict[str, Any]]] = {}
    for d in drinks:
        sid = str(d.get("session_id") or "default")
        by_session_drinks.setdefault(sid, []).append(d)

    by_session_cals: dict[str, list[dict[str, Any]]] = {}
    for c in calibrations:
        if c.get("confounder_tag"):
            continue
        sid = str(c.get("session_id") or "default")
        if sid in by_session_drinks:
            by_session_cals.setdefault(sid, []).append(c)

    if not by_session_cals:
        return 0.68, 0.15, 0.0

    def residuals(params: np.ndarray) -> np.ndarray:
        r_val, beta_val = float(params[0]), float(params[1])
        res = []
        for sid, cals in by_session_cals.items():
            q_ts = [int(c["ts_ms"]) for c in cals]
            y_true = np.array([float(c["bac_promille"]) for c in cals], dtype=np.float64)
            y_pred = simulate_deterministic_curve(by_session_drinks[sid], q_ts, weight_kg, r_val, beta_val)
            res.append(y_pred - y_true)
        return np.concatenate(res)

    sol = least_squares(
        residuals,
        x0=np.array([0.68, 0.15]),
        bounds=([0.45, 0.08], [0.85, 0.28]),
    )
    r_opt, beta_opt = float(sol.x[0]), float(sol.x[1])
    rmse = float(np.sqrt(np.mean(sol.fun ** 2)))
    return r_opt, beta_opt, rmse


def compute_circadian_baseline(windows: list[dict[str, Any]]) -> dict[int, tuple[float, float]]:
    """Group stationary sober watch HR readings by hour of day (0..23) -> (mean, std)."""
    if not windows:
        return {}
    df = pd.DataFrame(windows)
    if "ts_ms" not in df or "hr_bpm_mean" not in df:
        return {}
    df = df[(df["hr_bpm_mean"] > 35.0) & (df.get("is_stationary", True) == True)].copy()
    if df.empty:
        return {}
    df["hour"] = pd.to_datetime(df["ts_ms"], unit="ms", utc=True).dt.hour
    out: dict[int, tuple[float, float]] = {}
    for hr, grp in df.groupby("hour"):
        mean = float(grp["hr_bpm_mean"].mean())
        std = float(grp["hr_bpm_mean"].std(ddof=0)) if len(grp) > 1 else 4.0
        out[int(hr)] = (mean, max(2.0, std))
    return out


def train_observation_model(
    windows: list[dict[str, Any]],
    calibrations: list[dict[str, Any]],
) -> tuple[dict[str, Any], float, float]:
    """
    Pairs each breathalyzer reading with the preceding 10-minute rolling Pixel Watch 3
    sensor window and trains quantile gradient-boosted regressors (p10, p50, p90)
    evaluated with session-grouped cross-validation (never leaking minutes across one night).
    """
    win_df = pd.DataFrame(windows)
    cal_df = pd.DataFrame(calibrations)
    if win_df.empty or cal_df.empty:
        return {}, 0.0, 14.0

    rows = []
    for _, cal in cal_df.iterrows():
        ts = int(cal["ts_ms"])
        sub = win_df[(win_df["ts_ms"] >= ts - 10 * 60_000) & (win_df["ts_ms"] <= ts)]
        if sub.empty:
            continue
        stat = sub[sub["is_stationary"] == True]
        hr_src = stat if not stat.empty else sub
        rows.append({
            "session_id": str(cal.get("session_id") or "s0"),
            "hr_delta_mean": float(hr_src["hr_delta_vs_t0"].mean()),
            "hr_min": float(hr_src["hr_bpm_min"].min()),
            "accel_var": float(sub["accel_var"].mean()),
            "gait_cv": float(sub["gait_cadence_cv"].mean()),
            "gyro_jerk": float(sub["gyro_jerk_rms"].mean()),
            "stationary_frac": float(sub["is_stationary"].mean()),
            "target_bac": float(cal["bac_promille"]),
        })

    feat_df = pd.DataFrame(rows)
    if len(feat_df) < 8:
        return {}, 0.0, 14.0

    feature_cols = ["hr_delta_mean", "hr_min", "accel_var", "gait_cv", "gyro_jerk", "stationary_frac"]
    X = feat_df[feature_cols].to_numpy(dtype=np.float64)
    y = feat_df["target_bac"].to_numpy(dtype=np.float64)
    groups = feat_df["session_id"].to_numpy()

    # Estimate personal HR sensitivity slope (bpm per 1.0 promille) on drinking points
    pos = feat_df[feat_df["target_bac"] > 0.10]
    hr_per_promille = (
        float(np.clip(np.median(pos["hr_delta_mean"] / pos["target_bac"]), 6.0, 30.0))
        if not pos.empty else 14.0
    )

    unique_sessions = len(set(groups))
    cv_mae = 0.0
    if unique_sessions >= 2:
        n_splits = min(5, unique_sessions)
        gkf = GroupKFold(n_splits=n_splits)
        maes = []
        for tr, va in gkf.split(X, y, groups):
            m = GradientBoostingRegressor(loss="absolute_error", max_depth=3, n_estimators=60, random_state=42)
            m.fit(X[tr], y[tr])
            maes.append(float(np.mean(np.abs(m.predict(X[va]) - y[va]))))
        cv_mae = float(np.mean(maes))

    # Fit quantile models (median + 80% interval for adaptive ml_sigma)
    models = {}
    for name, alpha in [("p10", 0.10), ("p50", 0.50), ("p90", 0.90)]:
        reg = GradientBoostingRegressor(loss="quantile", alpha=alpha, max_depth=3, n_estimators=80, random_state=42)
        reg.fit(X, y)
        models[name] = reg

    return models, cv_mae, hr_per_promille


def calibrate_from_export(export_json_path: str | Path) -> PersonalCalibrationResult:
    data = json.loads(Path(export_json_path).read_text(encoding="utf-8"))
    weight_kg = float(data.get("profile", {}).get("weightKg", 70.0))
    drinks = data.get("drinks", [])
    windows = data.get("windows", [])
    calibrations = data.get("calibrations", [])

    r_opt, beta_opt, pk_rmse = fit_personal_pharmacokinetics(drinks, calibrations, weight_kg)
    circadian = compute_circadian_baseline(windows)
    _, cv_mae, hr_sens = train_observation_model(windows, calibrations)

    return PersonalCalibrationResult(
        r_factor=r_opt,
        beta_promille_per_hr=beta_opt,
        hr_bpm_per_promille=hr_sens,
        pk_rmse_promille=pk_rmse,
        ml_cv_mae_promille=cv_mae,
        circadian_hr_baseline=circadian,
    )


if __name__ == "__main__":
    import sys
    if len(sys.argv) < 2:
        print("Usage: python calibrate.py <soberflow_export.json>")
        sys.exit(1)
    res = calibrate_from_export(sys.argv[1])
    print(json.dumps({
        "r_factor": round(res.r_factor, 4),
        "beta_promille_per_hr": round(res.beta_promille_per_hr, 4),
        "hr_bpm_per_promille": round(res.hr_bpm_per_promille, 2),
        "pk_rmse_promille": round(res.pk_rmse_promille, 4),
        "ml_cv_mae_promille": round(res.ml_cv_mae_promille, 4),
    }, indent=2))
