package monsterlife;

import com.github.unidbg.Emulator;
import com.github.unidbg.arm.context.RegisterContext;
import unicorn.ArmConst;

/** Explicit ARM EABI/base-AAPCS word bridge; no host pointer is a guest pointer. */
public final class ArmAbi {
    private ArmAbi(){}
    public static long word(RegisterContext context,int index){return Integer.toUnsignedLong(context.getIntArg(index));}
    public static long aligned64(RegisterContext context,int firstWord){
        if((firstWord&1)!=0)throw new IllegalArgumentException("64-bit AAPCS argument must start in an even word slot");
        return word(context,firstWord)|(word(context,firstWord+1)<<32);
    }
    public static float float32(RegisterContext context,int word){return Float.intBitsToFloat(context.getIntArg(word));}
    public static double float64(RegisterContext context,int firstWord){return Double.longBitsToDouble(aligned64(context,firstWord));}
    public static long return64(Emulator<?> emulator,long bits){
        emulator.getBackend().reg_write(ArmConst.UC_ARM_REG_R1,(bits>>>32)&0xffffffffL);
        return bits&0xffffffffL;
    }
}
