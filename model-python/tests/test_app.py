from datetime import datetime, timedelta

from fastapi.testclient import TestClient

from app import app

client = TestClient(app)


def _payload():
    issued = datetime(2026, 10, 25, 21, 0, 0)
    history = []
    for i in range(12):
        history.append(
            {
                "timestamp": (issued - timedelta(minutes=15 * (11 - i))).isoformat(),
                "rto_out_conc": 46.0 + i * 0.8,
                "ambient_temp": 18.4,
                "combustion_temp": 780.0,
            }
        )
    return {
        "requestId": "test-001",
        "stationId": "A01",
        "issuedAt": issued.isoformat(),
        "history": history,
    }


def test_health():
    response = client.get("/health")
    assert response.status_code == 200
    assert response.json()["status"] == "UP"


def test_forecast_contract():
    response = client.post("/internal/v1/forecast", json=_payload())
    assert response.status_code == 200
    body = response.json()
    assert len(body["points"]) == 24
    assert body["stepMinutes"] == 15
    for point in body["points"]:
        assert point["p10"] <= point["p50"] <= point["p90"]
    assert body["exceedanceProbability"] is None
    assert body["modelVersion"] == "history-replay-v1"
    assert body["semantics"]["trained"] is False
    assert body["semantics"]["mode"] == "HISTORY_REPLAY"
    assert body["semantics"]["isDemo"] is True
    assert body["semantics"]["intervalMethod"] == "not-applicable-replay"
    assert body["drivers"] == []
    issued = datetime.fromisoformat(_payload()["issuedAt"] + "+08:00")
    assert datetime.fromisoformat(body["points"][0]["ts"]) - issued == timedelta(minutes=15)
    assert datetime.fromisoformat(body["points"][-1]["ts"]) - issued == timedelta(hours=6)


def test_forecast_requires_history():
    bad = _payload()
    bad["history"] = []
    response = client.post("/internal/v1/forecast", json=bad)
    assert response.status_code == 422


def test_forecast_rejects_gap_and_old_issued_at():
    bad = _payload()
    bad["history"].pop(3)
    assert client.post("/internal/v1/forecast", json=bad).status_code == 422
    bad = _payload()
    bad["issuedAt"] = "2026-10-25T20:00:00"
    assert client.post("/internal/v1/forecast", json=bad).status_code == 422


def test_forecast_rejects_missing_target_and_scenario():
    bad = _payload()
    bad["history"][-1]["rto_out_conc"] = None
    assert client.post("/internal/v1/forecast", json=bad).status_code == 422
    bad = _payload()
    bad["scenario"] = {"combustionTempDelta": 8.0}
    assert client.post("/internal/v1/forecast", json=bad).status_code == 422


def test_model_info_is_explicitly_untrained():
    body = client.get("/internal/v1/model").json()
    assert body["trained"] is False
    assert body["semantics"]["inputFields"] == ["rto_out_conc"]


def test_forecast_rejects_non_finite_and_unaligned_target():
    for value in ("NaN", "Infinity", -1, 201):
        bad = _payload()
        bad["history"][-1]["rto_out_conc"] = value
        assert client.post("/internal/v1/forecast", json=bad).status_code == 422
    bad = _payload()
    bad["history"][-1]["timestamp"] = "2026-10-25T21:00:01"
    assert client.post("/internal/v1/forecast", json=bad).status_code == 422


def test_replay_returns_exact_original_values_and_source():
    from history_replay import get_replay_provider
    body = client.get("/internal/v1/demo/history-segment?scenario=exceedance").json()
    provider = get_replay_provider()
    source = body["semantics"]["replaySource"]
    anchor = source["anchorIndexZeroBased"]
    expected = provider.values[anchor + 1:anchor + 25].tolist()
    assert [point["p50"] for point in body["points"]] == expected
    assert all(point["p10"] == point["p50"] == point["p90"] for point in body["points"])
    assert source["usesKnownHistoricalOutcomes"] is True
    assert source["inputHistoryUsedForSelection"] is False
    assert source["valuesUnchanged"] is True
    assert len(source["datasetSha256"]) == 64
    assert len(source["originalTimestamps"]) == 24
    assert next(i + 1 for i, value in enumerate(expected) if value > 80) == 12


def test_normal_replay_deterministic_and_not_conditioned_on_request_history():
    first = client.get("/internal/v1/demo/history-segment?scenario=normal").json()
    second = client.get("/internal/v1/demo/history-segment?scenario=normal").json()
    assert [p["p50"] for p in first["points"]] == [p["p50"] for p in second["points"]]
    assert max(p["p50"] for p in first["points"]) < 70
    request = _payload()
    request["demoScenario"] = "normal"
    request["history"][-1]["rto_out_conc"] = 150.0
    result = client.post("/internal/v1/forecast", json=request).json()
    assert [p["p50"] for p in result["points"]] == [p["p50"] for p in first["points"]]


def test_backtest_is_empty_and_model_integration_reserved():
    backtest = client.get("/internal/v1/backtest").json()
    assert backtest["status"] == "NOT_RUN"
    assert all(backtest[key] is None for key in ("smape6h", "r2", "mae6h", "eventF1", "eventRecall"))
    model = client.get("/internal/v1/model").json()
    assert model["modelIntegrationStatus"] == "RESERVED"
    assert model["backtest"] == backtest


def test_invalid_replay_scenario_and_missing_data_fail_explicitly(monkeypatch, tmp_path):
    from history_replay import get_replay_provider
    assert client.get("/internal/v1/demo/history-segment?scenario=made-up").status_code == 422
    assert client.get("/internal/v1/demo/history-segment?issuedAt=2026-11-01T00:01:00Z").status_code == 422
    get_replay_provider.cache_clear()
    monkeypatch.setenv("AIRTRACE_REPLAY_CSV", str(tmp_path / "missing.csv"))
    try:
        assert client.get("/internal/v1/demo/history-segment").status_code == 503
    finally:
        get_replay_provider.cache_clear()
