"""Repeat a bounded Dynarmic A32 -> Windows x64 smoke test; never alter source inputs.

Upstream DLL and wrapper sources are kept in runtime/toolchains/dynarmic.
Extracted game code is generated only under build/dynarmic-probe.
"""
import argparse
import hashlib
import json
from pathlib import Path
import struct
import subprocess
import sys
import zlib

from unicorn import Uc, UC_ARCH_ARM, UC_MODE_ARM, UC_PROT_READ, UC_PROT_WRITE, UC_PROT_EXEC, __version__ as unicorn_version
from unicorn.arm_const import UC_ARM_REG_R0, UC_ARM_REG_R1, UC_ARM_REG_R2, UC_ARM_REG_R3, UC_ARM_REG_SP, UC_ARM_REG_LR, UC_ARM_REG_PC, UC_ARM_REG_CP_REG, UC_ARM_REG_FPEXC, UC_ARM_REG_FPSCR

ROOT = Path(__file__).resolve().parents[2]
EXPECTED_LIBRARY = 'c7334f205a3bdf019e72e1e5877819c242cc979677af01bd359b8bc5544ee297'
EXPECTED_DLL = '287b85a46596416be44fe749db00fe95a77aa5728099c8e416c0f21cf606c13a'


def unicorn_oracle(code, record, regs):
    cpu = Uc(UC_ARCH_ARM, UC_MODE_ARM)
    # Enable CP10/CP11 and VFP, with round-to-nearest and non-flushing default FPSCR.
    cpu.reg_write(UC_ARM_REG_CP_REG, (15, 0, 0, 1, 0, 0, 2, 0xf << 20))
    cpu.reg_write(UC_ARM_REG_FPEXC, 0x40000000)
    cpu.reg_write(UC_ARM_REG_FPSCR, 0)
    cpu.mem_map(0x1000, 0x1000, UC_PROT_READ | UC_PROT_EXEC)
    cpu.mem_map(0x2000, 0x1000, UC_PROT_READ | UC_PROT_WRITE)
    cpu.mem_map(0x3000, 0x1000, UC_PROT_READ | UC_PROT_EXEC)
    cpu.mem_map(0x4000, 0x1000, UC_PROT_READ | UC_PROT_WRITE)
    cpu.mem_write(0x1000, code)
    cpu.mem_write(0x2000, record)
    for register, value in zip((UC_ARM_REG_R0, UC_ARM_REG_R1, UC_ARM_REG_R2, UC_ARM_REG_R3), regs):
        cpu.reg_write(register, value)
    cpu.reg_write(UC_ARM_REG_SP, 0x4ff0)
    cpu.reg_write(UC_ARM_REG_LR, 0x3000)
    cpu.emu_start(0x1000, 0x3000, timeout=1000000, count=10000)
    if cpu.reg_read(UC_ARM_REG_PC) != 0x3000:
        raise RuntimeError('Unicorn did not return within its instruction/time budget')
    return cpu.reg_read(UC_ARM_REG_R0), bytes(cpu.mem_read(0x2000, len(record)))


def get_symbol(data, wanted):
    h = struct.unpack_from('<HHIIIIIHHHHHH', data, 16)
    sections = [struct.unpack_from('<10I', data, h[5] + i*h[-3]) for i in range(h[-2])]
    table = next(s for s in sections if s[1] == 11)
    names_section = sections[table[6]]
    names = data[names_section[4]:names_section[4]+names_section[5]]
    for n, value, size, info, other, section_index in struct.iter_unpack('<IIIBBH', data[table[4]:table[4]+table[5]]):
        name = names[n:names.index(0, n)].decode()
        if name == wanted:
            section = sections[section_index]
            offset = section[4] + value - section[3]
            return data[offset:offset+size]
    raise ValueError('Missing symbol ' + wanted)


