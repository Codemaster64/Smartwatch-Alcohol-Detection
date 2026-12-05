from __future__ import annotations

from typing import Optional
from fastapi import FastAPI
from pydantic import BaseModel

from calibrate import fit_personal_pharmacokinetics, train_observation_model
from particle_filter import PersonalizedBACFilter

app = FastAPI(title="SoberFlow Personalized BAC Inference API", version="1.0.0")


class ProfileIn(BaseModel):
    weight_kg: float = 70.0
    r_factor: float = 0.68
    beta_promille_per_hr: float = 0.15
    hr_bpm_per_promille: float = 14.0


class DrinkIn(BaseModel):
    session_id: str = "live"
    ethanol_grams: float
    stomach_state: str = "LIGHT"


class WatchWindowIn(BaseModel):
    session_id: str = "live"
    hr_delta_vs_t0: float
    is_stationary: bool = True
    gait_cadence_cv: float = 0.0
    gyro_jerk_rms: float = 0.0
    active_drinking: bool = True
    drink_blind_mode: bool = False


class CalibrationBatchIn(BaseModel):
    weight_kg: float
    drinks: list[dict]
    windows: list[dict]
    calibrations: list[dict]


# In-memory live session filters (persist to PostgreSQL schema.sql in production)
_filters: dict[str, PersonalizedBACFilter] = {}
_profiles: dict[str, ProfileIn] = {}


def _get_filter(session_id: str) -> PersonalizedBACFilter:
    if session_id not in _filters:
        prof = _profiles.get(session_id, ProfileIn())
        _filters[session_id] = PersonalizedBACFilter(
            weight_kg=prof.weight_kg,
            r_factor=prof.r_factor,
            beta_promille_per_hr=prof.beta_promille_per_hr,
        )
    return _filters[session_id]


@app.post("/v1/session/{session_id}/profile")
def set_profile(session_id: str, profile: ProfileIn):
    _profiles[session_id] = profile
    _filters[session_id] = PersonalizedBACFilter(
        weight_kg=profile.weight_kg,
        r_factor=profile.r_factor,
        beta_promille_per_hr=profile.beta_promille_per_hr,
    )
    return {"status": "ok", "session_id": session_id}


@app.post("/v1/ingest/drink")
def ingest_drink(drink: DrinkIn):
    pf = _get_filter(drink.session_id)
    pf.log_drink(drink.ethanol_grams, drink.stomach_state)
    est = pf.estimate()
    return {
        "promille": round(est.mean_promille, 3),
        "ci90": round(est.ci90_halfwidth, 3),
        "unabsorbed_g": round(est.unabsorbed_grams, 2),
    }


@app.post("/v1/ingest/window")
def ingest_window(win: WatchWindowIn):
    pf = _get_filter(win.session_id)
    prof = _profiles.get(win.session_id, ProfileIn())

    if win.drink_blind_mode:
        pf.predict_drink_blind(dt_min=1.0, active_drinking=win.active_drinking)
    else:
        pf.predict_logged(dt_min=1.0)

    # Convert watch HR delta + gait instability into noisy observation likelihood
    ml_pred = max(0.0, win.hr_delta_vs_t0 / max(6.0, prof.hr_bpm_per_promille) + win.gait_cadence_cv * 1.2)
    ml_sigma = 0.14 if win.is_stationary else 0.30
    pf.update_with_watch(
        ml_pred_promille=ml_pred,
        ml_sigma=ml_sigma,
        is_stationary=win.is_stationary,
        active_drinking=win.active_drinking,
    )
    est = pf.estimate(watch_hr_delta=win.hr_delta_vs_t0, active_drinking=win.active_drinking)
    return {
        "promille": round(est.mean_promille, 3),
        "ci90": round(est.ci90_halfwidth, 3),
        "unabsorbed_g": round(est.unabsorbed_grams, 2),
        "hangover_tail": est.hangover_tail,
    }


@app.post("/v1/calibrate/fit")
def fit_calibration(batch: CalibrationBatchIn):
    r_opt, beta_opt, pk_rmse = fit_personal_pharmacokinetics(batch.drinks, batch.calibrations, batch.weight_kg)
    _, cv_mae, hr_sens = train_observation_model(batch.windows, batch.calibrations)
    return {
        "r_factor": round(r_opt, 4),
        "beta_promille_per_hr": round(beta_opt, 4),
        "hr_bpm_per_promille": round(hr_sens, 2),
        "pk_rmse_promille": round(pk_rmse, 4),
        "ml_cv_mae_promille": round(cv_mae, 4),
    }
