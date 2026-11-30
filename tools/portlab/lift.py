"""Bounded ARM function lifting via Miasm's instruction semantics and LLVM backend.

This adapter supplies guest memory/register storage; it does not implement ARM
instructions or game algorithms. Generated IR/objects/DLLs belong in build/ only.
"""
from pathlib import Path
import hashlib
import json
import subprocess

from elftools.elf.elffile import ELFFile
from llvmlite import binding as llvm, ir
from miasm.analysis.machine import Machine
from miasm.core.bin_stream import bin_stream_str
from miasm.core.locationdb import LocationDB
from miasm.expression.expression import ExprId
from miasm.expression.simplifications import expr_simp_high_to_explicit
from miasm.jitter.llvmconvert import LLVMContext_IRCompilation, LLVMFunction_IRCompilation

SAMPLE = 'c7334f205a3bdf019e72e1e5877819c242cc979677af01bd359b8bc5544ee297'
ROOT = Path(__file__).resolve().parents[2]
BASE, MEMORY_SIZE, RETURN = 0x10000, 0x10000, 0x30000


def private_output(path):
    resolved = path.resolve()
    if not any(resolved.is_relative_to((ROOT/folder).resolve()) for folder in ('build','runtime')):
        raise ValueError('Derived code output must remain in ignored build/ or runtime/')
    return resolved


def routine(path, symbol):
    if hashlib.sha256(path.read_bytes()).hexdigest() != SAMPLE:
        raise ValueError('Unexpected library SHA-256')
    with path.open('rb') as stream:
        elf = ELFFile(stream)
        found = elf.get_section_by_name('.dynsym').get_symbol_by_name(symbol)
        if not found or len(found) != 1:
            raise ValueError('Expected exactly one symbol')
        item = found[0]
        section = elf.get_section(item['st_shndx'])
        start = item['st_value']
        if start & 3 or not 0 < item['st_size'] <= 4096:
            raise ValueError('Only bounded ARM-state functions are admitted')
        offset = start - section['sh_addr']
        return start, section.data()[offset:offset+item['st_size']]


class MemoryContext(LLVMContext_IRCompilation):
    def __init__(self):
        llvm.initialize_native_target()
        llvm.initialize_native_asmprinter()
        # llvmlite's default 'jitdefault' emits ELF even on Windows. Explicit
        # AOT code model is required for COFF; no MCJIT engine is used here.
        self.target_machine = llvm.Target.from_default_triple().create_target_machine(
            codemodel='small', reloc='pic', opt=2)

    def address(self, func, addr, size):
        if size % 8 or size > 64:
            raise ValueError('Unsupported memory width')
        b = func.builder
        width = size // 8
        valid = b.and_(b.icmp_unsigned('>=', addr, ir.Constant(addr.type, BASE)),
                       b.icmp_unsigned('<=', addr, ir.Constant(addr.type, BASE+MEMORY_SIZE-width)))
        with b.if_then(b.not_(valid)):
            b.store(ir.Constant(ir.IntType(32), 1), func.local_vars['control'])
            b.ret(ir.Constant(ir.IntType(32), 0))
        offset = b.zext(b.sub(addr, ir.Constant(addr.type, BASE)), ir.IntType(64))
        return b.bitcast(b.gep(func.local_vars['memory'], [offset]), ir.IntType(size).as_pointer())

    def memory_lookup(self, func, addr, size):
        value = func.builder.load(self.address(func, addr, size))
        value.align = 1
        return value

    def memory_write(self, func, addr, size, value):
        store = func.builder.store(value, self.address(func, addr, size))
        store.align = 1
        return store


class BoundedFunction(LLVMFunction_IRCompilation):
    def gen_irblock(self, block):
        b = self.builder
        fuel_ptr = b.gep(self.local_vars['control'], [ir.Constant(ir.IntType(32), 1)])
        fuel = b.load(fuel_ptr)
        with b.if_then(b.icmp_unsigned('==', fuel, ir.Constant(ir.IntType(32), 0))):
            b.store(ir.Constant(ir.IntType(32), 2), self.local_vars['control'])
            b.ret(ir.Constant(ir.IntType(32), 0))
        b.store(b.sub(fuel, ir.Constant(ir.IntType(32), 1)), fuel_ptr)
        return super().gen_irblock(block)


