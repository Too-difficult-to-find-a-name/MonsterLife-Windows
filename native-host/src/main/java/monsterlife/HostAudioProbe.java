package monsterlife;

import java.nio.file.*;
import java.util.*;
import com.google.gson.GsonBuilder;

/** Real device validation using 100 ms digital silence, never original game audio. */
public final class HostAudioProbe {
    private static void require(boolean condition,String message){if(!condition)throw new IllegalStateException(message);}
    public static void main(String[] args)throws Exception{
        if(args.length!=1)throw new IllegalArgumentException("output-json");
        int rate=HostAudioTrack.nativeOutputSampleRate(3),buffer=HostAudioTrack.minBufferSize(rate,12,2);
        Map<String,Object> result=new LinkedHashMap<>();
        try(HostAudioTrack track=new HostAudioTrack(3,rate,12,2,buffer,1)){
            require(track.getState()==1&&track.getPlayState()==1,"Track was not actually initialized");
            byte[] scaled=HostAudioTrack.scale(new byte[]{0,64,0,(byte)192},0,4,2,2,.5f,.25f);
            require(Arrays.equals(scaled,new byte[]{0,32,0,(byte)240}),"Stereo PCM gain conversion failed");
            track.setStereoVolume(.5f,.25f);track.play();
            int frames=rate/10,bytes=frames*4;byte[] silence=new byte[bytes];
            require(track.write(silence,0,bytes)==bytes,"Device accepted only part of PCM stream");
            long deadline=System.nanoTime()+3_000_000_000L;
            while(Integer.toUnsignedLong(track.getPlaybackHeadPosition())<frames&&System.nanoTime()<deadline)Thread.sleep(10);
            require(Integer.toUnsignedLong(track.getPlaybackHeadPosition())>=frames,"Device frame position did not advance through silence");
            result.put("device_after_playback",track.diagnostics());track.pause();require(track.getPlayState()==2,"pause state");track.flush();
            require(track.getPlaybackHeadPosition()==0,"flush did not reset playback position");
            int tailBytes=buffer/4*4;track.write(new byte[tailBytes],0,tailBytes);
            long beforeStop=((Number)track.diagnostics().get("device_frame_position")).longValue();
            track.stop();require(track.getPlayState()==1,"stop state");
            long afterStop=((Number)track.diagnostics().get("device_frame_position")).longValue();
            require(afterStop>=beforeStop+tailBytes/4,"Stop discarded queued PCM instead of draining it");
            result.put("device_after_stop_drain",track.diagnostics());
            track.release();require(track.getState()==0,"release state");
            boolean rejected=false;try{track.write(silence,0,4);}catch(IllegalStateException expected){rejected=true;}
            require(rejected,"Released line accepted PCM");
            result.put("status","passed");result.put("sample_rate",rate);result.put("queried_buffer_bytes",buffer);result.put("silence_ms",100+tailBytes*1000L/(rate*4));
            result.put("synthetic_pcm_only",true);result.put("game_audio_verified",false);
        }
        Path path=Path.of(args[0]);Files.createDirectories(path.toAbsolutePath().getParent());String json=new GsonBuilder().setPrettyPrinting().create().toJson(result);
        Files.writeString(path,json);System.out.println(json);
    }
}
