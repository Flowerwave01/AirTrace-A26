<script setup lang="ts">
import {ref,onMounted,onBeforeUnmount,watch} from 'vue'
import {MapPin,RotateCcw,RefreshCw,ScanLine,Layers,Orbit,Eye,Map,Factory,Cylinder,ChevronRight} from 'lucide-vue-next'
import {stationSceneMapping} from '../scene/stationSceneMapping';import type {Station,Alert} from '../types/api'
const props=defineProps<{stations:Station[];selectedId:string;alerts:Alert[];toolbarDocked:boolean}>()
const emit=defineEmits<{select:[id:string];refresh:[]}>()
const root=ref<HTMLElement>(),ready=ref(false),error=ref(''),orbit=ref(false),roads=ref(true),risk=ref(true),labels=ref<{id:string;x:number;y:number;visible:boolean}[]>([])
const observationOpen=ref(false)
const observationToggle=ref<HTMLButtonElement>()
let manager:ReturnType<typeof import('../scene/parkScene.js')['createParkScene']>|null=null,disposed=false
const motion=matchMedia('(prefers-reduced-motion: reduce)')
function updateRisk(){manager?.setRisk(props.alerts.filter(a=>a.status!=='CLOSED').map(a=>a.stationId),risk.value)}
function onMotion(){manager?.setReducedMotion(motion.matches)}
onMounted(async()=>{try{const {createParkScene}=await import('../scene/parkScene.js');if(disposed)return
 manager=createParkScene(root.value!,{anchors:Object.entries(stationSceneMapping).map(([stationId,a])=>({stationId,position:a.position,name:a.anchorName})),stationIds:props.stations.map(s=>s.stationId),reducedMotion:motion.matches,
 onSelect:(id:string)=>emit('select',id),onLabels:(next:typeof labels.value)=>{if(!disposed)labels.value=next},onOrbit:(on:boolean)=>{orbit.value=on},onReady:()=>{ready.value=true},onError:(message:string)=>{error.value=message}})
 manager.select(props.selectedId,false);updateRisk();motion.addEventListener('change',onMotion)
 }catch(e){error.value='3D场景暂不可用。可继续通过站点列表查看业务数据。'+(e instanceof Error?' '+e.message:'')}})
watch(()=>props.selectedId,id=>manager?.select(id));watch(()=>props.alerts,updateRisk,{deep:true});watch(()=>props.stations,()=>manager?.setStations(props.stations.map(s=>s.stationId)))
onBeforeUnmount(()=>{disposed=true;motion.removeEventListener('change',onMotion);manager?.dispose();manager=null;labels.value=[]})
function previewObservation(event:PointerEvent,open:boolean){
  if(event.pointerType!=='touch')observationOpen.value=open
}
function leaveObservation(event:FocusEvent){
  if(event.relatedTarget instanceof Node&&(event.currentTarget as HTMLElement).contains(event.relatedTarget))return
  observationOpen.value=false
}
function dismissObservation(event?:KeyboardEvent){
  if(!observationOpen.value)return
  event?.stopPropagation()
  observationOpen.value=false
  observationToggle.value?.focus()
}
function view(name:string){
  manager?.setView(name)
  dismissObservation()
}
</script>
<template><div class="scene-wrapper"><div ref="root" class="scene-canvas" aria-label="园区三维空间示意场景"></div><div v-if="!ready&&!error" class="scene-loading"><span class="loader"></span>正在加载园区几何与材质…</div><div v-if="error" class="scene-error" role="status">{{error}}</div>
<div class="scene-title"><span class="eyebrow">PARK SPATIAL VIEW</span><strong>园区空间态势</strong><small>站点空间位置为示意</small></div>
<template v-for="label in labels" :key="label.id"><button v-if="label.visible" class="scene-marker" :class="{selected:label.id===selectedId,alarm:alerts.some(a=>a.stationId===label.id&&a.status!=='CLOSED')}" :style="{left:label.x+'px',top:label.y+'px'}" :aria-label="'选择场景站点'+label.id" @click="emit('select',label.id)"><MapPin :size="14"/>{{label.id}}<span v-if="label.id===selectedId">已选中</span></button></template>
<div v-if="!stationSceneMapping[selectedId]" class="scene-unmapped">{{selectedId}} 未配置场景位置 · 业务数据仍可查看</div>
<div class="scene-toolbar" :class="{'is-docked':toolbarDocked}" role="group" aria-label="园区场景工具">
  <div class="scene-tool-slot observation-slot"
    @pointerenter="previewObservation($event,true)" @pointerleave="previewObservation($event,false)"
    @focusout="leaveObservation" @keydown.esc="dismissObservation">
    <button ref="observationToggle" type="button" class="scene-tool"
      aria-controls="scene-observation-views" :aria-expanded="observationOpen" @click="observationOpen=!observationOpen">
      <Eye :size="14" aria-hidden="true"/>模拟观测<ChevronRight class="observation-chevron" :size="12" aria-hidden="true"/>
    </button>
    <Transition name="observation-flyout">
      <div v-show="observationOpen" class="observation-bridge" :inert="!observationOpen">
        <div id="scene-observation-views" class="observation-views" role="group" aria-label="模拟观测视角">
          <button type="button" class="scene-tool" @click="view('overview')"><Map :size="14" aria-hidden="true"/>园区总览</button>
          <button type="button" class="scene-tool" @click="view('core')"><Factory :size="14" aria-hidden="true"/>装置近景</button>
          <button type="button" class="scene-tool" @click="view('tanks')"><Cylinder :size="14" aria-hidden="true"/>储罐细节</button>
          <button type="button" class="scene-tool" @click="view('overview')"><RotateCcw :size="14" aria-hidden="true"/>复位视角</button>
        </div>
      </div>
    </Transition>
  </div>
  <div class="scene-tool-slot">
    <button type="button" class="scene-tool" :aria-pressed="risk" title="基于已加载的真实活动告警；非固定风险演示" @click="risk=!risk;updateRisk()">
      <ScanLine :size="14" aria-hidden="true"/>风险区域
    </button>
  </div>
  <div class="scene-tool-slot">
    <button type="button" class="scene-tool" :aria-pressed="roads" title="装饰道路图层，非真实车流或污染流量" @click="roads=!roads;manager?.setRoads(roads)">
      <Layers :size="14" aria-hidden="true"/>道路图层
    </button>
  </div>
  <div class="scene-tool-slot">
    <button type="button" class="scene-tool" :aria-pressed="orbit" @click="manager?.setOrbit(!orbit)">
      <Orbit :size="14" aria-hidden="true"/>{{orbit?'暂停环绕':'环绕视角'}}
    </button>
  </div>
  <div class="scene-tool-slot">
    <button type="button" class="scene-tool" @click="emit('refresh')"><RefreshCw :size="14" aria-hidden="true"/>刷新数据</button>
  </div>
