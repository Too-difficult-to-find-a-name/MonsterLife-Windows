package monsterlife;

import javax.sound.sampled.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/** PCM stream to a real Windows JavaSound output line. No discard/null backend. */
public final class HostAudioTrack implements AutoCloseable {
    private final SourceDataLine line;
    private final AudioFormat format;
    private final int encoding,channels;
    private volatile int playState=1;
    private volatile float left=1,right=1;
    private volatile boolean released;
    private volatile boolean stopping;
    private volatile long positionBase;
    private final AtomicLong acceptedBytes=new AtomicLong(),writeCalls=new AtomicLong();
    private static volatile Integer preferredRate;

    private static void stream(int type){if(type!=3)throw new UnsupportedOperationException("Only observed STREAM_MUSIC (3) is supported, got "+type);}
    private static int channels(int config){
        if(config==2||config==4)return 1;
        if(config==3||config==12)return 2;
        throw new UnsupportedOperationException("Audio channel config "+config);
    }
    private static AudioFormat format(int rate,int config,int encoding){
        if(rate<4000||rate>192000)throw new IllegalArgumentException("Invalid PCM sample rate "+rate);
        int bits=encoding==2?16:encoding==3?8:0;
        if(bits==0)throw new UnsupportedOperationException("PCM encoding "+encoding);
        int channels=channels(config);
        return new AudioFormat(bits==16?AudioFormat.Encoding.PCM_SIGNED:AudioFormat.Encoding.PCM_UNSIGNED,rate,bits,channels,channels*bits/8,rate,false);
    }
    private static SourceDataLine open(AudioFormat format,int buffer){
        SourceDataLine line=null;
        try{
            line=AudioSystem.getSourceDataLine(format);line.open(format,buffer);
            AudioFormat actual=line.getFormat();
            if(!actual.matches(format)||actual.getFrameSize()!=format.getFrameSize())throw new IllegalStateException("Output device changed PCM format: "+actual);
            return line;
        }catch(LineUnavailableException|RuntimeException error){if(line!=null)line.close();throw new IllegalStateException("Real audio output unavailable for "+format,error);}
    }
    /** Preferred rate of an actually opened host stream, not a hardware mix-rate claim. */
    public static synchronized int nativeOutputSampleRate(int streamType){
        stream(streamType);if(preferredRate!=null)return preferredRate;
        RuntimeException failure=null;
        for(int rate:new int[]{48000,44100}){
            AudioFormat format=format(rate,12,2);
            try(SourceDataLine test=open(format,rate/50*format.getFrameSize())){preferredRate=Math.round(test.getFormat().getSampleRate());return preferredRate;}
            catch(RuntimeException error){failure=error;}
        }
        throw new IllegalStateException("No real default PCM output line",failure);
    }
    /** A device-accepted streaming buffer, queried from a real opened line. */
    public static int minBufferSize(int rate,int channelConfig,int encoding){
        AudioFormat format=format(rate,channelConfig,encoding);
        int requested=Math.max(1,rate/50)*format.getFrameSize();
        try(SourceDataLine test=open(format,requested)){return test.getBufferSize();}
    }
    public HostAudioTrack(int streamType,int rate,int channelConfig,int encoding,int bufferBytes,int mode){
        stream(streamType);if(mode!=1)throw new UnsupportedOperationException("AudioTrack MODE_STATIC not implemented");
        format=format(rate,channelConfig,encoding);this.encoding=encoding;channels=format.getChannels();
        if(bufferBytes<=0||bufferBytes%format.getFrameSize()!=0)throw new IllegalArgumentException("PCM buffer must contain complete frames");
        // Keep the Android write quantum but give the physical device room for scheduler jitter.
        int cushion=rate/8*format.getFrameSize();
        line=open(format,Math.max(bufferBytes,cushion));positionBase=line.getLongFramePosition();
    }
    private void available(){if(released||!line.isOpen())throw new IllegalStateException("AudioTrack released or output line closed");}
    public void play(){available();line.start();playState=3;}
    public void pause(){available();line.stop();playState=2;}
    public void stop(){
        available();stopping=true;
        try{
            // STREAM mode stop must finish submitted PCM. Explicit flush/release
            // are the only operations here which discard queued samples.
            if(line.available()<line.getBufferSize()){line.start();line.drain();}
            line.stop();positionBase=line.getLongFramePosition();playState=1;
        }finally{stopping=false;}
    }
    public void flush(){available();if(playState==3)throw new IllegalStateException("AudioTrack flush requires stopped or paused output");line.flush();positionBase=line.getLongFramePosition();}
    public int getState(){return released?0:line.isOpen()?1:0;}
    public int getPlayState(){available();return playState;}
    public int getSampleRate(){return Math.round(format.getSampleRate());}
    public int getPlaybackHeadPosition(){available();return (int)Math.max(0,line.getLongFramePosition()-positionBase);}
    public int setStereoVolume(float left,float right){
        available();if(!Float.isFinite(left)||!Float.isFinite(right))throw new IllegalArgumentException("Invalid PCM gain");
        this.left=Math.max(0,Math.min(1,left));this.right=Math.max(0,Math.min(1,right));return 0;
    }
    static byte[] scale(byte[] source,int offset,int length,int encoding,int channels,float left,float right){
        byte[] output=Arrays.copyOfRange(source,offset,offset+length);int bytes=encoding==2?2:1;
        for(int i=0;i<length;i+=bytes){float gain=channels==1?left:((i/bytes)%2==0?left:right);
            if(bytes==2){int sample=(short)((output[i]&255)|(output[i+1]<<8));int value=Math.round(sample*gain);output[i]=(byte)value;output[i+1]=(byte)(value>>8);}
            else output[i]=(byte)(Math.round(((output[i]&255)-128)*gain)+128);
        }return output;
    }
    public int write(byte[] pcm,int offset,int length){
        available();Objects.checkFromIndexSize(offset,length,pcm.length);
        if(stopping)throw new IllegalStateException("Concurrent write during AudioTrack stop");
        if(length%format.getFrameSize()!=0)throw new IllegalArgumentException("Partial PCM frame");
        byte[] converted=scale(pcm,offset,length,encoding,channels,left,right);
        // Do not hold a monitor during a blocking write: another thread must be
        // able to play/stop/release the actual line to unblock it.
        int written=line.write(converted,0,length);acceptedBytes.addAndGet(written);writeCalls.incrementAndGet();return written;
    }
    public int write(short[] pcm,int offset,int length){
        if(encoding!=2)throw new IllegalStateException("short[] write requires PCM16");Objects.checkFromIndexSize(offset,length,pcm.length);
        byte[] bytes=new byte[Math.multiplyExact(length,2)];for(int i=0;i<length;i++){short value=pcm[offset+i];bytes[i*2]=(byte)value;bytes[i*2+1]=(byte)(value>>8);}
        return write(bytes,0,bytes.length)/2;
    }
    boolean needsPcm(){
        return playState==3 && !released && queuedFrames()<getSampleRate()/16;
    }
    private long queuedFrames(){
        return (line.getBufferSize()-line.available())/format.getFrameSize();
    }
    public Map<String,Object> diagnostics(){
        Map<String,Object> result=new LinkedHashMap<>();result.put("implementation",line.getClass().getName());result.put("format",format.toString());
        result.put("buffer_bytes",line.getBufferSize());result.put("accepted_bytes",acceptedBytes.get());result.put("write_calls",writeCalls.get());
        result.put("queued_frames",released?0:queuedFrames());result.put("device_frame_position",line.getLongFramePosition());result.put("play_state",playState);result.put("released",released);return result;
    }
    public void release(){if(!released){released=true;line.stop();line.flush();line.close();playState=1;}}
    @Override public void close(){release();}
}
