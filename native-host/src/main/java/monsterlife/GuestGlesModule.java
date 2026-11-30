package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.arm.ArmSvc;
import com.github.unidbg.arm.context.RegisterContext;
import com.github.unidbg.memory.MemoryBlock;
import com.github.unidbg.pointer.UnidbgPointer;
import com.github.unidbg.virtualmodule.VirtualModule;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** ARM softfp GLES2 -> real Windows ANGLE. Unimplemented cases fail explicitly. */
public final class GuestGlesModule extends VirtualModule<GuestGlesModule.State> {
    public final State state;
    public GuestGlesModule(Emulator<?> emulator,GraphicsHost host){this(emulator,new State(host));}
    private GuestGlesModule(Emulator<?> emulator,State state){super(emulator,state,"libGLESv2.so");this.state=state;}
    @Override protected void onInitialize(Emulator<?> emulator,State state,Map<String,UnidbgPointer> symbols){
        state.emulator=emulator;
        for(String name:IMPORTS.split(" ")) symbols.put(name,emulator.getSvcMemory().registerSvc(new ArmSvc(name){
            @Override public long handle(Emulator<?> e){try{return state.call(name,e.getContext());}catch(RuntimeException failure){state.lastFailure=name+": "+failure;state.event("gles_bridge_failure","name",name,"failure",state.lastFailure);if(failure instanceof UnsupportedOperationException)StartupTrace.unimplemented("GLES",name,failure.getMessage());throw failure;}}
        }));
    }
    private static final String IMPORTS="glCompressedTexSubImage2D glDrawArrays glCompressedTexSubImage3DOES glSampleCoverage glBindBuffer glFramebufferTexture2D glFrontFace glColorMask glEnableVertexAttribArray glBlendEquation glDeleteFramebuffers glClear glDisable glViewport glGetShaderInfoLog glTexImage2D glGetActiveAttrib glFramebufferRenderbuffer glDeleteProgram glBindRenderbuffer glReadPixels glGenBuffers glGetUniformLocation glTexImage3DOES glBindFramebuffer glPixelStorei glGetError glCheckFramebufferStatus glActiveTexture glGetProgramInfoLog glDepthMask glTexParameterf glGetString glGetProgramiv glDepthFunc glBlendColor glMapBufferOES glGenerateMipmap glUniform4iv glBlendFunc glCompileShader glClearDepthf glScissor glCreateShader glEnable glStencilMask glGetIntegerv glDrawElements glStencilFunc glDeleteShader glGetActiveUniform glGenRenderbuffers glGetAttribLocation glCompressedTexImage3DOES glStencilOp glBindTexture glUniform2iv glUniform1f glBufferData glUniform1fv glBufferSubData glUniform2fv glCullFace glUseProgram glUnmapBufferOES glDeleteTextures glTexParameteri glUniform3iv glGetShaderSource glGenTextures glUniform3fv glVertexAttrib4f glFlush glUniform4fv glUniformMatrix4fv glDepthRangef glUniform1i glClearColor glCopyTexSubImage2D glDeleteRenderbuffers glRenderbufferStorage glPolygonOffset glTexSubImage2D glAttachShader glTexSubImage3DOES glGetFloatv glCreateProgram glVertexAttribPointer glDeleteBuffers glLineWidth glUniform1iv glDisableVertexAttribArray glCompressedTexImage2D glClearStencil glGetShaderiv glLinkProgram glShaderSource glGenFramebuffers";
    public static final class State {
        private final GraphicsHost host;
        private Emulator<?> emulator;
        private int pack=4,unpack=4;
        private final List<MemoryBlock> strings=new ArrayList<>();
        private static final class Attribute {
            final int index,size,type,normalized,stride,buffer,elementBytes;final long pointer;
            Attribute(int index,int size,int type,int normalized,int stride,int buffer,long pointer,int bytes){this.index=index;this.size=size;this.type=type;this.normalized=normalized;this.stride=stride;this.buffer=buffer;this.pointer=pointer;elementBytes=size*bytes;}
            int step(){return stride==0?elementBytes:stride;}
        }
        private static final class BufferShadow {
            final byte[] data;final BitSet initialized=new BitSet();
            BufferShadow(int length){data=new byte[length];}
            void write(int offset,byte[] source){System.arraycopy(source,0,data,offset,source.length);initialized.set(offset,offset+source.length);}
        }
        private final Map<Integer,Attribute> attributes=new HashMap<>();
        private final Set<Integer> enabledAttributes=new TreeSet<>();
        private final Map<Integer,BufferShadow> buffers=new HashMap<>();
        // Native driver attribute pointers outlive glVertexAttribPointer. Retain
        // copied storage until replaced, even after the synchronous draw returns.
        private final Map<Integer,Memory> clientStorage=new HashMap<>();
        private final Set<Integer> pendingErrors=new LinkedHashSet<>();
        public final Map<String,Long> counts=new TreeMap<>();
        public String lastFailure;
        public long drawCalls,textureUploads,textureUploadBytes;
        public final List<Map<String,Object>> shaderResults=new ArrayList<>();
        private static final boolean FULL_TRACE=Boolean.getBoolean("monsterlife.traceEveryGlCall");
        private java.util.function.Consumer<Map<String,Object>> traceSink;
        /** Optional private runtime trace; never consumes glGetError behind the guest. */
        public void setTraceSink(java.util.function.Consumer<Map<String,Object>> sink){traceSink=sink;}
        private void event(String event,Object...pairs){
            if(traceSink==null)return;
            Map<String,Object> record=new LinkedHashMap<>();record.put("event",event);
            for(int i=0;i<pairs.length;i+=2)record.put((String)pairs[i],pairs[i+1]);
            traceSink.accept(record);
        }
        public Map<String,Object> diagnostics(){
            Map<String,Object> result=new LinkedHashMap<>();result.put("calls",new TreeMap<>(counts));
            result.put("draw_calls",drawCalls);result.put("texture_uploads",textureUploads);result.put("texture_upload_bytes",textureUploadBytes);
            result.put("shader_results",new ArrayList<>(shaderResults));result.put("bridge_failure",lastFailure);return result;
        }
        private void shaderResult(String operation,int object){
            boolean shader=operation.equals("glCompileShader");int[] status={0},length={0};
            host.call(shader?"glGetShaderiv":"glGetProgramiv",object,shader?0x8b81:0x8b82,status);
            host.call(shader?"glGetShaderiv":"glGetProgramiv",object,0x8b84,length);
            Map<String,Object> result=new LinkedHashMap<>();result.put("operation",operation);result.put("object",object);
            result.put("success",status[0]!=0);result.put("info_log_length",length[0]);shaderResults.add(result);
            event("gles_shader_result","result",result);
        }
        private static final Map<String,String> SCALAR=scalarSignatures();
        State(GraphicsHost host){this.host=host;}
        private static Map<String,String> scalarSignatures(){
            Map<String,String> m=new HashMap<>();
            for(String s:("glActiveTexture:i glFrontFace:i glEnableVertexAttribArray:i glBlendEquation:i glClear:i glDisable:i glViewport:iiii glFramebufferTexture2D:iiiii glFramebufferRenderbuffer:iiii glDeleteProgram:i glBindRenderbuffer:ii glBindFramebuffer:ii glDepthMask:i glTexParameterf:iif glDepthFunc:i glBlendColor:ffff glBlendFunc:ii glCompileShader:i glClearDepthf:f glScissor:iiii glEnable:i glStencilMask:i glStencilFunc:iii glDeleteShader:i glStencilOp:iii glBindTexture:ii glUniform1f:if glCullFace:i glUseProgram:i glTexParameteri:iii glVertexAttrib4f:iffff glFlush: glDepthRangef:ff glUniform1i:ii glClearColor:ffff glCopyTexSubImage2D:iiiiiiii glRenderbufferStorage:iiii glPolygonOffset:ff glAttachShader:ii glLineWidth:f glDisableVertexAttribArray:i glClearStencil:i glLinkProgram:i glColorMask:iiii glSampleCoverage:fi").split(" ")){
                int colon=s.indexOf(':');m.put(s.substring(0,colon),s.substring(colon+1));
            }return m;
        }
        private int n(RegisterContext c,int index){return c.getIntArg(index);}
        private Pointer ptr(RegisterContext c,int index){return c.getPointerArg(index);}
        private int bounded(long n){if(n<0||n>64L*1024*1024)throw new IllegalArgumentException("GLES guest transfer outside 64 MiB budget: "+n);return(int)n;}
        private Memory input(Pointer guest,long length){
            int size=bounded(length);if(guest==null)return null;
            Memory memory=new Memory(Math.max(1,size));if(size>0)memory.write(0,guest.getByteArray(0,size),0,size);return memory;
        }
        private void output(Pointer guest,Memory memory,int length){if(guest!=null&&length>0)guest.write(0,memory.getByteArray(0,length),0,length);}
        private String text(Pointer guest){if(guest==null)throw new IllegalArgumentException("null GLES string");return guest.getString(0,"UTF-8");}
        private int components(int format){switch(format){case 0x1906:case 0x1909:return 1;case 0x190a:return 2;case 0x1907:return 3;case 0x1908:return 4;default:throw new UnsupportedOperationException("pixel format 0x"+Integer.toHexString(format));}}
        private int pixelBytes(int width,int height,int format,int type,int alignment){
            int bpp;if(type==0x1401)bpp=components(format);else if(type==0x8033||type==0x8034||type==0x8363)bpp=2;else throw new UnsupportedOperationException("pixel type 0x"+Integer.toHexString(type));
            if(width<0||height<0)throw new IllegalArgumentException("negative image dimensions");
            long row=(long)width*bpp;return bounded(height==0?0:((row+alignment-1)/alignment*alignment)*(height-1)+row);
        }
        private int binding(int pname){int[] value={0};host.call("glGetIntegerv",pname,value);return value[0];}
        private int boundBuffer(int target){if(target==0x8892)return binding(0x8894);if(target==0x8893)return binding(0x8895);return 0;}
        private boolean collectErrors(){boolean clean=true;for(int i=0;i<16;i++){int error=host.integer("glGetError");if(error==0)return clean;clean=false;pendingErrors.add(error);}throw new IllegalStateException("GL error queue failed to clear");}
        private int componentBytes(int type){switch(type){case 0x1400:case 0x1401:return 1;case 0x1402:case 0x1403:return 2;case 0x1406:case 0x140c:return 4;default:throw new UnsupportedOperationException("Client attribute type 0x"+Integer.toHexString(type));}}
        private boolean clientArrays(){for(int index:enabledAttributes){Attribute a=attributes.get(index);if(a==null||a.buffer==0)return true;}return false;}
        private void pointer(Attribute a,long offset,Pointer client){
            host.call("glBindBuffer",0x8892,a.buffer);
            host.call("glVertexAttribPointer",a.index,a.size,a.type,a.normalized,a.stride,a.buffer==0?client:Pointer.createConstant(offset));
        }
        private void prepareArrays(int minimum,int maximum){
            for(int index:enabledAttributes){
                Attribute a=attributes.get(index);if(a==null)throw new IllegalStateException("Enabled client attribute has no pointer: "+index);
                long begin=a.pointer+(long)minimum*a.step(),span=(long)(maximum-minimum)*a.step()+a.elementBytes;
                if(begin<0||begin>0xffffffffL||span>0x100000000L-begin)throw new IllegalArgumentException("Client attribute ARM address/offset overflow");
                if(a.buffer==0){
                    if(a.pointer==0)throw new IllegalArgumentException("Null guest client attribute");
                    Memory storage=input(UnidbgPointer.pointer(emulator,begin),span);clientStorage.put(index,storage);pointer(a,0,storage);
                }else pointer(a,begin,null);
            }
        }
        private void restoreVboPointers(){for(int index:enabledAttributes){Attribute a=attributes.get(index);if(a!=null&&a.buffer!=0)pointer(a,a.pointer,null);}}
        private void drawArrays(int mode,int first,int count){
            if(first<0||count<0||(long)first+count>Integer.MAX_VALUE)throw new IllegalArgumentException("Invalid draw array range");
            if(count==0||!clientArrays()){host.call("glDrawArrays",mode,first,count);drawCalls++;return;}
            int array=binding(0x8894);
            try{prepareArrays(first,first+count-1);host.call("glDrawArrays",mode,0,count);drawCalls++;}
            finally{restoreVboPointers();host.call("glBindBuffer",0x8892,array);}
        }
        private void drawElements(int mode,int count,int type,long offset,Pointer guest){
            int size=type==0x1401?1:type==0x1403?2:0;if(size==0)throw new UnsupportedOperationException("Unsupported GLES2 index type");
            int length=bounded((long)count*size),element=binding(0x8895);
            if(count==0||!clientArrays()){
                Pointer indices=element!=0?Pointer.createConstant(offset):input(guest,length);
                host.call("glDrawElements",mode,count,type,indices);drawCalls++;return;
            }
            byte[] bytes;
            if(element==0){if(guest==null)throw new IllegalArgumentException("Null guest indices");bytes=guest.getByteArray(0,length);}
            else{
                BufferShadow shadow=buffers.get(element);
                if(shadow==null||offset>shadow.data.length||length>shadow.data.length-offset)throw new IllegalArgumentException("EBO index range exceeds initialized shadow allocation");
                int start=(int)offset;if(shadow.initialized.nextClearBit(start)<start+length)throw new IllegalStateException("EBO index range contains uninitialized bytes");
                bytes=Arrays.copyOfRange(shadow.data,start,start+length);
            }
            int min=65535,max=0;
            for(int i=0;i<length;i+=size){int value=(bytes[i]&255)|(size==2?(bytes[i+1]&255)<<8:0);min=Math.min(min,value);max=Math.max(max,value);}
            for(int i=0;i<length;i+=size){int value=((bytes[i]&255)|(size==2?(bytes[i+1]&255)<<8:0))-min;bytes[i]=(byte)value;if(size==2)bytes[i+1]=(byte)(value>>8);}
            Memory indices=new Memory(Math.max(1,length));indices.write(0,bytes,0,length);int array=binding(0x8894);
            try{prepareArrays(min,max);host.call("glBindBuffer",0x8893,0);host.call("glDrawElements",mode,count,type,indices);drawCalls++;}
            finally{restoreVboPointers();host.call("glBindBuffer",0x8892,array);host.call("glBindBuffer",0x8893,element);}
        }
        private int queryCount(int parameter){
            switch(parameter){case 0x0ba2:case 0x0c10:case 0x0c22:case 0x0c23:case 0x8005:return 4;
                case 0x0b70:case 0x846d:case 0x846e:case 0x0d3a:return 2;
                case 0x86a3:int[] count={0};host.call("glGetIntegerv",0x86a2,count);return bounded(count[0]);
                case 0x8df8:int[] binaryCount={0};host.call("glGetIntegerv",0x8df9,binaryCount);return bounded(binaryCount[0]);
                case 0x0d33:case 0x84e8:case 0x8b4d:case 0x8872:case 0x8b4c:case 0x8869:
                case 0x8dfb:case 0x8dfc:case 0x8dfd:case 0x8dfa:case 0x8df9:case 0x86a2:
                case 0x0d52:case 0x0d53:case 0x0d54:case 0x0d55:case 0x0d56:case 0x0d57:
                case 0x0d50:case 0x0d51:case 0x8894:case 0x8895:case 0x8ca6:case 0x8ca7:
                case 0x8b8d:case 0x84e0:case 0x8069:case 0x8514:case 0x0d05:case 0x0cf5:
                case 0x0b44:case 0x0b45:case 0x0b46:case 0x0be2:case 0x8009:case 0x883d:
                case 0x80c8:case 0x80c9:case 0x80ca:case 0x80cb:case 0x0b71:case 0x0b72:
                case 0x0b73:case 0x0b74:case 0x0b90:case 0x0b91:case 0x0b92:case 0x0b93:
                case 0x0b94:case 0x0b95:case 0x0b96:case 0x0b97:case 0x0b98:case 0x8800:
                case 0x8801:case 0x8802:case 0x8803:case 0x8ca3:case 0x8ca4:case 0x8ca5:
                case 0x0bd0:case 0x0c11:case 0x0b21:case 0x8037:case 0x8038:case 0x2a00:
                case 0x809e:case 0x809f:case 0x80a0:case 0x80a8:case 0x80a9:case 0x80aa:
                case 0x80ab:case 0x8b9a:case 0x8b9b:case 0x8b9c:return 1;
                default:throw new UnsupportedOperationException("GLES state query shape not established: 0x"+Integer.toHexString(parameter));
            }
        }
        public long call(String name,RegisterContext c){
            long ordinal=counts.merge(name,1L,Long::sum);
            if (ordinal <= 3 || (ordinal & (ordinal - 1)) == 0 || FULL_TRACE)
                event("gles_call","name",name,"count",counts.get(name),"lr",String.valueOf(c.getLRPointer()));
            String signature=SCALAR.get(name);
            if(signature!=null){Object[] args=new Object[signature.length()];for(int i=0;i<args.length;i++){if(signature.charAt(i)=='f')args[i]=Float.valueOf(Float.intBitsToFloat(n(c,i)));else args[i]=Integer.valueOf(n(c,i));}host.call(name,args);if(name.equals("glCompileShader")||name.equals("glLinkProgram"))shaderResult(name,n(c,0));if(name.equals("glEnableVertexAttribArray")&&n(c,0)>=0&&n(c,0)<binding(0x8869))enabledAttributes.add(n(c,0));if(name.equals("glDisableVertexAttribArray"))enabledAttributes.remove(n(c,0));return 0;}
            switch(name){
                case "glGetError":if(!pendingErrors.isEmpty()){int error=pendingErrors.iterator().next();pendingErrors.remove(error);return Integer.toUnsignedLong(error);}return Integer.toUnsignedLong(host.integer(name));
                case "glCreateProgram":return Integer.toUnsignedLong(host.integer(name));
                case "glCheckFramebufferStatus":{
                    int status=host.integer(name,n(c,0));
                    if(ordinal<=3 || (status!=0x8cd5 && (ordinal & (ordinal-1))==0))
                        event("framebuffer_status","binding",binding(0x8ca6),"status",status);
                    return Integer.toUnsignedLong(status);
                }
                case "glCreateShader":return Integer.toUnsignedLong(host.integer(name,n(c,0)));
                case "glGetString":{
                    String value=host.string(n(c,0));if(value==null)return 0;
                    byte[] bytes=(value+'\0').getBytes(StandardCharsets.UTF_8);MemoryBlock block=emulator.getMemory().malloc(bytes.length,true);strings.add(block);
                    block.getPointer().write(0,bytes,0,bytes.length);return block.getPointer().peer;
                }
                case "glGetUniformLocation":case "glGetAttribLocation":return host.integer(name,n(c,0),text(ptr(c,1)));
                case "glBindBuffer":host.call(name,n(c,0),n(c,1));return 0;
                case "glPixelStorei":host.call(name,n(c,0),n(c,1));if(n(c,1)==1||n(c,1)==2||n(c,1)==4||n(c,1)==8){if(n(c,0)==0x0d05)pack=n(c,1);if(n(c,0)==0x0cf5)unpack=n(c,1);}return 0;
                case "glGenerateMipmap":host.call(name,n(c,0));return 0;
                case "glGenBuffers":case "glGenTextures":case "glGenFramebuffers":case "glGenRenderbuffers":{
                    int bytes=bounded((long)n(c,0)*4);Memory out=new Memory(Math.max(1,bytes));host.call(name,n(c,0),out);output(ptr(c,1),out,bytes);return 0;
                }
                case "glDeleteBuffers":case "glDeleteTextures":case "glDeleteFramebuffers":case "glDeleteRenderbuffers":{
                    Memory ids=input(ptr(c,1),(long)n(c,0)*4);host.call(name,n(c,0),ids);
                    if(name.equals("glDeleteBuffers")&&ids!=null)for(int i=0;i<n(c,0);i++){int id=ids.getInt(i*4L);buffers.remove(id);attributes.entrySet().removeIf(entry->entry.getValue().buffer==id);}
                    return 0;
                }
                case "glBufferData":{
                    int length=bounded(n(c,1)),id=boundBuffer(n(c,0));Memory data=input(ptr(c,2),length);collectErrors();host.call(name,n(c,0),(long)length,data,n(c,3));
                    if(collectErrors()&&id!=0){BufferShadow shadow=new BufferShadow(length);if(data!=null)shadow.write(0,data.getByteArray(0,length));buffers.put(id,shadow);}return 0;
                }
                case "glBufferSubData":{
                    int offset=bounded(n(c,1)),length=bounded(n(c,2)),id=boundBuffer(n(c,0));BufferShadow shadow=buffers.get(id);
                    if(shadow==null||offset>shadow.data.length||length>shadow.data.length-offset)throw new IllegalArgumentException("BufferSubData exceeds tracked storage");
                    Memory data=input(ptr(c,3),length);if(data==null&&length!=0)throw new IllegalArgumentException("Null BufferSubData");collectErrors();host.call(name,n(c,0),(long)offset,(long)length,data);if(collectErrors()&&length>0)shadow.write(offset,data.getByteArray(0,length));return 0;
                }
                case "glVertexAttribPointer":{
                    int index=n(c,0),size=n(c,1),stride=n(c,4),buffer=binding(0x8894);
                    if(index<0||index>=binding(0x8869)||size<1||size>4||stride<0)throw new IllegalArgumentException("Invalid client/VBO attribute layout");
                    Attribute a=new Attribute(index,size,n(c,2),n(c,3),stride,buffer,Integer.toUnsignedLong(n(c,5)),componentBytes(n(c,2)));attributes.put(index,a);
                    if(buffer!=0){pointer(a,a.pointer,null);clientStorage.remove(index);}return 0;
                }
                case "glDrawArrays":drawArrays(n(c,0),n(c,1),n(c,2));return 0;
                case "glDrawElements":{
                    drawElements(n(c,0),n(c,1),n(c,2),Integer.toUnsignedLong(n(c,3)),ptr(c,3));return 0;
                }
                case "glUniform1iv":case "glUniform2iv":case "glUniform3iv":case "glUniform4iv":
                case "glUniform1fv":case "glUniform2fv":case "glUniform3fv":case "glUniform4fv":{
                    int components=name.charAt(9)-'0';host.call(name,n(c,0),n(c,1),input(ptr(c,2),(long)n(c,1)*components*4));return 0;
                }
                case "glUniformMatrix4fv":host.call(name,n(c,0),n(c,1),n(c,2),input(ptr(c,3),(long)n(c,1)*64));return 0;
                case "glGetShaderiv":case "glGetProgramiv":{
                    Memory out=new Memory(4);host.call(name,n(c,0),n(c,1),out);output(ptr(c,2),out,4);return 0;
                }
                case "glGetIntegerv":case "glGetFloatv":{
                    int bytes=bounded((long)queryCount(n(c,0))*4);Memory out=new Memory(Math.max(1,bytes));host.call(name,n(c,0),out);output(ptr(c,1),out,bytes);return 0;
                }
                case "glGetShaderInfoLog":case "glGetProgramInfoLog":case "glGetShaderSource":{
                    int bytes=bounded(n(c,1));Memory length=new Memory(4),out=new Memory(Math.max(1,bytes));host.call(name,n(c,0),bytes,length,out);
                    output(ptr(c,2),length,4);output(ptr(c,3),out,Math.min(bytes,length.getInt(0)+1));return 0;
                }
                case "glShaderSource":{
                    int count=n(c,1);if(count<0||count>1024)throw new IllegalArgumentException("shader string count");
                    Memory table=new Memory(Math.max(1,(long)count*Native.POINTER_SIZE));List<Memory> keep=new ArrayList<>();
                    Pointer source=ptr(c,2),lengths=ptr(c,3);
                    for(int i=0;i<count;i++){
                        Pointer guest=UnidbgPointer.pointer(emulator,Integer.toUnsignedLong(source.getInt(i*4L)));
                        int length=lengths==null?-1:lengths.getInt(i*4L);
                        byte[] bytes=length<0?(text(guest)+'\0').getBytes(StandardCharsets.UTF_8):guest.getByteArray(0,bounded(length));
                        Memory value=new Memory(bytes.length+1L);value.write(0,bytes,0,bytes.length);value.setByte(bytes.length,(byte)0);keep.add(value);table.setPointer((long)i*Native.POINTER_SIZE,value);
                    }
                    host.call(name,n(c,0),count,table,input(lengths,(long)count*4));return 0;
                }
                case "glTexImage2D":{
                    int bytes=pixelBytes(n(c,3),n(c,4),n(c,6),n(c,7),unpack);
                    host.call(name,n(c,0),n(c,1),n(c,2),n(c,3),n(c,4),n(c,5),n(c,6),n(c,7),input(ptr(c,8),bytes));textureUploads++;if(ptr(c,8)!=null)textureUploadBytes+=bytes;return 0;
                }
                case "glTexSubImage2D":{
                    int bytes=pixelBytes(n(c,4),n(c,5),n(c,6),n(c,7),unpack);
                    host.call(name,n(c,0),n(c,1),n(c,2),n(c,3),n(c,4),n(c,5),n(c,6),n(c,7),input(ptr(c,8),bytes));textureUploads++;if(ptr(c,8)!=null)textureUploadBytes+=bytes;return 0;
                }
                case "glCompressedTexImage2D":host.call(name,n(c,0),n(c,1),n(c,2),n(c,3),n(c,4),n(c,5),n(c,6),input(ptr(c,7),n(c,6)));textureUploads++;if(ptr(c,7)!=null)textureUploadBytes+=n(c,6);return 0;
                case "glCompressedTexSubImage2D":host.call(name,n(c,0),n(c,1),n(c,2),n(c,3),n(c,4),n(c,5),n(c,6),n(c,7),input(ptr(c,8),n(c,7)));textureUploads++;if(ptr(c,8)!=null)textureUploadBytes+=n(c,7);return 0;
                case "glReadPixels":{
                    int bytes=pixelBytes(n(c,2),n(c,3),n(c,4),n(c,5),pack);Memory out=new Memory(Math.max(1,bytes));
                    host.call(name,n(c,0),n(c,1),n(c,2),n(c,3),n(c,4),n(c,5),out);output(ptr(c,6),out,bytes);return 0;
                }
                case "glGetActiveAttrib":case "glGetActiveUniform":{
                    int bytes=bounded(n(c,2));Memory length=new Memory(4),size=new Memory(4),type=new Memory(4),out=new Memory(Math.max(1,bytes));
                    host.call(name,n(c,0),n(c,1),bytes,length,size,type,out);output(ptr(c,3),length,4);output(ptr(c,4),size,4);output(ptr(c,5),type,4);output(ptr(c,6),out,Math.min(bytes,length.getInt(0)+1));return 0;
                }
                default:throw new UnsupportedOperationException("GLES bridge not implemented: "+name+" LR="+c.getLRPointer());
            }
        }
    }
}
