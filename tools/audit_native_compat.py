"""Read-only APK/OBB ELF inventory and host-interface checklist (stdlib only).

No game bytes or pseudocode are copied into reports. The reports contain symbol,
relocation, ABI and package metadata. Every interface is initially unresolved.
"""
from __future__ import annotations

import argparse
from collections import Counter
import csv
import hashlib
import json
from pathlib import Path
import re
import struct
import zipfile

ROOT = Path(__file__).resolve().parents[1]
PINS = {
    'Monster_Life_v1.1.5-Mod.agmod.org.apk': 'a2d5bf2d61c944c448fd012e94a2f6c16957ef89a52c14f2d1b2a4c07d0f5c72',
    'main.111.com.gameloft.android.ANMP.GloftMKHM.obb': 'd11c2ed3512496a0ba7e4cb961aa6032d86b162aeb1f465b8073ec3b20d6c1dc',
    'patch.1159.com.gameloft.android.ANMP.GloftMKHM.obb': '35ce584e9e6e659702bcc91f39bcea7d91a9ed02b918572b6c575710575bdddf',
}
ARM_RELOCS = {0:'R_ARM_NONE', 2:'R_ARM_ABS32', 3:'R_ARM_REL32', 20:'R_ARM_COPY',
              21:'R_ARM_GLOB_DAT', 22:'R_ARM_JUMP_SLOT', 23:'R_ARM_RELATIVE',
              17:'R_ARM_TLS_DTPMOD32', 18:'R_ARM_TLS_DTPOFF32', 19:'R_ARM_TLS_TPOFF32'}
ATTR_NAMES = {4:'Tag_CPU_raw_name', 5:'Tag_CPU_name', 6:'Tag_CPU_arch', 7:'Tag_CPU_arch_profile',
              8:'Tag_ARM_ISA_use', 9:'Tag_THUMB_ISA_use', 10:'Tag_FP_arch', 11:'Tag_WMMX_arch',
              12:'Tag_Advanced_SIMD_arch', 13:'Tag_PCS_config', 14:'Tag_ABI_PCS_R9_use',
              15:'Tag_ABI_PCS_RW_data', 16:'Tag_ABI_PCS_RO_data', 17:'Tag_ABI_PCS_GOT_use',
              18:'Tag_ABI_PCS_wchar_t', 19:'Tag_ABI_FP_rounding', 20:'Tag_ABI_FP_denormal',
              21:'Tag_ABI_FP_exceptions', 22:'Tag_ABI_FP_user_exceptions', 23:'Tag_ABI_FP_number_model',
              24:'Tag_ABI_align_needed', 25:'Tag_ABI_align_preserved', 26:'Tag_ABI_enum_size',
              27:'Tag_ABI_HardFP_use', 28:'Tag_ABI_VFP_args', 29:'Tag_ABI_WMMX_args',
              30:'Tag_ABI_optimization_goals', 31:'Tag_ABI_FP_optimization_goals',
              32:'Tag_compatibility', 64:'Tag_nodefaults', 65:'Tag_also_compatible_with',
              67:'Tag_conformance'}


def digest(data):
    return hashlib.sha256(data).hexdigest()


def cstring(data, offset):
    if offset < 0 or offset >= len(data):
        raise ValueError('String offset outside table')
    end = data.index(0, offset)
    return data[offset:end].decode('utf-8', 'replace'), end+1


def uleb(data, offset, end):
    value = shift = 0
    while offset < end and shift <= 63:
        byte = data[offset]
        offset += 1
        value |= (byte & 127) << shift
        if not byte & 128:
            return value, offset
        shift += 7
    raise ValueError('Invalid ULEB128')


