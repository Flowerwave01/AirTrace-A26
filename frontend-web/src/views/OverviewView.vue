<script setup lang="ts">
import {computed,defineAsyncComponent,onBeforeUnmount,onMounted,ref} from 'vue';import {useRouter} from 'vue-router'
import {ArrowUpRight,ChevronDown,ChevronUp,Activity,Bell,TriangleAlert,Database,RadioTower,MapPin,SlidersHorizontal} from 'lucide-vue-next'
import {useBusiness} from '../stores/business';import {number,time,ruleLabel} from '../utils/format';import StatusBadge from '../components/StatusBadge.vue';import TrendChart from '../components/TrendChart.vue';import EmptyState from '../components/EmptyState.vue';import {stationSceneMapping} from '../scene/stationSceneMapping'
const ParkScene=defineAsyncComponent(()=>import('../components/ParkScene.vue'))
const store=useBusiness(),router=useRouter(),chartOpen=ref(true)
const panelsPinned=ref(false),panelsPreview=ref(false),panelsVisited=ref(false)
const panelsVisible=computed(()=>panelsPinned.value||panelsPreview.value)
const panelToggle=ref<HTMLButtonElement>()
const businessTop=ref<HTMLElement>()
const businessTopHeight=ref(0)
let businessResize:ResizeObserver|undefined
onMounted(()=>{
  const top=businessTop.value
  if(!top)return
  const measure=()=>{businessTopHeight.value=top.offsetHeight}
  businessResize=new ResizeObserver(measure)
  businessResize.observe(top)
  measure()
})
onBeforeUnmount(()=>businessResize?.disconnect())
function previewPanels(event:PointerEvent){
  if(event.pointerType==='touch')return
  panelsVisited.value=true
  panelsPreview.value=true
}
function pinPanels(){
  panelsVisited.value=true
  panelsPinned.value=true
  panelsPreview.value=false
}
function closePanels(){
  panelsPinned.value=false
  panelsPreview.value=false
}
function togglePanels(){
  if(panelsPinned.value)closePanels()
  else pinPanels()
}
function escapePanels(event:KeyboardEvent){
  if(!panelsVisible.value)return
  event.stopPropagation()
  closePanels()
  panelToggle.value?.focus()
}
const ownAlerts=computed(()=>store.alerts.filter(a=>a.stationId===store.selectedId&&a.status!=='CLOSED'))
const monitor=computed(()=>store.monitoring?.stations.find(s=>s.stationId===store.selectedId))
const threshold=computed(()=>store.replay?.summary.threshold??ownAlerts.value.find(a=>a.ruleCode==='R1_CURRENT'||a.ruleCode==='R2_FORECAST')?.threshold)
function select(id:string){store.select(id);void router.replace({query:{...router.currentRoute.value.query,stationId:id}})}
function navigate(path:string,extra:Record<string,string>={}){void router.push({path,query:{stationId:store.selectedId,...extra}})}
</script>
<template>
<section class="overview-page" :class="{'has-business-panels':panelsVisible}"
  :style="{'--business-top-height':businessTopHeight+'px'}" @keydown.esc="escapePanels">
  <div class="scene-panel">
    <ParkScene :stations="store.stations" :selected-id="store.selectedId" :alerts="store.alerts"
      :toolbar-docked="panelsVisible" @select="select" @refresh="store.refresh()"/>
  </div>
  <button ref="panelToggle" type="button" class="button business-toggle" aria-controls="overview-business-panels"
    :aria-expanded="panelsVisible" :aria-pressed="panelsPinned" @pointerenter="previewPanels" @pointerleave="panelsPreview=false" @click="togglePanels">
    <SlidersHorizontal :size="16"/>业务面板<span class="business-toggle-indicator" aria-hidden="true"></span>
  </button>
  <div id="overview-business-panels" class="business-layer" :class="{'is-visible':panelsVisible}"
    :aria-hidden="!panelsVisible">
    <div ref="businessTop" class="business-region business-top">
      <div :inert="!panelsVisible">
        <header class="page-heading"><div><p class="eyebrow">ENVIRONMENTAL OPERATIONS</p><h1>园区总览 <span>空间态势与业务联动</span></h1></div></header>
