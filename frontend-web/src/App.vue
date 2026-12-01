<script setup lang="ts">
import {onMounted,onBeforeUnmount,watch,ref,computed} from 'vue';import {useRoute,useRouter} from 'vue-router'
import {Activity,Boxes,ChartNoAxesCombined,Bell,RefreshCw,Server,Radio,ArrowUpRight} from 'lucide-vue-next'
import WorkspaceContent from './components/WorkspaceContent.vue'
import {useBusiness} from './stores/business';import SystemDrawer from './components/SystemDrawer.vue';import {time} from './utils/format'
const store=useBusiness(),route=useRoute(),router=useRouter(),systemOpen=ref(false)
const workspaces=[
  {path:'/overview',label:'园区总览',icon:Boxes,number:'01'},
  {path:'/analysis',label:'数据分析',icon:ChartNoAxesCombined,number:'02'},
  {path:'/alerts',label:'预警处置',icon:Bell,number:'03'}
]
const activeWorkspace=computed(()=>workspaces.findIndex(item=>item.path===route.matched[0]?.path))
const connectionText=computed(()=>({connecting:'正在连接',connected:'实时已连接',reconnecting:'实时中断 · 重连中',closed:'实时未连接'}[store.connection]))
watch(()=>route.query.stationId,id=>{if(typeof id==='string'&&id)store.select(id)},{immediate:true})
function changeStation(event:Event){const id=(event.target as HTMLSelectElement).value;store.select(id);void router.replace({query:{...route.query,stationId:id,alertId:undefined}})}
onMounted(store.start);onBeforeUnmount(store.stop)
</script>
<template><div class="app-shell"><aside class="app-rail"><RouterLink to="/overview" class="brand" aria-label="AirTrace 首页"><span class="brand-mark"><Activity :size="25"/></span><span><strong>AirTrace</strong><small>环境智能监控</small></span></RouterLink>
<div class="rail-label">工作空间</div>
<nav class="workspace-nav" aria-label="工作空间" :style="{'--workspace-index':activeWorkspace}">
  <span v-show="activeWorkspace>=0" class="workspace-indicator" aria-hidden="true"></span>
  <RouterLink v-for="item in workspaces" :key="item.path" :to="{path:item.path,query:{stationId:store.selectedId}}"
    :aria-label="item.label">
    <component :is="item.icon" :size="19" aria-hidden="true"/><span>{{item.label}}</span><small>{{item.number}}</small>
  </RouterLink>
</nav>
<div class="rail-bottom"><span class="environment-label"><i></i> 本地演示环境</span><p>数据接入 · 规则治理<br>历史回放 · 人工闭环</p><div class="rail-divider"></div><small>模型接入 <b>预留</b></small><small>回测评估 <b>未开展</b></small><button class="text-button" @click="systemOpen=true">查看服务状态 <ArrowUpRight :size="14"/></button><p class="copyright">AIRTRACE / B2-d</p></div></aside>
<div class="workspace"><header class="topbar"><div class="system-name">多元智能污染处理系统 <span>化工园区 / VOCs</span></div><div class="topbar-controls"><label class="station-select">当前站点<select :value="store.selectedId" aria-label="选择业务站点" @change="changeStation"><option v-if="!store.stations.length" :value="store.selectedId">{{store.selectedId}} · 等待数据</option><option v-for="s in store.stations" :key="s.stationId" :value="s.stationId">{{s.stationId}} · {{s.name}}</option></select></label><span class="live-label" :class="store.connection"><Radio :size="14"/>{{connectionText}}</span><button class="icon-button" title="刷新业务数据" aria-label="刷新业务数据" :disabled="store.loading" @click="store.refresh()"><RefreshCw :size="17" :class="{spinning:store.loading}"/></button><button class="icon-button system-toggle" aria-label="打开系统状态" aria-haspopup="dialog" :aria-expanded="systemOpen" @click="systemOpen=true"><Server :size="18"/></button></div></header>
<div class="workspace-status">
<div class="data-banner"><span>观测最后更新时间 <b>{{time(store.selected?.latestTs)}}</b></span><span>页面数据刷新 <b>{{time(store.lastRefresh,false)}}</b></span><span class="demo-label">DEMO · 历史回放非模型预测</span></div>
<div v-if="Object.keys(store.errors).length" class="global-error" role="alert"><strong>部分数据暂不可用</strong><span>{{[...new Set(Object.values(store.errors))].join('；')}}</span><small>已加载内容保留，请核对观测时间。</small></div>
<div v-if="store.connection==='reconnecting'" class="connection-warning">实时连接中断，正在自动重连。连接恢复后会重新查询数据；断线期间的事件不补发。</div>
<div v-if="store.curveNotice[store.selectedId]" class="connection-warning">{{store.curveNotice[store.selectedId]}}</div></div>
<main id="main-content">
  <WorkspaceContent/>
</main>
</div><SystemDrawer :open="systemOpen" @close="systemOpen=false"/></div></template>

<style scoped>
.workspace-nav {
  --workspace-row-height: 46px;
  --workspace-row-gap: 7px;
  position: relative;
  gap: var(--workspace-row-gap);
}
.workspace-indicator {
  position: absolute;
  inset: 0 0 auto;
  height: var(--workspace-row-height);
  border: 1px solid #22495b;
  border-radius: 6px;
  background: #152c3e;
  transform: translateY(calc(var(--workspace-index) * (var(--workspace-row-height) + var(--workspace-row-gap))));
  transition: transform 290ms cubic-bezier(.22, .75, .25, 1);
  pointer-events: none;
}
.workspace-nav a {
  position: relative;
  height: var(--workspace-row-height);
  transition: color 170ms ease, background-color 170ms ease;
}
.workspace-nav a.router-link-active,
.workspace-nav a.router-link-active:hover {
  border-color: transparent;
  background: transparent;
}
.workspace-nav a small { transition: color 170ms ease; }
.system-toggle {
  transition: background-color 180ms ease, border-color 180ms ease, color 180ms ease;
}
.system-toggle[aria-expanded=true] {
  background: #183649;
  border-color: #396e83;
  color: #bcecf2;
}
@media (prefers-reduced-motion: reduce) {
  .system-toggle,
  .workspace-indicator,
  .workspace-nav a,
  .workspace-nav a small { transition: none; }
}
.workspace:has(> #main-content > .workspace-view--overview) {
  --overview-status-height: 34px;
  display: grid;
  grid-template: "header" auto "scene" minmax(0, 1fr) / minmax(0, 1fr);
  height: 100dvh;
  overflow: hidden;
  isolation: isolate;
}
.workspace:has(> #main-content > .workspace-view--overview) .topbar { grid-area: header; z-index: 3; }
#main-content:has(> .workspace-view--overview) { grid-area: scene; min-width: 0; min-height: 0; }
.workspace:has(> #main-content > .workspace-view--overview) .workspace-status {
  grid-area: scene;
  align-self: start;
  z-index: 2;
  pointer-events: none;
}
.workspace:has(> #main-content > .workspace-view--overview) .data-banner {
  height: var(--overview-status-height);
  background: linear-gradient(180deg, rgb(8 17 28 / 96%), rgb(8 17 28 / 66%));
}
.workspace:has(> #main-content > .workspace-view--overview) :is(.data-banner,.global-error,.connection-warning) {
  pointer-events: auto;
}
@media (max-width: 700px) {
  .workspace:has(> #main-content > .workspace-view--overview) { --overview-status-height: 40px; }
}
</style>
