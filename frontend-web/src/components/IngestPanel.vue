<script setup lang="ts">
import {ref,watch,onMounted} from 'vue';import {Upload,FileJson,FileSpreadsheet,Search} from 'lucide-vue-next';import {useBusiness} from '../stores/business';import {api} from '../api/business';import {errorText} from '../api/client';import type {Batch,IngestResult,SourceRow} from '../types/api';import {time} from '../utils/format'
const store=useBusiness(),mode=ref<'csv'|'excel'|'json'>('csv'),sourceId=ref(''),group=ref('GENERAL'),encoding=ref('UTF-8'),file=ref<File|null>(null),busy=ref(false),error=ref(''),result=ref<IngestResult|null>(null),batch=ref<Batch|null>(null),rows=ref<SourceRow[]>([]),batchId=ref(''),json=ref(''),capabilities=ref<Record<string,unknown>|null>(null),inspectBusy=ref(false)
function example(){json.value=JSON.stringify({stationId:store.selectedId,source:'JSON_STREAM',sourceId:'json-demo-gas',sourceGroup:'GAS',readings:[{timestamp:new Date().toISOString(),rto_out_conc:46}]},null,2)}
watch(()=>store.selectedId,()=>{result.value=null;batch.value=null;rows.value=[];example()},{immediate:true})
watch(mode,()=>{file.value=null;error.value=''})
onMounted(async()=>{try{capabilities.value=await api.capabilities()}catch(e){error.value=errorText(e)}})
async function submit(){if(busy.value)return;error.value='';result.value=null;busy.value=true;const submittedStation=store.selectedId;try{let next:IngestResult
 if(mode.value!=='json'){
   const excel=mode.value==='excel'
   const format=excel?'Excel':'CSV'
   if(!file.value)throw Error(`请先选择${format}文件。`)
   const allowed=excel?/\.xlsx?$/i:/\.csv$/i
   if(!allowed.test(file.value.name))throw Error(excel?'请选择 .xlsx 或 .xls 工作簿。':'请选择 .csv 文件。')
   const maxMb=excel?10:50
   if(file.value.size>maxMb*1024*1024)throw Error(`文件超过 ${maxMb} MB 限制。`)
   const body=new FormData()
   body.set('file',file.value)
   body.set('stationId',submittedStation)
   body.set('sourceId',sourceId.value.trim())
   body.set('sourceGroup',group.value)
   if(!excel)body.set('encoding',encoding.value)
   next=await api.upload(body)
 }
 else{let body:Record<string,unknown>;try{body=JSON.parse(json.value)}catch{throw Error('JSON格式不正确，请检查引号、逗号和括号。')}if(!body||typeof body!=='object'||Array.isArray(body))throw Error('JSON报文必须是包含stationId和readings的对象。');if(body.stationId!==store.selectedId)throw Error('JSON中的stationId必须与当前选中站点一致。');next=await api.ingest(body)}
 if(submittedStation!==store.selectedId){error.value=`${submittedStation}已完成接入，批次${next.batchId}；当前站点已切换，可用批次ID查询结果。`;await store.refresh();return}result.value=next;batchId.value=next.batchId;await inspect();await store.refresh()
 }catch(e){error.value=errorText(e)}finally{busy.value=false}}
async function inspect(){if(!batchId.value.trim()||inspectBusy.value)return;inspectBusy.value=true;error.value='';batch.value=null;rows.value=[];try{const [b,r]=await Promise.all([api.batch(batchId.value.trim()),api.rows(batchId.value.trim())]);batch.value=b;rows.value=r}catch(e){error.value=errorText(e)}finally{inspectBusy.value=false}}
</script>
<template><section class="panel"><header class="panel-heading"><div><span class="eyebrow">STANDARDIZED INGESTION</span><h2>数据接入</h2></div></header><p class="muted">当前站点 <b>{{store.selectedId}}</b> · 原始记录保留，缺失值留空。</p>
<div class="segmented">
  <button :class="{active:mode==='csv'}" @click="mode='csv'"><Upload :size="15"/>CSV历史导入</button>
  <button :class="{active:mode==='excel'}" @click="mode='excel'"><FileSpreadsheet :size="15"/>Excel历史导入</button>
  <button :class="{active:mode==='json'}" @click="mode='json'"><FileJson :size="15"/>JSON实时接入</button>
