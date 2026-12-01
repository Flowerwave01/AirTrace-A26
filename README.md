# AirTrace 多元智能污染处理系统

AirTrace 面向化工园区的 VOCs 监测和预警处置场景。当前演示版支持 JSON 上报、CSV 和 Excel 导入、15 分钟时序融合、字段级来源追溯，以及规则告警的人工确认和关闭。内置合成数据可用于正常和超标片段回放。

| 目录 | 内容 |
| --- | --- |
| `backend-java/` | Java 21、Spring Boot、H2、Flyway。处理数据接入、时序、质量、告警和 SSE |
| `model-python/` | FastAPI 曲线服务。读取 CSV、选取回放片段并返回来源信息 |
| `frontend-web/` | Vue、Three.js、ECharts。包含园区总览、数据分析和预警处置 |
| `data/` | 合成演示样例与本地数据配置说明 |
| `scripts/` | Windows PowerShell 启动、种子数据及隔离验证脚本 |

浏览器通过 REST 和 SSE 连接 Java，Java 在触发历史回放后通过 HTTP 调用 Python。回放保留 CSV 中的浓度数值，并映射展示时间。模型接口已预留，回测状态为 `NOT_RUN`。

## 本地启动

以下命令使用 PowerShell 7。准备 JDK 21、Maven、Python 3.13 和 Node.js 22.12 或更高版本。配置 `JAVA_HOME` 或将 JDK 21 放到 `PATH`。

从仓库根目录执行以下准备步骤。

```powershell
.\scripts\setup.ps1
Push-Location frontend-web
npm ci
Pop-Location
```

打开三个终端，从仓库根目录各运行一条命令。

```powershell
.\scripts\start-model.ps1      # Python 127.0.0.1:8001
.\scripts\start-backend.ps1    # Java 127.0.0.1:8080
.\scripts\start-frontend.ps1   # Vue 127.0.0.1:5173
```

打开 [AirTrace](http://127.0.0.1:5173/) 查看园区总览。在「数据分析 → 历史回放」可按站点提取片段。需要在总览中同时展示历史上下文时，运行 `.\scripts\seed-demo.ps1` 将 96 点样例写入本地 A01 站点。Java 首次运行时由 Flyway 创建本地 H2 数据库和演示站点。

Java 提供 Swagger UI，Python 提供内部接口文档。根目录的 `.env.example` 列出可在启动前设置的环境变量。Vite 开发代理的配置见前端说明。[Swagger UI](http://127.0.0.1:8080/swagger-ui.html) · [Python 接口](http://127.0.0.1:8001/docs) · [前端说明](frontend-web/README.md)

## 数据接入

- **JSON** 可通过「数据分析 → 数据接入」提交当前站点的样例。连续实时监测使用原始采样时间，最新有效浓度参与 R1 阈值检查。
- **CSV** 支持 UTF-8、GB18030。可导入 `data/fixtures/vocs_demo_synthetic.csv`，然后用 2026 年 1 月 1 日至 1 月 2 日的时间范围查看原始历史时段。
- **Excel** 支持 `.xlsx` 和 `.xls`，读取第一个工作表，最多 10 MB、20,000 条数据行、100 列。首个非空行是表头，包含 `timestamp` 或支持的时间别名。时间列可用文本或 Excel 日期单元格。

上传时选择站点和来源分组。导入后可查批次、原始行、质量和字段来源。融合以 15 分钟时刻为参考，采样时间到参考时刻的偏移与跨源跨度均限制在 60 秒内，缺失值保留为空。回放数据切换方式见[数据说明](data/README.md)。

## 验证

```powershell
Push-Location backend-java
mvn package
Pop-Location

Push-Location model-python
..\.venv\Scripts\python.exe -m pytest -q
Pop-Location

.\scripts\verify-frontend.ps1
.\scripts\verify-b1.ps1
.\scripts\verify-fusion.ps1 -FullDataset
.\scripts\verify-alerts.ps1
```

端到端脚本使用独立端口和内存 H2。测试覆盖回放、融合、告警和处置。园区场景、字体及第三方组件来源见[第三方说明](frontend-web/THIRD-PARTY.md)。
