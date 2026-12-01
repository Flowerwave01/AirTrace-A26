<script setup lang="ts">
import {ref,computed,watch,onMounted,onBeforeUnmount} from 'vue';import {useRoute,useRouter} from 'vue-router';import {Search,CalendarRange,ArrowUpRight} from 'lucide-vue-next';import {api} from '../api/business';import {aborted,errorText} from '../api/client';import {useBusiness} from '../stores/business';import {nativeDate,number,time,fromShanghaiInput} from '../utils/format';import type {Series,Quality} from '../types/api';import TrendChart from '../components/TrendChart.vue';import ReplayPanel from '../components/ReplayPanel.vue';import IngestPanel from '../components/IngestPanel.vue';import TracePanel from '../components/TracePanel.vue';import EmptyState from '../components/EmptyState.vue'
const store=useBusiness(),route=useRoute(),router=useRouter();const tabs=[{id:'history',label:'历史时序'},{id:'quality',label:'数据质量'},{id:'trace',label:'来源追溯'},{id:'ingest',label:'数据接入'},{id:'replay',label:'历史回放'}]
const active=computed(()=>tabs.some(t=>t.id===route.query.tab)?String(route.query.tab):'history')
const displayedTab=ref(active.value)
const panelVisible=ref(true)
const slideOffset=ref('24px')
const tabBar=ref<HTMLElement>()
const underline=ref({left:0,width:0})
let tabResize:ResizeObserver|undefined
const isQueryTab=(id:string)=>id==='history'||id==='quality'
const queryVisible=computed(()=>isQueryTab(displayedTab.value)&&(panelVisible.value||isQueryTab(active.value)))

function alignUnderline(){
  const button=tabBar.value?.querySelector<HTMLButtonElement>('[aria-current="page"]')
  if(button)underline.value={left:button.offsetLeft,width:button.offsetWidth}
}
watch(active,next=>{
  if(next!==displayedTab.value){
    const nextIndex=tabs.findIndex(t=>t.id===next)
    const displayedIndex=tabs.findIndex(t=>t.id===displayedTab.value)
    slideOffset.value=nextIndex>displayedIndex?'24px':'-24px'
  }
  panelVisible.value=next===displayedTab.value
})
watch(active,alignUnderline,{flush:'post'})
onMounted(()=>{
  if(!tabBar.value)return
  tabResize=new ResizeObserver(alignUnderline)
  tabResize.observe(tabBar.value)
  tabBar.value.querySelectorAll('button').forEach(button=>tabResize?.observe(button))
  alignUnderline()
})
function showActiveTab(element:Element){
  // Commit the hidden state so the reused panel enters from its new starting position.
  element.getBoundingClientRect()
  const reload=isQueryTab(active.value)&&!isQueryTab(displayedTab.value)
  displayedTab.value=active.value
  panelVisible.value=true
  if(reload)void load()
}
const from=ref(nativeDate(new Date(Date.now()-95*900000))),to=ref(nativeDate(new Date())),metric=ref('rto_out_conc'),range=ref('current24'),history=ref<Series|null>(null),quality=ref<Quality|null>(null),error=ref(''),busy=ref(false),queried=ref('')
let epoch=0,controller:AbortController|null=null;let appliedFrom=from.value,appliedTo=to.value
const metrics=[['rto_out_conc','出口VOCs','mg/m³'],['rto_in_conc','入口VOCs','mg/m³'],['ambient_temp','环境温度','℃'],['ambient_humidity','环境湿度','%'],['ambient_pressure','环境气压','kPa'],['combustion_temp','燃烧温度','℃']]
const unit=computed(()=>metrics.find(m=>m[0]===(history.value?.metrics[0]||metric.value))?.[2]||'')
function tab(id:string){void router.push({query:{...route.query,tab:id,stationId:store.selectedId}})}
function preset(){if(range.value==='custom')return;const end=range.value==='latest24'&&store.selected?.latestTs?new Date(store.selected.latestTs):new Date();to.value=nativeDate(end);from.value=nativeDate(new Date(+fromShanghaiInput(to.value)-(range.value==='current6'?23:95)*900000))}
async function load(apply=false){if(!isQueryTab(displayedTab.value))return;const id=store.selectedId,token=++epoch;controller?.abort();controller=new AbortController();busy.value=true;error.value=''
 try{if(apply){const start=fromShanghaiInput(from.value),end=fromShanghaiInput(to.value);if(!Number.isFinite(+start)||!Number.isFinite(+end)||+start>+end||+end-+start>31*86400000||+start%900000||+end%900000)throw Error('时间范围须为15分钟边界、开始不晚于结束，且不超过31天。');appliedFrom=from.value;appliedTo=to.value}
 const f=fromShanghaiInput(appliedFrom).toISOString(),t=fromShanghaiInput(appliedTo).toISOString();const [s,q]=await Promise.all([api.series(id,metric.value,f,t,controller.signal),api.quality(id,f,t,controller.signal)]);if(token!==epoch)return;history.value=s;quality.value=q;queried.value=`${id} · ${time(f)} — ${time(t)}`
 }catch(e){if(token===epoch&&!aborted(e))error.value=errorText(e)}finally{if(token===epoch)busy.value=false}}
