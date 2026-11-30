"""Publish only sanitized metadata from the private Android push reference traces."""
import hashlib,json
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
BASE=ROOT/'runtime/android-reference-20261130'
def sha(p):
    h=hashlib.sha256()
    with p.open('rb') as f:
        while b:=f.read(4<<20):h.update(b)
    return h.hexdigest()
def main():
    identity=json.loads((BASE/'logs/identity.json').read_text())
    runs=[]
    for directory in sorted((BASE/'logs').glob('push-*')):
        if not (directory/'observation.json').exists():raise RuntimeError('A reference observation has not completed')
        raw=[json.loads(x) for x in (directory/'push-trace.jsonl').read_text().splitlines()]
        if any(x['type']=='error' for x in raw):raise RuntimeError('Frida reported an observer error')
        events=[x['payload'] for x in raw if x['type']=='send']
        active=None;alarms=[]
        for e in events:
            if e['kind']=='dispatch.enter':active=e.get('request')
            elif e['kind']=='dispatch.return':active=None
            elif e['kind']=='alarm.set' and active==0:alarms.append({k:e[k] for k in ['elapsed_ms','type','requested_wall_ms','delay_ms']})
        callbacks=[{'elapsed_ms':e['elapsed_ms'],'status':e['status'],'jrtry':e['bundle']['numeric']['jrtry'],'jbckff':int(e['bundle']['numeric']['jbckff']),'error0':e['errors'][0]} for e in events if e['kind']=='nativeCallBack.enter' and e['request']==0]
        retries=[e['elapsed_ms'] for e in events if e['kind']=='retry_broadcast' and e['request']==0]
        before=json.loads((directory/'offline-before.json').read_text());after=json.loads((directory/'offline-after.json').read_text())
        for state in [before,after]:
            assert state['ipv4_reject'] and state['ipv6_reject'] and not state['default_routes'] and state['airplane']=='1'
        runs.append({'private_directory':directory.relative_to(ROOT).as_posix(),'trace_sha256':sha(directory/'push-trace.jsonl'),'observer_sha256':sha(directory/'observer.js'),'observation':json.loads((directory/'observation.json').read_text()),'synchronous_returns':[e['result'] for e in events if e['kind']=='SetOfflineDeviceCredential.return'],'credential_callbacks':callbacks,'credential_retry_times_ms':retries,'credential_retry_intervals_ms':[b-a for a,b in zip(retries,retries[1:])],'credential_alarm_requests':alarms,'offline_before_after_verified':True,'native_callback_return_count':sum(e['kind']=='nativeCallBack.return' and e['request']==0 for e in events),'other_request_callback_count':sum(e['kind']=='nativeCallBack.enter' and e['request']!=0 for e in events)})
    source=json.loads((BASE/'copy-receipt.json').read_text())
    unchanged={name:sha(Path(source['source'])/name)==meta['sha256'] for name,meta in source['files'].items()}
    payload_unchanged={name:sha(ROOT/'original/agmod/payload'/name)==meta['sha256'] for name,meta in identity['payload_files'].items()}
    assert all(unchanged.values()) and all(payload_unchanged.values())
    result={'purpose':'Offline Android reference for original asynchronous push callback semantics; not a Windows game frame','platform':identity['platform'],'sample_trust':'AGMOD APK signed with public test certificate, using the existing renderer/particle compatibility derivative; not authenticated official original','apk_sha256':identity['apk_sha256'],'original_library_sha256':identity['installed_library_before'],'reference_library_sha256':identity['installed_library_after'],'network':{'qemu_argument':'-net none','guest_interfaces':identity['network_interfaces'],'probes':identity['network_probes']},'frida':json.loads((ROOT/'runtime/toolchains/frida-16.7.19/source.json').read_text()),'source_avd_files_unchanged':unchanged,'original_payload_files_unchanged':payload_unchanged,'runs':runs,'limits':['Observation wrappers preserved original method arguments and return values but affect timing.','Reference disk is a verified copy containing prior AGMOD/player state, not a fresh official installation.','Only jrtry/jbckff numeric values and Bundle key names were observed; credential/token values were not captured by observer.','Raw logcat remains private; this receipt does not contain its application strings.','Synchronous result 0 is queued work; observed native callbacks report status -1 and error0 2020.']}
    cleanup=BASE/'logs/cleanup.json'
    if cleanup.exists():result['cleanup']=json.loads(cleanup.read_text())
    output=ROOT/'research/native/android-offline-push.json';output.write_text(json.dumps(result,indent=2)+'\n',encoding='utf-8')
    print(json.dumps({'runs':len(runs),'callback_counts':[len(r['credential_callbacks']) for r in runs],'source_unchanged':all(unchanged.values()),'payload_unchanged':all(payload_unchanged.values())}))
if __name__=='__main__':main()
