<script setup lang="ts">
import {X,Server,Database,Workflow} from 'lucide-vue-next'
import {watch,nextTick,ref} from 'vue'
import {useBusiness} from '../stores/business';import StatusBadge from './StatusBadge.vue';import {time,number} from '../utils/format'
const props=defineProps<{open:boolean}>();defineEmits<{close:[]}>();const store=useBusiness();const drawer=ref<HTMLElement>();let previous:HTMLElement|null=null
watch(()=>props.open,async open=>{
  if(!open)return
  previous??=document.activeElement instanceof HTMLElement?document.activeElement:null
  void store.refreshSystem()
  await nextTick()
  if(props.open)drawer.value?.focus({preventScroll:true})
})
function restoreFocus(){
  if(props.open)return
  previous?.focus({preventScroll:true})
  previous=null
}
function trap(event:KeyboardEvent){if(event.key!=='Tab'||!drawer.value)return;const elements=drawer.value.querySelectorAll<HTMLElement>('button,a,input,select,textarea,[tabindex="0"]');const first=elements[0],last=elements[elements.length-1];if(event.shiftKey&&(document.activeElement===first||document.activeElement===drawer.value)){event.preventDefault();last?.focus()}else if(!event.shiftKey&&(document.activeElement===last||document.activeElement===drawer.value)){event.preventDefault();first?.focus()}}
</script>
<template><Teleport to="body"><Transition name="system-status" @after-leave="restoreFocus"><div v-if="open" class="modal-scrim" @click.self="$emit('close')" @keydown.esc="$emit('close')" @keydown="trap"><section ref="drawer" class="drawer system-drawer" role="dialog" aria-modal="true" aria-labelledby="system-title" tabindex="-1"><header class="panel-heading"><h2 id="system-title">系统服务状态</h2><button class="icon-button" aria-label="关闭系统状态" @click="$emit('close')"><X :size="20"/></button></header>
<p class="muted">服务连通状态与模型接入状态分别展示。</p><p v-if="store.errors.system" class="error-box">{{store.errors.system}} 以下保留上次成功查询结果，当前状态未知。</p>
<div class="service-row"><Server/><div><strong>Java 业务服务</strong><small>{{store.system?.app.version||'未获取版本'}}</small></div><StatusBadge :value="store.system?.app.status"/></div>
<div class="service-row"><Database/><div><strong>H2 数据存储</strong><small>现有业务数据库</small></div><StatusBadge :value="store.system?.database.status"/></div>
<div class="service-row"><Workflow/><div><strong>Python 曲线服务</strong><small>历史片段提取服务</small></div><StatusBadge :value="store.system?.modelService.status"/></div>
<dl class="detail-grid"><dt>当前曲线模式</dt><dd>{{store.system?.modelService.mode==='HISTORY_REPLAY'?'历史回放演示':'未获取'}}</dd><dt>模型接入</dt><dd>{{store.system?.modelService.modelIntegrationStatus==='RESERVED'?'预留 · 未训练、未加载':'未获取'}}</dd><dt>模型已加载</dt><dd>{{store.system?store.system.modelService.modelLoaded?'是':'否':'--'}}</dd><dt>回测状态</dt><dd>{{store.system?.backtest.status==='NOT_RUN'?'未开展':'未获取'}}</dd><dt>sMAPE / 事件F1</dt><dd>{{number(store.system?.backtest.smape6h)}} / {{number(store.system?.backtest.eventF1)}}</dd><dt>驱动因素 / 概率</dt><dd>未提供</dd><dt>状态查询时间</dt><dd>{{time(store.system?.time)}}</dd></dl>
<div class="info-box">Python服务在线只表示历史片段接口可用，不代表模型已加载。当前不提供预测精度、置信区间或SHAP解释。</div></section></div></Transition></Teleport></template>

<style scoped>
.modal-scrim { overflow: hidden; }
.system-status-enter-active { transition: opacity 280ms ease-out; }
.system-status-leave-active { transition: opacity 220ms ease-in; }
.system-status-enter-active .system-drawer { transition: transform 280ms cubic-bezier(.22, .75, .25, 1); }
.system-status-leave-active .system-drawer { transition: transform 220ms cubic-bezier(.4, 0, .7, .2); }
.system-status-enter-from,
.system-status-leave-to { opacity: 0; }
.system-status-enter-from .system-drawer,
.system-status-leave-to .system-drawer { transform: translateX(100%); }
@media (prefers-reduced-motion: reduce) {
  .system-status-enter-active,
  .system-status-leave-active,
  .system-status-enter-active .system-drawer,
  .system-status-leave-active .system-drawer { transition: none; }
}
</style>