watch(()=>store.selectedId,()=>{epoch++;controller?.abort();busy.value=false;history.value=null;quality.value=null;error.value='';queried.value='';if(range.value!=='custom')preset();appliedFrom=from.value;appliedTo=to.value;void load()},{immediate:true})
watch(()=>store.revision,()=>void load())
onBeforeUnmount(()=>{tabResize?.disconnect();epoch++;controller?.abort()})
</script>
<template><section class="page analysis-page"><header class="page-heading"><div><p class="eyebrow">DATA WORKSPACE</p><h1>数据与回放分析 <span>{{store.selectedId}} · {{store.selected?.name||'等待站点信息'}}</span></h1></div><span class="semantic-pill">原始数据可追溯</span></header>
  <nav ref="tabBar" class="tab-bar" aria-label="分析功能">
    <span v-show="underline.width>0" class="analysis-tab-indicator" aria-hidden="true"
      :style="{width:underline.width+'px',transform:'translateX('+underline.left+'px)'}"></span>
    <button v-for="t in tabs" :key="t.id" type="button" :class="{active:active===t.id}"
      :aria-current="active===t.id?'page':undefined" @click="tab(t.id)">{{t.label}}</button>
  </nav>
  <div class="analysis-content" :style="{'--analysis-slide':slideOffset}">
    <Transition name="analysis-panel">
      <div v-show="queryVisible" class="analysis-query" :inert="!queryVisible">
<form class="panel query-bar" @submit.prevent="load(true)"><label>时间窗口<select v-model="range" @change="preset"><option value="current24">当前24小时</option><option value="current6">当前6小时</option><option value="latest24">最近观测24小时</option><option value="custom">自定义历史范围</option></select></label><label>开始时间<input v-model="from" type="datetime-local" step="900" required aria-label="历史开始时间" @input="range='custom'"></label><label>结束时间<input v-model="to" type="datetime-local" step="900" required aria-label="历史结束时间" @input="range='custom'"></label><label class="analysis-metric" :class="{'metric-hidden':displayedTab!=='history'}" :inert="displayedTab!=='history'">指标<select v-model="metric"><option v-for="m in metrics" :key="m[0]" :value="m[0]">{{m[1]}}</option></select></label><button class="button primary" :disabled="busy"><Search :size="15"/>{{busy?'查询中…':'应用查询'}}</button></form>
<p v-if="error" class="error-box" role="alert">{{error}}</p><p class="query-caption"><CalendarRange :size="14"/>{{queried||'等待查询'}}<span>范围真实传入后端 · 上海时间</span></p>
      </div>
    </Transition>
    <Transition name="analysis-panel" @after-leave="showActiveTab">
      <div v-show="panelVisible" class="analysis-results" :inert="!panelVisible">
