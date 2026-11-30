"""Read declared JNI prototypes from the fixed APK's DEX; emit metadata only."""
from pathlib import Path
import hashlib,json,struct,zipfile

ROOT=Path(__file__).resolve().parents[1]
EXPECTED='a2d5bf2d61c944c448fd012e94a2f6c16957ef89a52c14f2d1b2a4c07d0f5c72'
PREFIX='Lcom/gameloft/android/ANMP/GloftMKHM/'
CLASSES={PREFIX+name+';' for name in ('Game','GameRenderer','GLUtils/SUtils','GLUtils/Device')}

def inspect(apk):
    digest=hashlib.sha256(apk.read_bytes()).hexdigest()
    if digest!=EXPECTED:raise ValueError('Unrecognized APK SHA-256')
    with zipfile.ZipFile(apk) as archive:data=archive.read('classes.dex')
    if data[:8]!=b'dex\n035\0':raise ValueError('Expected DEX 035')
    u32=lambda off:struct.unpack_from('<I',data,off)[0]
    def uleb(off):
        value=0
        for shift in range(0,35,7):
            b=data[off];off+=1;value|=(b&127)<<shift
            if not b&128:return value,off
        raise ValueError('Malformed ULEB')
    strings=[]
    for i in range(u32(56)):
        off=u32(u32(60)+4*i);_,off=uleb(off)
        strings.append(data[off:data.index(0,off)].decode('utf-8','replace'))
    types=[strings[u32(u32(68)+4*i)] for i in range(u32(64))]
    protos=[]
    for i in range(u32(72)):
        _,ret,args=struct.unpack_from('<III',data,u32(76)+12*i)
        parameters=[] if args==0 else [types[struct.unpack_from('<H',data,args+4+2*j)[0]] for j in range(u32(args))]
        protos.append('('+''.join(parameters)+')'+types[ret])
    methodids=[struct.unpack_from('<HHI',data,u32(92)+8*i) for i in range(u32(88))]
    rows=[]
    for i in range(u32(96)):
        record=u32(100)+32*i
        owner=types[u32(record)]
        if owner not in CLASSES:continue
        off=u32(record+24)
        if not off:continue
        counts=[]
        for _ in range(4):n,off=uleb(off);counts.append(n)
        for _ in range(counts[0]+counts[1]):_,off=uleb(off);_,off=uleb(off)
        for count in counts[2:]:
            index=0
            for _ in range(count):
                delta,off=uleb(off);flags,off=uleb(off);code,off=uleb(off);index+=delta
                cls,proto,name=methodids[index]
                rows.append(dict(owner=types[cls],name=strings[name],descriptor=protos[proto],
                                 static=bool(flags&8),native=bool(flags&256),has_dex_body=bool(code)))
    return dict(apk_sha256=digest,dex_sha256=hashlib.sha256(data).hexdigest(),
                scope='Declared method metadata from four startup classes. No DEX bodies, game code or pseudocode emitted.',
                methods=rows,native_count=sum(r['native'] for r in rows))

if __name__=='__main__':
    report=inspect(ROOT/'original/agmod/payload/Monster_Life_v1.1.5-Mod.agmod.org.apk')
    output=ROOT/'research/native/jni-startup-methods.json'
    output.write_text(json.dumps(report,indent=2),encoding='utf-8')
    print(json.dumps(dict(methods=len(report['methods']),native=report['native_count'],report=str(output))))
