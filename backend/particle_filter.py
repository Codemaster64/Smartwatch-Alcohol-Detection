from __future__ import annotations

from dataclasses import dataclass
from typing import Optional
import numpy as np

STOMACH_KA = {
    "EMPTY": 0.090,
    "LIGHT": 0.045,
    "FULL": 0.022,
}


@dataclass
class FilterEstimate:
    mean_promille: float
    ci90_halfwidth: float
    unabsorbed_grams: float
    hangover_tail: bool


class PersonalizedBACFilter:
    """
    State-space Sequential Monte Carlo (particle filter) fusing two-compartment
    alcohol pharmacokinetics with noisy Pixel Watch 3 biometric observations.

    Supports both:
      - Drink-logged mode (user taps +Beer / +Wine / +Shot / +Custom)
      - Drink-blind Start/Done session mode (no manual drink taps required)

    Units: promille (‰), where 0.20‰ == 0.02% BAC.
    """

    def __init__(
        self,
        weight_kg: float,
        r_factor: float = 0.68,
        beta_promille_per_hr: float = 0.15,
        n_particles: int = 800,
        seed: Optional[int] = None,
    ):
        if weight_kg <= 0 or r_factor <= 0:
            raise ValueError("weight_kg and r_factor must be positive.")
        self.weight_kg = float(weight_kg)
        self.r = float(r_factor)
        self.beta_per_min = float(beta_promille_per_hr) / 60.0
        self.n = int(n_particles)
        self.rng = np.random.default_rng(seed)

        # Particle state arrays
        self.gut = np.zeros(self.n, dtype=np.float64)      # unabsorbed ethanol (g)
        self.bac = np.zeros(self.n, dtype=np.float64)      # blood alcohol (‰)
        self.ka = np.full(self.n, STOMACH_KA["LIGHT"], dtype=np.float64)
        self.weights = np.full(self.n, 1.0 / self.n, dtype=np.float64)
        self.has_consumed_alcohol = False

    def log_drink(self, ethanol_grams: float, stomach_state: str = "LIGHT") -> None:
        state_key = stomach_state.upper()
        ka_base = STOMACH_KA.get(state_key, STOMACH_KA["LIGHT"])
        noisy_grams = self.rng.normal(ethanol_grams, max(0.3, ethanol_grams * 0.06), self.n).clip(0.0)
        self.gut += noisy_grams
        self.ka = self.rng.normal(ka_base, ka_base * 0.15, self.n).clip(0.01, 0.16)
        self.has_consumed_alcohol = True

    def predict_logged(self, dt_min: float = 1.0) -> None:
        """Advance two-compartment pharmacokinetic dynamics using logged drinks."""
        absorbed_g = self.gut * (1.0 - np.exp(-self.ka * dt_min))
        self.gut = np.maximum(0.0, self.gut - absorbed_g)
        bac_gain = absorbed_g / (self.weight_kg * self.r)
        elim = self.rng.normal(self.beta_per_min, 0.00035, self.n).clip(0.0) * dt_min
        self.bac = np.maximum(0.0, self.bac + bac_gain - elim)

    def predict_drink_blind(self, dt_min: float = 1.0, active_drinking: bool = True) -> None:
        """Advance state in Start/Done session mode without manual drink logging."""
        elim = self.rng.normal(self.beta_per_min, 0.00035, self.n).clip(0.0) * dt_min
        if active_drinking:
            # Random-walk intake proposal; rises only when watch observations support it
            intake = np.maximum(0.0, self.rng.normal(0.002, 0.009, self.n)) * dt_min
            self.has_consumed_alcohol = True
        else:
            intake = 0.0
        self.bac = np.maximum(0.0, self.bac + intake - elim)

    def update_with_watch(
        self,
        ml_pred_promille: float,
        ml_sigma: float,
        is_stationary: bool = True,
        active_drinking: bool = True,
    ) -> None:
        """
        Reweight particles using the personalized ML observation model.
        Automatically inflates observation noise when moving (non-stationary)
        or during post-drinking hangover tail.
        """
        sigma = max(0.05, float(ml_sigma))
        if not is_stationary:
            sigma *= 2.5

        # Prevent hangover-tail HR elevation from pulling a cleared curve back up
        mean_pk = float(np.sum(self.bac * self.weights))
        if (not active_drinking) and mean_pk < 0.04 and float(np.sum(self.gut * self.weights)) < 0.2:
            sigma *= 4.0

        log_w = np.log(self.weights + 1e-300) - 0.5 * ((self.bac - ml_pred_promille) / sigma) ** 2
        log_w -= np.max(log_w)
        w = np.exp(log_w)
        self.weights = w / np.sum(w)

        ess = 1.0 / float(np.sum(self.weights ** 2))
        if ess < self.n * 0.5:
            self._systematic_resample()

    def _systematic_resample(self) -> None:
        positions = (self.rng.random() + np.arange(self.n)) / self.n
        cumsum = np.cumsum(self.weights)
        cumsum[-1] = 1.0
        idx = np.searchsorted(cumsum, positions)
        self.gut = self.gut[idx]
        self.bac = self.bac[idx]
        self.ka = self.ka[idx]
        self.weights.fill(1.0 / self.n)

    def estimate(self, watch_hr_delta: Optional[float] = None, active_drinking: bool = True) -> FilterEstimate:
        mean = float(np.sum(self.bac * self.weights))
        var = float(np.sum(((self.bac - mean) ** 2) * self.weights))
        gut_mean = float(np.sum(self.gut * self.weights))
        hangover = (
            self.has_consumed_alcohol
            and (not active_drinking)
            and mean < 0.03
            and gut_mean < 0.2
            and watch_hr_delta is not None
            and watch_hr_delta >= 5.0
        )
        return FilterEstimate(
            mean_promille=mean,
            ci90_halfwidth=1.645 * float(np.sqrt(max(0.0, var))),
            unabsorbed_grams=gut_mean,
            hangover_tail=hangover,
        )
