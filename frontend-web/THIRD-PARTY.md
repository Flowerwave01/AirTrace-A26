# 复用来源与第三方说明

- 园区几何、材质、建筑高度层次和清理楼顶后的几何逻辑复用ChemicalIndustrialPark-3D项目。原项目未修改，继续可独立运行。
- 本地 `vendor/three` 包含 **Three.js r186** 和场景使用的 addons，Vite 统一解析到这份代码。[MIT 许可](src/scene/vendor/three/LICENSE)
- src/scene/data/park.js保留OpenStreetMap贡献者、Overpass、ODbL 1.0数据头，页面保留署名。原几何来自南京江北新材料科技园，业务站点不是同一份空间数据；仅作空间示意，不声称实际坐标匹配。
- stationSceneMapping.ts独立管理A01–A05示意锚点，A06–A08未配置。几何数量不参与业务站点/设备/企业统计。
- Vue、Vue Router、Pinia、ECharts、Vite及图标的确切版本见package-lock.json，依赖版权随npm包保留。
- 界面中文标题与操作标签使用 [Noto Serif SC](https://fonts.google.com/noto/specimen/Noto+Serif+SC) 的 600 字重子集，少量副标题使用 [LXGW WenKai](https://github.com/lxgw/LxgwWenKai/releases/tag/v1.530) 的 Regular 子集。两个 WOFF2 文件及对应的 SIL Open Font License 1.1 位于 `public/fonts`。

实际查看HT City和Grafana Node Exporter Full仪表盘截图，参考空间构图、面板密度与图表层级。未复制截图作为本系统界面，不需要Grafana服务。

- https://www.hightopo.com/demo/city/
- https://grafana.com/grafana/dashboards/
- https://grafana.com/grafana/dashboards/1860-node-exporter-full/