def arm_attributes(data, endian):
    if not data:
        return []
    if data[:1] != b'A':
        raise ValueError('Unsupported ARM attributes format')
    result, pos = [], 1
    while pos < len(data):
        size, = struct.unpack_from(endian+'I', data, pos)
        end = pos+size
        if size < 5 or end > len(data):
            raise ValueError('Invalid attributes vendor length')
        vendor, cursor = cstring(data, pos+4)
        if vendor != 'aeabi':
            result.append(dict(vendor=vendor, status='unparsed vendor', size=size))
            pos = end
            continue
        while cursor < end:
            start = cursor
            scope, cursor = uleb(data, cursor, end)
            length, = struct.unpack_from(endian+'I', data, cursor)
            cursor += 4
            subend = start+length
            if subend > end or subend < cursor:
                raise ValueError('Invalid attributes scope length')
            if scope != 1:
                result.append(dict(vendor=vendor, scope=scope, status='non-file attributes not decoded'))
                cursor = subend
                continue
            attributes = []
            while cursor < subend:
                tag, cursor = uleb(data, cursor, subend)
                if tag == 32:
                    number, cursor = uleb(data, cursor, subend)
                    string, cursor = cstring(data, cursor)
                    value = dict(number=number, string=string)
                elif tag in (4, 5) or (tag >= 32 and tag % 2):
                    value, cursor = cstring(data, cursor)
                else:
                    value, cursor = uleb(data, cursor, subend)
                if cursor > subend:
                    raise ValueError('Attribute crosses scope boundary')
                attributes.append(dict(tag=tag, name=ATTR_NAMES.get(tag, 'Tag_'+str(tag)), value=value))
            result.append(dict(vendor=vendor, scope='file', attributes=attributes))
        pos = end
    return result


