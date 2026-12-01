"""把回放 CSV 的 96 个历史点平移到当前窗口并装入演示站点。"""
from __future__ import annotations

import argparse
import json
from datetime import datetime, timedelta
from pathlib import Path
from zoneinfo import ZoneInfo

import pandas as pd
import requests
import sys

PROJECT_ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(PROJECT_ROOT / "model-python"))
from replay_selection import choose_anchor, replay_csv_path
ZONE = ZoneInfo("Asia/Shanghai")


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--station", default="A01")
    parser.add_argument("--source", default="CSV_HISTORY")
    parser.add_argument("--csv", default=str(replay_csv_path()))
    parser.add_argument("--strategy", choices=["high", "realtime", "replay-exceedance", "replay-normal"],
                        default="replay-exceedance")
    parser.add_argument("--limit", type=int, default=96)
    parser.add_argument("--batch-size", type=int, default=48)
    return parser.parse_args()


def load_window(csv_path: str, strategy: str, limit: int) -> pd.DataFrame:
    df = pd.read_csv(csv_path)
    if strategy == "high" or strategy.startswith("replay-"):
        idx = int(df["rto_out_conc"].idxmax()) if strategy == "high" else choose_anchor(
            df["rto_out_conc"].to_numpy(), strategy.removeprefix("replay-"))
        start = max(0, idx - limit + 1)
        window = df.iloc[start: idx + 1].copy()
    else:
        window = df.head(limit).copy()
    if len(window) < limit:
        raise SystemExit(f"not enough rows: {len(window)} < {limit}")
    return window


def shift_timestamps(df: pd.DataFrame) -> pd.DataFrame:
    df = df.copy()
    now = datetime.now(ZONE).replace(second=0, microsecond=0)
    end = now.replace(minute=(now.minute // 15) * 15)
    start = end - timedelta(minutes=15 * (len(df) - 1))
    df["timestamp"] = [
        (start + timedelta(minutes=15 * i)).strftime("%Y-%m-%dT%H:%M:%S+08:00")
        for i in range(len(df))
    ]
    return df


def main() -> None:
    args = parse_args()
    window = shift_timestamps(load_window(args.csv, args.strategy, args.limit))
    records = window.to_dict(orient="records")
    for record in records:
        for key, value in list(record.items()):
            if pd.isna(value):
                record[key] = None

    total_accepted = 0
    total_rejected = 0
    total_quarantined = 0
    for batch_index, offset in enumerate(range(0, len(records), args.batch_size)):
        batch = records[offset: offset + args.batch_size]
        payload = {
            "stationId": args.station,
            "source": args.source,
            "batchId": f"B-DEMO-{datetime.now(ZONE).strftime('%Y%m%d%H%M%S')}-{batch_index}",
            "readings": batch,
        }
        response = requests.post(
            f"{args.base_url.rstrip('/')}/api/v1/ingest/readings",
            json=payload,
            timeout=30,
        )
        response.raise_for_status()
        body = response.json()
        data = body.get("data", {})
        total_accepted += int(data.get("accepted", 0))
        total_rejected += int(data.get("rejected", 0))
        total_quarantined += int(data.get("quarantined", 0))
        print(
            f"batch {batch_index}: accepted={data.get('accepted')} "
            f"rejected={data.get('rejected')} quarantined={data.get('quarantined')}"
        )

    print(
        json.dumps(
            {
                "station": args.station,
                "strategy": args.strategy,
                "rows": len(records),
                "accepted": total_accepted,
                "rejected": total_rejected,
                "quarantined": total_quarantined,
                "first": records[0]["timestamp"],
                "last": records[-1]["timestamp"],
                "target_min": round(float(window["rto_out_conc"].min()), 2),
                "target_max": round(float(window["rto_out_conc"].max()), 2),
                "note": "timestamps shifted to now for B1 demo; values unchanged",
            },
            ensure_ascii=False,
            indent=2,
        )
    )


if __name__ == "__main__":
    main()
