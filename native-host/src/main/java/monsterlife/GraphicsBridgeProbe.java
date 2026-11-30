package monsterlife;

import com.github.unidbg.AndroidEmulator;
import com.github.unidbg.Module;
import com.github.unidbg.arm.backend.DynarmicFactory;
import com.github.unidbg.linux.android.AndroidEmulatorBuilder;
import com.github.unidbg.memory.MemoryBlock;
import com.github.unidbg.pointer.UnidbgPointer;
import com.google.gson.GsonBuilder;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Authored shader fixture through ARM SVC -> Windows host; never a game frame. */
public final class GraphicsBridgeProbe {
    private final AndroidEmulator emulator;
    private final Module module;
    private final List<MemoryBlock> allocations=new ArrayList<>();
    GraphicsBridgeProbe(AndroidEmulator emulator,Module module){this.emulator=emulator;this.module=module;}
    private long call(String name,Object...args){return Integer.toUnsignedLong(module.findSymbolByName(name).call(emulator,args).intValue());}
    private UnidbgPointer bytes(byte[] bytes){MemoryBlock block=emulator.getMemory().malloc(Math.max(1,bytes.length),true);allocations.add(block);block.getPointer().write(0,bytes,0,bytes.length);return block.getPointer();}
    private UnidbgPointer zero(int length){return bytes(new byte[length]);}
    private UnidbgPointer text(String value){return bytes((value+'\0').getBytes(StandardCharsets.UTF_8));}
    private int shader(int type,String source){
        int id=(int)call("glCreateShader",type);UnidbgPointer text=text(source),table=zero(4),status=zero(4);table.setInt(0,(int)text.peer);
        call("glShaderSource",id,1,table,0);call("glCompileShader",id);call("glGetShaderiv",id,0x8b81,status);
        if(status.getInt(0)!=1)throw new IllegalStateException("Guest shader compile failed");return id;
    }
    private void require(boolean condition,String message){if(!condition)throw new IllegalStateException(message);}
    private void negativeShaderAndErrorTests(){
        int bad=(int)call("glCreateShader",0x8b30);UnidbgPointer table=zero(4),status=zero(4),length=zero(4),log=zero(4096);
        table.setInt(0,(int)text("precision mediump float; void main(){ invalid syntax; }").peer);
        call("glShaderSource",bad,1,table,0);call("glCompileShader",bad);call("glGetShaderiv",bad,0x8b81,status);
        require(status.getInt(0)==0,"Invalid shader was incorrectly accepted");
        call("glGetShaderInfoLog",bad,4096,length,log);require(length.getInt(0)>0,"Missing real shader compile diagnostic");
        long compileError=call("glGetError");require(compileError==0,"Compile diagnostics GL error 0x"+Long.toHexString(compileError));
        int badProgram=(int)call("glCreateProgram");call("glAttachShader",badProgram,bad);call("glLinkProgram",badProgram);
        call("glGetProgramiv",badProgram,0x8b82,status);require(status.getInt(0)==0,"Invalid program linked successfully");
        call("glGetProgramInfoLog",badProgram,4096,length,log);require(length.getInt(0)>=0&&length.getInt(0)<4096,"Invalid program log length");
        call("glDeleteProgram",badProgram);call("glDeleteShader",bad);
        long linkError=call("glGetError");require(linkError==0,"Link diagnostics GL error 0x"+Long.toHexString(linkError));
        call("glEnable",0xdead);require(call("glGetError")==0x500,"Bridge failed to preserve GL_INVALID_ENUM");
        require(call("glGetError")==0,"glGetError failed to clear real error state");
    }
    private Map<String,Object> textureFramebufferTest(GraphicsHost host,Path output)throws Exception{
        UnidbgPointer ids=zero(8);call("glGenTextures",2,ids);int target=ids.getInt(0),source=ids.getInt(4);
        call("glBindTexture",0x0de1,target);call("glTexImage2D",0x0de1,0,0x1908,32,32,0,0x1908,0x1401,0);
        call("glTexParameteri",0x0de1,0x2801,0x2600);call("glTexParameteri",0x0de1,0x2800,0x2600);
        UnidbgPointer framebuffer=zero(4),depth=zero(4);call("glGenFramebuffers",1,framebuffer);call("glBindFramebuffer",0x8d40,framebuffer.getInt(0));
        call("glFramebufferTexture2D",0x8d40,0x8ce0,0x0de1,target,0);
        call("glGenRenderbuffers",1,depth);call("glBindRenderbuffer",0x8d41,depth.getInt(0));call("glRenderbufferStorage",0x8d41,0x81a5,32,32);
        call("glFramebufferRenderbuffer",0x8d40,0x8d00,0x8d41,depth.getInt(0));
        require(call("glCheckFramebufferStatus",0x8d40)==0x8cd5,"Authored texture/depth framebuffer incomplete");
        call("glActiveTexture",0x84c0);call("glBindTexture",0x0de1,source);
        byte[] colors={(byte)255,0,0,(byte)255,0,(byte)255,0,(byte)255,0,0,(byte)255,(byte)255,(byte)255,(byte)255,0,(byte)255};
        call("glTexImage2D",0x0de1,0,0x1908,2,2,0,0x1908,0x1401,bytes(colors));
        call("glTexSubImage2D",0x0de1,0,1,1,1,1,0x1908,0x1401,bytes(new byte[]{(byte)255,0,(byte)255,(byte)255}));
        call("glTexParameteri",0x0de1,0x2801,0x2600);call("glTexParameteri",0x0de1,0x2800,0x2600);
        call("glTexParameteri",0x0de1,0x2802,0x812f);call("glTexParameteri",0x0de1,0x2803,0x812f);
        int vertex=shader(0x8b31,"attribute vec2 p; varying vec2 uv; void main(){uv=(p+1.0)*0.5;gl_Position=vec4(p,0.0,1.0);}");
        int fragment=shader(0x8b30,"precision mediump float; varying vec2 uv; uniform sampler2D image; void main(){gl_FragColor=texture2D(image,uv);}");
        int program=(int)call("glCreateProgram");call("glAttachShader",program,vertex);call("glAttachShader",program,fragment);call("glLinkProgram",program);
        UnidbgPointer status=zero(4);call("glGetProgramiv",program,0x8b82,status);require(status.getInt(0)==1,"Texture program link failed");call("glUseProgram",program);
        call("glUniform1i",(int)call("glGetUniformLocation",program,text("image")),0);
        int location=(int)call("glGetAttribLocation",program,text("p"));UnidbgPointer vertices=zero(32),buffer=zero(4);
        float[] xy={-1,-1,1,-1,-1,1,1,1};for(int i=0;i<xy.length;i++)vertices.setInt(i*4L,Float.floatToRawIntBits(xy[i]));
        call("glGenBuffers",1,buffer);call("glBindBuffer",0x8892,buffer.getInt(0));call("glBufferData",0x8892,32,vertices,0x88e4);
        call("glVertexAttribPointer",location,2,0x1406,0,0,0);call("glEnableVertexAttribArray",location);call("glViewport",0,0,32,32);
        call("glClearColor",0,0,0,Float.floatToIntBits(1));call("glClear",0x4100);
        call("glBindBuffer",0x8893,0);call("glDrawElements",4,6,0x1403,bytes(new byte[]{0,0,1,0,2,0,2,0,1,0,3,0}));
        UnidbgPointer pixels=zero(32*32*4);call("glReadPixels",0,0,32,32,0x1908,0x1401,pixels);
        require(call("glGetError")==0,"Texture/framebuffer GL error");
        int[][] expected={{8,8,255,0,0},{24,8,0,255,0},{8,24,0,0,255},{24,24,255,0,255}};
        for(int[] sample:expected){int offset=(sample[1]*32+sample[0])*4;for(int channel=0;channel<3;channel++)require((pixels.getByte(offset+channel)&255)==sample[channel+2],"Texture quadrant mismatch");require((pixels.getByte(offset+3)&255)==255,"Texture alpha mismatch");}
        call("glPixelStorei",0x0d05,8);Map<String,Object> capture=host.capture(output.resolve("guest-authored-texture-framebuffer.png"),32,32);
        call("glGetIntegerv",0x0d05,status);require(status.getInt(0)==8,"Capture changed guest pack alignment");call("glPixelStorei",0x0d05,4);
        call("glBindFramebuffer",0x8d40,0);call("glDeleteFramebuffers",1,framebuffer);call("glDeleteRenderbuffers",1,depth);
        call("glDeleteTextures",2,ids);call("glDeleteBuffers",1,buffer);call("glDeleteProgram",program);call("glDeleteShader",vertex);call("glDeleteShader",fragment);
        return capture;
    }
    private int clientArrayTest(GraphicsHost host,Path output)throws Exception{
        // Interleaved client positions start at vertex 1; color remains a real
        // normalized-byte VBO. Each path must rebase both sources identically.
        int vs=shader(0x8b31,"attribute vec2 p; attribute vec4 c; varying vec4 color; void main(){color=c;gl_Position=vec4(p,0.0,1.0);}");
        int fs=shader(0x8b30,"precision mediump float; varying vec4 color; void main(){gl_FragColor=color;}");
        int program=(int)call("glCreateProgram");call("glAttachShader",program,vs);call("glAttachShader",program,fs);call("glLinkProgram",program);call("glUseProgram",program);
        int p=(int)call("glGetAttribLocation",program,text("p")),c=(int)call("glGetAttribLocation",program,text("c"));
        UnidbgPointer positions=zero(48);float[] xy={10,10,-.8f,-.8f,.8f,-.8f,0,.8f};
        for(int vertex=0;vertex<4;vertex++){positions.setFloat(vertex*12L,xy[vertex*2]);positions.setFloat(vertex*12L+4,xy[vertex*2+1]);positions.setInt(vertex*12L+8,0xdeadbeef);}
        UnidbgPointer colors=bytes(new byte[]{0,0,0,0,(byte)255,64,0,(byte)255,(byte)255,64,0,(byte)255,(byte)255,64,0,(byte)255});
        UnidbgPointer vbo=zero(4);call("glGenBuffers",1,vbo);call("glBindBuffer",0x8892,vbo.getInt(0));call("glBufferData",0x8892,16,colors,0x88e4);
        call("glVertexAttribPointer",c,4,0x1401,1,0,0);call("glEnableVertexAttribArray",c);
        call("glBindBuffer",0x8892,0);call("glVertexAttribPointer",p,2,0x1406,0,12,positions);call("glEnableVertexAttribArray",p);
        call("glBindBuffer",0x8892,vbo.getInt(0));call("glViewport",0,0,64,64);
        UnidbgPointer ebo=zero(4);call("glGenBuffers",1,ebo);call("glBindBuffer",0x8893,ebo.getInt(0));call("glBufferData",0x8893,8,0,0x88e4);
        call("glBufferSubData",0x8893,2,6,bytes(new byte[]{1,0,2,0,3,0}));
        for(int mode=0;mode<3;mode++){
            call("glClearColor",0,0,Float.floatToIntBits(1),Float.floatToIntBits(1));call("glClear",0x4000);
            if(mode==0)call("glDrawArrays",4,1,3);
            if(mode==1){call("glBindBuffer",0x8893,0);call("glDrawElements",4,3,0x1401,bytes(new byte[]{1,2,3}));call("glBindBuffer",0x8893,ebo.getInt(0));}
            if(mode==2)call("glDrawElements",4,3,0x1403,2);
            UnidbgPointer pixels=zero(64*64*4);call("glReadPixels",0,0,64,64,0x1908,0x1401,pixels);int center=(32*64+32)*4;
            require((pixels.getByte(center)&255)==255&&(pixels.getByte(center+1)&255)==64&&(pixels.getByte(center+2)&255)==0&&(pixels.getByte(2)&255)==255,"Client array pixel mismatch for path "+mode);
            UnidbgPointer binding=zero(4);call("glGetIntegerv",0x8894,binding);require(binding.getInt(0)==vbo.getInt(0),"Client draw changed ARRAY_BUFFER binding");
            call("glGetIntegerv",0x8895,binding);require(binding.getInt(0)==ebo.getInt(0),"Client draw changed ELEMENT_ARRAY_BUFFER binding");
            require(call("glGetError")==0,"Client array GL error");
        }
        host.capture(output.resolve("guest-authored-client-arrays.png"),64,64);
        // A pre-existing real GL error must survive buffer shadow updates.
        call("glEnable",0xdead);call("glBufferSubData",0x8893,2,6,bytes(new byte[]{1,0,2,0,3,0}));require(call("glGetError")==0x500,"Buffer shadow swallowed prior GL error");require(call("glGetError")==0,"Buffer shadow duplicated GL error");
        return p;
    }
    private void clientBoundsTests(GuestGlesModule.State state,int attribute){
        long draws=state.drawCalls;
        // The first two EBO bytes were never initialized. They must not be
        // invented as zero indices by the Java zero-filled shadow allocation.
        call("glDrawElements",4,3,0x1403,0);
        require(state.lastFailure!=null&&state.lastFailure.contains("uninitialized"),"Uninitialized EBO range accepted");
        call("glDrawElements",4,3,0x1403,6);
        require(state.lastFailure.contains("exceeds"),"Out-of-bounds EBO range accepted");
        call("glBindBuffer",0x8892,0);call("glVertexAttribPointer",attribute,2,0x1406,0,12,0xfffffff0);
        call("glDrawArrays",4,1,3);require(state.lastFailure.contains("overflow"),"Wrapping guest client range accepted");
        require(state.drawCalls==draws,"Rejected client range reached host draw");
    }
    public static void main(String[]args)throws Exception{
        if(args.length!=2)throw new IllegalArgumentException("ANGLE-directory output-directory");
        Path output=Path.of(args[1]);Files.createDirectories(output);
        try(AndroidEmulator emulator=AndroidEmulatorBuilder.for32Bit().setProcessName("monsterlife.graphics.probe").addBackendFactory(new DynarmicFactory(true)).build();
            GraphicsHost host=new GraphicsHost(Path.of(args[0]),64,64)){
            if(!emulator.getBackend().getClass().getName().contains("Dynarmic"))throw new IllegalStateException("Unexpected backend");
            GuestGlesModule bridge=new GuestGlesModule(emulator,host);Module module=bridge.register(emulator.getMemory());
            List<Map<String,Object>> trace=new ArrayList<>();bridge.state.setTraceSink(trace::add);
            GraphicsBridgeProbe probe=new GraphicsBridgeProbe(emulator,module);
            long renderer=probe.call("glGetString",0x1f01);
            if(renderer==0)throw new IllegalStateException("Null real renderer string");
            String renderedBy=UnidbgPointer.pointer(emulator,renderer).getString(0);
            probe.call("glViewport",0,0,64,64);probe.call("glClearColor",0,0,Float.floatToIntBits(1f),Float.floatToIntBits(1f));probe.call("glClear",0x4000);
            int vertex=probe.shader(0x8b31,"attribute vec2 p; void main(){gl_Position=vec4(p,0.0,1.0);}");
            int fragment=probe.shader(0x8b30,"precision mediump float; void main(){gl_FragColor=vec4(1.0,0.25,0.0,1.0);}");
            int program=(int)probe.call("glCreateProgram");probe.call("glAttachShader",program,vertex);probe.call("glAttachShader",program,fragment);probe.call("glLinkProgram",program);
            UnidbgPointer status=probe.zero(4);probe.call("glGetProgramiv",program,0x8b82,status);if(status.getInt(0)!=1)throw new IllegalStateException("Guest shader link failed");
            probe.call("glUseProgram",program);int location=(int)probe.call("glGetAttribLocation",program,probe.text("p"));
            UnidbgPointer vertices=probe.zero(24);float[] xy={-.8f,-.8f,.8f,-.8f,0,.8f};for(int i=0;i<6;i++)vertices.setInt(i*4L,Float.floatToRawIntBits(xy[i]));
            UnidbgPointer buffer=probe.zero(4);probe.call("glGenBuffers",1,buffer);probe.call("glBindBuffer",0x8892,buffer.getInt(0));probe.call("glBufferData",0x8892,24,vertices,0x88e4);
            probe.call("glVertexAttribPointer",location,2,0x1406,0,0,0);probe.call("glEnableVertexAttribArray",location);probe.call("glDrawArrays",4,0,3);probe.call("glFlush");
            UnidbgPointer readback=probe.zero(64*64*4);probe.call("glReadPixels",0,0,64,64,0x1908,0x1401,readback);
            if(probe.call("glGetError")!=0)throw new IllegalStateException("GLES error after guest draw");
            byte[] rgba=readback.getByteArray(0,64*64*4);int center=(32*64+32)*4;
            if((rgba[center]&255)!=255||(rgba[center+1]&255)<55||(rgba[center+1]&255)>75||(rgba[center+2]&255)!=0||(rgba[2]&255)!=255)
                throw new IllegalStateException("Guest/host pixels differ from authored triangle");
            host.savePng(output.resolve("guest-authored-triangle.png"),rgba);
            probe.negativeShaderAndErrorTests();
            Map<String,Object> textureCapture=probe.textureFramebufferTest(host,output);
            int clientAttribute=probe.clientArrayTest(host,output);
            if(bridge.state.lastFailure!=null)throw new IllegalStateException(bridge.state.lastFailure);
            probe.clientBoundsTests(bridge.state,clientAttribute);
            // unidbg may turn a callback exception into a -1 return. The sticky
            // error is therefore a mandatory part of the host-stage contract.
            probe.call("glMapBufferOES",0x8892,0x88b9);
            if(bridge.state.lastFailure==null||!bridge.state.lastFailure.contains("not implemented"))throw new IllegalStateException("Unsupported GLES entry was not rejected");
            if(trace.stream().noneMatch(event->"gles_bridge_failure".equals(event.get("event"))))throw new IllegalStateException("Missing persistent bridge failure event");
            Map<String,Object> report=new LinkedHashMap<>();report.put("status","passed");report.put("backend",emulator.getBackend().getClass().getName());report.put("renderer",renderedBy);
            report.put("diagnostics",bridge.state.diagnostics());report.put("texture_framebuffer_capture",textureCapture);
            report.put("negative_shader_link_and_gl_error_tests",true);report.put("texture_upload_subimage_indexed_draw_pixel_test",true);
            report.put("client_arrays_first_stride_mixed_vbo_and_u8_u16_indices_pixel_test",true);report.put("client_ebo_uninitialized_bounds_and_address_overflow_rejected",true);
            StringBuilder lines=new StringBuilder();com.google.gson.Gson compact=new com.google.gson.Gson();for(Map<String,Object> event:trace)lines.append(compact.toJson(event)).append('\n');Files.writeString(output.resolve("gles-bridge-trace.jsonl"),lines);
            report.put("guest_import_calls",bridge.state.counts);report.put("pixel_test",true);report.put("unsupported_entry_rejected",bridge.state.lastFailure);report.put("game_frame",false);report.put("scope","Authored GLSL/VBO fixture through actual ARM SVC bridge, including pointer arrays, softfp scalar arguments, stacked arguments and pixel copyback. Not original game rendering.");
            String json=new GsonBuilder().setPrettyPrinting().create().toJson(report);Files.writeString(output.resolve("graphics-bridge.json"),json);System.out.println(json);
        }
    }
}