<section v-if="displayedTab==='history'" class="panel"><header class="panel-heading"><h2>历史时序 <small>{{metrics.find(m=>m[0]===(history?.metrics[0]||metric))?.[1]}}</small></h2><span class="muted">已加载{{history?.points.length??0}}点 / 范围查询上限5,000点</span></header><TrendChart v-if="history?.points.length" :history="history" :unit="unit" :threshold="metric==='rto_out_conc'?store.replay?.summary.threshold:undefined"/><EmptyState v-else :title="busy?'正在查询历史数据':'该时间范围暂无观测'"/><p class="microcopy">图中时间为15分钟参考时间；空值保留断点，不填0。单独接入浓度时，其他字段未齐不表示该浓度无效。阈值仅在接口已提供时绘制。</p></section>
<template v-else-if="displayedTab==='quality'"><div class="quality-metrics"><article class="panel"><small>有效完整率</small><strong>{{number(quality?.completeness)}}<em>%</em></strong><div class="progress-track"><i :style="{width:(quality?.completeness??0)+'%'}"></i></div></article><article class="panel"><small>有效 / 应有时间点</small><strong>{{number(quality?.validCount,0)}}<em>/ {{number(quality?.expectedCount,0)}}</em></strong></article><article class="panel"><small>最大时间偏移</small><strong>{{number(quality?.maxOffsetSec)}}<em>s</em></strong></article><article class="panel"><small>最大跨源跨度</small><strong>{{number(quality?.maxSourceSkewSec)}}<em>s</em></strong></article></div>
<section class="panel"><header class="panel-heading"><h2>来源接入质量</h2><button class="text-button" @click="tab('trace')">查看字段来源 <ArrowUpRight :size="14"/></button></header><div v-if="quality?.bySource.length" class="table-scroll"><table><thead><tr><th>来源标识</th><th>分组</th><th>接收</th><th>接受</th><th>拒收</th><th>隔离</th><th>重复</th><th>未对齐</th></tr></thead><tbody><tr v-for="s in quality.bySource" :key="s.sourceId"><td>{{s.sourceId}}</td><td>{{s.sourceGroup}}</td><td>{{s.received}}</td><td>{{s.accepted}}</td><td>{{s.rejected}}</td><td>{{s.quarantined}}</td><td>{{s.duplicated}}</td><td>{{s.unaligned}}</td></tr></tbody></table></div><EmptyState v-else title="该窗口暂无可归属来源记录"/><div class="info-box">完整率按25个字段齐全且有效的原生时间点计算。来源计数包含边界±60秒；无法解析时间的记录需到对应批次查看。当前不插值，旧来源未知时不伪造偏移。</div><p class="microcopy">当前已观测{{number(quality?.observedCount,0)}}点；插补比例{{number(quality?.imputedRatio)}}%。新鲜度基于站点最近观测，非当前历史查询窗口：{{number(quality?.freshnessSec,0)}}秒。</p></section></template>
        <TracePanel v-else-if="displayedTab==='trace'"/>
        <IngestPanel v-else-if="displayedTab==='ingest'"/>
        <ReplayPanel v-else-if="displayedTab==='replay'"/>
      </div>
    </Transition>
  </div>
</section></template>

<style scoped>
.tab-bar { position: relative; }
.tab-bar button { position: relative; }
.tab-bar button.active { border-bottom-color: transparent; }
.analysis-tab-indicator {
  position: absolute;
  inset: auto auto 0 0;
  height: 2px;
  background: #57c8dc;
  transition: transform 260ms cubic-bezier(.22, .75, .25, 1), width 260ms ease;
  pointer-events: none;
}
.analysis-content {
  overflow-x: clip;
  margin-inline: -12px;
  padding-inline: 12px;
}
.analysis-metric { transition: opacity 160ms ease; }
.analysis-metric.metric-hidden { opacity: 0; pointer-events: none; }
.analysis-panel-enter-active {
  transition: opacity 210ms ease-out, transform 250ms cubic-bezier(.22, .75, .25, 1);
}
.analysis-panel-leave-active {
  transition: opacity 145ms ease-in, transform 145ms ease-in;
}
.analysis-panel-enter-from { opacity: 0; transform: translateX(var(--analysis-slide)); }
.analysis-panel-leave-to { opacity: 0; transform: translateX(calc(-1 * var(--analysis-slide))); }
@media (prefers-reduced-motion: reduce) {
  .analysis-tab-indicator,
  .analysis-metric,
  .analysis-panel-enter-active,
  .analysis-panel-leave-active { transition: none; }
}
</style>
