"""TODO(BACKTEST): implement only after a real model and time-split evaluation are available."""


def backtest_status():
    return {
        "status": "NOT_RUN",
        "smape6h": None,
        "r2": None,
        "mae6h": None,
        "eventF1": None,
        "eventRecall": None,
        "note": "本次demo不训练模型、不开展回测；指标暂时空置。历史回放不能用于证明预测精度或提前量。",
    }
