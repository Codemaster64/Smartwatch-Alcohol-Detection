import json
import tempfile
from pathlib import Path
import numpy as np

from particle_filter import PersonalizedBACFilter
from calibrate import (
    simulate_deterministic_curve,
    fit_personal_pharmacokinetics,
    train_observation_model,
    calibrate_from_export,
)


def test_logged_session_and_hangover_tail():
    pf = PersonalizedBACFilter(weight_kg=65.0, r_factor=0.68, beta_promille_per_hr=0.15, seed=7)
    # 500 ml 4.7% beer = 18.54g ethanol
    pf.log_drink(18.54, stomach_state="LIGHT")
    for minute in range(360):
        active_drinking = minute < 60
        pf.predict_logged(dt_min=1.0)
        # Simulate hangover tail after minute 260 (HR stays +9 bpm despite cleared BAC)
        hr_delta = 8.0 if minute < 120 else (9.0 if minute > 260 else 4.0)
        pf.update_with_watch(
            ml_pred_promille=hr_delta / 14.0,
            ml_sigma=0.22,
            is_stationary=(minute % 5 != 0),
            active_drinking=active_drinking,
        )
        if minute == 40:
            est_peak = pf.estimate(watch_hr_delta=hr_delta, active_drinking=True)
            assert 0.20 < est_peak.mean_promille < 0.65, f"Unexpected 40m peak: {est_peak}"

    est_end = pf.estimate(watch_hr_delta=9.0, active_drinking=False)
    assert est_end.mean_promille < 0.05, f"Expected near-zero BAC at 6h: {est_end}"
    assert est_end.hangover_tail is True, "Expected hangover_tail flag when HR stays high after clearance"


def test_drink_blind_start_done_session():
    pf = PersonalizedBACFilter(weight_kg=65.0, r_factor=0.68, beta_promille_per_hr=0.15, seed=42)
    # 90 minutes active drinking where watch sees rising HR/gait (~0.55 promille)
    for m in range(90):
        pf.predict_drink_blind(dt_min=1.0, active_drinking=True)
        obs = min(0.60, 0.007 * m)
        pf.update_with_watch(ml_pred_promille=obs, ml_sigma=0.12, is_stationary=True, active_drinking=True)
    peak = pf.estimate(active_drinking=True)
    assert peak.mean_promille > 0.35, f"Drink-blind filter failed to rise: {peak}"

    # Tap "Done Drinking" -> strict downward decay for 4 hours
    for m in range(240):
        pf.predict_drink_blind(dt_min=1.0, active_drinking=False)
    final = pf.estimate(active_drinking=False)
    assert final.mean_promille < 0.08, f"Drink-blind filter failed to decay: {final}"


def test_calibration_recovers_personal_r_and_beta():
    rng = np.random.default_rng(123)
    true_r, true_beta, weight_kg = 0.72, 0.17, 65.0
    drinks, cals, windows = [], [], []
    base_ts = 1_760_000_000_000

    for s in range(3):
        sid = f"session_{s}"
        t0 = base_ts + s * 86_400_000
        s_drinks = [
            {"id": f"d{s}_1", "session_id": sid, "ts_ms": t0, "ethanol_grams": 18.54, "stomach_state": "LIGHT"},
            {"id": f"d{s}_2", "session_id": sid, "ts_ms": t0 + 45 * 60_000, "ethanol_grams": 18.54, "stomach_state": "LIGHT"},
        ]
        drinks.extend(s_drinks)
        q_mins = [30, 60, 90, 120, 150, 180, 210, 240]
        q_ts = [t0 + m * 60_000 for m in q_mins]
        true_curve = simulate_deterministic_curve(s_drinks, q_ts, weight_kg, true_r, true_beta)

        for m, ts, y in zip(q_mins, q_ts, true_curve):
            noisy_y = max(0.0, float(y + rng.normal(0.0, 0.01)))
            cals.append({"session_id": sid, "ts_ms": ts, "bac_promille": noisy_y, "phase": "rising" if m < 90 else "falling", "confounder_tag": None})
            for k in range(5):
                windows.append({
                    "session_id": sid,
                    "ts_ms": ts - k * 60_000,
                    "hr_bpm_mean": 62.0 + noisy_y * 15.0 + float(rng.normal(0, 1.0)),
                    "hr_bpm_min": 60.0 + noisy_y * 14.0,
                    "is_stationary": True,
                    "accel_var": 0.03,
                    "gait_cadence_cv": noisy_y * 0.08,
                    "gyro_jerk_rms": 0.05 + noisy_y * 0.1,
                    "hr_delta_vs_t0": noisy_y * 15.0 + float(rng.normal(0, 1.0)),
                })

    r_est, beta_est, rmse = fit_personal_pharmacokinetics(drinks, cals, weight_kg)
    assert abs(r_est - true_r) < 0.03, f"r mismatch: {r_est} vs {true_r}"
    assert abs(beta_est - true_beta) < 0.015, f"beta mismatch: {beta_est} vs {true_beta}"
    assert rmse < 0.03

    models, cv_mae, hr_sens = train_observation_model(windows, cals)
    assert set(models.keys()) == {"p10", "p50", "p90"}
    assert cv_mae < 0.15, f"CV MAE too high: {cv_mae}"
    assert 11.0 < hr_sens < 19.0

    # End-to-end JSON export test
    with tempfile.TemporaryDirectory() as tmp:
        p = Path(tmp) / "soberflow_export.json"
        p.write_text(json.dumps({
            "profile": {"weightKg": weight_kg},
            "drinks": drinks,
            "windows": windows,
            "calibrations": cals,
        }))
        res = calibrate_from_export(p)
        assert abs(res.r_factor - true_r) < 0.03


if __name__ == "__main__":
    test_logged_session_and_hangover_tail()
    test_drink_blind_start_done_session()
    test_calibration_recovers_personal_r_and_beta()
    print("ALL PYTHON PIPELINE TESTS PASSED!")
