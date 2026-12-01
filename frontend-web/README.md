# AirTrace Vue业务前端 · B2-d

Vue 3 + Vite 7 + TypeScript + Vue Router + Pinia + ECharts。首页原生集成已有Three.js r186园区，未使用iframe，不依赖原5188服务。

## 启动

需要Node.js 20.19+或22.12+（本轮Node24验证），Java业务服务默认8080，Python历史曲线服务8001。

```powershell
# 本目录首次准备
npm ci
npm run dev
# http://127.0.0.1:5173/
```

业务项目根目录也可运行：

```powershell
.\scripts\start-frontend.ps1
# 指向隔离联调后端：
.\scripts\start-frontend.ps1 -BackendUrl http://127.0.0.1:18480
```

API_PROXY_TARGET控制Vite开发/preview的Java代理目标，默认8080。可复制.env.example为.env.local修改。浏览器仅访问同源/api/v1，不直连Python。代理将本前端同源Origin按Java目标转发，避免preview4173的POST被原Spring CORS拒绝；上游SSE中断会同步关闭浏览器侧连接，后端CORS策略未放宽。

## 页面与模块

- `/`转到`/overview`：原生3D、真实站点摘要、当前值、告警、质量入口和曲线。
- `/analysis?stationId=A01&tab=history|quality|trace|ingest|replay` 提供历史查询、质量、追溯、JSON/CSV/Excel 接入和显式回放。
- `/alerts?stationId=A01&alertId=...&status=OPEN|ACK|CLOSED`：列表、证据、时间线与ACK/CLOSED。
- 使用History路由，部署服务器须做SPA回退，未知路由提供返回入口。

```text
src/api/          REST、错误与业务接口
src/types/        当前DTO类型
src/stores/       请求竞态保护、业务状态、单条全局SSE
src/components/   图表、场景、回放、接入、追溯、状态抽屉
src/views/        总览、分析、预警处置
src/scene/
  parkScene.js              相机、拾取、动画、资源释放
  stationSceneMapping.ts    独立示意锚点
  data/ l2/ vendor/         原几何、材质、高度与r186依赖
src/utils/        数值、状态、上海时间与15分钟窗口
```

## 准确表达当前能力

- 后端总览的浓度/质量固定A01；选中站点的KPI使用StationView及本站质量接口，园区统计仍来自真实总览。
- activeAlerts/criticalAlerts只统计OPEN，首页因此写“待确认告警 / 园区OPEN”。
- 告警每次最多200条，无服务端分页；站点/级别只筛选已加载集合，页面有说明。
- 历史回放GET会保存曲线并检查R2，仅用户按钮触发，普通刷新、SSE重连不调用。
- 回放只画一条p50线，p10=p50=p90不画置信带；null概率、空drivers、NOT_RUN显示未提供/未开展。
- 本会话明确提取的回放可在sessionStorage保留，刷新后展示原锚点和时间，不生成新片段；末值占位事件不冒充历史回放。
- 新鲜 JSON 浓度接入可能开启监控。CSV、Excel 历史导入和页面刷新不会自动开启监控。
- 原始采样时间在追溯页；历史图横轴为15分钟参考时间；回放显示原历史和展示时间。时间统一为Asia/Shanghai。
- 单全局SSE订阅真实命名事件，900ms合并刷新，错误后3秒受控重试，统一清理重试定时器。离线保留已加载数据并显示时间；恢复后REST刷新，没有断线补发。
- Excel 导入支持 .xlsx、.xls 的第一张工作表，格式见[接入说明](../README.md#数据接入)。

## 构建与本地生产预览

```powershell
npm run typecheck
npm run build
npm run preview
# 默认4173，沿用API_PROXY_TARGET代理
```

产物为dist，浏览器代码无本机磁盘绝对路径。静态托管需将/api转发到Java、其他业务路由回退index.html，SSE代理关闭缓冲并允许长连接。本次不新增生产托管平台。

ParkScene卸载取消RAF、移除监听、断开ResizeObserver，释放控制器、几何、材质、纹理、后期、renderer及WebGL context；图表卸载dispose。全局SSE随应用结束关闭。站点/时间切换使用AbortController和请求代次；尊重减少动态效果，系统抽屉支持焦点管理。

构建和端到端验证步骤见[项目 README](../README.md#验证)。资源来源见 [THIRD-PARTY.md](THIRD-PARTY.md)。