def parse_elf(data, identity):
    if data[:4] != b'\x7fELF' or data[4] not in (1, 2) or data[5] not in (1, 2):
        raise ValueError('Invalid ELF identification')
    bits = 32 if data[4] == 1 else 64
    endian = '<' if data[5] == 1 else '>'
    header = struct.unpack_from(endian+('HHIIIIIHHHHHH' if bits == 32 else 'HHIQQQIHHHHHH'), data, 16)
    etype, machine, version, entry, phoff, shoff, flags, ehsize, phentsize, phnum, shentsize, shnum, shstrndx = header
    segments = []
    pfmt = endian+('8I' if bits == 32 else 'IIQQQQQQ')
    if phentsize != struct.calcsize(pfmt):
        raise ValueError('Unexpected program header stride')
    for i in range(phnum):
        values = struct.unpack_from(pfmt, data, phoff+i*phentsize)
        if bits == 32:
            typ, off, va, pa, filesz, memsz, pflags, align = values
        else:
            typ, pflags, off, va, pa, filesz, memsz, align = values
        if off+filesz > len(data):
            raise ValueError('Segment outside file')
        segments.append(dict(type_number=typ, type={0:'PT_NULL',1:'PT_LOAD',2:'PT_DYNAMIC',3:'PT_INTERP',
            4:'PT_NOTE',6:'PT_PHDR',7:'PT_TLS',0x70000001:'PT_ARM_EXIDX',0x6474e551:'PT_GNU_STACK'}.get(typ,str(typ)),
            offset=off, virtual_address=hex(va), file_size=filesz, memory_size=memsz, flags=pflags, alignment=align))
    if shnum == 0 or shstrndx == 0xffff:
        raise ValueError('Extended/missing section numbering requires a different parser')
    sfmt = endian+('10I' if bits == 32 else 'IIQQQQIIQQ')
    sections = []
    for i in range(shnum):
        fields = struct.unpack_from(sfmt, data, shoff+i*shentsize)
        s = dict(zip(('name_offset','type','flags','address','offset','size','link','info','alignment','entry_size'), fields))
        if s['type'] != 8 and s['offset']+s['size'] > len(data):
            raise ValueError('Section outside file')
        sections.append(s)
    def body(s): return data[s['offset']:s['offset']+s['size']]
    names = body(sections[shstrndx])
    for s in sections:
        s['name'] = cstring(names, s.pop('name_offset'))[0]
    named = {s['name']:s for s in sections}
    symbols, tables = [], {}
    for index, s in enumerate(sections):
        if s['type'] != 11:
            continue
        table = body(sections[s['link']])
        sf = endian+('IIIBBH' if bits == 32 else 'IBBHQQ')
        if s['entry_size'] != struct.calcsize(sf) or s['size'] % s['entry_size']:
            raise ValueError('Unexpected dynamic symbol stride')
        rows = []
        for ordinal, row in enumerate(struct.iter_unpack(sf, body(s))):
            if bits == 32:
                no, value, size, info, other, shindex = row
            else:
                no, info, other, shindex, value, size = row
            symbol = dict(ordinal=ordinal, table=s['name'], name=cstring(table,no)[0], value=hex(value),
                          size=size, type={0:'NOTYPE',1:'OBJECT',2:'FUNC',3:'SECTION',4:'FILE',6:'TLS',10:'GNU_IFUNC'}.get(info&15,str(info&15)),
                          binding={0:'LOCAL',1:'GLOBAL',2:'WEAK',10:'GNU_UNIQUE'}.get(info>>4,str(info>>4)),
                          visibility={0:'DEFAULT',1:'INTERNAL',2:'HIDDEN',3:'PROTECTED'}.get(other&3,str(other&3)),
                          section_index=shindex, defined=shindex != 0)
            rows.append(symbol)
        tables[index] = rows
        symbols.extend(rows)
    relocations = []
    for s in sections:
        if s['type'] not in (4, 9):
            continue
        fmt = endian+('II' if bits == 32 else 'QQ')
        if s['type'] == 4:
            fmt += 'i' if bits == 32 else 'q'
        if s['entry_size'] != struct.calcsize(fmt) or s['size'] % s['entry_size']:
            raise ValueError('Unexpected relocation stride')
        symtab = tables.get(s['link'])
        for ordinal, r in enumerate(struct.iter_unpack(fmt, body(s))):
            offset, info = r[:2]
            typ = info & (255 if bits == 32 else 0xffffffff)
            symbol_index = info >> (8 if bits == 32 else 32)
            if symtab is not None and symbol_index >= len(symtab):
                raise ValueError('Relocation symbol index outside table')
            relocations.append(dict(section=s['name'], ordinal=ordinal, offset=hex(offset), type_number=typ,
                                    type=ARM_RELOCS.get(typ, 'R_ARM_'+str(typ)) if machine == 40 else str(typ),
                                    symbol_index=symbol_index, symbol=symtab[symbol_index]['name'] if symtab else None,
                                    addend=r[2] if len(r) == 3 else None,
                                    addend_source='explicit RELA' if len(r) == 3 else 'implicit target memory; not decoded'))
    dynamic, needed = [], []
    for s in sections:
        if s['type'] != 6:
            continue
        strings = body(sections[s['link']])
        for tag, value in struct.iter_unpack(endian+('iI' if bits == 32 else 'qQ'), body(s)):
            dynamic.append(dict(tag=tag, value=hex(value)))
            if tag == 1:
                needed.append(cstring(strings,value)[0])
            if tag == 0:
                break
    attrs = arm_attributes(body(named['.ARM.attributes']), endian) if '.ARM.attributes' in named else []
    fileattrs = {a['tag']:a['value'] for v in attrs for a in v.get('attributes', [])}
    eabi = flags >> 24 if machine == 40 else None
    fp = ('VFP argument convention' if flags&0x400 else 'base AAPCS argument convention') if machine == 40 and eabi >= 5 else 'unknown'
    if flags&0x600 == 0x600:
        fp = 'conflicting float ABI flags'
    imports = [s for s in symbols if s['name'] and not s['defined']]
    exports = [s for s in symbols if s['name'] and s['defined'] and s['binding'] in ('GLOBAL','WEAK','GNU_UNIQUE') and s['visibility'] in ('DEFAULT','PROTECTED')]
    counts = Counter(('defined_' if s['defined'] else 'undefined_')+s['type'] for s in symbols)
    relcounts = Counter(r['type'] for r in relocations)
    rawstrings = {m.group().decode('ascii') for m in re.finditer(rb'[ -~]{5,}', data)}
    # These landmarks demonstrate an indirect boundary, not its complete call signatures.
    landmarks = [dict(value=s, evidence='exact printable string present', runtime_verified=False)
                 for s in ('android/media/AudioTrack', 'android/media/AudioRecord', 'java/lang/String',
                           'getMinBufferSize', 'AudioTrack') if s in rawstrings]
    report = dict(**identity, bytes=len(data), sha256=digest(data), elf_class=bits,
                  byte_order='little' if endian == '<' else 'big', osabi=data[7], abi_version=data[8],
                  machine_number=machine, machine={40:'EM_ARM',183:'EM_AARCH64',62:'EM_X86_64',3:'EM_386'}.get(machine,'unknown'),
                  elf_type={1:'ET_REL',2:'ET_EXEC',3:'ET_DYN'}.get(etype,str(etype)), entry_point=hex(entry), flags=hex(flags),
                  eabi_version=eabi, float_argument_abi=fp, arm_attributes=attrs,
                  architecture_interpretation=dict(cpu_name=fileattrs.get(5), arm_arch='ARMv7' if fileattrs.get(6)==10 else fileattrs.get(6),
                      profile=chr(fileattrs[7]) if fileattrs.get(7) in (65,82,77,83) else fileattrs.get(7),
                      fp_isa='VFPv3' if fileattrs.get(10)==3 else fileattrs.get(10),
                      vfp_arguments_tag_present=28 in fileattrs, vfp_arguments_tag=fileattrs.get(28),
                      evidence='ELF metadata declaration, not instruction coverage'),
                  sections=sections, program_header_count=phnum, segments=segments, needed=needed, dynamic_entries=dynamic,
                  symbol_version_sections=[s['name'] for s in sections if s['name'].startswith('.gnu.version')],
                  symbol_counts=dict(sorted(counts.items())), dynamic_symbol_records=len(symbols),
                  named_import_records=len(imports), exported_records=len(exports),
                  data_imports=[s['name'] for s in imports if s['type']=='OBJECT'],
                  arm_exidx_entries=named['.ARM.exidx']['size']//8 if '.ARM.exidx' in named else 0,
                  defined_function_records_marked_thumb=sum(s['type']=='FUNC' and s['defined'] and int(s['value'],16)&1 != 0 for s in symbols),
                  relocation_count=len(relocations), relocation_counts=dict(sorted(relcounts.items())),
                  jni_exports=[s['name'] for s in exports if s['name'].startswith('Java_') or s['name'] in ('JNI_OnLoad','JNI_OnUnload')],
                  indirect_runtime_landmarks=landmarks)
    return report, symbols, relocations, imports


