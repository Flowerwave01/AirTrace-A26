"""Split 96 replay CSV rows into simulated gas, equipment and weather sources."""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import sys
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo
import time

import pandas as pd
import requests

ROOT=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT/'model-python'))
from replay_selection import choose_anchor, replay_csv_path

GAS={'rto_out_conc','rto_in_conc','coating_conc','concentrated_conc'}
WEATHER={'ambient_temp','ambient_humidity','ambient_pressure'}


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base-url',default='http://127.0.0.1:8080')
    parser.add_argument('--historical',action='store_true',help='Keep the CSV timestamps and query that period')
    parser.add_argument('--upload-full',action='store_true',help='Also validate a full upload of the configured CSV')
    args=parser.parse_args()
    output=ROOT/'logs/fusion-demo'; output.mkdir(parents=True,exist_ok=True)
    csv=replay_csv_path()
    data=pd.read_csv(csv)
    anchor=choose_anchor(data.rto_out_conc.to_numpy(),'exceedance')
    window=data.iloc[anchor-95:anchor+1].copy()
    zone=ZoneInfo('Asia/Shanghai')
    end=datetime.now(zone).replace(second=0,microsecond=0)
    end=end.replace(minute=end.minute//15*15)
    original_times=[datetime.fromisoformat(value).replace(tzinfo=zone) for value in window.timestamp]
    times=original_times if args.historical else [end-timedelta(minutes=(95-i)*15) for i in range(96)]
    base=args.base_url.rstrip('/')

    def call(method,path,**kwargs):
        response=requests.request(method,base+'/api/v1'+path,timeout=600,**kwargs)
        response.raise_for_status()
        body=response.json()
        assert body['code']==0,body
        return body['data']

    def ingest(source,group,rows):
        payload={'stationId':'A01','sourceId':source,'sourceGroup':group,'source':'JSON_STREAM','readings':rows}
        (output/(source+'.json')).write_text(json.dumps(payload,ensure_ascii=False,indent=2),encoding='utf-8')
        return call('POST','/ingest/readings',json=payload)

    def quality():
        return call('GET','/data-quality/summary',params={'stationId':'A01','from':times[0].isoformat(),'to':times[-1].isoformat()})

    gas=[]; equipment=[]; weather=[]
    for (_,row),stamp in zip(window.iterrows(),times):
        gas.append({'timestamp':stamp.isoformat(),**{('rto_out_vocs' if key=='rto_out_conc' else key):float(row[key]) for key in GAS}})
        equipment.append({'采集时间':(stamp+timedelta(seconds=20)).isoformat(),
                          **{key:float(row[key]) for key in data.columns if key not in GAS|WEATHER|{'timestamp'}}})
        weather.append({'timestamp':int((stamp+timedelta(seconds=40)).timestamp()*1000),
                        'env_temp':float(row.ambient_temp),'env_hum':float(row.ambient_humidity),
                        'ambient_pressure[Pa]':float(row.ambient_pressure)*1000})
    result_gas=ingest('gas-demo','GAS',gas)
    after_gas=quality()
    equipment_bytes=pd.DataFrame(equipment).to_csv(index=False).encode('utf-8-sig')
    (output/'equipment.csv').write_bytes(equipment_bytes)

    def upload_equipment():
        return call('POST','/ingest/files',data={'stationId':'A01','sourceId':'equipment-demo','sourceGroup':'EQUIPMENT'},
                    files={'file':('equipment.csv',equipment_bytes,'text/csv')})

    result_equipment=upload_equipment(); after_equipment=quality()
    result_weather=ingest('weather-demo','WEATHER',weather)
    complete=quality()
    assert complete['expectedCount']==96 and complete['validCount']==96,complete
    assert complete['completeness']==100.0,complete
    assert complete['maxOffsetSec']==40.0 and complete['maxSourceSkewSec']==40.0,complete
    trace=call('GET','/stations/A01/fusion',params={'at':times[-1].isoformat()})
    fields=trace['provenance']['fields']
    assert fields['rto_out_conc']['sourceId']=='gas-demo'
    assert fields['combustion_temp']['sourceId']=='equipment-demo'
    assert fields['ambient_pressure']['sourceId']=='weather-demo'
    repeated=upload_equipment()
    assert repeated['duplicated']==96 and quality()['observedCount']==96,repeated
    off_grid=ingest('gas-unaligned-demo','GAS',[{'timestamp':(times[-1]-timedelta(minutes=7)).isoformat(),'rto_out_conc':46}])
    assert off_grid['accepted']==1 and off_grid['unaligned']==1,off_grid
    dirty=ingest('weather-dirty-demo','WEATHER',[
        {'timestamp':times[-1].isoformat(),'ambient_pressure':11.97},
        {'timestamp':'not-a-time','ambient_temp':23},
    ])
    assert dirty['quarantined']==1 and dirty['rejected']==1,dirty
    conflict=ingest('secondary-demo','GENERAL',[{'timestamp':times[-1].isoformat(),'rto_out_conc':199}])
    resolved=call('GET','/stations/A01/fusion',params={'at':times[-1].isoformat()})
    assert abs(resolved['values']['rto_out_conc']-float(window.iloc[-1].rto_out_conc))<1e-9
    assert resolved['provenance']['conflicts'],resolved
    assert quality()['validCount']==96
    excel=requests.post(base+'/api/v1/ingest/files',data={'stationId':'A01'},
                        files={'file':('invalid.xlsx',b'not an Excel workbook','application/octet-stream')},timeout=30)
    assert excel.status_code==400,excel.text
    excel_status=call('GET','/ingest/capabilities')['excel']
    assert excel_status=='IMPLEMENTED'

    report={
        'mode':'SIMULATED_SOURCES_SPLIT_FROM_OFFICIAL_SINGLE_LINE',
        'historicalTimes':args.historical,'expectedBuckets':96,
        'validAfterGas':after_gas['validCount'],'validAfterEquipment':after_equipment['validCount'],
        'validAfterWeather':complete['validCount'],'completeness':complete['completeness'],
        'maxOffsetSec':complete['maxOffsetSec'],'maxSourceSkewSec':complete['maxSourceSkewSec'],
        'duplicateCsvRows':repeated['duplicated'],'factsAfterDuplicate':quality()['observedCount'],
        'unalignedRawRetained':off_grid['unaligned'],'dirtyRejected':dirty['rejected'],
        'dirtyQuarantined':dirty['quarantined'],'conflictSelectedSource':'gas-demo','excelStatus':excel_status,
        'batches':{name:value['batchId'] for name,value in [('gas',result_gas),('equipment',result_equipment),('weather',result_weather),('dirty',dirty),('conflict',conflict)]},
    }
    (output/'last-fact-trace.json').write_text(json.dumps(resolved,ensure_ascii=False,indent=2),encoding='utf-8')
    if args.upload_full:
        print(f'Validating full CSV upload ({len(data)} rows)...',flush=True)
        started=time.perf_counter()
        with csv.open('rb') as file:
            full=call('POST','/ingest/files',data={'stationId':'A01','sourceId':'full-history','sourceGroup':'GENERAL'},
                      files={'file':(csv.name,file,'text/csv')})
        assert full['received']==len(data) and full['accepted']==len(data) and full['fusedBuckets']==len(data),full
        first=datetime.fromisoformat(str(data.timestamp.iloc[0])).replace(tzinfo=zone)
        q=call('GET','/data-quality/summary',params={'stationId':'A01','from':first.isoformat(),'to':(first+timedelta(minutes=95*15)).isoformat()})
        assert q['validCount']==96,q
        report['fullCsv']={'received':full['received'],'accepted':full['accepted'],'fusedBuckets':full['fusedBuckets'],
                           'seconds':round(time.perf_counter()-started,2),'batchId':full['batchId']}
    (output/'fusion-result.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps(report,ensure_ascii=False,indent=2),flush=True)


if __name__=='__main__': main()
