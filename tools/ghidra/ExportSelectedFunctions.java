// Export bounded function analysis to a caller-selected private output directory.
// @category MonsterLife
import ghidra.app.script.GhidraScript;
import ghidra.app.decompiler.DecompInterface;
import ghidra.app.decompiler.DecompileResults;
import ghidra.app.cmd.function.CreateFunctionCmd;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Instruction;
import ghidra.program.model.listing.InstructionIterator;
import ghidra.program.model.symbol.Symbol;
import com.google.gson.GsonBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ExportSelectedFunctions extends GhidraScript {
    @Override public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length != 2) throw new IllegalArgumentException("selectors.txt output-directory");
        Path out = Path.of(args[1]);
        Files.createDirectories(out);
        List<Map<String,Object>> results = new ArrayList<>();
        DecompInterface decompiler = new DecompInterface();
        decompiler.openProgram(currentProgram);
        try {
            for (String raw : Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8)) {
                String name = raw.trim();
                if (name.isEmpty() || name.startsWith("#")) continue;
                Map<String,Object> item = new LinkedHashMap<>();
                item.put("selector", name);
                results.add(item);
                try {
                    List<Symbol> symbols = currentProgram.getSymbolTable().getGlobalSymbols(name);
                    if (symbols.size() != 1) throw new IllegalStateException("Expected one global symbol, found " + symbols.size());
                    Address address = symbols.get(0).getAddress();
                    item.put("address", address.toString());
                    disassemble(address);
                    Function function = currentProgram.getFunctionManager().getFunctionAt(address);
                    if (function == null) function = createFunction(address, name);
                    if (function == null) throw new IllegalStateException("No function created");
                    CreateFunctionCmd.fixupFunctionBody(currentProgram, function, monitor);
                    item.put("function_name", function.getName());
                    item.put("body", function.getBody().toString());
                    List<String> instructions = new ArrayList<>();
                    InstructionIterator iterator = currentProgram.getListing().getInstructions(function.getBody(), true);
                    while (iterator.hasNext()) {
                        Instruction instruction = iterator.next();
                        instructions.add(instruction.getAddress() + "  " + instruction.toString());
                    }
                    Files.write(out.resolve(address + ".asm.txt"), instructions, StandardCharsets.UTF_8);
                    item.put("instructions", instructions.size());
                    DecompileResults result = decompiler.decompileFunction(function, 30, monitor);
                    item.put("completed", result.decompileCompleted());
                    item.put("error", result.getErrorMessage());
                    if (result.decompileCompleted() && result.getDecompiledFunction() != null) {
                        Files.writeString(out.resolve(address + ".pseudo.c"),
                            "/* Decompiled analysis output; not original source or verified compilable code. */\n"
                            + result.getDecompiledFunction().getC(), StandardCharsets.UTF_8);
                    }
                } catch (Exception e) {
                    item.put("completed", false);
                    item.put("error", e.toString());
                }
            }
        } finally { decompiler.dispose(); }
        Map<String,Object> manifest = new LinkedHashMap<>();
        manifest.put("program_sha256", currentProgram.getExecutableSHA256());
        manifest.put("language", currentProgram.getLanguageID().toString());
        manifest.put("compiler_spec", currentProgram.getCompilerSpec().getCompilerSpecID().toString());
        manifest.put("image_base", currentProgram.getImageBase().toString());
        manifest.put("analysis_scope", "ELF import, symbol-seeded disassembly and selected decompilation; no full automatic analysis");
        manifest.put("functions", results);
        Files.writeString(out.resolve("manifest.json"), new GsonBuilder().setPrettyPrinting().create().toJson(manifest), StandardCharsets.UTF_8);
        println("Exported " + results.size() + " selected function results to " + out);
    }
}
