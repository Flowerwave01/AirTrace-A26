<script setup lang="ts">
import {onMounted,onBeforeUnmount,watch,ref} from 'vue'
import * as echarts from 'echarts/core'
import {LineChart} from 'echarts/charts'
import {GridComponent,TooltipComponent,LegendComponent,DataZoomComponent,MarkLineComponent} from 'echarts/components'
import {CanvasRenderer} from 'echarts/renderers'
import type {Series,Replay,LiveConcentration} from '../types/api'
echarts.use([LineChart,GridComponent,TooltipComponent,LegendComponent,DataZoomComponent,MarkLineComponent,CanvasRenderer])
const props=withDefaults(defineProps<{history?:Series|null;replay?:Replay|null;live?:LiveConcentration;threshold?:number|null;unit?:string;zoom?:boolean}>(),{unit:'mg/m³',zoom:true})
const root=ref<HTMLElement>();let chart:echarts.ECharts|undefined,observer:ResizeObserver|undefined
const liveTime=new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',hour:'2-digit',minute:'2-digit',hourCycle:'h23'})
function draw(){if(!chart)return;const threshold=props.threshold??props.replay?.summary.threshold;const traces=[]
 const live=props.live
 if(live)traces.push({name:'实时浓度',type:'line',showSymbol:live.points.length<=30,symbolSize:6,connectNulls:false,
  lineStyle:{width:2,color:'#57C8DC'},itemStyle:{color:'#57C8DC'},data:live.points.map(p=>[p.ts,p.value])})
 if(props.history?.points.length)traces.push({name:'历史实测',type:'line',showSymbol:props.history.points.length===1,connectNulls:false,smooth:false,lineStyle:{width:2,color:'#57C8DC'},itemStyle:{color:'#57C8DC'},data:props.history.points.map(p=>[p.ts,p.value]),areaStyle:{color:'rgba(87,200,220,.07)'},...(threshold!=null?{markLine:{symbol:'none',silent:true,lineStyle:{color:'#E8B45A',type:'dashed'},label:{position:'insideEndTop',color:'#E8B45A',formatter:`演示阈值 ${threshold}`},data:[{yAxis:threshold}]}}:{})})
 if(props.replay?.points.length)traces.push({name:'历史回放演示（非模型预测）',type:'line',showSymbol:false,connectNulls:false,lineStyle:{color:'#E8B45A',width:2,type:'dashed'},itemStyle:{color:'#E8B45A'},data:props.replay.points.map(p=>[p.ts,p.p50]),...(!props.history?.points.length&&threshold!=null?{markLine:{symbol:'none',silent:true,lineStyle:{color:'#E8B45A',type:'dashed'},label:{position:'insideEndTop',color:'#E8B45A',formatter:`演示阈值 ${threshold}`},data:[{yAxis:threshold}]}}:{})})
 chart.setOption({
  animation:!live&&!matchMedia('(prefers-reduced-motion: reduce)').matches,
  backgroundColor:'transparent',color:['#57C8DC','#E8B45A'],textStyle:{color:'#8EA0B5',fontFamily:'system-ui'},
  grid:{top:live?29:44,left:60,right:24,bottom:props.zoom?66:32},
  legend:{show:!live,top:0,right:8,textStyle:{color:'#8EA0B5',fontSize:11}},
  tooltip:{trigger:'axis',backgroundColor:'#111C2B',borderColor:'#25364A',textStyle:{color:'#E6EDF5'},axisPointer:{type:'line'}},
  xAxis:{type:'time',boundaryGap:false,axisLine:{lineStyle:{color:'#25364A'}},
   axisLabel:{color:'#8EA0B5',hideOverlap:true,...(live?{formatter:(value:number)=>liveTime.format(value)}:{})},
   splitLine:{show:false},...(live?{min:Date.parse(live.from),max:Date.parse(live.to)}:{})},
  yAxis:{type:'value',name:props.unit,nameTextStyle:{color:'#8EA0B5'},scale:!live,
   axisLabel:{color:'#8EA0B5'},splitLine:{lineStyle:{color:'#202F40'}},
   ...(live?{min:0,max:live.points.length?undefined:100}:{})},
  dataZoom:props.zoom?[{type:'inside',filterMode:'none'},{type:'slider',height:14,bottom:10,borderColor:'#25364A',textStyle:{color:'#8EA0B5'},fillerColor:'rgba(87,200,220,.12)',handleStyle:{color:'#57C8DC'}}]:[],
  series:traces
 },true)
}
onMounted(()=>{
 const element=root.value!
 const resize=()=>{
  if(!element.clientWidth||!element.clientHeight)return
  if(chart){chart.resize();return}
  chart=echarts.init(element,undefined,{renderer:'canvas'})
  draw()
 }
 resize()
 observer=new ResizeObserver(resize)
 observer.observe(element)
})
watch(()=>[props.history,props.replay,props.live,props.threshold,props.unit,props.zoom],draw,{deep:true})
onBeforeUnmount(()=>{observer?.disconnect();chart?.dispose();chart=undefined})
</script>
<template><div ref="root" class="trend-chart" :data-series-station="live?.stationId??history?.stationId" role="img" :aria-label="live?`实时浓度曲线，单位${unit}`:`历史实测${replay?'及历史回放演示':''}曲线，单位${unit}`"></div></template>
