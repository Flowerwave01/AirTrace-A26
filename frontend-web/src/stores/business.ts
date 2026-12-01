import {defineStore} from 'pinia'
import {computed,ref,shallowRef} from 'vue'
import {api} from '../api/business'
import {API_BASE,aborted,errorText} from '../api/client'
import type {Alert,Monitoring,Overview,Quality,Replay,Series,Station,SystemStatus} from '../types/api'

export const useBusiness=defineStore('business',()=>{
 const stations=ref<Station[]>([]),selectedId=ref('A01'),overview=ref<Overview|null>(null),alerts=ref<Alert[]>([])
 const system=ref<SystemStatus|null>(null),monitoring=ref<Monitoring|null>(null),quality=ref<Quality|null>(null),series=ref<Series|null>(null)
 function restoreReplays():Record<string,Replay>{try{const parsed=JSON.parse(sessionStorage.getItem('airtrace.replay.v1')||'{}');return Object.fromEntries(Object.entries(parsed).filter(([id,value])=>{const v=value as Replay;return id===v.stationId&&v.semantics?.mode==='HISTORY_REPLAY'&&v.semantics.trained===false&&Array.isArray(v.points)&&v.points.length===24&&v.points.every(p=>Number.isFinite(p.p50)&&p.p10===p.p50&&p.p90===p.p50)})) as Record<string,Replay>}catch{return {}}}
 const replays=shallowRef<Record<string,Replay>>(restoreReplays()),loading=ref(false),stationLoading=ref(false),lastRefresh=ref<string|null>(null)
 function saveReplay(value:Replay){replays.value={...replays.value,[value.stationId]:value};try{sessionStorage.setItem('airtrace.replay.v1',JSON.stringify(replays.value))}catch{/* session cache is optional; API remains the source of all values */}}
 const errors=ref<Record<string,string>>({}),connection=ref<'connecting'|'connected'|'reconnecting'|'closed'>('closed'),replayBusy=ref(false)
 const revision=ref(0),eventTime=ref<string|null>(null),curveNotice=ref<Record<string,string>>({})
 const selected=computed(()=>stations.value.find(s=>s.stationId===selectedId.value))
 const replay=computed(()=>replays.value[selectedId.value]||null)
 let source:EventSource|null=null,timer:ReturnType<typeof setTimeout>|null=null,reconnectTimer:ReturnType<typeof setTimeout>|null=null,baseController:AbortController|null=null,stationController:AbortController|null=null
 let baseEpoch=0,stationEpoch=0,lastSystem=0,started=false,everConnected=false
 const groups=['stations','overview','alerts','monitoring','system'] as const
 async function refresh(){
  const epoch=++baseEpoch;baseController?.abort();baseController=new AbortController();const signal=baseController.signal;loading.value=true
  const getSystem=!system.value||Date.now()-lastSystem>30000
  const result=await Promise.allSettled([api.stations(signal),api.overview(signal),api.alerts(undefined,signal),api.monitoring(signal),getSystem?api.status(signal):Promise.resolve(system.value!)])
  if(epoch!==baseEpoch)return
  result.forEach((r,i)=>{const key=groups[i]!;if(r.status==='rejected'){if(!aborted(r.reason))errors.value[key]=errorText(r.reason);return}delete errors.value[key]
   switch(i){case 0:stations.value=r.value as Station[];break;case 1:overview.value=r.value as Overview;break;case 2:alerts.value=r.value as Alert[];break;case 3:monitoring.value=r.value as Monitoring;break;case 4:system.value=r.value as SystemStatus;if(getSystem)lastSystem=Date.now();break}
  })
  if(result[0]?.status==='fulfilled')lastRefresh.value=new Date().toISOString()
  loading.value=false;revision.value++;await refreshStation()
 }
 async function refreshStation(){
  const id=selectedId.value,epoch=++stationEpoch;stationController?.abort();stationController=new AbortController();const signal=stationController.signal
  stationLoading.value=true
  const result=await Promise.allSettled([api.series(id,'rto_out_conc',undefined,undefined,signal),api.quality(id,undefined,undefined,signal)])
  if(epoch!==stationEpoch||id!==selectedId.value)return
  result.forEach((r,i)=>{const key=i?'quality':'series';if(r.status==='fulfilled'){delete errors.value[key];if(i)quality.value=r.value as Quality;else series.value=r.value as Series}else if(!aborted(r.reason))errors.value[key]=errorText(r.reason)})
  stationLoading.value=false
 }
 function select(id:string){if(id===selectedId.value)return;selectedId.value=id;series.value=null;quality.value=null;delete errors.value.series;delete errors.value.quality;void refreshStation()}
 function schedule(){if(timer)return;timer=setTimeout(()=>{timer=null;void refresh()},900)}
 function connectStream(){if(reconnectTimer)clearTimeout(reconnectTimer);reconnectTimer=null;source?.close();source=new EventSource(API_BASE+'/stream');const current=source
  source.onopen=()=>{if(source!==current)return;connection.value='connected';if(everConnected)schedule();everConnected=true}
  source.onerror=()=>{if(source!==current)return;current.close();source=null;connection.value='reconnecting';if(started&&navigator.onLine&&!reconnectTimer)reconnectTimer=setTimeout(()=>{reconnectTimer=null;if(started)connectStream()},3000)}
  for(const name of ['stream.ready','sensor.reading','forecast.updated','alert.created','alert.updated','data.quality'])source.addEventListener(name,event=>{
   if(name==='stream.ready')return
   eventTime.value=new Date().toISOString()
   if(name==='forecast.updated'){try{const value=JSON.parse((event as MessageEvent).data) as Replay;if(value.stationId&&Array.isArray(value.points)&&value.semantics){if(value.semantics.mode==='HISTORY_REPLAY'){saveReplay(value);delete curveNotice.value[value.stationId]}else curveNotice.value[value.stationId]='收到末值降级占位曲线，未作为历史回放片段展示；已有回放保留原展示时间。'}}catch{/* malformed event never substitutes invented data */}}
   schedule()
  })
 }
 function offline(){if(reconnectTimer)clearTimeout(reconnectTimer);reconnectTimer=null;source?.close();source=null;connection.value='reconnecting'}
 function online(){if(started&&!source){connection.value='reconnecting';connectStream()}}
 function start(){if(started)return;started=true;void refresh();window.addEventListener('offline',offline);window.addEventListener('online',online);if(navigator.onLine){connection.value='connecting';connectStream()}else offline()}
 function stop(){started=false;window.removeEventListener('offline',offline);window.removeEventListener('online',online);if(reconnectTimer)clearTimeout(reconnectTimer);reconnectTimer=null;source?.close();source=null;connection.value='closed';if(timer)clearTimeout(timer);timer=null;baseEpoch++;stationEpoch++;baseController?.abort();stationController?.abort()}
 async function runReplay(scenario:string){if(replayBusy.value)return;const id=selectedId.value;replayBusy.value=true
  try{const result=await api.replay(id,scenario);saveReplay(result);await refresh();return result}finally{replayBusy.value=false}}
 const refreshSystem=async()=>{lastSystem=0;await refresh()}
 return {stations,selectedId,selected,overview,alerts,system,monitoring,quality,series,replay,replays,loading,stationLoading,lastRefresh,errors,connection,replayBusy,revision,eventTime,curveNotice,select,start,stop,refresh,refreshSystem,refreshStation,runReplay}
})
