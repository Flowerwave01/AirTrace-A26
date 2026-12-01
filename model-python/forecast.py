"""Compatibility forecast entry point; current implementation is historical replay only."""
from fastapi import HTTPException

from curve_provider import get_curve_provider
from history_replay import FEATURE_SCHEMA_VERSION, PROVIDER_VERSION
from schemas import ForecastRequest, ForecastResponse

MODEL_VERSION = PROVIDER_VERSION  # Legacy field name; identifies the provider, not trained weights.


def run_forecast(req: ForecastRequest) -> ForecastResponse:
    try:
        return get_curve_provider().forecast(req)
    except (OSError, ValueError) as ex:
        raise HTTPException(status_code=503, detail="Historical replay data unavailable; no model is loaded") from ex