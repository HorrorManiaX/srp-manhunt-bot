/*
 * Adapted from Automatone 0.8.0 ExploreProcess (LGPL-3.0-or-later).
 * Original Baritone contributors. Server visits instead of client world cache.
 */
package com.x4yi.automata.manhunt;
import static com.x4yi.automata.manhunt.SurvivorChunkExplorePolicy.Chunk;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;
import com.google.gson.*;

final class SurvivorExploreProcess {
    private final SurvivorPlayer bot;
    private BlockPos center,waypoint;
    private List<Chunk> area=List.of();
    private final Set<Chunk> visited=new HashSet<>(),filter=new HashSet<>();
    private final Map<Chunk,Integer> delayed=new HashMap<>();
    private boolean invert;
    private int radius,next,expires;
    private Chunk target;
    SurvivorExploreProcess(SurvivorPlayer bot){this.bot=bot;}
    void clear(){center=null;area=List.of();visited.clear();filter.clear();delayed.clear();target=null;waypoint=null;next=0;}
    private static Set<Chunk> readFilter(String name)throws IOException{
        if(!name.matches("[A-Za-z0-9_-]{1,64}\\.json"))throw new IOException("Invalid filter name");
        File dir=new File(net.minecraftforge.fml.common.Loader.instance().getConfigDir(),"manhunt-ai/explore"),f=new File(dir,name);
        if(!f.getCanonicalFile().getParentFile().equals(dir.getCanonicalFile())||!f.isFile()||f.length()>262144)throw new IOException("Filter unavailable or too large");
        Set<Chunk> result=new HashSet<>();
        try(Reader r=Files.newBufferedReader(f.toPath(),StandardCharsets.UTF_8)){
            JsonArray a=new JsonParser().parse(r).getAsJsonArray();
            if(a.size()>8192)throw new IOException("Too many filter positions");
            for(JsonElement e:a){
                JsonObject obj=e.getAsJsonObject();
                int x=obj.get("x").getAsInt(),z=obj.get("z").getAsInt();
                if(Math.abs((long)x)>1874999||Math.abs((long)z)>1874999)throw new IOException("Chunk outside border");
                result.add(new Chunk(x,z));
            }
        }catch(RuntimeException ex){throw new IOException("Invalid chunk filter",ex);}
        return result;
    }
    void start(BlockPos center,int radius,String file,boolean invert)throws IOException{
        Set<Chunk> selected=file==null?Set.of():readFilter(file);
        if(file==null&&invert)throw new IOException("Invert requires filter");
        start(center,radius,selected,invert);
    }
    private void start(BlockPos p,int radius,Set<Chunk> selected,boolean invert){
        var a=SurvivorChunkExplorePolicy.area(p.getX()>>4,p.getZ()>>4,radius);
        clear();center=p.toImmutable();this.radius=radius;this.invert=invert;area=a;filter.addAll(selected);
    }
    boolean complete(){return center!=null&&SurvivorChunkExplorePolicy.remaining(area,visited,filter,invert)==0;}
    String status(){return "explore remaining="+SurvivorChunkExplorePolicy.remaining(area,visited,filter,invert)+(target==null?"":" target="+target.x()+","+target.z());}
    private static Chunk chunk(BlockPos p){return new Chunk(p.getX()>>4,p.getZ()>>4);}
    private boolean safe(BlockPos p){return bot.world.isBlockLoaded(p)&&bot.world.getWorldBorder().contains(p)&&SurvivorTerrain.stand(bot.world,p)&&SurvivorTerrain.safeExits(bot.world,p)>0;}
    private BlockPos stance(int x,int z,int y){
        for(int dy:new int[]{0,1,-1,2,-2,4,-4,8,-8,12,-12,20,-20,32,-32}){
            BlockPos p=new BlockPos(x,y+dy,z);if(safe(p))return p;
        }
        return null;
    }
    private BlockPos selectWaypoint(Chunk c){
        BlockPos here=bot.getPosition();
        int x=c.x()*16+8,z=c.z()*16+8;
        double angle=Math.atan2(z-here.getZ(),x-here.getX());
        double original=Math.hypot(x-here.getX(),z-here.getZ());
        if(original<38){
            for(int dx:new int[]{0,-4,4,-6,6})for(int dz:new int[]{0,-4,4,-6,6}){
                BlockPos p=stance(x+dx,z+dz,here.getY());if(p!=null)return p;
            }
        }
        BlockPos best=null;double score=original-2;
        long end=System.nanoTime()+600_000L;
        for(double turn:new double[]{0,.35,-.35,.7,-.7,1.1,-1.1})for(int dist:new int[]{24,16,8}){
            if(System.nanoTime()>=end)return best;
            BlockPos p=stance(here.getX()+(int)Math.round(Math.cos(angle+turn)*dist),here.getZ()+(int)Math.round(Math.sin(angle+turn)*dist),here.getY());
            if(p==null)continue;
            double d=Math.hypot(x-p.getX(),z-p.getZ());if(d<score){best=p;score=d;}
        }
        return best;
    }
    void failed(BlockPos p,int age){
        if(target!=null&&p!=null&&p.equals(waypoint)){delayed.put(target,age+400);target=null;waypoint=null;next=0;}
    }
    BlockPos plan(int age){
        if(center==null)return null;
        Chunk here=chunk(bot.getPosition());
        if(area.contains(here)&&SurvivorChunkExplorePolicy.included(here,filter,invert))visited.add(here);
        if(complete()){target=null;waypoint=null;return null;}
        if(target!=null&&visited.contains(target)){target=null;waypoint=null;next=0;}
        if(waypoint!=null){
            if(age>=expires){failed(waypoint,age);}
            else if(bot.getDistanceSqToCenter(waypoint)>3)return waypoint;
            else {waypoint=null;next=0;}
        }
        if(age<next)return null;next=age+20;
        delayed.entrySet().removeIf(e->e.getValue()<=age);
        if(target==null)target=SurvivorChunkExplorePolicy.choose(area,visited,filter,invert,delayed.keySet(),here.x(),here.z());
        if(target==null)return null;
        waypoint=selectWaypoint(target);
        if(waypoint==null){delayed.put(target,age+160);target=null;return null;}
        expires=age+400;return waypoint;
    }
    private static int[] encode(Set<Chunk> s){
        int[] a=new int[s.size()*2];int i=0;for(Chunk c:s){a[i++]=c.x();a[i++]=c.z();}return a;
    }
    private static Set<Chunk> decode(int[] a,int max){
        if(a.length>2*max||a.length%2!=0)throw new IllegalArgumentException("chunk list");
        Set<Chunk> s=new HashSet<>();
        for(int i=0;i<a.length;i+=2)s.add(new Chunk(a[i],a[i+1]));return s;
    }
    void save(NBTTagCompound n){
        if(center==null)return;n.setInteger("exploreRadius",radius);n.setBoolean("exploreInvert",invert);
        n.setIntArray("exploreVisited",encode(visited));n.setIntArray("exploreFilter",encode(filter));
    }
    boolean load(BlockPos p,NBTTagCompound n){
        try{
            start(p,n.getInteger("exploreRadius"),decode(n.getIntArray("exploreFilter"),8192),n.getBoolean("exploreInvert"));
            visited.addAll(decode(n.getIntArray("exploreVisited"),545));visited.retainAll(area);return true;
        }catch(RuntimeException e){clear();return false;}
    }
}
