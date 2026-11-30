"""Prepare pinned Clang/LLD for authored ARM fixtures, under ignored runtime/."""
from pathlib import Path
import hashlib
import json
import subprocess
import urllib.request
from portlab.setup import LLVM_SHA, LLVM_URL, LLVM_DIR

ROOT=Path(__file__).resolve().parents[1]

def digest(path):
    with path.open('rb') as stream:return hashlib.file_digest(stream,'sha256').hexdigest()

def main():
    destination=ROOT/'runtime/toolchains';destination.mkdir(parents=True,exist_ok=True)
    archive=destination/'llvm-20.1.8.tar.xz'
    if not archive.exists():
        temporary=archive.with_suffix('.download')
        urllib.request.urlretrieve(LLVM_URL,temporary)
        if digest(temporary)!=LLVM_SHA:raise ValueError('LLVM download hash mismatch')
        temporary.replace(archive)
    if digest(archive)!=LLVM_SHA:raise ValueError('LLVM archive hash mismatch')
    names=('clang.exe','ld.lld.exe')
    missing=[LLVM_DIR+'/bin/'+name for name in names if not (destination/LLVM_DIR/'bin'/name).exists()]
    if missing:
        subprocess.run(['tar','-xf',str(archive),'-C',str(destination),*missing],check=True)
    tools={}
    for name in names:
        executable=destination/LLVM_DIR/'bin'/name
        version=subprocess.run([str(executable),'--version'],check=True,capture_output=True,text=True).stdout.splitlines()[0]
        if '20.1.8' not in version:raise ValueError('Compiler version mismatch: '+version)
        tools[name]=dict(sha256=digest(executable),version=version)
    report=dict(archive_sha256=LLVM_SHA,tools=tools,source_url=LLVM_URL)
    (destination/'native-compiler.json').write_text(json.dumps(report,indent=2)+'\n',encoding='utf-8')
    print(json.dumps(report))

if __name__=='__main__':main()
