"""Summarize observed original-library async/render progress, including failed workers."""
import argparse
import hashlib
import json
import re
from pathlib import Path
import xml.etree.ElementTree as ET
from summarize_native_startup import PACKAGES

ROOT=Path(__file__).resolve().parents[1]

def read(path,default=None):
    return json.loads(path.read_text(encoding='utf-8-sig')) if path.exists() else default

def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('run',type=Path)
    parser.add_argument('--reviewed-frame',help='PNG already visually inspected; records a separate review receipt, never changes the runtime log')
    parser.add_argument('--frame-stage',choices=('startup','menu','scene'))
    parser.add_argument('--review-note')
    args=parser.parse_args()
    run=args.run.resolve();run.relative_to(ROOT/'logs/native-host')
    summary=read(run/'summary.json',{});process=read(run/'process-result.json',{})
    trace=[json.loads(line) for line in (run/'compat-trace.jsonl').read_text(encoding='utf-8').splitlines()]
    returned=[row for row in trace if row['event']=='game_stage_return' and row['method']=='nativeRender()V']
    callbacks=[row for row in trace if row['event']=='guest_callback_return']
    failures=[row for row in trace if row['event']=='failure']
    pushes=[{k:row[k] for k in ('elapsed_ms','request','status','error','attempt','retry_delay_ms','next_backoff_ms','credential_created') if k in row} for row in trace if row['event']=='push_offline_failure']
    inputs={}
    for name,expected in PACKAGES.items():
        with (ROOT/'original/agmod/payload'/name).open('rb') as stream:actual=hashlib.file_digest(stream,'sha256').hexdigest()
        if actual!=expected:raise ValueError('Original package changed: '+name)
        inputs[name]=actual
    suites=[]
    for path in sorted((ROOT/'build/native-host/surefire-reports').glob('TEST-*.xml')):
        element=ET.parse(path).getroot();suites.append(dict(name=element.attrib['name'],**{k:int(element.attrib[k]) for k in ('tests','failures','errors','skipped')}))
    captures=[]
    for path in sorted(run.glob('*.png')):
        captures.append(dict(file=path.name,sha256=hashlib.sha256(path.read_bytes()).hexdigest(),bytes=path.stat().st_size))
    review_path=run/'frame-review.json'
    if args.reviewed_frame:
        match=re.fullmatch(r'game-frame-([1-9][0-9]*)\.png',args.reviewed_frame)
        if not match or not args.frame_stage or not args.review_note:
            raise ValueError('Review requires a captured returned frame, explicit stage and visual observation')
        frame=int(match[1]);capture=next((c for c in captures if c['file']==args.reviewed_frame),None)
        recorded=any(r['event']=='game_frame_capture' and r['frame']==frame and r['draw_calls']>0 for r in trace)
        if not capture or not recorded or frame>len(returned) or not summary.get('library_unchanged'):
            raise ValueError('Frame has no verified original-library return/capture evidence')
        if summary.get('gles_draw_calls',0)<=0 or summary.get('graphics_diagnostics',{}).get('texture_uploads',0)<=0:
            raise ValueError('Original draw and resource texture evidence required')
        review=dict(kind='explicit_visual_review',file=capture['file'],png_sha256=capture['sha256'],frame=frame,
            stage=args.frame_stage,observation=args.review_note,original_game_frame=True,
            library_profile=summary.get('library_profile','original'),loaded_library_sha256=summary.get('library_sha256'),
            compatibility_repair_window_bytes=summary.get('compatibility_repair_window_bytes',0),
            scope='Visual review of original-library framebuffer capture; startup is not menu, playability or save validation')
        review_path.write_text(json.dumps(review,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    review=read(review_path)
    if review:
        capture=next((c for c in captures if c['file']==review['file']),None)
        if not capture or capture['sha256']!=review['png_sha256']:raise ValueError('Reviewed PNG changed or missing')
    output=dict(run=run.relative_to(ROOT).as_posix(),process=process,worker_summary_present=bool(summary),
        original_packages_unchanged=True,original_packages_sha256=inputs,
        library_sha256=summary.get('library_sha256'),library_unchanged=summary.get('library_unchanged'),
        library_profile=summary.get('library_profile','original'),original_library_sha256=summary.get('original_library_sha256',summary.get('library_sha256')),
        compatibility_repair_window_bytes=summary.get('compatibility_repair_window_bytes',0),
        native_render_returns=len(returned),original_guest_callbacks_returned=len(callbacks),push_failures=pushes,
        first_failure={k:failures[0][k] for k in ('stage','type','message')} if failures else None,
        original_draw_calls=summary.get('gles_draw_calls',0),graphics=summary.get('graphics_diagnostics',{}),
        audio=summary.get('audio',[]),async_runtime=summary.get('async_runtime',{}),
        jni_local_references=summary.get('jni_local_references',{}),
        first_game_frame=bool(review and review.get('original_game_frame')),frame_review=review,captures=captures,
        tests=sum(row['tests'] for row in suites),test_failures=sum(row['failures']+row['errors'] for row in suites),test_suites=suites,
        test_skipped=sum(row['skipped'] for row in suites),
        android_reference='research/native/android-offline-push.json',
        reference_scope='Existing AGMOD APK and documented Android compatibility-derived library; not authenticated official original',
        validation_scope='Original library callbacks and render returns are counted from runtime events; synthetic graphics pictures are excluded.')
    path=ROOT/'research/native/async-startup.json';path.write_text(json.dumps(output,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    print(json.dumps({k:output[k] for k in ('run','native_render_returns','original_guest_callbacks_returned','original_draw_calls','first_game_frame','tests','test_failures','first_failure')},ensure_ascii=False))

if __name__=='__main__':main()
