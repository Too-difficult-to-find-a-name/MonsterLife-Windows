"""Isolated offline reference AVD; never opens the player's writable disk."""
import argparse, hashlib, json, os, shutil, subprocess, time
from pathlib import Path
import android71 as a

SOURCE=a.AVD_HOME/'MonsterLife71Expanded.avd'
ROOT=a.PROJECT/'runtime/android-reference-20261130'
NAME='MonsterLifeOfflineReference'
SOURCE_FILES=('config.ini','userdata-qemu.img','cache.img')
def digest(p):
    h=hashlib.sha256()
    with p.open('rb') as f:
        while b:=f.read(4<<20):h.update(b)
    return h.hexdigest()
def configure():
    a.ROOT=ROOT;a.PROFILE=ROOT/'profile';a.AVD_HOME=ROOT/'avds';a.NAME=NAME
    a.PORT=5590;a.ADB_PORT=5091;a.SERIAL='emulator-5590';a.ENGINE='classic';a.PROFILE_NAME='offline-reference'
    a.LOGS=ROOT/'logs';a.SELECTION=ROOT/'active-engine.txt'
def prepare():
    original=SOURCE.resolve();dest=(ROOT/'avds'/(NAME+'.avd')).resolve()
    if original!=a.PROJECT.resolve()/'runtime/android71/avds/MonsterLife71Expanded.avd':raise RuntimeError('Unexpected source')
    if not dest.is_relative_to(ROOT.resolve()) or dest==original:raise RuntimeError('Unsafe destination')
    if a.listening(5582) or a.listening(5583) or list(original.glob('*.lock')):raise RuntimeError('Player AVD must be stopped; no stop requested automatically')
    if dest.exists():raise RuntimeError('Reference copy already exists; refusing overwrite')
    dest.mkdir(parents=True)
    receipt={'source':str(original),'destination':str(dest),'files':{},'network':'QEMU -net none before boot; guest OUTPUT reject additionally applied'}
    for name in SOURCE_FILES:
        source=original/name
        if source.is_symlink() or not source.is_file():raise RuntimeError('Invalid source file')
        before=digest(source);shutil.copyfile(source,dest/name)
        if digest(dest/name)!=before or digest(source)!=before:raise RuntimeError('Copy mismatch')
        receipt['files'][name]={'sha256':before,'bytes':source.stat().st_size}
    config=dest/'config.ini';config.write_text(config.read_text().replace('AvdId=MonsterLife71Expanded','AvdId='+NAME).replace('Monster Life (1.5 GiB)','Monster Life offline reference'),encoding='utf-8')
    (ROOT/'copy-receipt.json').write_text(json.dumps(receipt,indent=2),encoding='utf-8')
    print('Isolated copy verified',flush=True)
def start():
    configure()
    if a.listening(a.PORT) or a.listening(a.PORT+1):raise RuntimeError('Reference port occupied')
    a.init_avd()
    if a.listening(a.ADB_PORT):a.check_server_owner()
    else:a.adb(['--one-device',a.SERIAL,'start-server'],specific=False)
    command=[str(a.EMU),'-avd',NAME,'-port',str(a.PORT),'-engine','classic','-accel','off','-gpu','swiftshader_indirect','-no-snapshot','-no-boot-anim','-no-window','-show-kernel','-qemu','-net','none']
    (a.LOGS/'launch.json').write_text(json.dumps({'argv':command},indent=2))
    with (a.LOGS/'boot.log').open('wb') as out:
        proc=subprocess.Popen(command,cwd=str(ROOT),env=a.environment(),stdout=out,stderr=out,stdin=subprocess.DEVNULL,creationflags=a.HIDDEN)
    print('Reference emulator PID',proc.pid,flush=True)
    deadline=time.monotonic()+900
    while time.monotonic()<deadline:
        if proc.poll() not in (None,0) and not a.listening(a.PORT):raise RuntimeError('Reference emulator exited; inspect boot.log')
        try:
            a.adb(['shell',a.GUARD],check=False,timeout=8)
            if a.adb(['shell','getprop','sys.boot_completed'],check=False,timeout=8).stdout.strip()==b'1':break
        except subprocess.TimeoutExpired:pass
        time.sleep(3)
    else:raise TimeoutError('Reference boot deadline')
    a.check_guest();a.set_offline();print(json.dumps(a.guest_status()),flush=True)
