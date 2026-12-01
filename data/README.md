# 演示数据

`fixtures/vocs_demo_synthetic.csv` 有 192 个合成参考点，间隔 15 分钟，包含时间及 25 个标准数值字段。数据用于演示导入、查询、多源融合和回放，包含正常与超出演示阈值的片段。Python 回放响应会标记 `datasetScope=synthetic-demo`。

如需使用有权使用的真实历史数据，将 CSV 放到 `data/raw/vocs_dataset.csv`，或将 `AIRTRACE_REPLAY_CSV` 设为文件的绝对路径并重启 Python 服务。路径变量优先于 `data/raw`。仅做回放需要 `timestamp` 和 `rto_out_conc`，完整率和多源融合演示需要 25 个标准数值字段。回放需要连续的 15 分钟数据，并包含可用于正常和超标回放的片段。
