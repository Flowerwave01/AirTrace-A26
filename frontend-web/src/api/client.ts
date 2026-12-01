export const API_BASE=(import.meta.env.VITE_API_BASE || '/api/v1').replace(/\/$/,'')
export class ApiError extends Error {constructor(message:string,public traceId?:string,public status?:number){super(message)}}
export async function request<T>(path:string,init:RequestInit={}):Promise<T>{
  let response:Response
  try{response=await fetch(API_BASE+path,{...init,headers:init.body instanceof FormData?init.headers:{'Content-Type':'application/json',...init.headers}})}
  catch(e){if(e instanceof DOMException&&e.name==='AbortError')throw e;throw new ApiError('无法连接Java业务服务，请检查服务和网络连接。')}
  let result:{code:number;message:string;traceId?:string;data:T}
  try{result=await response.json()}catch{throw new ApiError(response.status>=500?'Java业务服务暂不可用，请检查后端启动状态与API转发。':'业务服务未返回有效JSON，请检查API转发配置。',undefined,response.status)}
  const readable=(message:string)=>({ 'no fact at this reference time':'该15分钟参考时间暂无融合记录，请核对历史日期。','ingest batch not found':'未找到该接入批次，请核对批次ID。','sourceGroup cannot change for an existing sourceId':'该来源标识已使用其他分组，请保持原分组或更换来源标识。','sourceId must use 1..64 letters/digits/_/-':'来源标识须为1–64位英文字母、数字、下划线或连字符。'}[message]||message)
  if(!response.ok||result.code!==0)throw new ApiError(readable(result.message||'请求未成功'),result.traceId,response.status)
  return result.data
}
export const query=(params:Record<string,string|undefined>)=>{const q=new URLSearchParams();Object.entries(params).forEach(([k,v])=>{if(v)q.set(k,v)});return q.size?'?'+q.toString():''}
export const post=<T>(path:string,body:unknown)=>request<T>(path,{method:'POST',body:JSON.stringify(body)})
export function errorText(error:unknown){if(error instanceof ApiError)return error.message+(error.traceId?`（追踪号 ${error.traceId}）`:'');return error instanceof Error?error.message:'操作失败，请稍后重试。'}
export const aborted=(e:unknown)=>e instanceof DOMException&&e.name==='AbortError'
