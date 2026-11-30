"""Repeatable ARM/Windows x64 differential experiment using real local symbols.

All lifted code stays in ignored build/. This is a limited function runner,
not an ELF loader, Android replacement, or playable Windows game.
"""
import argparse
import ctypes
import hashlib
import importlib.metadata
import json
from pathlib import Path
import platform
import random
import struct
import subprocess
import sys
import time

from unicorn import Uc, UC_ARCH_ARM, UC_MODE_ARM, UC_PROT_READ, UC_PROT_WRITE, UC_PROT_EXEC
from unicorn import arm_const as arm
from lift import BASE, MEMORY_SIZE, RETURN, SAMPLE, compile_function, routine, private_output

ROOT = Path(__file__).resolve().parents[2]
TARGETS = {
    'clamp': '_ZN6MyMath5ClampEiiRi',
    'hash': 'lh_strhash',
    'evolution_flag': '_ZN6engine7objects8monsters15MonsterInstance34IncreaseEvolutionLevelOnNextUpdateEv',
    'xp': '_ZN6engine7objects8monsters15MonsterInstance5GetXpEv',
    'adler': 'adler32_combine',
    'cooldown': '_ZN6engine7objects8monsters15MonsterInstance18IsInCombatCooldownEv',
    'float_clamp': '_ZN6MyMath5ClampEffRf',
    'external_call': 'Curl_hash_str',
}
FLAGS = {'nf':31, 'zf':30, 'cf':29, 'of':28}
DATA = BASE+0x1000


def cases(name, count, seed):
    rng = random.Random(seed)
    def pack(a): return struct.pack('<I', a & 0xffffffff)
    if name == 'clamp':
        edge = [0, 1, -1, -2147483648, 2147483647]
        triples = [(a,b,c) for a in edge for b in edge for c in edge]
        triples += [tuple(rng.randrange(-2**31,2**31) for _ in range(3)) for _ in range(count)]
        for high,low,value in triples:
            yield {'R0':high&0xffffffff,'R1':low&0xffffffff,'R2':DATA}, pack(value)
    elif name == 'hash':
        yield {'R0':0}, b'\0'
        for payload in [b'', b'A', b'Monster Life', bytes(range(1,256)), b'a'*4096] + [
                bytes(rng.randrange(1,256) for _ in range(rng.randrange(0,257))) for _ in range(count)]:
            yield {'R0':DATA}, payload+b'\0'
    elif name == 'xp':
        for value in [0,1,0xffffffff,0x80000000] + [rng.getrandbits(32) for _ in range(count)]:
            yield {'R0':DATA}, bytes(0x17c)+pack(value)
    elif name == 'evolution_flag':
        for _ in range(count+4):
            yield {'R0':DATA}, rng.randbytes(0x400)
    else:
        raise ValueError('No admitted case generator: '+name)


def initial_state(regs, supplied):
    values = {f'R{i}':(0x12340000+i*17) for i in range(13)}
    values.update(SP=BASE+0xf000, LR=RETURN, PC=0, nf=0, zf=0, cf=0, of=0)
    values.update(supplied)
    return [values.get(r['name'],0)&((1<<r['bits'])-1) for r in regs]


