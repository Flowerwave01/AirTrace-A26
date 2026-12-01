package com.airtrace.forecast;

/** TODO(BACKTEST): populate only after real, time-split model evaluation is implemented. */
public record BacktestStatus(String status, Double smape6h, Double r2, Double mae6h,
                             Double eventF1, Double eventRecall, String note) {
    public static BacktestStatus notRun() {
        return new BacktestStatus("NOT_RUN", null, null, null, null, null,
                "本次demo不训练模型、不开展回测；指标暂时空置，历史回放不证明预测能力。");
    }
}