def setup_observer():
    configure();a.check_guest();a.set_offline()
    pkg='com.gameloft.android.ANMP.GloftMKHM'
    base=a.shell('pm','path',pkg).removeprefix('package:')
    import re
    if not re.fullmatch(r'/data/app/com\.gameloft\.android\.ANMP\.GloftMKHM-[0-9]+/base\.apk',base):raise RuntimeError('Unexpected package path')
    target=base.removesuffix('/base.apk')+'/lib/arm/libMonsterLife.so'
    fixed=a.PROJECT/'runtime/derived/particles/libMonsterLife.so'
    expected='d0f5d9f6ed969b1bf746328132b9c4d7cd1aedabce161296cdba27ba2b19ead2'
    if digest(fixed)!=expected:raise RuntimeError('Pinned compatibility library mismatch')
    before=hashlib.sha256(a.adb(['exec-out','cat',target],timeout=120).stdout).hexdigest()
    if before!=expected:
        if before!='c7334f205a3bdf019e72e1e5877819c242cc979677af01bd359b8bc5544ee297':raise RuntimeError('Unrecognized installed library')
        a.adb(['shell','am','force-stop',pkg]);a.adb(['push',str(fixed),'/data/local/tmp/reference-game-library.so'],timeout=120)
        a.shell('su','0','cp','/data/local/tmp/reference-game-library.so',target);a.shell('su','0','restorecon',target)
    after=hashlib.sha256(a.adb(['exec-out','cat',target],timeout=120).stdout).hexdigest()
    if after!=expected:raise RuntimeError('Library readback mismatch')
    server=a.PROJECT/'runtime/toolchains/frida-16.7.19/frida-server'
    provenance=json.loads((server.parent/'source.json').read_text())
    if digest(server)!=provenance['server_sha256']:raise RuntimeError('Frida server hash mismatch')
    if not a.adb(['shell','pidof','frida-reference-server'],check=False).stdout.strip():
        a.adb(['push',str(server),'/data/local/tmp/frida-reference-server'],timeout=120)
        a.shell('su','0','chmod','755','/data/local/tmp/frida-reference-server')
        a.shell("su 0 sh -c '/data/local/tmp/frida-reference-server -l 127.0.0.1:27042 > /data/local/tmp/frida-reference.log 2>&1 &'")
    a.adb(['forward','tcp:27043','tcp:27042'])
    record={'platform':a.guest_status(),'installed_library_before':before,'installed_library_after':after,'frida_server_sha256':digest(server),'apk_sha256':hashlib.sha256(a.adb(['exec-out','cat',base],timeout=120).stdout).hexdigest()}
    (a.LOGS/'observer-setup.json').write_text(json.dumps(record,indent=2));print(json.dumps(record))
def main():
    p=argparse.ArgumentParser();p.add_argument('action',choices=['prepare','start','setup-observer','status','offline','stop','adb','verify-source']);p.add_argument('args',nargs=argparse.REMAINDER);args=p.parse_args()
    if args.action=='prepare':prepare();return
    if args.action=='verify-source':
        record=json.loads((ROOT/'copy-receipt.json').read_text())
        unchanged={name:digest(SOURCE/name)==item['sha256'] for name,item in record['files'].items()}
        print(json.dumps({'source_unchanged':unchanged}));assert all(unchanged.values());return
    if args.action=='start':start();return
    if args.action=='setup-observer':setup_observer();return
    configure();a.check_guest()
    if args.action=='status':print(json.dumps(a.guest_status(),indent=2))
    elif args.action=='offline':a.set_offline()
    elif args.action=='stop':a.adb(['emu','kill'])
    elif args.action=='adb':
        r=a.adb(args.args,check=False,timeout=120);os.write(1,r.stdout);os.write(2,r.stderr);raise SystemExit(r.returncode)
if __name__=='__main__':main()