FILES = set('open close read write pread pwrite lseek fstat stat statfs fopen fclose fread fwrite fseek ftell rewind fdopen fflush fgets fputs fputc getc putc getwc putwc ungetc ungetwc remove unlink rename mkdir rmdir opendir readdir closedir chmod chdir getcwd setvbuf fcntl ioctl'.split())
NETWORK = set('socket connect bind listen accept send recv sendto recvfrom shutdown getsockopt setsockopt getpeername getsockname gethostbyname gethostname inet_addr inet_ntoa select poll'.split())
MATH = set('sin cos tan asin acos atan atan2 sinh cosh tanh exp log log10 sqrt pow floor ceil fmod modf ldexp frexp'.split())
TIME = set('time clock clock_gettime gettimeofday gmtime gmtime_r localtime localtime_r mktime strftime strptime difftime nanosleep usleep'.split())
PROCESS = set('exit abort atexit getuid geteuid getgid getegid getpid getpwuid getenv raise sigaction bsd_signal setjmp longjmp'.split())
LIBC = set('iscntrl _toupper_tab_ wcscoll strncasecmp towupper strncpy strlen strdup wcrtomb strxfrm isupper strlcat wmemcpy wcsxfrm strtok strpbrk towlower atoi isxdigit strlcpy __sF strcoll snprintf vsprintf sscanf iswctype strcmp toupper _ctype_ strncat strrchr qsort memset isspace tolower strcpy memchr wctype islower strtok_r memcmp wcscmp ispunct isalnum strtod strtol wmemmove strcasecmp malloc calloc free realloc wmemchr wmemset strcspn memcpy memmove strtoll _tolower_tab_ srand48 btowc strtoul atol isalpha wcscpy strstr strchr mbrtowc strncmp wcslen setlocale strerror_r strerror strcat lrand48 wctob wmemcmp wcsftime printf fprintf puts putchar vfprintf sprintf vsnprintf perror __errno __assert2 __stack_chk_fail __stack_chk_guard'.split())