def run(java_bin):
    tool = ROOT/'runtime/toolchains/dynarmic'
    output = ROOT/'build/dynarmic-probe'
    output.mkdir(parents=True, exist_ok=True)
    classes = output/'classes'
    classes.mkdir(exist_ok=True)
    dll = tool/'dynarmic.dll'
    dll_data = dll.read_bytes()
    if hashlib.sha256(dll_data).hexdigest() != EXPECTED_DLL:
        raise ValueError('DLL identity mismatch')
    pe = struct.unpack_from('<I', dll_data, 0x3c)[0]
    machine = struct.unpack_from('<H', dll_data, pe+4)[0]
    magic = struct.unpack_from('<H', dll_data, pe+24)[0]
    if dll_data[pe:pe+4] != b'PE\0\0' or machine != 0x8664 or magic != 0x20b:
        raise ValueError('Expected an x64 PE32+ DLL')
    library = ROOT/'original/agmod/analysis/libMonsterLife.installed-original.so'
    data = library.read_bytes()
    if hashlib.sha256(data).hexdigest() != EXPECTED_LIBRARY:
        raise ValueError('Original library identity mismatch')
    sources = [tool/n for n in ('Dynarmic.java', 'DynarmicCallback.java', 'DynarmicException.java')]
    sources.append(Path(__file__).with_name('DynarmicProbe.java'))
    jar = tool/'slf4j-api-2.0.17.jar'
    build = subprocess.run([str(java_bin/'javac.exe'), '-cp', str(jar), '-d', str(classes), *map(str, sources)],
                           capture_output=True, text=True, timeout=60)
    (output/'javac.log').write_text(build.stdout+build.stderr, encoding='utf-8')
    if build.returncode: raise RuntimeError('javac failed; see build/dynarmic-probe/javac.log')
    symbol = '_ZN6engine7objects8monsters15MonsterInstance5GetXpEv'
    getter = get_symbol(data, symbol)
    # Authored fixture: empty input branch, array loop, 32-bit wraparound addition.
    sum_code = struct.pack('<10I', 0xe3510000, 0x03a00000, 0x012fff1e, 0xe3a02000,
                           0xe4903004, 0xe0822003, 0xe2511001, 0x1afffffb,
                           0xe1a00002, 0xe12fff1e)
    cases = []
    for value in (0, 42, 0xffffffff):
        record = bytearray(0x200)
        struct.pack_into('<I', record, 0x17c, value)
        cases.append(('game_get_xp', getter, bytes(record), [0x2000,0,0,0], value))
    for values in ([], [1], [1,2,3,4,5], [0xffffffff,1,0x80000000]):
        record = struct.pack('<'+'I'*len(values), *values) if values else b'\0'*4
        cases.append(('authored_array_sum', sum_code, record, [0x2000,len(values),0,0], sum(values)&0xffffffff))
    hash_symbol = 'lh_strhash'
    hash_code = get_symbol(data, hash_symbol)
    for value in (None, b'', b'A', b'Monster Life', bytes([0x80,0xff,1,127]), b'ABCD'*32):
        record = (value or b'') + b'\0'
        cases.append(('game_lh_strhash', hash_code, record, [0 if value is None else 0x2000,0,0,0], None))
    cooldown_symbol = '_ZN6engine7objects8monsters15MonsterInstance18IsInCombatCooldownEv'
    cooldown_code = get_symbol(data, cooldown_symbol)
    cooldown_bits = [0x00000000, 0x80000000, 0x3f800000, 0xbf800000,
                     0x00000001, 0x80000001, 0x7f7fffff, 0xff7fffff,
                     0x7f800000, 0xff800000, 0x7fc00000, 0xffc00000,
                     0x7f800001, 0xff800001]
    for bits in cooldown_bits:
        record = bytearray(0x200)
        struct.pack_into('<I', record, 0x180, bits)
        cases.append(('game_cooldown_float_' + hex(bits), cooldown_code, bytes(record), [0x2000,0,0,0], None))
    adler_symbol = 'adler32_combine'
    adler_code = get_symbol(data, adler_symbol)
    for left, right in [(b'',b''), (b'abc',b'def'), (b'A'*17,b'B'*65), (bytes(range(256)),b'tail')]:
        cases.append(('game_adler32_combine', adler_code, b'\0'*4,
                      [zlib.adler32(left),zlib.adler32(right),len(right),0], zlib.adler32(left+right)))
    for first, second, length in [(0,0,0), (0xffffffff,0xffffffff,1), (0x12345678,0x87654321,65521),
                                  (0x12345678,0x87654321,0x7fffffff), (0x12345678,0x87654321,0xffffffff)]:
        cases.append(('game_adler32_combine_register_boundary', adler_code, b'\0'*4,
                      [first,second,length,0], None))
    observations = []
    for i, (kind, code, record, regs, expected) in enumerate(cases):
        oracle_r0, oracle_memory = unicorn_oracle(code, record, regs)
        code_path, data_path, after = (output/f'{i}.{suffix}' for suffix in ('code.bin','data.bin','after.bin'))
        code_path.write_bytes(code)
        data_path.write_bytes(record)
        cmd = [str(java_bin/'java.exe'), '-cp', str(classes)+';'+str(jar), 'DynarmicProbe',
               str(dll), str(code_path), str(data_path), *map(str, regs), str(after)]
        proc = subprocess.run(cmd, capture_output=True, text=True, timeout=20)
        (output/f'{i}.log').write_text(proc.stdout+proc.stderr, encoding='utf-8')
        if proc.returncode: raise RuntimeError(f'Probe {i} failed; see build/dynarmic-probe/{i}.log')
        observed = json.loads(next(l for l in proc.stdout.splitlines() if l.startswith('{')))
        memory_unchanged = after.read_bytes() == record
        memory_matches_oracle = after.read_bytes() == oracle_memory
        differential_passed = observed['r0'] == oracle_r0 and memory_matches_oracle
        reference_matches = None if expected is None else oracle_r0 == expected
        # The purpose is faithful execution of this binary. A named function may not
        # agree with a current reference library; retain that as separate evidence.
        reference_kind = 'python_zlib_reference' if kind == 'game_adler32_combine' else 'fixture_expected'
        passed = differential_passed and (reference_kind == 'python_zlib_reference' or reference_matches is not False)
        observations.append(dict(case=i, kind=kind, registers_in=regs, expected_r0=expected,
                                 oracle_r0=oracle_r0, observed=observed,
                                 memory_unchanged=memory_unchanged, memory_matches_oracle=memory_matches_oracle,
                                 differential_passed=differential_passed,
                                 reference_kind=reference_kind if expected is not None else None,
                                 reference_matches=reference_matches,
                                 passed=passed))
    report = dict(library_sha256=EXPECTED_LIBRARY, dll_sha256=EXPECTED_DLL,
                  dll_format=dict(pe_machine=hex(machine), optional_header_magic=hex(magic)),
                  upstream=json.loads((tool/'upstream.json').read_text()),
                  java=str(java_bin/'java.exe'), symbols=[symbol, hash_symbol, cooldown_symbol, adler_symbol], cases=observations,
                  oracle='Unicorn '+unicorn_version,
                  oracle_vfp_setup=dict(cpacr='CP10/CP11 full access', fpexc='0x40000000', fpscr='0'),
                  total=len(cases), passed=sum(o['passed'] for o in observations),
                  differential_passed=sum(o['differential_passed'] for o in observations),
                  reference_mismatches=[o['case'] for o in observations if o['reference_matches'] is False],
                  scope='Windows x64 Dynarmic A32 JIT differential test against Unicorn, no interpreter fallback. Four original functions (getter, string hash, cooldown VFP predicate, Adler checksum combine) plus one authored branch/loop/memory fixture. Compares R0 and complete test data buffer; does not compare all architectural state, FPSCR exception flags or arbitrary FP rounding modes. No full ELF loading, Android services, gameplay loop, rendering or full-port performance.')
    dest=ROOT/'research/native/dynarmic-probe.json'
    dest.write_text(json.dumps(report, indent=2), encoding='utf-8')
    print(json.dumps(dict(report=str(dest), total=report['total'], passed=report['passed'],
                          differential_passed=report['differential_passed'], reference_mismatches=report['reference_mismatches'])))
    if report['passed'] != report['total']:
        raise SystemExit(1)


if __name__ == '__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--java-bin', type=Path, required=True)
    run(parser.parse_args().java_bin)
