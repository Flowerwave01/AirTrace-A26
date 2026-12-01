from __future__ import annotations

import os
import platform
from datetime import datetime, timezone
from typing import Literal

import uvicorn
from fastapi import FastAPI, HTTPException, Query
from fastapi.middleware.cors import CORSMiddleware
from pydantic import ValidationError

from forecast import FEATURE_SCHEMA_VERSION, MODEL_VERSION, run_forecast
from evaluation_status import backtest_status
from schemas import ForecastRequest, ForecastResponse

app = FastAPI(
    title="AirTrace Demo Curve Service",
    version="0.2.0-demo",
    description="历史片段回放演示；当前无训练模型，非真实预测，回测未开展。保留未来模型接入接口。",
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=[
        "http://127.0.0.1:5173",
        "http://localhost:5173",
        "http://127.0.0.1:8080",
        "http://localhost:8080",
    ],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)


@app.get("/health", tags=["System"])
def health():
    return {
        "status": "UP",
        "service": "airtrace-model",
        "modelLoaded": False,
        "modelVersion": MODEL_VERSION,
        "pythonVersion": platform.python_version(),
        "mode": "HISTORY_REPLAY",
        "isDemo": True,
    }


@app.get("/internal/v1/model", tags=["Model"])
def model_info():
    return {
        "modelVersion": MODEL_VERSION,
        "featureSchemaVersion": FEATURE_SCHEMA_VERSION,
        "algorithm": "historical-segment-replay",
        "horizonSteps": 24,
        "stepMinutes": 15,
        "threshold": 80.0,
        "trained": False,
        "mode": "HISTORY_REPLAY",
        "isDemo": True,
        "modelIntegrationStatus": "RESERVED",
        "backtest": backtest_status(),
        "semantics": {"mode": "HISTORY_REPLAY", "isDemo": True, "trained": False,
                      "inputFields": ["rto_out_conc"], "intervalMethod": "not-applicable-replay",
                      "probabilityMethod": "not-available", "driversMethod": "not-available"},
        "scenarios": ["exceedance", "normal"],
        "note": "曲线来自配置的 CSV 片段。modelVersion 表示回放程序版本。默认使用合成演示数据。",
    }


@app.post("/internal/v1/forecast", response_model=ForecastResponse, tags=["Model"])
def forecast(request: ForecastRequest):
    return run_forecast(request)


@app.get("/internal/v1/demo/history-segment", response_model=ForecastResponse, tags=["Demo"])
def history_segment(
    scenario: Literal["normal", "exceedance"] = "exceedance",
    stationId: str = Query(default="A01", max_length=32, pattern=r"^[A-Za-z0-9_-]+$"),
    issuedAt: datetime | None = None,
):
    """Replay 24 values from the configured CSV."""
    if issuedAt is None:
        now = datetime.now(timezone.utc)
        issuedAt = now.replace(minute=now.minute // 15 * 15, second=0, microsecond=0)
    try:
        request = ForecastRequest(stationId=stationId, issuedAt=issuedAt, demoScenario=scenario,
                                  history=[{"timestamp": issuedAt, "rto_out_conc": 0.0}])
    except ValidationError as ex:
        raise HTTPException(status_code=422, detail="issuedAt must use a 15-minute boundary") from ex
    return run_forecast(request)


@app.get("/internal/v1/backtest", tags=["Reserved"])
def backtest():
    return backtest_status()


def main():
    uvicorn.run(
        "app:app",
        host=os.getenv("MODEL_HOST", "127.0.0.1"),
        port=int(os.getenv("MODEL_PORT", "8001")),
        log_level=os.getenv("LOG_LEVEL", "info").lower(),
    )


if __name__ == "__main__":
    main()