</div>
<div class="scene-attribution">© OpenStreetMap contributors · 复用园区几何 / 业务站点示意映射</div></div></template>

<style scoped>
.scene-toolbar {
  --tool-width: 98px;
  --tool-step-x: calc(var(--tool-width) + var(--scene-tool-gap));
  --tool-step-y: calc(var(--scene-tool-height) + var(--scene-tool-gap));
  --toolbar-transition: 390ms cubic-bezier(.22, .75, .25, 1);
  position: absolute;
  top: var(--scene-toolbar-top);
  left: var(--scene-gutter);
  z-index: 5;
  box-sizing: border-box;
  width: calc(var(--tool-width) + 2 * var(--scene-tool-pad) + 2px);
  height: calc(5 * var(--scene-tool-height) + 4 * var(--scene-tool-gap) + 2 * var(--scene-tool-pad) + 2px);
  transition: transform var(--toolbar-transition), width var(--toolbar-transition), height var(--toolbar-transition);
}
.scene-toolbar.is-docked {
  width: calc(2 * var(--tool-width) + var(--scene-tool-gap) + 2 * var(--scene-tool-pad) + 2px);
  height: var(--scene-toolbar-docked-height);
  transform: translateY(var(--scene-toolbar-shift));
}
.scene-toolbar,
.observation-views {
  border: 1px solid var(--glass-edge);
  border-radius: 9px;
  background: var(--glass-surface);
  box-shadow: var(--glass-sheen), 0 6px 18px rgb(0 0 0 / 20%);
  backdrop-filter: blur(12px);
}
.scene-tool-slot {
  position: absolute;
  left: var(--scene-tool-pad);
  top: var(--scene-tool-pad);
  width: var(--tool-width);
  transform: translate(var(--slot-x, 0px), var(--slot-y, 0px));
  transition: transform var(--toolbar-transition), width var(--toolbar-transition);
}
.scene-tool-slot:nth-child(2) { --slot-y: var(--tool-step-y); }
.scene-tool-slot:nth-child(3) { --slot-y: calc(2 * var(--tool-step-y)); }
.scene-tool-slot:nth-child(4) { --slot-y: calc(3 * var(--tool-step-y)); }
.scene-tool-slot:nth-child(5) { --slot-y: calc(4 * var(--tool-step-y)); }
.is-docked .scene-tool-slot:nth-child(2) { --slot-x: var(--tool-step-x); --slot-y: 0px; }
.is-docked .scene-tool-slot:nth-child(3) { --slot-y: var(--tool-step-y); }
.is-docked .scene-tool-slot:nth-child(4) { --slot-x: var(--tool-step-x); --slot-y: var(--tool-step-y); }
.is-docked .scene-tool-slot:nth-child(5) { --slot-y: calc(2 * var(--tool-step-y)); width: calc(var(--tool-width) + var(--tool-step-x)); }
.scene-tool {
  display: flex;
  align-items: center;
  gap: 6px;
  width: 100%;
  height: var(--scene-tool-height);
  padding: 0 7px;
  color: #d6e6f2;
  border: 1px solid transparent;
  border-radius: 5px;
  background: transparent;
  font-size: 11px;
  white-space: nowrap;
}
.scene-tool svg { flex-shrink: 0; }
.scene-tool:hover,
.scene-tool[aria-pressed=true],
.scene-tool[aria-expanded=true] {
  color: #e2fbff;
  border-color: var(--glass-edge);
  background: var(--glass-pressed);
}
.scene-tool:focus-visible { outline: 2px solid #83e5ec; outline-offset: -2px; }
.observation-slot { z-index: 1; }
.observation-chevron { margin-left: auto; opacity: .72; }
.observation-bridge {
  position: absolute;
  left: 100%;
  top: -4px;
  padding-left: 6px;
}
.observation-views {
  display: grid;
  gap: 3px;
  width: 114px;
  padding: 4px;
}
.observation-flyout-enter-active,
.observation-flyout-leave-active { transition: opacity 140ms ease; }
.observation-flyout-enter-from,
.observation-flyout-leave-to { opacity: 0; }
@media (prefers-reduced-motion: reduce) {
  .scene-toolbar,
  .scene-tool-slot,
  .observation-flyout-enter-active,
  .observation-flyout-leave-active { transition: none; }
}
</style>
