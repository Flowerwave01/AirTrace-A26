import {request,post,query} from './client'
import type {Station,Overview,SystemStatus,Monitoring,Quality,Series,LiveConcentration,Alert,Replay,Fusion,Batch,SourceRow,IngestResult} from '../types/api'
export const api={
 stations:(signal?:AbortSignal)=>request<Station[]>('/stations',{signal}),
 overview:(signal?:AbortSignal)=>request<Overview>('/park/overview',{signal}),
 status:(signal?:AbortSignal)=>request<SystemStatus>('/system/status',{signal}),
 monitoring:(signal?:AbortSignal)=>request<Monitoring>('/monitoring/status',{signal}),
 quality:(id:string,from?:string,to?:string,signal?:AbortSignal)=>request<Quality>('/data-quality/summary'+query({stationId:id,from,to}),{signal}),
 series:(id:string,metric='rto_out_conc',from?:string,to?:string,signal?:AbortSignal)=>request<Series>(`/stations/${encodeURIComponent(id)}/series`+query({metric,from,to}),{signal}),
 liveConcentration:(id:string,signal?:AbortSignal)=>request<LiveConcentration>(`/stations/${encodeURIComponent(id)}/live-concentration`,{signal,cache:'no-store'}),
 alerts:(status?:string,signal?:AbortSignal)=>request<Alert[]>('/alerts'+query({status,limit:'200'}),{signal}),
 replay:(id:string,scenario:string)=>request<Replay>(`/stations/${encodeURIComponent(id)}/demo/history-replay`+query({scenario})),
 fusion:(id:string,at:string,signal?:AbortSignal)=>request<Fusion>(`/stations/${encodeURIComponent(id)}/fusion`+query({at}),{signal}),
 ingest:(body:unknown)=>post<IngestResult>('/ingest/readings',body),
 upload:(body:FormData)=>request<IngestResult>('/ingest/files',{method:'POST',body}),
 batch:(id:string)=>request<Batch>(`/ingest/batches/${encodeURIComponent(id)}`),
 rows:(id:string)=>request<SourceRow[]>(`/ingest/batches/${encodeURIComponent(id)}/rows?limit=200`),
 capabilities:()=>request<Record<string,unknown>>('/ingest/capabilities'),
 monitor:(id:string,enabled:boolean)=>post(`/stations/${encodeURIComponent(id)}/monitoring`,{enabled}),
 ack:(id:string,operator:string,note:string)=>post<Alert>(`/alerts/${encodeURIComponent(id)}/ack`,{operator,note}),
 close:(id:string,operator:string,reason:string)=>post<Alert>(`/alerts/${encodeURIComponent(id)}/close`,{operator,reason})
}
