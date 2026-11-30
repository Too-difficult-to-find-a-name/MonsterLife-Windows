"""Build an authored ARM DSO against private unidbg SDK19 Bionic binaries."""
from pathlib import Path
import hashlib
import json
import subprocess
import zipfile

ROOT=Path(__file__).resolve().parents[1]
TOOL=ROOT/'runtime/toolchains/clang+llvm-20.1.8-x86_64-pc-windows-msvc/bin'
OUT=ROOT/'build/native-host-fixtures'
JAR=ROOT/'runtime/toolchains/m2/com/github/zhkl0228/unidbg-android/0.9.9/unidbg-android-0.9.9.jar'


def run(*args):
    result=subprocess.run([str(arg) for arg in args],capture_output=True,text=True,timeout=60)
    if result.returncode:raise RuntimeError(result.stdout+result.stderr)


def main():
    platform=OUT/'platform'
    platform.mkdir(parents=True,exist_ok=True)
    extracted={}
    with zipfile.ZipFile(JAR) as archive:
        for name in ('libc.so','libm.so'):
            matches=[n for n in archive.namelist() if n.endswith('/'+name) and 'sdk19/' in n and '/lib/' in n]
            if len(matches)!=1:raise RuntimeError('Ambiguous SDK19 library: '+repr(matches))
            data=archive.read(matches[0]);target=platform/name
            if target.exists() and target.read_bytes()!=data:raise RuntimeError('Existing platform file differs: '+name)
            target.write_bytes(data)
            extracted[name]=dict(member=matches[0],sha256=hashlib.sha256(data).hexdigest())
    run(TOOL/'clang.exe','--target=armv7a-linux-androideabi19','-marm','-march=armv7-a',
        '-mfloat-abi=softfp','-mfpu=vfpv3-d16','-fPIC','-fno-builtin','-fno-stack-protector',
        '-fno-unwind-tables','-fno-asynchronous-unwind-tables','-O1','-c',
        ROOT/'native-host/fixtures/runtime.c','-o',OUT/'runtime.o')
    run(TOOL/'ld.lld.exe','-shared','--hash-style=sysv','-soname','libruntimefixture.so',
        OUT/'runtime.o','--no-as-needed','-L'+str(platform),'-lc','-lm','-o',OUT/'libruntimefixture.so')
    report=dict(source='native-host/fixtures/runtime.c',platform_libraries=extracted,
                fixture_sha256=hashlib.sha256((OUT/'libruntimefixture.so').read_bytes()).hexdigest(),
                scope='Self-authored integration fixture; private SDK19 libraries extracted only under ignored build/. No game input.')
    (OUT/'runtime-manifest.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
    print(json.dumps(report))


if __name__=='__main__':main()
