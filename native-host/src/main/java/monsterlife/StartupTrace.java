package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.Module;
import com.github.unidbg.Symbol;
import unicorn.ArmConst;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Bounded structured startup evidence; stack candidates are not claimed as an unwind. */
public final class StartupTrace implements AutoCloseable {
    private static volatile StartupTrace current;
    private final PrintWriter out;
    private long sequence;
    private final long startedNanos=System.nanoTime();
    private volatile Throwable fatal;
    private final Map<String,Map<String,Object>> unimplemented=new TreeMap<>();
    public StartupTrace(Path path) throws IOException {
        Files.createDirectories(path.toAbsolutePath().getParent());
        out=new PrintWriter(Files.newBufferedWriter(path,StandardCharsets.UTF_8));
        current=this;
    }
    public static StartupTrace current(){ return current; }
    public static void check(){
        StartupTrace trace=current;
        if(trace!=null && trace.fatal!=null)throw new IllegalStateException("Latched guest execution failure",trace.fatal);
    }
    public static void latch(Throwable error){StartupTrace trace=current;if(trace!=null && trace.fatal==null)trace.fatal=error;}
    public static void record(String kind,Object... values){
        StartupTrace trace=current;
        if(trace!=null) trace.event(kind,values);
    }
    public static void unimplemented(String module,String api,String reason){
        StartupTrace trace=current;if(trace!=null)trace.addUnimplemented(module,api,reason);
    }
    public static int unimplementedCount(){StartupTrace trace=current;return trace==null?0:trace.unimplementedSnapshot().size();}
    public static List<Map<String,Object>> unimplementedSnapshot(){StartupTrace trace=current;return trace==null?List.of():trace.snapshot();}
    private synchronized void addUnimplemented(String module,String api,String reason){
        String key=module+"\\n"+api;Map<String,Object> item=unimplemented.get(key);
        if(item==null){item=new LinkedHashMap<>();item.put("module",module);item.put("api",api);item.put("reason",reason);item.put("occurrences",0L);unimplemented.put(key,item);}
        item.put("occurrences",((Number)item.get("occurrences")).longValue()+1);
        event("interface_unimplemented","module",module,"api",api,"reason",reason,"occurrences",item.get("occurrences"));
    }
    private synchronized List<Map<String,Object>> snapshot(){
        List<Map<String,Object>> copy=new ArrayList<>();for(Map<String,Object> item:unimplemented.values())copy.add(new LinkedHashMap<>(item));return copy;
    }
    public synchronized void event(String kind,Object... values){
        Map<String,Object> row=new LinkedHashMap<>();
        row.put("sequence",++sequence); row.put("elapsed_ms",(System.nanoTime()-startedNanos)/1_000_000L); row.put("event",kind);
        for(int i=0;i+1<values.length;i+=2) row.put(String.valueOf(values[i]),values[i+1]);
        out.println(json(row)); out.flush();
    }
    public static String hex(long value){ return "0x"+Long.toHexString(value&0xffffffffL); }
    public static String location(Emulator<?> emulator,long address){
        try {
            Module m=emulator.getMemory().findModuleByAddress(address);
            if(m==null) return hex(address);
            Symbol symbol=m.findClosestSymbolByAddress(address,false);
            return m.name+"+"+hex(address-m.base)+(symbol==null?"":" "+symbol.getName()+"+"+hex(address-symbol.getAddress()));
        } catch(Throwable ignored){ return hex(address); }
    }
    public static void failure(String stage,Throwable problem,Emulator<?> emulator){
        latch(problem);
        Map<String,Object> registers=new LinkedHashMap<>();
        List<Object> stack=new ArrayList<>();
        if(emulator!=null) try {
            int[] ids={ArmConst.UC_ARM_REG_R0,ArmConst.UC_ARM_REG_R1,ArmConst.UC_ARM_REG_R2,ArmConst.UC_ARM_REG_R3,
                ArmConst.UC_ARM_REG_R7,ArmConst.UC_ARM_REG_R11,ArmConst.UC_ARM_REG_SP,ArmConst.UC_ARM_REG_LR,ArmConst.UC_ARM_REG_PC};
            String[] names={"r0","r1","r2","r3","r7","r11","sp","lr","pc"};
            for(int i=0;i<ids.length;i++) registers.put(names[i],hex(emulator.getBackend().reg_read(ids[i]).longValue()));
            long sp=emulator.getBackend().reg_read(ArmConst.UC_ARM_REG_SP).longValue()&0xffffffffL;
            long lr=emulator.getBackend().reg_read(ArmConst.UC_ARM_REG_LR).longValue()&0xffffffffL;
            registers.put("lr_symbol",location(emulator,lr));
            registers.put("pc_symbol",location(emulator,emulator.getBackend().reg_read(ArmConst.UC_ARM_REG_PC).longValue()));
            byte[] bytes=emulator.getBackend().mem_read(sp,256);
            for(int i=0;i+3<bytes.length;i+=4){
                long word=(bytes[i]&255L)|((bytes[i+1]&255L)<<8)|((bytes[i+2]&255L)<<16)|((bytes[i+3]&255L)<<24);
                if(emulator.getMemory().findModuleByAddress(word&~1L)!=null){
                    Map<String,Object> entry=new LinkedHashMap<>();
                    entry.put("stack_offset",i);entry.put("candidate",location(emulator,word&~1L));stack.add(entry);
                }
            }
        }catch(Throwable unavailable){ registers.put("snapshot_error",unavailable.toString()); }
        StringWriter stackText=new StringWriter();problem.printStackTrace(new PrintWriter(stackText));
        record("failure","stage",stage,"type",problem.getClass().getName(),"message",String.valueOf(problem.getMessage()),
               "stack_trace",stackText.toString(),
               "registers",registers,"stack_symbol_candidates",stack,
               "stack_scope","Bounded stack words plus PC/LR, not a proven call-stack unwind");
    }
    @Override public synchronized void close(){ if(current==this)current=null;out.close(); }
    private static String json(Object value){
        if(value==null)return "null";
        if(value instanceof Number||value instanceof Boolean)return value.toString();
        if(value instanceof Map){StringJoiner j=new StringJoiner(",","{","}");for(Object key:((Map<?,?>)value).keySet())j.add(json(String.valueOf(key))+":"+json(((Map<?,?>)value).get(key)));return j.toString();}
        if(value instanceof Iterable){StringJoiner j=new StringJoiner(",","[","]");for(Object x:(Iterable<?>)value)j.add(json(x));return j.toString();}
        StringBuilder b=new StringBuilder("\"");for(char c:String.valueOf(value).toCharArray()){
            if(c=='"'||c=='\\')b.append('\\').append(c);else if(c=='\n')b.append("\\n");else if(c=='\r')b.append("\\r");else if(c=='\t')b.append("\\t");else if(c<32)b.append(String.format("\\u%04x",(int)c));else b.append(c);
        }return b.append('"').toString();
    }
}
