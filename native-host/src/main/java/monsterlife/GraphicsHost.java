package monsterlife;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

/** Real Windows ANGLE EGL/GLES2 pbuffer. This is not a game frame or a GL stub. */
public final class GraphicsHost implements AutoCloseable {
    private final NativeLibrary egl, gles;
    private final Map<String,Function> functions=new HashMap<>();
    private Memory readbackBuffer;
    private Pointer display, surface, context;
    public final int width, height;
    public long calls, draws;
    public final Path directory;
    public GraphicsHost(Path directory,int width,int height) {
        this.directory=directory.toAbsolutePath();this.width=width;this.height=height;
        NativeLibrary.addSearchPath("libGLESv2",this.directory.toString());
        NativeLibrary.addSearchPath("libEGL",this.directory.toString());
        Path compiler=this.directory.resolve("d3dcompiler_47.dll");
        if(Files.exists(compiler)) NativeLibrary.getInstance(compiler.toString());
        gles=NativeLibrary.getInstance(this.directory.resolve("libGLESv2.dll").toString());
        egl=NativeLibrary.getInstance(this.directory.resolve("libEGL.dll").toString());
        display=egl.getFunction("eglGetDisplay").invokePointer(new Object[]{Pointer.NULL});
        requirePointer(display,"eglGetDisplay");
        int[] major={0},minor={0};
        requireEgl(egl.getFunction("eglInitialize").invokeInt(new Object[]{display,major,minor}),"eglInitialize");
        requireEgl(egl.getFunction("eglBindAPI").invokeInt(new Object[]{0x30a0}),"eglBindAPI GLES");
        int[] attributes={0x3024,8,0x3023,8,0x3022,8,0x3021,8,0x3025,24,0x3026,8,
                          0x3033,1,0x3040,4,0x3038};
        Memory config=new Memory(Native.POINTER_SIZE);int[] count={0};
        requireEgl(egl.getFunction("eglChooseConfig").invokeInt(new Object[]{display,attributes,config,1,count}),"eglChooseConfig");
        if(count[0]!=1) throw new IllegalStateException("No GLES2 pbuffer configuration");
        Pointer selected=config.getPointer(0);
        surface=egl.getFunction("eglCreatePbufferSurface").invokePointer(new Object[]{display,selected,new int[]{0x3057,width,0x3056,height,0x3038}});
        requirePointer(surface,"eglCreatePbufferSurface");
        context=egl.getFunction("eglCreateContext").invokePointer(new Object[]{display,selected,Pointer.NULL,new int[]{0x3098,2,0x3038}});
        requirePointer(context,"eglCreateContext");
        requireEgl(egl.getFunction("eglMakeCurrent").invokeInt(new Object[]{display,surface,surface,context}),"eglMakeCurrent");
    }
    private void requirePointer(Pointer value,String operation) { if(value==null||Pointer.nativeValue(value)==0) requireEgl(0,operation); }
    private void requireEgl(int result,String operation) {
        if(result==0) throw new IllegalStateException(operation+" failed EGL=0x"+Integer.toHexString(egl.getFunction("eglGetError").invokeInt(new Object[]{})));
    }
    public Function function(String name) {
        Function f=functions.get(name);
        if(f==null) {
            try { f=gles.getFunction(name); }
            catch(UnsatisfiedLinkError missing) {
                Pointer p=egl.getFunction("eglGetProcAddress").invokePointer(new Object[]{name});
                if(p==null) throw new UnsupportedOperationException("Host GLES does not export "+name);
                f=Function.getFunction(p);
            }
            functions.put(name,f);
        }
        return f;
    }
    public void call(String name,Object... args) { calls++; if(name.startsWith("glDraw")) draws++;function(name).invokeVoid(args); }
    public int integer(String name,Object... args) {calls++;return function(name).invokeInt(args);}
    public Pointer pointer(String name,Object... args) {calls++;return function(name).invokePointer(args);}
    public String string(int name) {Pointer p=pointer("glGetString",name);return p==null?null:p.getString(0,"UTF-8");}
    public void check(String stage) {int error=integer("glGetError");if(error!=0)throw new IllegalStateException(stage+" GL=0x"+Integer.toHexString(error));}
    public byte[] readback() {
        return readback(width,height);
    }
    /** Copy the real ANGLE framebuffer into a top-down desktop image. */
    public BufferedImage readbackImage(){
        int[] binding={0};
        call("glGetIntegerv",0x8ca6,binding);
        if(binding[0]!=0)call("glBindFramebuffer",0x8d40,0);
        byte[] rgba;
        try{rgba=readback();}finally{
            if(binding[0]!=0)call("glBindFramebuffer",0x8d40,binding[0]);
        }
        long now=System.nanoTime();
        if(now-lastPresentationSample>=1_000_000_000L){
            lastPresentationSample=now;
            int sampled=0,black=0,hidden=0;
            for(int y=height/4;y<3*height/4;y+=16)for(int x=width/8;x<7*width/8;x+=16){
                int offset=4*(y*width+x);
                sampled++;
                if((rgba[offset]|rgba[offset+1]|rgba[offset+2])==0)black++;
                else if(rgba[offset+3]==0)hidden++;
            }
            StartupTrace.record("desktop_surface_sample","guest_fbo",binding[0],"samples",sampled,
                "black_rgb",black,"colored_zero_alpha",hidden);
        }
        return pixelImage(rgba,width,height,BufferedImage.TYPE_INT_RGB);
    }
    private long lastPresentationSample;
    public byte[] readback(int captureWidth,int captureHeight) {
        long bytes=(long)captureWidth*captureHeight*4;
        if(captureWidth<=0||captureHeight<=0||bytes>64L*1024*1024)throw new IllegalArgumentException("Invalid capture size");
        if(readbackBuffer==null || readbackBuffer.size()<bytes)readbackBuffer=new Memory(bytes);
        Memory result=readbackBuffer;int[] oldPack={0};call("glGetIntegerv",0x0d05,oldPack);
        try{call("glPixelStorei",0x0d05,1);call("glReadPixels",0,0,captureWidth,captureHeight,0x1908,0x1401,result);check("readback");}
        finally{call("glPixelStorei",0x0d05,oldPack[0]);}
        return result.getByteArray(0,(int)bytes);
    }
    /** Captures currently bound framebuffer; callers must supply its real extent. */
    public Map<String,Object> capture(Path path,int captureWidth,int captureHeight)throws Exception {
        int[] framebuffer={0},viewport=new int[4];call("glGetIntegerv",0x8ca6,framebuffer);call("glGetIntegerv",0x0ba2,viewport);
        byte[] rgba=readback(captureWidth,captureHeight);savePng(path,rgba,captureWidth,captureHeight);
        Map<String,Object> report=new java.util.LinkedHashMap<>();report.put("path",path.toString());report.put("framebuffer",framebuffer[0]);
        report.put("width",captureWidth);report.put("height",captureHeight);report.put("viewport",viewport);
        report.put("rgba_sha256",java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(rgba)));
        report.put("game_frame",false);return report;
    }
    public void savePng(Path path,byte[] rgba)throws Exception {
        savePng(path,rgba,width,height);
    }
    private void savePng(Path path,byte[] rgba,int imageWidth,int imageHeight)throws Exception {
        ImageIO.write(rgbaImage(rgba,imageWidth,imageHeight),"png",path.toFile());
    }
    static BufferedImage rgbaImage(byte[] rgba,int imageWidth,int imageHeight){
        return pixelImage(rgba,imageWidth,imageHeight,BufferedImage.TYPE_INT_ARGB);
    }
    private static BufferedImage pixelImage(byte[] rgba,int imageWidth,int imageHeight,int type){
        if(rgba.length!=(long)imageWidth*imageHeight*4)throw new IllegalArgumentException("RGBA extent mismatch");
        BufferedImage image=new BufferedImage(imageWidth,imageHeight,type);
        int[] pixels=((java.awt.image.DataBufferInt)image.getRaster().getDataBuffer()).getData();
        for(int y=0;y<imageHeight;y++)for(int x=0;x<imageWidth;x++){
            int o=(y*imageWidth+x)*4;
            pixels[(imageHeight-1-y)*imageWidth+x]=((rgba[o+3]&255)<<24)|((rgba[o]&255)<<16)|((rgba[o+1]&255)<<8)|(rgba[o+2]&255);
        }
        return image;
    }
    private int shader(int type,String source) {
        int shader=integer("glCreateShader",type);
        Memory text=new Memory(source.length()+1);text.setString(0,source,"UTF-8");
        Memory table=new Memory(Native.POINTER_SIZE);table.setPointer(0,text);
        call("glShaderSource",shader,1,table,Pointer.NULL);call("glCompileShader",shader);
        int[] ok={0};call("glGetShaderiv",shader,0x8b81,ok);
        if(ok[0]==0){Memory msg=new Memory(4096);call("glGetShaderInfoLog",shader,4096,Pointer.NULL,msg);throw new IllegalStateException(msg.getString(0));}
        return shader;
    }
    public byte[] selfTest() {
        call("glViewport",0,0,width,height);call("glClearColor",0f,0f,1f,1f);call("glClear",0x4000);
        int vertex=shader(0x8b31,"attribute vec2 p; void main(){ gl_Position=vec4(p,0.0,1.0); }");
        int fragment=shader(0x8b30,"precision mediump float; void main(){ gl_FragColor=vec4(1.0,0.25,0.0,1.0); }");
        int program=integer("glCreateProgram");call("glAttachShader",program,vertex);call("glAttachShader",program,fragment);call("glLinkProgram",program);
        int[] ok={0};call("glGetProgramiv",program,0x8b82,ok);if(ok[0]==0)throw new IllegalStateException("Shader program link failed");
        call("glUseProgram",program);int attribute=integer("glGetAttribLocation",program,"p");
        Memory vertices=new Memory(24);vertices.write(0,new float[]{-.8f,-.8f,.8f,-.8f,0f,.8f},0,6);
        int[] buffer={0};call("glGenBuffers",1,buffer);call("glBindBuffer",0x8892,buffer[0]);call("glBufferData",0x8892,24L,vertices,0x88e4);
        call("glVertexAttribPointer",attribute,2,0x1406,0,0,Pointer.NULL);call("glEnableVertexAttribArray",attribute);
        call("glDrawArrays",4,0,3);call("glFinish");check("real shader triangle");
        byte[] pixels=readback();int center=((height/2)*width+width/2)*4;
        if((pixels[center]&255)<245||(pixels[center+1]&255)<55||(pixels[center+1]&255)>75||(pixels[center+2]&255)>5)
            throw new IllegalStateException("Triangle center pixel mismatch");
        if((pixels[2]&255)<245||(pixels[0]&255)>5)throw new IllegalStateException("Clear corner pixel mismatch");
        call("glDeleteBuffers",1,buffer);call("glDeleteProgram",program);call("glDeleteShader",vertex);call("glDeleteShader",fragment);
        return pixels;
    }
    @Override public void close() {
        if(display!=null){egl.getFunction("eglMakeCurrent").invokeInt(new Object[]{display,Pointer.NULL,Pointer.NULL,Pointer.NULL});
            if(context!=null)egl.getFunction("eglDestroyContext").invokeInt(new Object[]{display,context});
            if(surface!=null)egl.getFunction("eglDestroySurface").invokeInt(new Object[]{display,surface});
            egl.getFunction("eglTerminate").invokeInt(new Object[]{display});display=null;}
    }
    public static void main(String[] args)throws Exception {
        if(args.length!=2)throw new IllegalArgumentException("ANGLE-directory output-directory");
        Path output=Path.of(args[1]);Files.createDirectories(output);
        try(GraphicsHost host=new GraphicsHost(Path.of(args[0]),64,64)){
            byte[] pixels=host.selfTest();host.savePng(output.resolve("authored-triangle.png"),pixels);
            String renderer=host.string(0x1f01),version=host.string(0x1f02);
            String sha=java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(pixels));
            String report="{\"status\":\"passed\",\"renderer\":\""+renderer+"\",\"version\":\""+version+"\",\"draws\":"+host.draws+",\"rgba_sha256\":\""+sha+"\",\"game_frame\":false,\"scope\":\"Authored shader/VBO triangle with pixel readback, not original game rendering\"}";
            Files.writeString(output.resolve("graphics-host.json"),report,StandardCharsets.UTF_8);System.out.println(report);
        }
    }
}
