"""Stable seam for a future model. The current demo always uses historical replay."""
from typing import Protocol

from history_replay import get_replay_provider
from schemas import ForecastRequest, ForecastResponse


class CurveProvider(Protocol):
    def forecast(self, request: ForecastRequest) -> ForecastResponse: ...


def get_curve_provider() -> CurveProvider:
    # TODO(MODEL-INTEGRATION): load a real model here, preserve the response contract,
    # and replace replay semantics only after real inference/evaluation is implemented.
    return get_replay_provider()
