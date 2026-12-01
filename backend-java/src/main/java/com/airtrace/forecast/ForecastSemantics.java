package com.airtrace.forecast;

import java.util.List;
import java.util.Map;

public record ForecastSemantics(
        boolean trained,
        String intervalMethod,
        String probabilityMethod,
        String driversMethod,
        List<String> inputFields,
        String note,
        String mode,
        boolean isDemo,
        Map<String, Object> replaySource,
        BacktestStatus backtest,
        String modelIntegrationStatus
) {
    public ForecastSemantics(boolean trained, String intervalMethod, String probabilityMethod,
                             String driversMethod, List<String> inputFields, String note) {
        this(trained, intervalMethod, probabilityMethod, driversMethod, inputFields, note,
                "LAST_VALUE_DEMO", true, null, BacktestStatus.notRun(), "RESERVED");
    }

    public static ForecastSemantics baseline() {
        return new ForecastSemantics(false, "not-applicable-placeholder", "not-available",
                "not-available", List.of("rto_out_conc"),
                "历史回放服务不可用时重复最后实测值，仅作降级占位；不是模型预测，无区间、概率或回测成绩。");
    }
}