<div class="kpi-grid"><article class="kpi-card"><div class="kpi-label"><Activity :size="15"/>当前VOCs <span>{{store.selectedId}}</span></div><div class="kpi-value">{{number(store.selected?.latestVocs)}}<small>mg/m³</small></div><footer>最新有效来源值 <span>{{time(store.selected?.latestTs,false)}}</span></footer></article>
<button class="kpi-card interactive" @click="navigate('/alerts',{status:'OPEN'})"><div class="kpi-label"><Bell :size="15"/>待确认告警 <span>园区 / OPEN</span></div><div class="kpi-value amber">{{number(store.overview?.kpi.activeAlerts,0)}}<small>条</small></div><footer>后端园区统计 <ArrowUpRight :size="14"/></footer></button>
<button class="kpi-card interactive" @click="navigate('/alerts',{status:'OPEN',level:'critical'})"><div class="kpi-label"><TriangleAlert :size="15"/>严重告警 <span>园区 / OPEN</span></div><div class="kpi-value red">{{number(store.overview?.kpi.criticalAlerts,0)}}<small>条</small></div><footer>需要优先核查 <ArrowUpRight :size="14"/></footer></button>
<button class="kpi-card interactive" @click="navigate('/analysis',{tab:'quality'})"><div class="kpi-label"><Database :size="15"/>数据完整率 <span>{{store.selectedId}}</span></div><div class="kpi-value">{{number(store.quality?.completeness)}}<small>%</small></div><footer>当前96个原生时间点 <ArrowUpRight :size="14"/></footer></button>
<article class="kpi-card"><div class="kpi-label"><RadioTower :size="15"/>近30分钟有数据的站点：</div><div class="kpi-value">{{number(store.overview?.kpi.stationsOnline,0)}}<small>/{{number(store.overview?.kpi.stationsTotal,0)}}</small></div><footer>按最新观测时间统计 <span>登记站点总数</span></footer></article></div>
      </div>
    </div>
    <div class="business-region business-right">
<aside :inert="!panelsVisible" class="overview-sidebar"><section class="panel station-panel"><header class="panel-heading"><div><span class="eyebrow">SELECTED STATION</span><h2>站点摘要</h2></div><MapPin :size="19" class="cyan"/></header><div class="station-heading"><strong>{{store.selectedId}}</strong><StatusBadge :value="store.selected?.status"/></div><p class="station-name">{{store.selected?.name||'等待站点信息'}}</p><dl class="detail-grid"><dt>空间位置</dt><dd>{{stationSceneMapping[store.selectedId]?.anchorName||'未配置场景位置'}}</dd><dt>监控开关</dt><dd>{{monitor?monitor.enabled?'定时监控已开启':'定时监控未开启':'未获取'}}</dd><dt>最后观测</dt><dd>{{time(store.selected?.latestTs)}}</dd><dt>最后扫描</dt><dd>{{time(monitor?.lastScanAt)}}</dd></dl><div class="station-actions"><button class="button" @click="navigate('/analysis',{tab:'history'})">查看数据 <ArrowUpRight :size="14"/></button><button class="button primary" @click="navigate('/analysis',{tab:'replay'})">历史回放 <ArrowUpRight :size="14"/></button></div></section>
<section class="panel latest-alerts"><header class="panel-heading"><h2>本站活动告警 <small>{{ownAlerts.length}}条已加载</small></h2><button class="text-button" @click="navigate('/alerts')">全部 <ArrowUpRight :size="14"/></button></header><EmptyState v-if="!ownAlerts.length" title="已加载记录中暂无活动告警" detail="不据此推断设备或排放健康。"/><button v-for="a in ownAlerts.slice(0,3)" :key="a.alertId" class="alert-preview" @click="navigate('/alerts',{alertId:a.alertId})"><div><StatusBadge :value="a.level"/><small>{{time(a.createdAt,false)}}</small></div><strong>{{ruleLabel(a)}}</strong><p>{{a.message}}</p></button><p class="microcopy">基于最近最多200条记录，含OPEN与ACK。</p></section></aside>
    </div>
    <div class="business-region business-bottom">