def classify(name):
    if name.startswith(('gl','egl')):
        return 'graphics', 'OpenGL/EGL symbol prefix', 'Bridge GLES state and guest memory; verify extension availability'
    if name.startswith(('sl','alc','al')) and name not in LIBC:
        return 'audio', 'audio API prefix candidate; review required', 'Resolve audio API identity before implementation'
    if name.startswith('pthread_') or name == 'sched_yield':
        return 'threading', 'POSIX thread name', 'Preserve guest pthread object layout, TLS, synchronization and callbacks'
    if name in FILES:
        return 'filesystem', 'explicit POSIX/stdio name set', 'Translate guest paths, handles, errno and 32-bit structures; do not expose host FILE layout'
    if name in NETWORK:
        return 'network', 'explicit socket/resolver name set', 'Define offline behavior and guest socket/errno structure translation'
    if name.startswith('__android_log'):
        return 'android_logging', 'Android log prefix', 'Format ARM varargs correctly and route to host log'
    if name.startswith(('__cxa_', '__gnu_Unwind', '_Unwind_', '_Z')):
        return 'cpp_runtime', 'C++/unwind name prefix', 'Preserve ARM C++ lifetime/exception ABI; cannot call host C++ ABI directly'
    if name in MATH:
        return 'math', 'explicit C math name set', 'Preserve ARM softfp arguments, return values and FP corner cases'
    if name in TIME:
        return 'time', 'explicit clock/calendar name set', 'Translate 32-bit time structures and deterministic test clocks'
    if name in PROCESS:
        return 'process_runtime', 'explicit process/signal/environment name set', 'Implement guest process semantics without invoking host exit or signal blindly'
    if name in LIBC:
        return 'libc', 'explicit C/Bionic runtime name set', 'Translate pointers, data symbols, locale and ARM varargs; test memory bounds'
    return 'unknown', 'unclassified; manual review required', 'No automatic stub or host binding permitted'


