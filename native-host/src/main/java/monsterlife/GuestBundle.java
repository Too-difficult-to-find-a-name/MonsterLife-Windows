package monsterlife;

import com.github.unidbg.linux.android.dvm.DvmObject;
import com.github.unidbg.linux.android.dvm.VM;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Owned values for the supported android.os.Bundle JNI boundary; no Android VM. */
public final class GuestBundle {
    private final Map<String,Object> values = new LinkedHashMap<>();
    public GuestBundle putInt(String key,int value){values.put(Objects.requireNonNull(key),value);return this;}
    public GuestBundle putLong(String key,long value){values.put(Objects.requireNonNull(key),value);return this;}
    public GuestBundle putString(String key,String value){values.put(Objects.requireNonNull(key),value);return this;}
    public GuestBundle putBytes(String key,byte[] value){values.put(Objects.requireNonNull(key),value==null?null:value.clone());return this;}
    public int getInt(String key){return getInt(key,0);}
    public int getInt(String key,int fallback){Object value=values.get(key);return value instanceof Integer?(Integer)value:fallback;}
    public long getLong(String key){return getLong(key,0L);}
    public long getLong(String key,long fallback){Object value=values.get(key);return value instanceof Long?(Long)value:fallback;}
    public String getString(String key){Object value=values.get(key);return value instanceof String?(String)value:null;}
    public byte[] getBytes(String key){Object value=values.get(key);return value instanceof byte[]?((byte[])value).clone():null;}
    public boolean containsKey(String key){return values.containsKey(key);}
    public int size(){return values.size();}
    public void clear(){values.clear();}
    /** Safe diagnostics: preserve string and byte-array contents as private. */
    public Map<String,Object> diagnosticShape(){
        Map<String,Object> shape=new TreeMap<>();
        values.forEach((key,value)->shape.put(key,value instanceof Integer||value instanceof Long?value:
            value==null?"null":value instanceof byte[]?"byte["+((byte[])value).length+"]":value.getClass().getSimpleName()));
        return Map.copyOf(shape);
    }
    public GuestBundle copy(){
        GuestBundle result=new GuestBundle();
        values.forEach((key,value)->result.values.put(key,value instanceof byte[]?((byte[])value).clone():value));
        return result;
    }
    public DvmObject<?> asDvmObject(VM vm){return vm.resolveClass("android/os/Bundle").newObject(this);}
}
