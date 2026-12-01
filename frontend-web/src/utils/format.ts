import type { Alert } from '../types/api'

export const number=(value:number|null|undefined,digits=1)=>value==null||!Number.isFinite(value)?'--':new Intl.NumberFormat('zh-CN',{maximumFractionDigits:digits}).format(value)
export const time=(value:string|null|undefined,full=true)=>!value?'暂无数据':new Date(value).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',month:'2-digit',day:'2-digit',...(full?{year:'numeric' as const}:{}),hour:'2-digit',minute:'2-digit',second:'2-digit',hour12:false})
export const statusLabel=(v:string|null|undefined)=>({ONLINE:'在线',OFFLINE:'离线 / 无新数据',DEGRADED:'时间异常',UP:'服务在线',DOWN:'服务不可用',OPEN:'待确认',ACK:'处理中',CLOSED:'已关闭',critical:'严重',warning:'预警',attention:'注意',info:'数据提示',VALID:'字段齐全',MISSING:'字段未齐'}[v||'']||v||'未知')
export function ruleLabel(alert: Alert) {
  if (alert.ruleCode === 'R2_FORECAST') {
    if (alert.curveMode === 'HISTORY_REPLAY') return '历史回放'
    if (alert.curveMode === 'LAST_VALUE_DEMO') return '演示占位曲线'
    return '旧版曲线记录'
  }
  return {R1_CURRENT:'当前浓度',R3_TREND:'快速上升',R4_DATA:'数据异常'}[alert.ruleCode] || alert.ruleCode
}
export const nativeDate=(value:Date)=>{const d=new Date(Math.floor(value.getTime()/900000)*900000);const parts=Object.fromEntries(new Intl.DateTimeFormat('en-CA',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hourCycle:'h23'}).formatToParts(d).map(p=>[p.type,p.value]));return `${parts.year}-${parts.month}-${parts.day}T${parts.hour}:${parts.minute}`}
export const fromShanghaiInput=(value:string)=>new Date(value+(value.length===16?':00+08:00':'+08:00'))

