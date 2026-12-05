package com.x4yi.automata.manhunt;
import com.x4yi.automata.AutomataMod;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraftforge.fml.common.Loader;
import java.lang.reflect.Method;
/** Use the same server handler as Cotesia's initial choice GUI. Do not change a real player. */
final class SurvivorFaction {
    private SurvivorFaction(){}
    // A returning AI may be a human or a vagrant. Never replay The Choice to restore it.
    private static Object capabilityInstance(SurvivorPlayer bot)throws ReflectiveOperationException{
        return Class.forName("com.srpcotesia.capability.CapabilityParasitePlayer").getMethod("get",EntityPlayer.class).invoke(null,bot);
    }
    static boolean assigned(SurvivorPlayer bot){
        if(!Loader.isModLoaded("srpcotesia"))return true;
        try{
            Object cap=capabilityInstance(bot);
            return cap!=null&&(Boolean.TRUE.equals(cap.getClass().getMethod("hasMadeDecision").invoke(cap))
                ||Boolean.TRUE.equals(cap.getClass().getMethod("isParasite").invoke(cap)));
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){return false;}
    }
    // Persist native Cotesia data, including biomass, bloom, unlocks and adaptations.
    @SuppressWarnings({"rawtypes","unchecked"})
    static net.minecraft.nbt.NBTTagCompound capture(SurvivorPlayer bot){
        if(!Loader.isModLoaded("srpcotesia")||!assigned(bot))return null;
        try{
            Class<?> provider=Class.forName("com.srpcotesia.capability.CapabilityParasitePlayer");
            Object instance=provider.getMethod("get",EntityPlayer.class).invoke(null,bot);
            if(instance==null)return null;
            var result=new net.minecraft.nbt.NBTTagCompound();
            result.setBoolean("parasite",Boolean.TRUE.equals(instance.getClass().getMethod("isParasite").invoke(instance)));
            result.setBoolean("decision",Boolean.TRUE.equals(instance.getClass().getMethod("hasMadeDecision").invoke(instance)));
            net.minecraft.nbt.NBTBase data=null;
            if(instance instanceof net.minecraftforge.common.util.INBTSerializable serializable){
                data=(net.minecraft.nbt.NBTBase)serializable.serializeNBT();
                if(data!=null)result.setBoolean("serializable",true);
            }
            if(data==null){
                var capability=(net.minecraftforge.common.capabilities.Capability)provider.getField("PARASITE_PLAYER_CAPABILITY").get(null);
                var facing=(net.minecraft.util.EnumFacing)provider.getField("DEFAULT_FACING").get(null);
                data=capability.writeNBT(instance,facing);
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
        if(!saved.hasKey("data"))return false;
        try{
            Class<?> provider=Class.forName("com.srpcotesia.capability.CapabilityParasitePlayer");
            Object instance=provider.getMethod("get",EntityPlayer.class).invoke(null,bot);
            if(instance==null)return false;
            var data=saved.getTag("data").copy();
            if(saved.getBoolean("serializable")&&instance instanceof net.minecraftforge.common.util.INBTSerializable serializable)serializable.deserializeNBT(data);
            else{
                var capability=(net.minecraftforge.common.capabilities.Capability)provider.getField("PARASITE_PLAYER_CAPABILITY").get(null);
                var facing=(net.minecraft.util.EnumFacing)provider.getField("DEFAULT_FACING").get(null);
                capability.readNBT(instance,facing,data);
            }
            // Explicit metadata is only written for a previously assigned native capability.
            if(saved.hasKey("parasite")){
                instance.getClass().getMethod("setIsParasite",boolean.class).invoke(instance,saved.getBoolean("parasite"));
                instance.getClass().getMethod("setDecision",boolean.class).invoke(instance,true);
            }
            return assigned(bot);
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
            AutomataMod.LOGGER.warn("Could not restore AI Cotesia faction for respawn",e);return false;
        }
    }
    /** Older snapshots already contain the complete native capability in ForgeCaps. */
    static boolean restorePlayerData(SurvivorPlayer bot,net.minecraft.nbt.NBTTagCompound player){
        if(!Loader.isModLoaded("srpcotesia"))return true;
        var caps=player.getCompoundTag("ForgeCaps");
        if(!caps.hasKey("srpcotesia:parasite_player"))return false;
        var saved=new net.minecraft.nbt.NBTTagCompound();
        saved.setTag("data",caps.getTag("srpcotesia:parasite_player").copy());
        return restore(bot,saved);
    }
    static boolean nativeAttack(SurvivorPlayer bot,net.minecraft.entity.EntityLivingBase target){
        try{
            Object cap=capabilityInstance(bot);
            if(cap==null||!Boolean.TRUE.equals(cap.getClass().getMethod("isParasite").invoke(cap)))return false;
            return Boolean.TRUE.equals(cap.getClass().getMethod("attackEntityAsMobMinimum",EntityPlayer.class,net.minecraft.entity.EntityLivingBase.class,float.class)
                .invoke(cap,bot,target,1f));
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){return false;}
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
    static boolean vagrant(SurvivorPlayer bot){
        if(!Loader.isModLoaded("srpcotesia"))return false;
        try{
            Object cap=capabilityInstance(bot);if(cap==null)return false;
            Method decided=cap.getClass().getMethod("hasMadeDecision"),parasite=cap.getClass().getMethod("isParasite");
            if(Boolean.TRUE.equals(decided.invoke(cap)))return Boolean.TRUE.equals(parasite.invoke(cap));
            Class<?> choice=Class.forName("com.srpcotesia.init.EnumChoice");Object selected=null;
            for(Object candidate:choice.getEnumConstants()){String name=((Enum<?>)candidate).name();if(name.equals("VAGRANT")||name.equals("PARASITE")){selected=candidate;break;}}
            if(selected==null){AutomataMod.LOGGER.warn("No native Cotesia vagrant choice available");return false;}
            Class<?> packet=Class.forName("com.srpcotesia.network.AcceptChoicePacket");
            Object request=packet.getConstructor(choice).newInstance(selected);packet.getMethod("handle",EntityPlayerMP.class).invoke(request,bot);
            return Boolean.TRUE.equals(decided.invoke(cap))&&Boolean.TRUE.equals(parasite.invoke(cap));
        }catch(ReflectiveOperationException|RuntimeException|LinkageError ex){AutomataMod.LOGGER.warn("AI vagrant choice failed",ex);return false;}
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