def compile_function(library, symbol, output, linker):
    output = private_output(output)
    output.mkdir(parents=True, exist_ok=True)
    start, code = routine(library, symbol)
    loc_db = LocationDB()
    machine = Machine('arml')
    stream = bin_stream_str(code, base_address=start)
    dis = machine.dis_engine(stream, loc_db=loc_db)
    dis.follow_call = False
    cfg = dis.dis_multiblock(start)
    for block in cfg.blocks:
        if not hasattr(block, 'lines') or not block.lines:
            raise ValueError('Incomplete disassembly')
        for instruction in block.lines:
            if not start <= instruction.offset < start+len(code):
                raise ValueError('Out-of-function instruction')
            if instruction.is_subcall() or instruction.name.startswith(('SVC','SWI')):
                raise ValueError('External calls/syscalls not admitted in pure-function phase')
    lifter = machine.lifter(loc_db)
    ircfg = lifter.new_ircfg_from_asmcfg(cfg)
    ircfg.simplify(expr_simp_high_to_explicit)
    registers = set()
    for block in ircfg.blocks.values():
        for assignments in block.assignblks:
            for dst, reads in assignments.get_rw(mem_read=True).items():
                registers.update(x for x in reads | {dst} if x.is_id())
    registers.discard(lifter.IRDst)
    # A fixed architectural baseline prevents the tested lifter from silently
    # shrinking the oracle's comparison set when it omits a side effect.
    registers.update(ExprId('R'+str(i),32) for i in range(13))
    registers.update(ExprId(name,32) for name in ('SP','LR','PC'))
    registers.update(ExprId(name,1) for name in ('nf','zf','cf','of'))
    registers = sorted(registers, key=lambda r: str(r))
    if any(r.size > 64 for r in registers):
        raise ValueError('Register wider than current state adapter')
    context = MemoryContext()
    context.lifter = lifter
    fn = BoundedFunction(context, name='portlab_run')
    fn.ret_type = ir.IntType(32)
    fn.my_args = [(ExprId('memoryarg', 64), ir.IntType(8).as_pointer(), 'memory'),
                  (ExprId('statearg', 64), ir.IntType(64).as_pointer(), 'state'),
                  (ExprId('controlarg', 64), ir.IntType(32).as_pointer(), 'control')]
    fn.init_fc()
    fn.mod.get_global('IRDst').initializer = ir.Constant(ir.IntType(32), 0)
    state_slots = {}
    for index, reg in enumerate(registers):
        slot = fn.builder.gep(fn.local_vars['state'], [ir.Constant(ir.IntType(32), index)])
        incoming = fn.builder.load(slot)
        if reg.size < 64:
            incoming = fn.builder.trunc(incoming, ir.IntType(reg.size))
        ptr = fn.builder.alloca(ir.IntType(reg.size), name=str(reg))
        fn.builder.store(incoming, ptr)
        fn.local_vars_pointers[str(reg)] = ptr
        state_slots[reg] = slot
    fn.from_ircfg(ircfg, append_ret=False)
    for reg, slot in state_slots.items():
        value = fn.builder.load(fn.local_vars_pointers[str(reg)])
        if reg.size < 64:
            value = fn.builder.zext(value, ir.IntType(64))
        fn.builder.store(value, slot)
    fn.builder.ret(fn.builder.load(fn.mod.get_global('IRDst')))
    fn.mod.triple = llvm.get_default_triple()
    fn.mod.data_layout = str(context.target_machine.target_data)
    module = llvm.parse_assembly(str(fn.mod))
    module.verify()
    # Use LLVM's existing optimiser and target code generator.
    tuning = llvm.create_pipeline_tuning_options(speed_level=2)
    passes = llvm.create_pass_builder(context.target_machine, tuning)
    passes.getModulePassManager().run(module, passes)
    (output / 'lifted.ll').write_text(str(module), encoding='utf-8')
    (output / 'lifted.x64.s').write_text(context.target_machine.emit_assembly(module), encoding='utf-8')
    obj = context.target_machine.emit_object(module)
    (output / 'lifted.obj').write_bytes(obj)
    # A PE x64 DLL with no CRT and no Android dependencies; not a game executable.
    dll = output / 'lifted.dll'
    proc = subprocess.run([str(linker), '/dll', '/noentry', '/machine:x64', '/nodefaultlib', '/Brepro',
                           '/export:portlab_run', '/out:'+str(dll), str(output/'lifted.obj')],
                          capture_output=True, text=True, timeout=60)
    (output / 'link.log').write_text(proc.stdout+proc.stderr, encoding='utf-8')
    if proc.returncode:
        raise RuntimeError('Link failed: '+proc.stderr[-1500:])
    metadata = dict(symbol=symbol, source_sha256=SAMPLE, address=hex(start), arm_bytes=len(code),
                    arm_sha256=hashlib.sha256(code).hexdigest(), ir_blocks=len(ircfg.blocks),
                    registers=[dict(name=str(r), bits=r.size) for r in registers],
                    target_triple=fn.mod.triple, object_sha256=hashlib.sha256(obj).hexdigest(),
                    dll_sha256=hashlib.sha256(dll.read_bytes()).hexdigest())
    (output / 'metadata.json').write_text(json.dumps(metadata, indent=2), encoding='utf-8')
    return metadata
