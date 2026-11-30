package monsterlife;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/** Monotonic real-frame-rate samples and active host diagnostics. */
public final class PerformanceSampler {
    private final LongSupplier clock;
    private long previousNanos=-1,previousFrame,previousDraws,previousCalls;
    public PerformanceSampler(){this(System::nanoTime);}
    PerformanceSampler(LongSupplier clock){this.clock=Objects.requireNonNull(clock);}
    public Map<String,Object> sample(int frame,long draws,long calls,Object audio,int unimplementedCount){
        long now=clock.getAsLong();
        if(previousNanos<0){baseline(now,frame,draws,calls);return null;}
        long elapsed=now-previousNanos;if(elapsed<1_000_000_000L)return null;
        double seconds=elapsed/1_000_000_000.0;
        Map<String,Object> row=new LinkedHashMap<>();
        row.put("frame",frame);row.put("frames_in_sample",frame-previousFrame);row.put("sample_seconds",seconds);
        row.put("fps",(frame-previousFrame)/seconds);row.put("draw_calls_total",draws);
        row.put("draw_calls_in_sample",draws-previousDraws);row.put("gles_calls_total",calls);
        row.put("gles_calls_in_sample",calls-previousCalls);row.put("audio",audio);
        row.put("unimplemented_interface_count",unimplementedCount);
        baseline(now,frame,draws,calls);return row;
    }
    private void baseline(long now,int frame,long draws,long calls){previousNanos=now;previousFrame=frame;previousDraws=draws;previousCalls=calls;}
}
