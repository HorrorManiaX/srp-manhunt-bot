package com.x4yi.automata.manhunt;

import java.io.File;
import java.util.*;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.ForgeChunkManager;
import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.fml.common.Loader;
import com.x4yi.automata.AutomataMod;

/** Per-agent bounded Forge tickets, not real-player view distance. */
public final class SurvivorChunkLoader {
    private static Object owner;
    private static final Map<UUID,Lease> leases=new HashMap<>();
    private record Lease(WorldServer world,ForgeChunkManager.Ticket ticket){}
    private static boolean initialized,enabled,generate,portalGeneration;
    private static int nextChunkTick;
    private static int radius,cursor;
    private SurvivorChunkLoader(){}
    public static void register(Object mod){
        owner=mod;
        ForgeChunkManager.setForcedChunkLoadingCallback(mod,(tickets,world)->{
            for(var ticket:tickets)ForgeChunkManager.releaseTicket(ticket); // Rebuild from live roster only.
        });
    }
    private static void init(){
        if(initialized)return;initialized=true;
        Configuration cfg=new Configuration(new File(Loader.instance().getConfigDir(),"manhunt-ai.cfg"));cfg.load();
        enabled=cfg.getBoolean("keepNearbyChunks","navigation",true,"Keep a small bounded chunk window around active AI.");
        radius=cfg.getInt("chunkRadius","navigation",1,0,1,"0=one chunk; 1=3x3 chunks per agent.");
        generate=cfg.getBoolean("generateNewChunks","navigation",false,"Allow one new chunk per second globally while not stressed. False loads existing terrain only.");
        portalGeneration=cfg.getBoolean("generatePortalDestination","navigation",true,"Generate a bounded destination chunk after genuine portal travel, like a normal player.");
        if(cfg.hasChanged())cfg.save();
    }
    static boolean portalGeneration(){init();return portalGeneration;}
    static boolean loadOne(WorldServer world,int x,int z,boolean allowGenerate){
        if(world.getChunkProvider().getLoadedChunk(x,z)!=null)return true;
        int now=world.getMinecraftServer().getTickCounter();
        if(now<nextChunkTick)return false;
        nextChunkTick=now+20;
        Chunk c=world.getChunkProvider().loadChunk(x,z);
        if(c==null&&allowGenerate)c=world.getChunkProvider().provideChunk(x,z);
        return c!=null;
    }
    static void tick(Collection<SurvivorPlayer> bots,boolean stressed){
        init();
        Map<UUID,SurvivorPlayer> active=new HashMap<>();
        for(var b:bots)if(b.isEntityAlive()&&b.autonomousEnabled())active.put(b.getUniqueID(),b);
        for(var id:new ArrayList<>(leases.keySet())){
            Lease old=leases.get(id);SurvivorPlayer b=active.get(id);
            if(!enabled||b==null||b.world!=old.world()){ForgeChunkManager.releaseTicket(old.ticket());leases.remove(id);}
        }
        if(!enabled||owner==null||stressed||active.isEmpty())return;
        var list=new ArrayList<>(active.values());list.sort(Comparator.comparing(SurvivorPlayer::getName));
        SurvivorPlayer bot=list.get(Math.floorMod(cursor++,list.size()));WorldServer world=(WorldServer)bot.world;
        Lease lease=leases.get(bot.getUniqueID());
        if(lease==null){
            var ticket=ForgeChunkManager.requestTicket(owner,world,ForgeChunkManager.Type.NORMAL);
            if(ticket==null)return;
            ticket.getModData().setString("manhuntAgent",bot.getUniqueID().toString());lease=new Lease(world,ticket);leases.put(bot.getUniqueID(),lease);
        }
        var ticket=lease.ticket();int cx=bot.getPosition().getX()>>4,cz=bot.getPosition().getZ()>>4;
        ArrayList<ChunkPos> wanted=new ArrayList<>();wanted.add(new ChunkPos(cx,cz));
        for(int dx=-radius;dx<=radius;dx++)for(int dz=-radius;dz<=radius;dz++)if(dx!=0||dz!=0)wanted.add(new ChunkPos(cx+dx,cz+dz));
        int cap=Math.min(wanted.size(),ticket.getMaxChunkListDepth());
        if(cap<=0)return;
        wanted=new ArrayList<>(wanted.subList(0,cap));
        for(ChunkPos c:ticket.getChunkList())if(!wanted.contains(c))ForgeChunkManager.unforceChunk(ticket,c);
        // At most one disk read or generation per global second, regardless of agent count.
        boolean loaded=false;
        for(ChunkPos c:wanted){
            if(ticket.getChunkList().contains(c))continue;
            Chunk chunk=world.getChunkProvider().getLoadedChunk(c.x,c.z);
            if(chunk==null){
                if(loaded)continue;loaded=true;
                if(loadOne(world,c.x,c.z,generate))chunk=world.getChunkProvider().getLoadedChunk(c.x,c.z);
            }
            if(chunk!=null)ForgeChunkManager.forceChunk(ticket,c);
        }
    }
    static void clear(){
        for(Lease lease:leases.values())ForgeChunkManager.releaseTicket(lease.ticket());
        leases.clear();initialized=false;cursor=0;nextChunkTick=0;
    }
}
