package com.x4yi.automata.manhunt;
import com.x4yi.automata.AutomataMod;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraftforge.fml.common.Loader;
import java.lang.reflect.Method;
/** Use the same server handler as Cotesia's initial choice GUI. Do not change a real player. */
final class SurvivorFaction {
    private SurvivorFaction(){}
    // Persist only the native Cotesia capability, not inventory or death effects.
    @SuppressWarnings({"rawtypes","unchecked"})
    static net.minecraft.nbt.NBTTagCompound capture(SurvivorPlayer bot){
        if(!Loader.isModLoaded("srpcotesia")||!human(bot,false))return null;
        try{
            Class<?> provider=Class.forName("com.srpcotesia.capability.CapabilityParasitePlayer");
            Object instance=provider.getMethod("get",EntityPlayer.class).invoke(null,bot);
            var result=new net.minecraft.nbt.NBTTagCompound();
            net.minecraft.nbt.NBTBase data=null;
            if(instance instanceof net.minecraftforge.common.util.INBTSerializable serializable){
                data=(net.minecraft.nbt.NBTBase)serializable.serializeNBT();
                if(data!=null)result.setBoolean("serializable",true);
            }
            if(data==null){
                var capability=(net.minecraftforge.common.capabilities.Capability)provider.getField("PARASITE_PLAYER_CAPABILITY").get(null);
                data=capability.writeNBT(instance,null);
            }
            if(data==null)return null;
            result.setTag("data",data.copy());
            return result;
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
            AutomataMod.LOGGER.warn("Could not save AI Cotesia faction for respawn",e);return null;
        }
    }
    @SuppressWarnings({"rawtypes","unchecked"})
    static boolean restore(SurvivorPlayer bot,net.minecraft.nbt.NBTTagCompound saved){
        if(!Loader.isModLoaded("srpcotesia"))return true;
        if(human(bot,false))return true;
        if(!saved.hasKey("data"))return false;
        try{
            Class<?> provider=Class.forName("com.srpcotesia.capability.CapabilityParasitePlayer");
            Object instance=provider.getMethod("get",EntityPlayer.class).invoke(null,bot);
            if(instance==null)return false;
            var data=saved.getTag("data").copy();
            if(saved.getBoolean("serializable")&&instance instanceof net.minecraftforge.common.util.INBTSerializable serializable)serializable.deserializeNBT(data);
            else{
                var capability=(net.minecraftforge.common.capabilities.Capability)provider.getField("PARASITE_PLAYER_CAPABILITY").get(null);
                capability.readNBT(instance,null,data);
            }
            return human(bot,false);
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
            AutomataMod.LOGGER.warn("Could not restore AI Cotesia faction for respawn",e);return false;
        }
    }
    /** Migrate a previously admitted human AI without replaying the initial choice packet. */
    static boolean restoreLegacyHuman(SurvivorPlayer bot){
        if(!Loader.isModLoaded("srpcotesia"))return true;
        try{
            Class<?> provider=Class.forName("com.srpcotesia.capability.CapabilityParasitePlayer");
            Object cap=provider.getMethod("get",EntityPlayer.class).invoke(null,bot);
            if(cap==null)return false;
            Method decision=cap.getClass().getMethod("hasMadeDecision");
            Method parasite=cap.getClass().getMethod("isParasite");
            if(Boolean.TRUE.equals(parasite.invoke(cap)))return false;
            if(Boolean.TRUE.equals(decision.invoke(cap)))return true;
            for(String name:new String[]{"setHasMadeDecision","setMadeDecision","setDecisionMade","setDecision"}){
                try{
                    Method setter=cap.getClass().getMethod(name,boolean.class);
                    setter.invoke(cap,true);
                    if(human(bot,false))return true;
                    setter.invoke(cap,false);
                    if(Boolean.TRUE.equals(parasite.invoke(cap)))return false;
                }catch(NoSuchMethodException ignored){}
            }
            for(Class<?> type=cap.getClass();type!=null;type=type.getSuperclass()){
                for(String name:new String[]{"hasMadeDecision","madeDecision","decisionMade"}){
                    try{
                        var field=type.getDeclaredField(name);
                        if(field.getType()!=boolean.class||java.lang.reflect.Modifier.isStatic(field.getModifiers())||java.lang.reflect.Modifier.isFinal(field.getModifiers()))continue;
                        field.setAccessible(true);boolean before=field.getBoolean(cap);field.setBoolean(cap,true);
                        if(human(bot,false))return true;
                        field.setBoolean(cap,before);
                    }catch(NoSuchFieldException ignored){}
                }
            }
            AutomataMod.LOGGER.warn("Legacy Cotesia decision layout unsupported for AI {}; not replaying faction selection",bot.getName());
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
            AutomataMod.LOGGER.warn("Could not silently migrate legacy AI faction",e);
        }
        return false;
    }
    static boolean human(SurvivorPlayer bot){return human(bot,true);}
    static boolean human(SurvivorPlayer bot,boolean allowChoice){
        if(!Loader.isModLoaded("srpcotesia"))return true;
        Object cap=null;Method decided=null,parasite=null;
        try{
            Class<?> provider=Class.forName("com.srpcotesia.capability.CapabilityParasitePlayer");
            cap=provider.getMethod("get",EntityPlayer.class).invoke(null,bot);
            if(cap==null)return false;
            decided=cap.getClass().getMethod("hasMadeDecision");
            parasite=cap.getClass().getMethod("isParasite");
            if(Boolean.TRUE.equals(decided.invoke(cap)))return Boolean.FALSE.equals(parasite.invoke(cap));
            if(!allowChoice||Boolean.TRUE.equals(parasite.invoke(cap)))return false;
            Class<?> choice=Class.forName("com.srpcotesia.init.EnumChoice");
            Object human=choice.getField("HUMAN").get(null);
            Class<?> packet=Class.forName("com.srpcotesia.network.AcceptChoicePacket");
            Object request=packet.getConstructor(choice).newInstance(human);
            packet.getMethod("handle",EntityPlayerMP.class).invoke(request,bot);
            return Boolean.TRUE.equals(decided.invoke(cap))&&Boolean.FALSE.equals(parasite.invoke(cap));
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
            AutomataMod.LOGGER.warn("AI Cotesia choice handler failed; checking server-side decision",e);
            try{return cap!=null&&decided!=null&&parasite!=null&&Boolean.TRUE.equals(decided.invoke(cap))&&Boolean.FALSE.equals(parasite.invoke(cap));}
            catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){return false;}
        }
    }
}