<section class="panel overview-chart" :inert="!panelsVisible"><header class="panel-heading"><div><h2>浓度趋势 <span class="muted">{{store.selectedId}} · mg/m³</span></h2><small>历史实测与明确触发的回放片段分开展示</small></div><div class="inline-actions"><button class="text-button" @click="navigate('/analysis',{tab:'replay'})">进入回放分析 <ArrowUpRight :size="14"/></button><button class="icon-button" :aria-label="chartOpen?'收起趋势图':'展开趋势图'" @click="chartOpen=!chartOpen"><ChevronUp v-if="panelsVisited&&chartOpen" :size="18"/><ChevronDown v-else :size="18"/></button></div></header><template v-if="chartOpen"><TrendChart v-if="store.series?.points.length||store.replay" :history="store.series" :replay="store.replay" :threshold="threshold" :zoom="false"/><EmptyState v-else :title="store.stationLoading?'正在查询观测数据':'该站点暂无浓度曲线'"/><div class="chart-footnote"><span>原始采样时间请在来源追溯查看；历史实测图按15分钟参考时间展示。</span><span v-if="store.replay" class="amber">回放片段峰值 {{number(store.replay.summary.peakP50)}} mg/m³ · 非模型预测</span><span v-else>尚未触发历史回放</span></div></template></section>
    </div>
  </div>
</section>
</template>

<style scoped>
.overview-page {
  --scene-gutter: clamp(14px, 1.5vw, 26px);
  --business-top: calc(var(--overview-status-height) + 16px);
  --scene-toolbar-top: calc(var(--business-top) + 70px);
  --scene-toolbar-shift: calc(var(--business-top-height) + 12px - 70px);
  --scene-tool-height: 28px;
  --scene-tool-gap: 4px;
  --scene-tool-pad: 5px;
  --scene-toolbar-docked-height: calc(3 * var(--scene-tool-height) + 2 * var(--scene-tool-gap) + 2 * var(--scene-tool-pad) + 2px);
  --glass-edge: rgb(122 169 204 / 26%);
  --glass-surface: linear-gradient(155deg, rgb(23 40 61 / 91%), rgb(10 22 37 / 84%));
  --glass-button: linear-gradient(155deg, rgb(38 62 84 / 93%), rgb(13 27 44 / 92%));
  --glass-pressed: linear-gradient(155deg, rgb(35 91 108 / 95%), rgb(12 49 65 / 96%));
  --glass-sheen: inset 0 1px 0 rgb(215 239 255 / 10%);
  --business-retract: 460ms;
  position: relative;
  isolation: isolate;
  height: 100%;
  max-width: none;
  margin: 0;
  padding: 0;
  overflow: hidden;
  background: #050c16;
}

.scene-panel {
  position: absolute;
  inset: 0;
  z-index: 0;
  height: 100%;
  border: 0;
  border-radius: 0;
}

.scene-panel :deep(.scene-title) {
  top: var(--business-top);
  left: var(--scene-gutter);
  transition: opacity 170ms ease 300ms;
}
.has-business-panels .scene-panel :deep(.scene-title) { opacity: 0; transition-delay: 0s; }
.scene-panel :deep(.scene-unmapped) {
  top: auto;
  bottom: 28px;
  left: auto;
  right: var(--scene-gutter);
  max-width: calc(100% - 2 * var(--scene-gutter));
}

.business-toggle {
  position: absolute;
  top: var(--business-top);
  right: var(--scene-gutter);
  z-index: 3;
  gap: 9px;
  padding: 10px 13px;
  white-space: nowrap;
  backdrop-filter: blur(14px);
  box-shadow: var(--glass-sheen), 0 7px 22px rgb(0 0 0 / 28%);
}
.business-toggle-indicator {
  width: 6px;
  height: 6px;
  border: 1px solid #789cb6;
  border-radius: 50%;
}
.business-toggle[aria-pressed=true] {
  box-shadow: inset 0 2px 6px rgb(0 0 0 / 32%), var(--glass-sheen);
}
.business-toggle[aria-pressed=true] .business-toggle-indicator {
  border-color: #83e5ec;
  background: #83e5ec;
  box-shadow: 0 0 9px rgb(131 229 236 / 65%);
}