def arm_execute(start, code, regs, initial, memory):
    cpu = Uc(UC_ARCH_ARM, UC_MODE_ARM)
    page = start & ~4095
    cpu.mem_map(page, ((start+len(code)-page+4095)//4096)*4096, UC_PROT_READ|UC_PROT_EXEC)
    cpu.mem_write(start, code)
    cpu.mem_map(BASE, MEMORY_SIZE, UC_PROT_READ|UC_PROT_WRITE)
    cpu.mem_write(BASE, memory)
    cpu.mem_map(RETURN, 4096, UC_PROT_READ|UC_PROT_EXEC)
    # ARM-state user mode, initial NZCV zero. Data is synthetic, no ELF init runs.
    cpu.reg_write(arm.UC_ARM_REG_CPSR, 0x10)
    cpu.reg_write(arm.UC_ARM_REG_LR, RETURN)
    cpu.reg_write(arm.UC_ARM_REG_SP, BASE+0xf000)
    for reg, value in zip(regs, initial):
        name=reg['name']
        if name in FLAGS or name=='PC': continue
        number=getattr(arm,'UC_ARM_REG_'+name,None)
        if number is None: raise ValueError('Unmapped oracle register: '+name)
        cpu.reg_write(number,value)
    cpu.emu_start(start, RETURN, timeout=200000, count=200000)
    pc=cpu.reg_read(arm.UC_ARM_REG_PC)
    if pc != RETURN: raise RuntimeError('ARM instruction/time budget exhausted or wrong return')
    cpsr=cpu.reg_read(arm.UC_ARM_REG_CPSR)
    result={}
    for reg in regs:
        name=reg['name']
        if name=='PC': continue  # PC exposure inside lifted blocks is not the exit ABI.
        result[name]=(cpsr>>FLAGS[name])&1 if name in FLAGS else cpu.reg_read(getattr(arm,'UC_ARM_REG_'+name))
    return result, bytes(cpu.mem_read(BASE,MEMORY_SIZE)), pc


def compare(expected_regs, actual_regs, expected_mem, actual_mem):
    regdiff={k:[v,actual_regs.get(k)] for k,v in expected_regs.items() if actual_regs.get(k)!=v}
    mismatch=next((i for i,(a,b) in enumerate(zip(expected_mem,actual_mem)) if a!=b),None)
    if len(expected_mem)!=len(actual_mem): mismatch=min(len(expected_mem),len(actual_mem))
    return regdiff,mismatch


def run_one(name, build, output, count, seed):
    build=private_output(build)
    output=private_output(output)
    metadata=json.loads((build/'metadata.json').read_text())
    regs=metadata['registers']
    library=ROOT/'original/agmod/analysis/libMonsterLife.installed-original.so'
    start,code=routine(library,TARGETS[name])
    if metadata['symbol']!=TARGETS[name] or metadata['source_sha256']!=SAMPLE or metadata['arm_sha256']!=hashlib.sha256(code).hexdigest():
        raise ValueError('Worker symbol/source identity mismatch')
    dllpath=build/'lifted.dll'
    binary=dllpath.read_bytes()
    if hashlib.sha256(binary).hexdigest()!=metadata['dll_sha256']:
        raise ValueError('Derived DLL does not match this build metadata')
    pe=struct.unpack_from('<I',binary,0x3c)[0]
    if binary[pe:pe+4]!=b'PE\0\0' or struct.unpack_from('<H',binary,pe+4)[0]!=0x8664:
        raise ValueError('Generated file is not PE x64')
    optional=pe+24
    if struct.unpack_from('<H',binary,optional)[0]!=0x20b:
        raise ValueError('Expected PE32+ optional header')
    for directory in (1,13):  # imports and delay imports
        if any(struct.unpack_from('<II',binary,optional+112+8*directory)):
            raise ValueError('Unexpected external DLL imports in bounded AOT artifact')
    dll=ctypes.CDLL(str(dllpath.resolve()))
    fn=dll.portlab_run
    fn.argtypes=[ctypes.POINTER(ctypes.c_uint8),ctypes.POINTER(ctypes.c_uint64),ctypes.POINTER(ctypes.c_uint32)]
    fn.restype=ctypes.c_uint32
    results=[]
    # Shared dead stack and untouched bytes are compared too, not just outputs.
    for index,(supplied,payload) in enumerate(cases(name,count,seed)):
        memory=bytearray(b'\xa5'*MEMORY_SIZE)
        memory[DATA-BASE:DATA-BASE+len(payload)]=payload
        initial=initial_state(regs,supplied)
        expected,expected_mem,expected_pc=arm_execute(start,code,regs,initial,bytes(memory))
        mem=(ctypes.c_uint8*MEMORY_SIZE).from_buffer_copy(memory)
        state=(ctypes.c_uint64*len(regs))(*initial)
        control=(ctypes.c_uint32*2)(0,200000)
        returned=fn(mem,state,control)
        actual={r['name']:int(v) for r,v in zip(regs,state) if r['name']!='PC'}
        diff,at=compare(expected,actual,expected_mem,bytes(mem))
        passed=not diff and at is None and returned==expected_pc and control[0]==0
        item=dict(case=index, passed=passed, inputs=supplied, payload_sha256=hashlib.sha256(payload).hexdigest(),
                  payload_bytes=len(payload), r0=actual.get('R0'), memory_sha256=hashlib.sha256(bytes(mem)).hexdigest())
        if not passed: item.update(register_differences=diff,first_memory_difference=at,return_pc=returned,error=control[0])
        results.append(item)
        if not passed: break
    # Negative harness checks use invalid guest addresses/fuel, not a game workaround.
    invalid=initial_state(regs,{'R0':0xffffffff,'R1':0xffffffff,'R2':0xffffffff})
    mem=(ctypes.c_uint8*MEMORY_SIZE)()
    state=(ctypes.c_uint64*len(regs))(*invalid)
    control=(ctypes.c_uint32*2)(0,200000)
    fn(mem,state,control)
    invalid_rejected=control[0]==1
    state=(ctypes.c_uint64*len(regs))(*initial_state(regs,{'R0':DATA,'R2':DATA}))
    control=(ctypes.c_uint32*2)(0,0)
    fn(mem,state,control)
    fuel_rejected=control[0]==2
    detector_checks=bool(compare({'R0':1},{'R0':2},b'a',b'a')[0]) and compare({}, {}, b'a', b'b')[1]==0
    report=dict(name=name, symbol=TARGETS[name], metadata=metadata,
                artifact_format='PE32+ AMD64 DLL, no import or delay-import table',
                passed=sum(c['passed'] for c in results), total=len(results), cases=results,
                compared='Fixed R0-R12, SP, LR, NZCV plus extra lifted registers; full 64 KiB guest memory; return target',
                guards=dict(out_of_bounds_rejected=invalid_rejected,zero_fuel_rejected=fuel_rejected,
                            mismatch_detector_negative_checks=detector_checks))
    report['status']='passed' if all(c['passed'] for c in results) and all(report['guards'].values()) else 'failed'
    output.write_text(json.dumps(report,indent=2),encoding='utf-8')
    return report


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--count',type=int,default=128)
    parser.add_argument('--seed',type=int,default=20261130)
    parser.add_argument('--worker',choices=TARGETS)
    parser.add_argument('--output',type=Path)
    parser.add_argument('--build-root',type=Path,default=ROOT/'build/portlab')
    args=parser.parse_args()
    args.build_root=private_output(args.build_root)
    if not 1<=args.count<=10000: parser.error('count must be in 1..10000')
    if args.worker:
        r=run_one(args.worker,args.build_root/args.worker,args.output,args.count,args.seed)
        print(json.dumps(dict(name=args.worker,status=r['status'],passed=r['passed'],total=r['total'])))
        return 0 if r['status']=='passed' else 1
    library=ROOT/'original/agmod/analysis/libMonsterLife.installed-original.so'
    linker=ROOT/'runtime/toolchains/clang+llvm-20.1.8-x86_64-pc-windows-msvc/bin/lld-link.exe'
    report=dict(host=platform.platform(),machine=platform.machine(),sample_sha256=SAMPLE,
                seed=args.seed,random_cases_per_function=args.count,
                versions={p:importlib.metadata.version(p) for p in ('miasm','llvmlite','unicorn','capstone','pyelftools')},
                miasm_commit='df358f7dabf63c4b8739c5d610579deb5f6c907a',functions=[],limitations=[
                    'Only explicitly selected bounded ARM-state functions. Not complete ELF execution.',
                    'Register/memory ABI adapter uses synthetic objects; no original save or game loop.',
                    'PC compared through exit target; VFP state not comprehensively checked.',
                    'Generated Windows DLLs are private derived code and must never be published.',
                    'No Android APIs, loader relocation, constructors, exceptions, threads or graphics exercised.'
                ])
    for name,symbol in TARGETS.items():
        destination=args.build_root/name
        try:
            compile_function(library,symbol,destination,linker)
        except Exception as exc:
            report['functions'].append(dict(name=name,symbol=symbol,status='unsupported',stage='lift_or_link',
                                            reason=type(exc).__name__+': '+str(exc)[:1500]))
            continue
        detail=destination/'differential.json'
        # Never accept a report from an earlier worker after a crash or timeout.
        detail.unlink(missing_ok=True)
        try:
            proc=subprocess.run([sys.executable,__file__,'--worker',name,'--output',str(detail),
                                 '--build-root',str(args.build_root),'--count',str(args.count),'--seed',str(args.seed)],
                                capture_output=True,text=True,timeout=120)
            (destination/'worker.log').write_text(proc.stdout+proc.stderr,encoding='utf-8')
            if detail.exists() and proc.returncode==0:
                result=json.loads(detail.read_text())
                if result['metadata']!=json.loads((destination/'metadata.json').read_text()):
                    raise ValueError('Worker report does not match current build')
                result.pop('cases')
                result['detail_path']=str(detail.relative_to(ROOT))
            else:
                result=dict(name=name,symbol=symbol,status='failed',stage='execute',exit_code=proc.returncode,
                            reason=(proc.stdout+proc.stderr)[-1500:])
        except subprocess.TimeoutExpired:
            result=dict(name=name,symbol=symbol,status='failed',stage='execute',reason='worker timeout 120s')
        report['functions'].append(result)
    report['total_passed_cases']=sum(f.get('passed',0) for f in report['functions'])
    report['passed_functions']=sum(f['status']=='passed' for f in report['functions'])
    destination=args.output or ROOT/'research/native/recompilation-differential.json'
    destination.write_text(json.dumps(report,indent=2),encoding='utf-8')
    print(json.dumps(dict(report=str(destination),passed_functions=report['passed_functions'],
                         passed_cases=report['total_passed_cases'],
                         outcomes=[dict(name=f['name'],status=f['status'],reason=f.get('reason')) for f in report['functions']]),indent=2))
    required={'clamp','hash','evolution_flag','xp'}
    passed={f['name'] for f in report['functions'] if f['status']=='passed'}
    return 1 if any(f['status']=='failed' for f in report['functions']) or not required<=passed else 0


if __name__=='__main__':
    sys.exit(main())
