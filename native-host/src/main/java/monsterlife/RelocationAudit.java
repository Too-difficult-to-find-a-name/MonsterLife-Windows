package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.Module;
import com.github.unidbg.Symbol;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Independent ELF32 REL arithmetic check against the actual loaded guest memory. */
public final class RelocationAudit {
    private final byte[] bytes;
    private final ByteBuffer data;
    private final List<int[]> sections=new ArrayList<>(),segments=new ArrayList<>();
    private final Map<String,Map<String,Object>> boundImports=new LinkedHashMap<>();
    public RelocationAudit(Path library) throws IOException {
        bytes=Files.readAllBytes(library);data=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if(bytes.length<52||data.getInt(0)!=0x464c457f||bytes[4]!=1||bytes[5]!=1||data.getShort(18)!=40)throw new IllegalArgumentException("Expected little-endian ELF32 ARM");
        int ph=data.getInt(28),pn=Short.toUnsignedInt(data.getShort(44)),ps=Short.toUnsignedInt(data.getShort(42));
        int sh=data.getInt(32),sn=Short.toUnsignedInt(data.getShort(48)),ss=Short.toUnsignedInt(data.getShort(46));
        if(ps!=32||ss!=40)throw new IllegalArgumentException("Unsupported ELF table stride");
        for(int i=0;i<pn;i++)segments.add(words(ph+i*ps,8));
        for(int i=0;i<sn;i++)sections.add(words(sh+i*ss,10));
    }
    private int[] words(int start,int count){if(start<0||(long)start+4L*count>bytes.length)throw new IllegalArgumentException("Truncated ELF table");int[] row=new int[count];for(int i=0;i<count;i++)row[i]=data.getInt(start+i*4);return row;}
    private long originalWord(long virtual){
        for(int[] p:segments)if(p[0]==1&&virtual>=Integer.toUnsignedLong(p[2])&&virtual+4<=Integer.toUnsignedLong(p[2])+Integer.toUnsignedLong(p[5])){
            long relative=virtual-Integer.toUnsignedLong(p[2]);
            if(relative+4>Integer.toUnsignedLong(p[4]))return 0;
            return Integer.toUnsignedLong(data.getInt(Math.toIntExact(Integer.toUnsignedLong(p[1])+relative)));
        }
        throw new IllegalArgumentException("Relocation target outside PT_LOAD");
    }
    private String string(int[] table,int index){int at=table[4]+index,end=at;while(end<table[4]+table[5]&&bytes[end]!=0)end++;if(end==table[4]+table[5])throw new IllegalArgumentException("Unterminated symbol");return new String(bytes,at,end-at,StandardCharsets.UTF_8);}
    /** Metadata only: a verified binding is not proof that the interface has been exercised. */
    public Map<String,Object> importBindings(Path inventory) throws IOException {
        Map<String,String> categories=new HashMap<>();
        if (Files.notExists(inventory)) {
            StartupTrace.record("import_categories_unavailable", "source", "optional analysis report");
        } else {
            var metadata=JsonParser.parseString(Files.readString(inventory)).getAsJsonObject();
            for(var item:metadata.getAsJsonArray("interfaces")){
                var row=item.getAsJsonObject();
                categories.put(row.get("symbol").getAsString(),row.get("category").getAsString());
            }
        }
        List<Map<String,Object>> imports=new ArrayList<>();
        for(int[] section:sections)if(section[1]==11){
            if(section[9]!=16)throw new IllegalArgumentException("Unexpected dynamic symbol stride");
            int[] strings=sections.get(section[6]);
            for(int at=section[4];at<section[4]+section[5];at+=16){
                if(data.getShort(at+14)!=0)continue;
                String name=string(strings,data.getInt(at));if(name.isEmpty())continue;
                Map<String,Object> row=new LinkedHashMap<>();row.put("symbol",name);
                int type=Byte.toUnsignedInt(bytes[at+12])&15;
                row.put("symbol_type",type==2?"FUNC":type==1?"OBJECT":"ELF_TYPE_"+type);
                row.put("category",categories.getOrDefault(name,"unclassified"));
                row.put("exercised","not measured by binding audit");
                if(boundImports.containsKey(name)){row.putAll(boundImports.get(name));row.put("status","relocation_verified");}
                else row.put("status","no verified relocation observed");
                imports.add(row);
            }
        }
        return Map.of("imports",imports,"count",imports.size(),"relocated_symbol_count",boundImports.size(),
            "scope","ELF bindings only; not implementation completeness or runtime call coverage");
    }
    public Map<String,Object> verify(Emulator<?> emulator,Module module){
        Map<Integer,Integer> types=new TreeMap<>();int total=0;
        for(int[] section:sections)if(section[1]==9){
            int[] symbols=sections.get(section[6]),strings=sections.get(symbols[6]);
            if(section[9]!=8||symbols[9]!=16)throw new IllegalArgumentException("Unexpected REL/symbol stride");
            for(int at=section[4];at<section[4]+section[5];at+=8){
                long offset=Integer.toUnsignedLong(data.getInt(at));int info=data.getInt(at+4),type=info&255,index=info>>>8;
                long addend=originalWord(offset),expected;
                if(type==23)expected=module.base+addend;
                else if(type==2||type==21||type==22){
                    int sym=symbols[4]+index*16;
                    String name=string(strings,data.getInt(sym));int sectionIndex=Short.toUnsignedInt(data.getShort(sym+14));
                    long value;
                    if(sectionIndex!=0)value=module.base+Integer.toUnsignedLong(data.getInt(sym+4));
                    else {
                        Symbol selected=module.findSymbolByName(name,true);
                        if(selected==null||selected.isUndef()){
                            selected=null;
                            for(Module provider:emulator.getMemory().getLoadedModules()){
                                Symbol candidate=provider.findSymbolByName(name,false);
                                if(candidate!=null&&!candidate.isUndef()){selected=candidate;break;}
                            }
                        }
                        if(selected==null)throw new IllegalStateException("Unresolved relocation symbol: "+name);
                        value=selected.getAddress();
                        Map<String,Object> binding=boundImports.computeIfAbsent(name,key->{Map<String,Object> row=new LinkedHashMap<>();row.put("relocation_types",new TreeSet<Integer>());row.put("relocation_count",0);return row;});
                        binding.put("resolved_address",StartupTrace.hex(value));binding.put("provider",selected.getModuleName());
                        @SuppressWarnings("unchecked") Set<Integer> boundTypes=(Set<Integer>)binding.get("relocation_types");boundTypes.add(type);
                        binding.put("relocation_count",(Integer)binding.get("relocation_count")+1);
                    }
                    expected=value+(type==2?addend:0);
                } else throw new UnsupportedOperationException("Unverified ARM relocation type "+type);
                long actual=Integer.toUnsignedLong(emulator.getMemory().pointer(module.base+offset).getInt(0));
                if(actual!=(expected&0xffffffffL))throw new IllegalStateException("Relocation mismatch type="+type+" offset="+StartupTrace.hex(offset)+" actual="+StartupTrace.hex(actual)+" expected="+StartupTrace.hex(expected));
                types.merge(type,1,Integer::sum);total++;
            }
        }
        Map<String,Object> result=Map.of("status","passed","verified",total,"by_arm_type",types,"when","after mapping, before initializers");
        StartupTrace.record("relocations_verified","module",module.name,"result",result);return result;
    }
}
