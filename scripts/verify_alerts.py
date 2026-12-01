"""Synthetic rule/SSE integration checks against an isolated server; never model validation."""
import argparse
import json
import threading
import time
from datetime import datetime, timedelta, timezone
from pathlib import Path
import requests

p=argparse.ArgumentParser();p.add_argument('--base-url',default='http://127.0.0.1:18280');args=p.parse_args()
base=args.base_url.rstrip('/')
def api(path,body=None):
    r=requests.get(base+'/api/v1'+path,timeout=10) if body is None else requests.post(base+'/api/v1'+path,json=body,timeout=10)
    r.raise_for_status();return r.json()['data']
def wait_for(fn,seconds=13):
    end=time.monotonic()+seconds
    while time.monotonic()<end:
        result=fn()
        if result:return result
        time.sleep(.1)
    raise AssertionError('Timed out waiting for scanner/SSE condition')
class Stream:
    def __init__(self,station=None):
        self.events=[];self.pings=0;self.ready=threading.Event();self.errors=[];self.closed=False
        self.response=requests.get(base+'/api/v1/stream',params={'stationId':station} if station else {},stream=True,timeout=(3,25))
        self.response.raise_for_status()
        threading.Thread(target=self.read,daemon=True).start()
        assert self.ready.wait(4),'SSE ready event missing'
    def read(self):
        try:
            name=None;data=[]
            self.response.encoding='utf-8'
            for line in self.response.iter_lines(chunk_size=1,decode_unicode=True):
                if self.closed:break
                if line.startswith(':'):self.pings+=1
                elif line.startswith('event:'):name=line[6:].strip()
                elif line.startswith('data:'):data.append(line[5:].strip())
                elif line=='':
                    if name and data:
                        self.events.append({'event':name,'data':json.loads('\n'.join(data)),'receivedAt':datetime.now(timezone.utc).isoformat(),'monotonic':time.monotonic()})
                        if name=='stream.ready':self.ready.set()
                    name=None;data=[]
        except Exception as ex:self.errors.append(type(ex).__name__)
        finally:self.response.close()
    def close(self):self.closed=True