def audit(payload, output):
    output.mkdir(parents=True, exist_ok=True)
    packages, libraries, allsymbols, allrelocs, apis = [], [], [], [], []
    paths = sorted(p for p in payload.rglob('*') if p.suffix.lower() in ('.apk','.obb'))
    if {p.name for p in paths} != set(PINS):
        raise ValueError('Package set differs from pinned sample; explicitly update inventory before auditing')
    for path in paths:
        before = digest(path.read_bytes())
        if before != PINS[path.name]:
            raise ValueError('Package hash mismatch: '+path.name)
        scanned = directories = 0
        signatures = Counter()
        candidates = []
        with zipfile.ZipFile(path) as archive:
            for info in archive.infolist():
                if info.is_dir():
                    directories += 1
                    continue
                with archive.open(info) as stream:
                    magic = stream.read(4)
                scanned += 1
                if magic == b'\x7fELF':
                    candidates.append(info.filename)
                    library_id = f'elf-{len(libraries):03d}'
                    report, symbols, relocs, imports = parse_elf(archive.read(info), dict(id=library_id, package=path.name, member=info.filename))
                    libraries.append(report)
                    allsymbols.extend(dict(library=library_id, **s) for s in symbols)
                    allrelocs.extend(dict(library=library_id, **r) for r in relocs)
                    for symbol in imports:
                        category, rule, contract = classify(symbol['name'])
                        apis.append(dict(library=library_id, symbol=symbol['name'], symbol_type=symbol['type'],
                                         direction='native_to_host', category=category, classification_rule=rule,
                                         evidence='ELF undefined dynamic symbol', status='unimplemented',
                                         contract=contract, actual_provider='unresolved; DT_NEEDED is a library-level list'))
                    for name in report['jni_exports']:
                        apis.append(dict(library=library_id, symbol=name, symbol_type='FUNC', direction='java_to_native',
                                         category='jni', classification_rule='Java_ export or JNI lifecycle name',
                                         evidence='ELF defined exported symbol', status='unimplemented',
                                         contract='Specify JNI environment, object handles, lifecycle and callback marshaling',
                                         actual_provider='native game entrypoint; host Java/JNI replacement unresolved'))
                elif info.filename.lower().endswith(('.so','.dll','.dylib')):
                    signatures['native_named_non_elf'] += 1
                if magic[:2] == b'MZ':
                    signatures['MZ_candidate'] += 1
                if magic in (b'\xce\xfa\xed\xfe',b'\xcf\xfa\xed\xfe',b'\xfe\xed\xfa\xce',b'\xfe\xed\xfa\xcf'):
                    signatures['MachO_candidate'] += 1
        after = digest(path.read_bytes())
        if before != after:
            raise ValueError('Input changed during audit')
        packages.append(dict(name=path.name, sha256=before, bytes=path.stat().st_size,
                             entries=scanned+directories, files_magic_scanned=scanned, directories=directories,
                             elf_members=candidates, other_signatures=dict(signatures), unchanged_after_audit=True))
    symbols_path = output/'native-symbols.jsonl'
    with symbols_path.open('w',encoding='utf-8',newline='\n') as f:
        for row in allsymbols:
            f.write(json.dumps(row,ensure_ascii=False,separators=(',',':'))+'\n')
    reloc_path = output/'native-relocations.csv'
    if allrelocs:
        with reloc_path.open('w',encoding='utf-8',newline='') as f:
            writer = csv.DictWriter(f,fieldnames=list(allrelocs[0]))
            writer.writeheader()
            writer.writerows(allrelocs)
    with (output/'compat-api.csv').open('w',encoding='utf-8',newline='') as f:
        writer = csv.DictWriter(f,fieldnames=list(apis[0]))
        writer.writeheader()
        writer.writerows(apis)
    interface_report = dict(interfaces=apis,
        imports_by_category=dict(sorted(Counter(a['category'] for a in apis if a['direction']=='native_to_host').items())),
        exports_by_category=dict(sorted(Counter(a['category'] for a in apis if a['direction']=='java_to_native').items())),
        non_import_boundaries=[dict(category='audio', status='unimplemented; indirect JNI boundary not exhaustively recovered',
                                   evidence='Vox Android driver symbols and AudioTrack string landmarks; see library metadata'),
                              dict(category='jni', status='unimplemented; outbound JNIEnv function-table calls not enumerated',
                                   evidence='JNI calls may be indirect and absent from ELF undefined symbols')],
        rules='Name-based static classification is an implementation checklist, not observed runtime coverage. No stubs or wrappers generated.')
    (output/'compat-api.json').write_text(json.dumps(interface_report,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    summary = dict(schema_version=1, packages=packages, libraries=libraries,
                   scan=dict(packages=len(packages), entries=sum(p['entries'] for p in packages),
                             files_magic_scanned=sum(p['files_magic_scanned'] for p in packages), elf_count=len(libraries),
                             coverage='First four bytes of every non-directory top-level ZIP member; no recursion inside opaque resource containers'),
                   artifacts=dict(symbols=dict(path=symbols_path.name,records=len(allsymbols),sha256=digest(symbols_path.read_bytes())),
                                  relocations=dict(path=reloc_path.name,records=len(allrelocs),sha256=digest(reloc_path.read_bytes())),
                                  interfaces='compat-api.json', interface_csv='compat-api.csv'),
                   limitations=['Metadata inspection is not game execution or a validated Windows loader.',
                                'No source or instruction bytes are written into these reports.',
                                'DT_NEEDED does not identify which provider resolved each import at runtime.',
                                'ARM attributes declare build requirements, not an exhaustive instruction scan.',
                                'JNI dynamic registration, indirect JNIEnv calls and DEX behavior require further analysis.',
                                'Current parser requires ordinary ELF section numbering; unsupported layouts fail explicitly.'])
    (output/'native-abi.json').write_text(json.dumps(summary,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    print(json.dumps(dict(scan=summary['scan'], imports_by_category=interface_report['imports_by_category'],
                          jni_exports=sum(a['direction']=='java_to_native' for a in apis), output=str(output)),ensure_ascii=False))
    return summary


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--payload',type=Path,default=ROOT/'original/agmod/payload')
    parser.add_argument('--output',type=Path,default=ROOT/'research/native')
    args = parser.parse_args()
    audit(args.payload,args.output)
