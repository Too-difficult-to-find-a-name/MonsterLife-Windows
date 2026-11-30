"""Build only the authored background-thread/CPU-context fixture."""
from pathlib import Path
import hashlib,json,subprocess
ROOT=Path(__file__).resolve().parents[1]
def main():
    tool=ROOT/'runtime/toolchains/clang+llvm-20.1.8-x86_64-pc-windows-msvc/bin'
    out=ROOT/'build/native-thread-fixture';out.mkdir(parents=True,exist_ok=True)
    source=ROOT/'native-host/fixtures/thread-pump.S'
    for command in [[tool/'clang.exe','--target=armv7a-linux-androideabi19','-marm','-march=armv7-a','-mfpu=neon','-c',source,'-o',out/'pump.o'],[tool/'ld.lld.exe','-shared','--hash-style=sysv','-soname','libthreadfixture.so',out/'pump.o','-o',out/'libthreadfixture.so']]:
        subprocess.run([str(x) for x in command],check=True,capture_output=True,timeout=60)
    report={'sha256':hashlib.sha256((out/'libthreadfixture.so').read_bytes()).hexdigest(),'scope':'Authored ARM background task, TLS, FP and cooperative SVC fixture'}
    (out/'manifest.json').write_text(json.dumps(report,indent=2));print(json.dumps(report))
if __name__=='__main__':main()
