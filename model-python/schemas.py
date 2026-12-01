from __future__ import annotations

from datetime import datetime, timedelta, timezone
import math
from typing import Any, Literal
from zoneinfo import ZoneInfo

from pydantic import BaseModel, Field, model_validator


class ForecastRequest(BaseModel):
    requestId: str | None = None
    stationId: str = "A01"
    issuedAt: datetime
    history: list[dict[str, Any]] = Field(default_factory=list, min_length=1, max_length=96)
    scenario: dict[str, float] | None = None
    demoScenario: Literal["normal", "exceedance"] = "exceedance"

    @model_validator(mode="after")
    def validate_native_history(self):
        def utc(value):
            parsed = value if isinstance(value, datetime) else datetime.fromisoformat(str(value))
            if parsed.tzinfo is None:
                parsed = parsed.replace(tzinfo=ZoneInfo("Asia/Shanghai"))
            return parsed.astimezone(timezone.utc)

        if self.scenario:
            raise ValueError("B1 does not support scenario overrides")
        self.issuedAt = utc(self.issuedAt)
        previous = None
        for row in self.history:
            try:
                value = float(row["rto_out_conc"])
                ts = utc(row["timestamp"])
            except (KeyError, TypeError, ValueError, OverflowError) as ex:
                raise ValueError("each history row requires timestamp and finite rto_out_conc") from ex
            if not math.isfinite(value) or not 0 <= value <= 200:
                raise ValueError("rto_out_conc must be finite and within demo range 0..200")
            if ts.second or ts.microsecond or ts.minute % 15:
                raise ValueError("history must use native 15-minute boundaries")
            if previous is not None and ts - previous != timedelta(minutes=15):
                raise ValueError("history must be ordered and consecutive at 15-minute intervals")
            previous = ts
        if self.issuedAt != previous:
            raise ValueError("issuedAt must equal the last observation timestamp")
        return self


class ForecastPoint(BaseModel):
    ts: datetime
    p10: float
    p50: float
    p90: float


class ForecastSummary(BaseModel):
    peakP50: float
    peakTs: datetime
    exceedanceProbability: float | None = None
    threshold: float = 80.0


class Driver(BaseModel):
    feature: str
    impact: float


class ForecastResponse(BaseModel):
    requestId: str | None = None
    stationId: str
    modelVersion: str
    featureSchemaVersion: str
    stepMinutes: int = 15
    points: list[ForecastPoint]
    summary: ForecastSummary
    exceedanceProbability: float | None = None
    drivers: list[Driver]
    latencyMs: int
    degraded: bool = False
    semantics: dict[str, Any]
