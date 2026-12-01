<script setup lang="ts">
import {computed,onBeforeUnmount,onMounted,ref,watch} from 'vue'
import {api} from '../api/business'
import {aborted,errorText} from '../api/client'
import {useBusiness} from '../stores/business'
import type {LiveConcentration} from '../types/api'
import {number,time} from '../utils/format'
import TrendChart from './TrendChart.vue'

const store=useBusiness()
const data=ref<LiveConcentration|null>(null)
const loading=ref(false)
const error=ref('')
const now=ref(Date.now())
let controller:AbortController|undefined
let timer:ReturnType<typeof setInterval>|undefined

const chartData=computed<LiveConcentration>(()=>data.value??{
  stationId:store.selectedId,
  from:new Date(now.value-30*60_000).toISOString(),
  to:new Date(now.value).toISOString(),
  points:[]
})
const latest=computed(()=>chartData.value.points[chartData.value.points.length-1])

async function refresh(){
  const station=store.selectedId
  controller?.abort()
  const request=new AbortController()
  controller=request
  now.value=Date.now()
  loading.value=true
  try{
    const result=await api.liveConcentration(station,request.signal)
    if(controller===request){
      data.value=result
      error.value=''
    }
  }catch(e){
    if(controller===request&&!aborted(e))error.value=errorText(e)
  }finally{
    if(controller===request)loading.value=false
  }
}

watch(()=>[store.selectedId,store.revision] as const,([station],previous)=>{
  if(station!==previous?.[0]){
    data.value=null
    error.value=''
  }
  void refresh()
},{immediate:true})
onMounted(()=>{timer=setInterval(()=>void refresh(),30_000)})
onBeforeUnmount(()=>{controller?.abort();controller=undefined;if(timer)clearInterval(timer)})
</script>

<template>
  <section class="panel live-concentration">
    <header class="panel-heading">
      <div>
        <h2>实时浓度 <span class="muted">{{store.selectedId}}</span></h2>
        <small>RTO 出口浓度 · 最近 30 分钟 · 北京时间</small>
      </div>
      <div v-if="latest" class="live-latest">
        <strong>{{number(latest.value,2)}} <small>mg/m³</small></strong>
        <small>最后采样 {{time(latest.ts,false)}}</small>
      </div>
    </header>
    <TrendChart :live="chartData" :zoom="false"/>
    <p v-if="error" class="microcopy" role="alert">实时浓度刷新失败。{{error}}</p>
    <p v-else class="microcopy">{{latest?'使用原始采样时间。接到新读数时自动更新。':loading&&!data?'正在读取最近观测…':'近 30 分钟暂无有效浓度，等待数据上报。'}}</p>
  </section>
</template>

<style scoped>
.live-concentration { margin-bottom: 14px; }
.live-concentration .trend-chart { height: 230px; }
.live-concentration .microcopy { margin: 4px 0 0; }
.live-latest { display: flex; flex-direction: column; text-align: right; gap: 4px; }
.live-latest strong { color: var(--cyan); font-size: 20px; }
.live-latest small { font-weight: 400; }
@media (max-width: 700px) {
  .live-concentration .trend-chart { height: 200px; }
}
</style>
