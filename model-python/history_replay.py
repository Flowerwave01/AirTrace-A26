"""Historical observation playback for the demo. No fitting, learned weights or prediction."""
from __future__ import annotations

from datetime import timedelta
from functools import lru_cache
import hashlib
from pathlib import Path
import time

import numpy as np
import pandas as pd

from evaluation_status import backtest_status
from replay_selection import SAMPLE_CSV, choose_anchor, replay_csv_path
from schemas import ForecastPoint, ForecastRequest, ForecastResponse, ForecastSummary

PROVIDER_VERSION = "history-replay-v1"
FEATURE_SCHEMA_VERSION = "history-replay-schema-v1"


class HistoricalReplayProvider:
    def __init__(self, path: Path):
        self.path = path
        self.synthetic = path.resolve() == SAMPLE_CSV.resolve()
        self.data = pd.read_csv(path, usecols=["timestamp", "rto_out_conc"])
        self.values = self.data["rto_out_conc"].to_numpy(dtype=float)
        self.timestamps = pd.to_datetime(self.data["timestamp"]).dt.tz_localize("Asia/Shanghai")
        if (not np.isfinite(self.values).all() or (self.values < 0).any()
                or (self.values > 200).any() or self.timestamps.isna().any()
                or not (self.timestamps.diff().iloc[1:].dt.total_seconds().to_numpy() == 900).all()):
            raise ValueError("replay CSV must contain finite 0..200 targets at consecutive 15-minute intervals")
        self.anchors = {name: choose_anchor(self.values, name) for name in ("normal", "exceedance")}
        self.sha256 = hashlib.sha256(path.read_bytes()).hexdigest()

    def describe_segment(self, scenario: str):
        anchor = self.anchors[scenario]
        return {
            "type": "HISTORICAL_CSV",
            "dataset": self.path.name,
            "datasetScope": "synthetic-demo" if self.synthetic else "single-RTO-line-no-station-id",
            "stationAssignment": "demo-only",
            "datasetSha256": self.sha256,
            "scenario": scenario,
            "selectionMethod": "first-normal-window-below-70" if scenario == "normal"
                else "first-crossing-window-with-3h-lead-and-peak-at-least-90",
            "anchorIndexZeroBased": anchor,
            "historicalAnchorAt": self.timestamps.iloc[anchor].isoformat(),
            "historicalAnchorValue": float(self.values[anchor]),
            "historicalFrom": self.timestamps.iloc[anchor + 1].isoformat(),
            "historicalTo": self.timestamps.iloc[anchor + 24].isoformat(),
            "originalTimestamps": [self.timestamps.iloc[i].isoformat() for i in range(anchor + 1, anchor + 25)],
            "valuesUnchanged": True,
            "timestampsShiftedForDisplay": True,
            "usesKnownHistoricalOutcomes": True,
            "inputHistoryUsedForSelection": False,
        }

    def forecast(self, req: ForecastRequest) -> ForecastResponse:
        started = time.perf_counter()
        anchor = self.anchors[req.demoScenario]
        points = []
        for step in range(1, 25):
            value = float(self.values[anchor + step])
            # Legacy curve fields only: equal values are observations, NOT quantiles.
            points.append(ForecastPoint(ts=req.issuedAt + timedelta(minutes=15 * step),
                                        p10=value, p50=value, p90=value))
        peak = max(points, key=lambda p: p.p50)
        return ForecastResponse(
            requestId=req.requestId, stationId=req.stationId, modelVersion=PROVIDER_VERSION,
            featureSchemaVersion=FEATURE_SCHEMA_VERSION, stepMinutes=15, points=points,
            summary=ForecastSummary(peakP50=peak.p50, peakTs=peak.ts, exceedanceProbability=None),
            exceedanceProbability=None, drivers=[], latencyMs=max(1, int((time.perf_counter() - started) * 1000)),
            semantics={
                "mode": "HISTORY_REPLAY", "isDemo": True, "trained": False,
                "intervalMethod": "not-applicable-replay", "probabilityMethod": "not-available",
                "driversMethod": "not-available", "inputFields": ["rto_out_conc"],
                "modelIntegrationStatus": "RESERVED", "backtest": backtest_status(),
                "replaySource": self.describe_segment(req.demoScenario),
                "note": (
                    "合成样例片段回放，非模型预测。"
                    if self.synthetic else "历史观测片段回放，非模型预测。"
                ) + "仅平移展示时间，p10、p50、p90均为同一来源值。",
            },
        )


@lru_cache(maxsize=1)
def get_replay_provider():
    return HistoricalReplayProvider(replay_csv_path())