.business-layer {
  position: absolute;
  inset: var(--business-top) var(--scene-gutter) var(--scene-gutter);
  z-index: 2;
  display: grid;
  grid-template-columns: minmax(0, 1fr) clamp(245px, 24vw, 340px);
  grid-template-rows: auto minmax(0, 1fr) auto;
  gap: 12px;
  pointer-events: none;
}
.business-region {
  min-width: 0;
  opacity: 0;
  visibility: hidden;
  transform: translate(var(--enter-x, 0), var(--enter-y, 0));
  pointer-events: auto;
  transition: opacity var(--business-retract) ease,
    transform var(--business-retract) cubic-bezier(.4, 0, .2, 1),
    visibility 0s linear var(--business-retract);
}
.business-layer.is-visible .business-region {
  opacity: 1;
  visibility: visible;
  transform: translate(0, 0);
  transition: opacity 240ms ease, transform 300ms cubic-bezier(.2, .75, .25, 1);
}
.business-top {
  --enter-y: -26px;
  grid-column: 1 / -1;
  grid-row: 1;
}
.business-right {
  --enter-x: 28px;
  grid-column: 2;
  grid-row: 2;
  align-self: start;
  min-height: 0;
  max-height: 100%;
  overflow: auto;
  overscroll-behavior: contain;
  scrollbar-width: thin;
}
.business-bottom {
  --enter-y: 26px;
  grid-column: 1 / -1;
  grid-row: 3;
}
.business-top .page-heading { margin: 0 0 10px; padding-right: 148px; text-shadow: 0 1px 9px #030912; }
.business-top .kpi-grid { margin: 0; }
.business-top .kpi-card { padding: 10px 13px 8px; }
.business-top .kpi-label { white-space: normal; }
.business-top .kpi-value { font-size: clamp(22px, 2vw, 31px); line-height: 1.25; padding: 5px 0; }
.business-top .kpi-card footer { padding-top: 6px; }
.overview-sidebar { gap: 10px; overflow: visible; }
.latest-alerts { flex: none; min-height: 0; max-height: 220px; }
.business-right .panel { padding: 12px 14px; }
.business-right .panel-heading { margin-bottom: 7px; }
.business-right .station-name { margin-bottom: 9px; }
.business-right .detail-grid { gap: 4px 8px; }
.business-right .station-panel .station-actions { margin-top: 10px; }
.business-right .alert-preview { padding: 8px 0; }
.business-bottom .overview-chart { padding: 12px 16px; }
.business-bottom .overview-chart :deep(.trend-chart) { height: clamp(115px, 14dvh, 178px); }

.business-region .panel,
.business-region .kpi-card {
  border: 1px solid var(--glass-edge);
  border-radius: 10px;
  background: var(--glass-surface);
  box-shadow: var(--glass-sheen), 0 8px 28px rgb(0 0 0 / 20%);
  backdrop-filter: blur(13px);
}
.business-toggle,
.business-region .button,
.business-region .icon-button,
.business-region .text-button {
  color: #d6e6f2;
  border: 1px solid var(--glass-edge);
  border-radius: 8px;
  background: var(--glass-button);
}
.business-region .text-button { padding: 5px 8px; }
.business-toggle:hover {
  color: #e2fbff;
  border-color: rgb(120 216 228 / 60%);
}
.business-toggle[aria-pressed=true],
.business-region .button:hover,
.business-region .icon-button:hover,
.business-region .text-button:hover {
  color: #e2fbff;
  border-color: rgb(120 216 228 / 60%);
  background: var(--glass-pressed);
}
.business-region .kpi-card.interactive:hover,
.business-region .alert-preview:hover { border-color: rgb(120 216 228 / 60%); }
.business-toggle:focus-visible,
.business-region button:focus-visible { outline: 2px solid #83e5ec; outline-offset: -2px; }

@media (max-height: 1020px) {
  .business-right { grid-row: 2 / 4; }
  .business-bottom { grid-column: 1; }
}
@media (max-width: 760px), (max-height: 660px) {
  .overview-page { --scene-toolbar-shift: -20px; }
  .business-layer {
    top: calc(var(--business-top) + 50px);
    display: flex;
    flex-direction: column;
    overflow: auto;
    overscroll-behavior: contain;
    scrollbar-width: thin;
  }
  .business-layer.is-visible { pointer-events: auto; }
  .has-business-panels .business-layer {
    top: calc(var(--scene-toolbar-top) + var(--scene-toolbar-shift) + var(--scene-toolbar-docked-height) + 10px);
  }
  .business-region { flex: none; }
  .business-top .page-heading { padding-right: 0; }
  .business-right { align-self: stretch; max-height: none; overflow: visible; }
  .overview-sidebar { display: grid; grid-template-columns: minmax(0, 1fr); }
  .business-bottom .overview-chart :deep(.trend-chart) { height: 145px; }
}
@media (prefers-reduced-motion: reduce) {
  .business-region,
  .business-layer.is-visible .business-region,
  .scene-panel :deep(.scene-title) { transition: none; transform: none; }
}
</style>