def alerts(station,rule=None):return [a for a in api('/alerts?limit=200') if a['stationId']==station and (not rule or a['ruleCode']==rule)]
def monitor(station):return next(x for x in api('/monitoring/status')['stations'] if x['stationId']==station)
now=datetime.now(timezone.utc);end=datetime.fromtimestamp(int(now.timestamp())//900*900,timezone.utc)
def gas(station,values,at=end):
    return api('/ingest/readings',{'stationId':station,'source':'MANUAL','sourceId':'b2c-test-gas','sourceGroup':'GAS','readings':[
        {'timestamp':(at-timedelta(minutes=15*(len(values)-1-i))).isoformat(),'rto_out_conc':v} for i,v in enumerate(values)]})
all_stream=own_stream=None
try:
    assert api('/monitoring/status')['scannerEnabled'] is True
    assert '自动预警验证' in requests.get(base+'/alert-demo.html',timeout=5).content.decode('utf-8')
    all_stream=Stream();own_stream=Stream('A01')
    csv='timestamp,rto_out_conc\n2024-01-01 00:00:00,150\n'
    r=requests.post(base+'/api/v1/ingest/files',data={'stationId':'A08','sourceId':'history','sourceGroup':'GAS'},files={'file':('history.csv',csv.encode(),'text/csv')},timeout=10);r.raise_for_status()
    assert not monitor('A08')['enabled']
    assert not alerts('A08','R1_CURRENT')
    begin=time.monotonic();gas('A01',[40,43,46,49,52])
    trend=wait_for(lambda: next(iter(alerts('A01','R3_TREND')),None))
    event=wait_for(lambda: next((e for e in own_stream.events if e['event']=='alert.created' and e['data'].get('alertId')==trend['alertId']),None))
    receipt_seconds=round(event['monotonic']-begin,3)
    assert abs(trend['value']-12)<1e-8 and trend['threshold']==10
    assert monitor('A01')['scanCount']>=1
    aid=trend['alertId']
    api('/alerts/'+aid+'/ack',{'operator':'integration-test','note':'已核查合成上升序列'})
    closed=api('/alerts/'+aid+'/close',{'operator':'integration-test','reason':'合成数据验证结束'})
    wait_for(lambda:any(e['event']=='alert.updated' and e['data'].get('alertId')==aid and e['data'].get('status')=='CLOSED' for e in own_stream.events))
    assert [x['action'] for x in closed['timeline']]==['CREATED','ACK','CLOSED']
    gas('A02',[40,40,40,40]);stuck=wait_for(lambda:next((a for a in alerts('A02','R4_DATA') if a['evidence'].get('condition')=='STUCK'),None))
    gas('A03',[40]);gas('A03',[300]);invalid=wait_for(lambda:next((a for a in alerts('A03','R4_DATA') if a['evidence'].get('condition')=='INVALID_TARGET'),None))
    gas('A04',[40]);api('/stations/A04/monitoring',{'enabled':False})
    missing=api('/stations/A04/demo/alert-scan',{'at':(end+timedelta(minutes=46)).isoformat()})
    assert missing['mode']=='HISTORICAL_RULE_DEMO' and missing['missingSteps']==3
    assert any(a['evidence'].get('evaluationMode')=='HISTORICAL_RULE_DEMO' for a in alerts('A04','R4_DATA'))
    assert not monitor('A04')['enabled']
    gas('A05',[101],datetime.now(timezone.utc));assert alerts('A05','R1_CURRENT')
    assert not any(e['data'].get('stationId') not in (None,'A01') for e in own_stream.events)
    wait_for(lambda:any(e['event']=='alert.created' and e['data'].get('stationId')=='A02' for e in all_stream.events))
    api('/stations/A02/monitoring',{'enabled':False});paused=monitor('A02')['scanCount']
    time.sleep(5.5)
    assert monitor('A02')['scanCount']==paused
    assert len(alerts('A01','R3_TREND'))==1
    reconnect=Stream('A01');assert any(a['alertId']==aid and a['status']=='CLOSED' for a in alerts('A01'));reconnect.close()
    # Quiet filtered connection receives a heartbeat independently of data changes.
    quiet=Stream('A08')
    wait_for(lambda:quiet.pings>0,18);quiet.close()
    assert not any(e['event']=='alert.created' and e['data'].get('stationId')=='A08' for e in all_stream.events)
    contract=requests.get(base+'/v3/api-docs',timeout=10).json()
    assert all(path in contract['paths'] for path in ['/api/v1/stream','/api/v1/monitoring/status','/api/v1/stations/{stationId}/demo/alert-scan'])
    result={'input':'SYNTHETIC_RULE_TEST_DATA','scannerIntervalMs':5000,'trendSlope':trend['value'],'trendThreshold':trend['threshold'],
        'stuckCondition':stuck['evidence']['condition'],'invalidCondition':invalid['evidence']['condition'],
        'missingSteps':missing['missingSteps'],'missingMode':missing['mode'],'ackClose':closed['status'],
        'trendAlertsAfterRepeat':len(alerts('A01','R3_TREND')),'stationFilter':True,'reconnectAndRestRefresh':True,
        'heartbeatSeconds':15,'historicalCsvDoesNotArm':True,'pauseStopsScheduledScans':True,
        'ingestRequestToSseSeconds':receipt_seconds,'timingNote':'one local synthetic observation; not source timestamp latency or p95 SLA',
        'eventTypes':sorted({e['event'] for e in all_stream.events}),'monitoring':api('/monitoring/status')}
    output=Path(__file__).resolve().parents[1]/'logs'/'verify-alerts';output.mkdir(parents=True,exist_ok=True)
    (output/'result.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
    (output/'events.json').write_text(json.dumps(all_stream.events,ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps({k:v for k,v in result.items() if k!='monitoring'},ensure_ascii=False,indent=2))
finally:
    if all_stream:all_stream.close()
    if own_stream:own_stream.close()
