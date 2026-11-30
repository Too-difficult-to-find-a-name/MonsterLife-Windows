package monsterlife;

import java.util.HashMap;
import java.util.Map;

/** Minimal, stateful model of an Android Intent used at the native JNI boundary. */
public final class GuestIntent {
    private String action;
    private String packageName;
    private String className;
    private int flags;
    private final Map<String,Object> extras=new HashMap<>();

    public String getAction(){return action;}
    public String getPackageName(){return packageName;}
    public String getClassName(){return className;}
    public int getFlags(){return flags;}
    public Map<String,Object> extras(){return Map.copyOf(extras);}
}
