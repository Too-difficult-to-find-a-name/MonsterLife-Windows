"""Run observational Frida hooks in the isolated, verified-offline reference AVD."""
import argparse,json,subprocess,sys,time
from pathlib import Path
import android_reference as r
import android71 as a
ROOT=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT/'runtime/toolchains/frida-16.7.19/python'))
import frida
def main():
    parser=argparse.ArgumentParser();parser.add_argument('--seconds',type=int,default=160);args=parser.parse_args()
    r.configure();a.check_guest();a.set_offline();state=a.guest_status()
    assert state['ipv4_reject'] and state['ipv6_reject'] and not state['default_routes']
    out=r.ROOT/'logs';run=out/time.strftime('push-%Y%m%d-%H%M%S');run.mkdir()
    (run/'offline-before.json').write_text(json.dumps(state,indent=2))
    pkg='com.gameloft.android.ANMP.GloftMKHM'
    a.adb(['shell','am','force-stop',pkg]);a.adb(['logcat','-c'])
    log=(run/'logcat.txt').open('wb')
    logcat=subprocess.Popen([str(a.ADB),'-P',str(a.ADB_PORT),'-s',a.SERIAL,'logcat','-v','threadtime'],stdout=log,stderr=log,env=a.environment(),creationflags=a.HIDDEN)
    trace=(run/'push-trace.jsonl').open('w',encoding='utf-8');session=None;pid=None
    try:
        device=frida.get_device_manager().add_remote_device('127.0.0.1:27043')
        pid=device.spawn([pkg]);session=device.attach(pid)
        source=(ROOT/'tools/android_push_observer.js').read_text()
        (run/'observer.js').write_text(source,encoding='utf-8')
        script=session.create_script(source)
        def message(value,data):trace.write(json.dumps(value,ensure_ascii=True)+'\n');trace.flush()
        script.on('message',message);script.load();device.resume(pid)
        print('Observer running; private run directory:',run,flush=True)
        deadline=time.monotonic()+args.seconds
        while time.monotonic()<deadline:time.sleep(1)
        script.unload();session.detach();session=None
    finally:
        if session is not None:
            try:session.detach()
            except Exception:pass
        a.adb(['shell','am','force-stop',pkg],check=False)
        logcat.terminate();logcat.wait(timeout=10);log.close();trace.close()
        (run/'offline-after.json').write_text(json.dumps(a.guest_status(),indent=2))
        (run/'observation.json').write_text(json.dumps({'package':pkg,'pid':pid,'duration_requested_seconds':args.seconds,'hooks':'original arguments and returns preserved; timing is affected by instrumentation','credentials':'never recorded by observer','stopped_game':True},indent=2))
if __name__=='__main__':main()
