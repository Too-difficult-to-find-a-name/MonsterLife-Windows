package monsterlife;

import com.sun.jna.Pointer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DesktopFramebufferTest {
    @Test void presentsSurfaceRgbAndPreservesOffscreenTarget(){
        var angle=ElfRuntimeTest.root().resolve("runtime/android71/sdk/emulator/lib64/gles_angle");
        try(GraphicsHost gl=new GraphicsHost(angle,16,16)){
            // The display contains red even though the game's stored alpha is zero.
            gl.call("glClearColor",1f,0f,0f,0f);
            gl.call("glClear",0x4000);
            int[] texture={0},fbo={0},restored={0};
            gl.call("glGenTextures",1,texture);
            gl.call("glBindTexture",0x0de1,texture[0]);
            gl.call("glTexImage2D",0x0de1,0,0x1908,16,16,0,0x1908,0x1401,Pointer.NULL);
            gl.call("glGenFramebuffers",1,fbo);
            gl.call("glBindFramebuffer",0x8d40,fbo[0]);
            gl.call("glFramebufferTexture2D",0x8d40,0x8ce0,0x0de1,texture[0],0);
            assertEquals(0x8cd5,gl.integer("glCheckFramebufferStatus",0x8d40));
            gl.call("glClearColor",0f,0f,1f,1f);
            gl.call("glClear",0x4000);
            assertEquals(0xffff0000,gl.readbackImage().getRGB(6,8));
            gl.call("glGetIntegerv",0x8ca6,restored);
            assertArrayEquals(fbo,restored);
            assertEquals(0xff0000ff,GraphicsHost.rgbaImage(gl.readback(),16,16).getRGB(6,8));
        }
    }
}