</div>
<form @submit.prevent="submit"><template v-if="mode!=='json'">
  <div class="form-grid">
    <label>来源标识<input v-model="sourceId" required pattern="[A-Za-z0-9_\-]{1,64}" maxlength="64" placeholder="如 weather-A01"></label>
    <label>来源分组<select v-model="group"><option value="GENERAL">GENERAL · 综合</option><option value="GAS">GAS · 浓度</option><option value="EQUIPMENT">EQUIPMENT · 设备</option><option value="WEATHER">WEATHER · 气象</option></select></label>
    <label v-if="mode==='csv'">文件编码<select v-model="encoding"><option>UTF-8</option><option>GB18030</option></select></label>
  </div>
  <label class="file-drop">
    <Upload :size="25"/>
    <strong>{{file?.name||(mode==='excel'?'选择 Excel 工作簿':'选择 CSV 历史文件')}}</strong>
    <small v-if="mode==='excel'">支持 .xlsx / .xls，最大 10 MB、20,000 行。导入第一张工作表，首个非空行需有时间列和字段表头。</small>
    <small v-else>最大 50 MB、100,000 行。需 timestamp 列和标准字段，支持部分来源字段、单位和别名。</small>
    <input :key="mode" type="file" :accept="mode==='excel'?'.xlsx,.xls':'.csv,text/csv'" :aria-label="mode==='excel'?'选择Excel文件':'选择CSV文件'" @change="file=($event.target as HTMLInputElement).files?.[0]||null">
  </label>
  <p class="microcopy">同一来源标识的分组需保持一致。历史文件导入不会自动开启实时监控。</p>
</template>
<template v-else><label>JSON报文<textarea v-model="json" class="json-editor" spellcheck="false" aria-label="JSON接入报文"></textarea></label><button class="text-button" type="button" @click="example">恢复本站最小示例</button><div class="info-box">提交是明确的数据写入操作。新鲜JSON浓度首次接入可能自动开启站点监控，并参与当前浓度规则检查；示例值仅用于demo。</div></template>
<div class="form-footer"><span class="microcopy">{{capabilities?.[mode]==='IMPLEMENTED'?'后端已支持当前接入方式':'当前接入能力待确认'}}</span><button class="button primary" type="submit" :disabled="busy">{{busy?'正在提交…':mode==='excel'?'上传并融合Excel':mode==='csv'?'上传并融合CSV':'提交JSON接入'}}</button></div></form><p v-if="error" class="error-box" role="alert">{{error}}</p>
<div v-if="result" class="ingest-result" role="status"><h3>批次已返回 <span>{{result.batchId}}</span></h3><div class="metric-strip"><span>接收 <b>{{result.received}}</b></span><span>接受 <b>{{result.accepted}}</b></span><span>拒收 <b>{{result.rejected}}</b></span><span>隔离 <b>{{result.quarantined}}</b></span><span>重复 <b>{{result.duplicated}}</b></span><span>未对齐 <b>{{result.unaligned}}</b></span><span>重建桶 <b>{{result.fusedBuckets}}</b></span></div><p class="microcopy">重复是接受行的子集；重建桶数不表示新增数或完整桶数。</p></div>
</section><section class="panel"><header class="panel-heading"><h2>接入批次与原始记录</h2><span class="microcopy">原始记录最多加载200条</span></header><form class="query-bar" @submit.prevent="inspect"><label>批次ID<input v-model="batchId" placeholder="B-…" aria-label="查询接入批次ID"></label><button class="button" :disabled="inspectBusy"><Search :size="15"/>{{inspectBusy?'查询中…':'查询批次'}}</button></form>
<template v-if="batch"><p class="muted">{{batch.stationId}} / {{batch.sourceId}} · {{batch.status}} · 问题摘要最多100条</p><div v-if="batch.issues.length" class="table-scroll"><table><thead><tr><th>行号</th><th>字段</th><th>类型</th><th>问题说明</th></tr></thead><tbody><tr v-for="(issue,i) in batch.issues" :key="i"><td>{{issue.rowIndex}}</td><td>{{issue.field}}</td><td>{{issue.type}}</td><td>{{issue.reason}}</td></tr></tbody></table></div><p v-else class="info-box">此批次摘要未记录问题。</p><div class="table-scroll"><table><thead><tr><th>行号 / 来源</th><th>原始采样时间</th><th>15分钟参考时间</th><th>记录状态</th><th>原始内容</th></tr></thead><tbody><tr v-for="row in rows" :key="row.id"><td>{{row.rowIndex}} / {{row.sourceId}}</td><td>{{time(row.eventTs)}}</td><td>{{time(row.referenceTs)}}</td><td>{{row.status}}<small>{{row.current?'当前有效版本':'保留证据版本'}}</small></td><td><details><summary>查看原始报文</summary><pre>{{row.rawPayload}}</pre></details></td></tr></tbody></table></div><p class="microcopy">已加载{{rows.length}}条，不代表批次全部原始记录。坏时间无法归属历史质量窗口，可在此查看。</p></template></section></template>
