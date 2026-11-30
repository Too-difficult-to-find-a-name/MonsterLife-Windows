"""Verify and summarize a real native-host run without copying game bytes."""
import argparse
import hashlib
import json
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[1]
PACKAGES={
    'Monster_Life_v1.1.5-Mod.agmod.org.apk':'a2d5bf2d61c944c448fd012e94a2f6c16957ef89a52c14f2d1b2a4c07d0f5c72',
    'main.111.com.gameloft.android.ANMP.GloftMKHM.obb':'d11c2ed3512496a0ba7e4cb961aa6032d86b162aeb1f465b8073ec3b20d6c1dc',
    'patch.1159.com.gameloft.android.ANMP.GloftMKHM.obb':'35ce584e9e6e659702bcc91f39bcea7d91a9ed02b918572b6c575710575bdddf',
}

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('run',type=Path)
    args=parser.parse_args()
    run=args.run.resolve();run.relative_to(ROOT/'logs/native-host')
    summary=json.loads((run/'summary.json').read_text(encoding='utf-8-sig'))
    process=json.loads((run/'process-result.json').read_text(encoding='utf-8-sig'))
    events=[json.loads(line) for line in (run/'compat-trace.jsonl').read_text(encoding='utf-8').splitlines()]
    hashes={}
    for name,expected in PACKAGES.items():
        with (ROOT/'original/agmod/payload'/name).open('rb') as stream:
            actual=hashlib.file_digest(stream,'sha256').hexdigest()
        if actual!=expected:raise ValueError('Original input hash differs: '+name)
        hashes[name]=actual
    suites=[]
    for path in sorted((ROOT/'build/native-host/surefire-reports').glob('TEST-*.xml')):
        node=ET.parse(path).getroot()
        suites.append(dict(name=node.attrib['name'],**{k:int(node.attrib[k]) for k in ('tests','failures','errors','skipped')}))
    if not suites or any(s['failures'] or s['errors'] or s['skipped'] for s in suites):
        raise ValueError('Current native-host test evidence is absent or not all passed')
    failures=[e for e in events if e['event']=='failure']
    result=dict(run=str(run.relative_to(ROOT)).replace('\\','/'),process=process,
        original_packages_sha256=hashes,original_packages_unchanged=True,
        library_unchanged=summary['library_unchanged'],backend=summary['backend'],
        initializers_returned=summary.get('initializers_returned',0),
        planned_initializers=summary['planned_initializers'],
        initialization_returned=summary.get('initialization_returned',False),
        jni_onload_returned=summary.get('jni_onload_returned',False),
        game_startup_returned=summary.get('game_startup_returned',False),
        first_game_frame=bool(summary.get('render_frames_returned',0)>0 and summary.get('gles_draw_calls',0)>0 and
                              summary.get('latest_frame_capture') and Path(summary['latest_frame_capture']['path']).is_file()),
        main_menu_reached=False,
        rendered_frames=summary.get('render_frames_returned',0),
        latest_frame_capture=summary.get('latest_frame_capture'),
        graphics_diagnostics={k:summary.get('graphics_diagnostics',{}).get(k) for k in
            ('draw_calls','texture_uploads','texture_upload_bytes','shader_results')},
        push_failure_callbacks_returned=summary.get('push_failure_callbacks_returned',0),
        async_runtime=summary.get('async_runtime'),
        audio=summary.get('audio'),
        returned_game_stages=[e['class']+'->'+e['method'] for e in events if e['event']=='game_stage_return'],
        entered_game_stages=[e['class']+'->'+e['method'] for e in events if e['event']=='game_stage_enter'],
        first_failure={k:failures[0][k] for k in ('stage','type','message')} if failures else None,
        trace_json_records=len(events),relocation_audit=summary.get('relocation_audit'),
        import_bindings=summary.get('import_bindings'),gles_calls=summary.get('gles_calls',{}),
        gles_draw_calls=summary.get('gles_draw_calls',0),test_suites=suites,
        tests_passed=sum(s['tests'] for s in suites),
        scope='Observed original library startup. Bound imports and synthetic graphics tests do not prove game rendering.')
    output=ROOT/'research/native/native-startup.json'
    output.write_text(json.dumps(result,indent=2,ensure_ascii=False)+'\n',encoding='utf-8')
    print(json.dumps(dict(output=str(output),tests_passed=result['tests_passed'],
        original_packages_unchanged=True,first_game_frame=result['first_game_frame'],first_failure=result['first_failure']),ensure_ascii=False))

if __name__=='__main__':main()
