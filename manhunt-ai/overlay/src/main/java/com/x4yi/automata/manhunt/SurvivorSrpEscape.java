package com.x4yi.automata.manhunt;

import com.x4yi.automata.AutomataMod;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.fml.common.Loader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** SRP 1.10.9 native Escape-on-death bridge. The original NORMAL-priority
 * listener counts deaths; our LOWEST-priority listener reads its actual offer.
 * We do not synthesize offers or touch the SRP streak map. */
final class SurvivorSrpEscape {
    private static final String ROOT="com.dhanantry.scapeandrunparasites.";
    private static Field enabled,min,max;
    private static Method cause,find;
    private static boolean initialized,reported;
    private SurvivorSrpEscape(){}
    private static boolean init(){
        if(initialized)return enabled!=null&&cause!=null&&find!=null;
        initialized=true;
        if(!Loader.isModLoaded("srparasites"))return false;
        try{
            Class<?> cfg=Class.forName(ROOT+"util.config.SRPConfigWorld");
            Class<?> death=Class.forName(ROOT+"feature.EscapeOnDeathHandler");
            Class<?> respawn=Class.forName(ROOT+"feature.EscapeRespawnHandler");
            enabled=cfg.getField("escapeEnabled");min=cfg.getField("escapeMinDistance");max=cfg.getField("escapeMaxDistance");
            cause=death.getDeclaredMethod("isSrparasitesCause",LivingDeathEvent.class);
            find=respawn.getDeclaredMethod("findSafeRandom",WorldServer.class,BlockPos.class,int.class,int.class,int.class);
            cause.setAccessible(true);find.setAccessible(true);
            return true;
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){enabled=null;cause=null;find=null;warn(e);return false;}
    }
    private static void warn(Throwable e){
        if(!reported){reported=true;AutomataMod.LOGGER.warn("Manhunt AI: native SRP Escape API unavailable; normal respawn retained",e);}
    }
    static boolean active(){
        try{return init()&&enabled.getBoolean(null);}
        catch(ReflectiveOperationException|RuntimeException|LinkageError e){warn(e);return false;}
    }
    static boolean parasiteDeath(LivingDeathEvent event){
        try{return active()&&Boolean.TRUE.equals(cause.invoke(null,event));}
        catch(ReflectiveOperationException|RuntimeException|LinkageError e){warn(e);return false;}
    }
    static boolean offered(SurvivorPlayer bot){
        if(!active())return false;
        NBTTagCompound data=bot.getEntityData().getCompoundTag("PlayerPersisted");
        // The timestamp is set by SRP's handler during this precise death.
        return data.getBoolean("srp_offer_escape")&&data.getLong("srp_death_window")==bot.world.getTotalWorldTime()*50L;
    }
    static BlockPos destination(WorldServer world,BlockPos ordinaryRespawn){
        if(!active())return null;
        try{
            int lo=Math.max(0,min.getInt(null)),hi=Math.max(lo,max.getInt(null));
            // Exact native random-safe-position method used by SRP on PlayerRespawnEvent.
            // It can load/generate chunks; called once per accepted offer, not every tick.
            Object result=find.invoke(null,world,ordinaryRespawn,lo,hi,24);
            return result instanceof BlockPos p&&world.getWorldBorder().contains(p)?p:null;
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){warn(e);return null;}
    }
}
