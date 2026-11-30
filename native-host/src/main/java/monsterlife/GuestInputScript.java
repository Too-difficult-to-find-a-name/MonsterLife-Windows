package monsterlife;

import java.util.Map;
import java.util.TreeMap;

/** Reproducible frame-indexed host input for integration tests and capture runs. */
public final class GuestInputScript {
    public record Tap(int x,int y,long holdMillis){}
    private final Map<Integer,Tap> taps;
    private GuestInputScript(Map<Integer,Tap> taps){this.taps=Map.copyOf(taps);}
    public static GuestInputScript parse(String raw,int width,int height){
        if(width<=0||height<=0)throw new IllegalArgumentException("Positive guest surface dimensions required");
        Map<Integer,Tap> taps=new TreeMap<>();
        if(raw==null||raw.isBlank())return new GuestInputScript(taps);
        for(String item:raw.split(",")){
            String[] fields=item.trim().split(":");
            if(fields.length!=3&&fields.length!=4)throw new IllegalArgumentException("Input script entries use frame:x:y[:holdMillis]");
            int frame=Integer.parseInt(fields[0]),x=Integer.parseInt(fields[1]),y=Integer.parseInt(fields[2]);
            long holdMillis=fields.length==4?Long.parseLong(fields[3]):0;
            if(frame<1||frame>100000||x<0||x>=width||y<0||y>=height||holdMillis<0||holdMillis>60000||taps.putIfAbsent(frame,new Tap(x,y,holdMillis))!=null)
                throw new IllegalArgumentException("Invalid or duplicate input script frame: "+item);
        }
        return new GuestInputScript(taps);
    }
    public Tap atFrame(int frame){return taps.get(frame);}
    public int size(){return taps.size();}
}
