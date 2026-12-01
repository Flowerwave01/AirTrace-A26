"""Deterministic demo scenarios. Selection uses known historical outcomes, never a forecast."""
import os
from pathlib import Path

HISTORY_STEPS = 96
HORIZON_STEPS = 24
DATA_DIR = Path(__file__).resolve().parents[1] / "data"
SAMPLE_CSV = DATA_DIR / "fixtures" / "vocs_demo_synthetic.csv"
LOCAL_CSV = DATA_DIR / "raw" / "vocs_dataset.csv"


def replay_csv_path() -> Path:
    configured = os.getenv("AIRTRACE_REPLAY_CSV")
    if configured:
        return Path(configured)
    return LOCAL_CSV if LOCAL_CSV.is_file() else SAMPLE_CSV


def choose_anchor(values, scenario: str) -> int:
    if scenario not in {"normal", "exceedance"}:
        raise ValueError("scenario must be normal or exceedance")
    if len(values) < HISTORY_STEPS + HORIZON_STEPS:
        raise ValueError("at least 120 native observations are required")
    if scenario == "normal":
        for anchor in range(HISTORY_STEPS - 1, len(values) - HORIZON_STEPS):
            if max(values[anchor:anchor + HORIZON_STEPS + 1]) < 70:
                return anchor
    else:
        # First qualifying crossing, with exactly 12 steps (3h) before its occurrence.
        for crossing in range(HISTORY_STEPS - 1 + 12, len(values)):
            anchor = crossing - 12
            if anchor + HORIZON_STEPS >= len(values):
                break
            if (values[crossing - 1] <= 80 < values[crossing]
                    and max(values[anchor:crossing]) <= 80
                    and max(values[anchor + 1:anchor + HORIZON_STEPS + 1]) >= 90):
                return anchor
    raise ValueError(f"no qualifying {scenario} historical segment exists")
