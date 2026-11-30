"""Compile authored ARM ELF fixtures with the pinned LLVM tools, no game input."""
from pathlib import Path
import hashlib
import json
import subprocess

ROOT=Path(__file__).resolve().parents[1]
TOOL=ROOT/'runtime/toolchains/clang+llvm-20.1.8-x86_64-pc-windows-msvc/bin'
OUT=ROOT/'build/native-host-fixtures'

def run(*args):
    result=subprocess.run([str(a) for a in args],capture_output=True,text=True,timeout=60)
    if result.returncode: raise RuntimeError(result.stdout+result.stderr)

def main():
    OUT.mkdir(parents=True,exist_ok=True)
    common=['--target=armv7a-linux-androideabi19','-marm','-march=armv7-a','-mfloat-abi=softfp','-mfpu=vfpv3-d16',
            '-fPIC','-fno-stack-protector','-fno-unwind-tables','-fno-asynchronous-unwind-tables','-O1','-c']
    for name in ('dep','main','jni-nonvirtual'):
        run(TOOL/'clang.exe',*common,ROOT/'native-host/fixtures'/f'{name}.c','-o',OUT/f'{name}.o')
    run(TOOL/'ld.lld.exe','-shared','--hash-style=sysv','-soname','libfixturedep.so',OUT/'dep.o','-o',OUT/'libfixturedep.so')
    run(TOOL/'ld.lld.exe','-shared','--hash-style=sysv','-soname','libfixture.so',OUT/'main.o',
        '-L'+str(OUT),'--no-as-needed','-lfixturedep','-o',OUT/'libfixture.so')
    run(TOOL/'ld.lld.exe','-shared','--hash-style=sysv','-soname','libjnifixture.so',OUT/'jni-nonvirtual.o','-o',OUT/'libjnifixture.so')
    records={p.name:hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted(OUT.glob('*.so'))}
    report=dict(artifacts=records,scope='Authored ELF32 ARMv7 fixtures only; no original game bytes')
    (OUT/'manifest.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
    print(json.dumps(report))

if __name__=='__main__':main()
