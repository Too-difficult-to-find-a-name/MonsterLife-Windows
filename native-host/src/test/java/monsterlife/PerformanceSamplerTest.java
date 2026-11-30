package monsterlife;

import org.junit.jupiter.api.Test;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class PerformanceSamplerTest {
    @Test void reportsRealMonotonicFpsAndDiagnosticsAtOneSecondIntervals(){
        AtomicLong now=new AtomicLong();PerformanceSampler sampler=new PerformanceSampler(now::get);
        assertNull(sampler.sample(1,10,20,Map.of("play_state",3),0));
        now.set(1_500_000_000L);
        Map<String,Object> sample=sampler.sample(9,80,150,Map.of("play_state",3),2);
        assertEquals(8.0/1.5,((Number)sample.get("fps")).doubleValue(),0.0001);
        assertEquals(8L,sample.get("frames_in_sample"));
        assertEquals(70L,sample.get("draw_calls_in_sample"));
        assertEquals(2,sample.get("unimplemented_interface_count"));
    }
}
