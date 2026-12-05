package com.x4yi.automata.manhunt;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
/** Shared blueprint; each agent verifies loaded terrain and remembers failed waypoints.
 * Atlas graph searches never access Minecraft world objects off-thread. */
final class SurvivorCityNavigator {
    private static volatile SurvivorCityAtlas ATLAS=load();
    private static volatile boolean importStarted;
    private static synchronized void startImport(){
        if(importStarted||ATLAS==null)return;importStarted=true;
        try{SEARCH.execute(()->{
            try{
                var root=java.nio.file.Paths.get("mods","OpenTerrainGenerator","worlds","VanillaVistas_SRPManhunt","WorldObjects","BiomeObjects","Cities","megacity");
                var added=SurvivorCityImport.expand(root);if(!added.isEmpty()){
                    ATLAS=ATLAS.withRoads(added);
                    com.x4yi.automata.AutomataMod.LOGGER.info("ManhuntAI expanded installed OTG city atlas: {} road nodes",ATLAS.roadCount());
                }
            }catch(Exception e){com.x4yi.automata.AutomataMod.LOGGER.warn("ManhuntAI optional OTG junction import failed; using bundled atlas",e);}
        });}catch(RejectedExecutionException ignored){importStarted=false;}
    }
    private static final Map<World,Alignment> ALIGNMENTS=new WeakHashMap<>();
    private static final ExecutorService SEARCH=new ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,new ArrayBlockingQueue<>(8),r->{Thread t=new Thread(r,"ManhuntAI-city-atlas");t.setDaemon(true);return t;},new ThreadPoolExecutor.AbortPolicy());
    private static SurvivorCityAtlas load(){
        try{return SurvivorCityAtlas.read(SurvivorCityNavigator.class.getResourceAsStream("/assets/automata/manhunt/city-atlas.tsv"));}
        catch(Exception e){com.x4yi.automata.AutomataMod.LOGGER.warn("ManhuntAI city atlas unavailable",e);return null;}
    }
    private record Alignment(int x,int z,int y){}
    private static final class Sample{
        final int x,z;final boolean road;
        Sample(int x,int z,boolean road){this.x=x;this.z=z;this.road=road;}
    }
    private static final Map<World,Long> NEXT_ALIGN=new WeakHashMap<>();
    private static boolean road(World w,BlockPos p){
        return w.isBlockLoaded(p)&&w.isBlockLoaded(p.up())&&w.isBlockLoaded(p.down())&&w.getBlockState(p.down()).getBlock()==Blocks.CONCRETE&&w.isAirBlock(p)&&w.isAirBlock(p.up());
    }
    private static Alignment alignment(World w,BlockPos here){
        if(ATLAS==null||!SurvivorCityTerrain.active(w))return null;
        startImport();
        Alignment old=ALIGNMENTS.get(w);if(old!=null)return old;
        long tick=w.getTotalWorldTime();if(tick<NEXT_ALIGN.getOrDefault(w,Long.MIN_VALUE))return null;NEXT_ALIGN.put(w,tick+200);
        // OTG fixed height 47 + street floor 16 + standing height 1 = 64.
        // Match loaded road/non-road tiles against the published blueprint; never
        // assume that the CityGrid anchor equals the vanilla spawn.
        int cx=(here.getX()>>4)<<4,cz=(here.getZ()>>4)<<4;
        List<Sample> samples=new ArrayList<>();
        for(int dx=-48;dx<=48;dx+=16)for(int dz=-48;dz<=48;dz+=16){
            BlockPos p=new BlockPos(cx+dx,64,cz+dz);
            if(!w.isBlockLoaded(p)||!w.isBlockLoaded(p.down()))continue;
            boolean r=road(w,p)||road(w,p.add(3,0,3))||road(w,p.add(-3,0,-3));
            if(r||w.isAirBlock(p)&&w.isAirBlock(p.up())&&w.getBlockState(p.down()).isFullCube())samples.add(new Sample(p.getX(),p.getZ(),r));
        }
        int positives=0;for(Sample s:samples)if(s.road)positives++;
        if(positives<5||samples.size()<10)return null;
        Alignment best=null;int score=Integer.MIN_VALUE,second=Integer.MIN_VALUE;
        for(int x=-64;x<=64;x+=16)for(int z=-64;z<=64;z+=16){
            int n=0,matched=0;
            for(Sample s:samples){
                boolean expected=ATLAS.roadNear(new SurvivorCityAtlas.Point(s.x-x,s.z-z),1);
                if(expected==s.road)n+=s.road?3:1;else n-=s.road?3:1;
                if(expected&&s.road)matched++;
            }
            if(matched<5)continue;
            if(n>score){second=score;score=n;best=new Alignment(x,z,64);}else second=Math.max(second,n);
        }
        if(best!=null&&score>=positives*2&&score-second>=4){
            ALIGNMENTS.put(w,best);com.x4yi.automata.AutomataMod.LOGGER.info("ManhuntAI city atlas calibrated offset {},{} samples {}",best.x,best.z,samples.size());return best;
        }
        return null;
    }
    private final SurvivorPlayer bot;
    private final Map<SurvivorCityAtlas.Point,Integer> blocked=new LinkedHashMap<>();
    private final Map<SurvivorCityAtlas.Point,Integer> visited=new LinkedHashMap<>();
    private CompletableFuture<List<SurvivorCityAtlas.Point>> pending;
    private List<SurvivorCityAtlas.Point> route=List.of();
    private int index,nextPlan;
    private BlockPos issued;
    private SurvivorCityAtlas.Point issuedNode;
    SurvivorCityNavigator(SurvivorPlayer bot){this.bot=bot;}
    void failed(BlockPos p,int age){
        if(p==null||!p.equals(issued)||issuedNode==null)return;
        blocked.put(issuedNode,age+2400);while(blocked.size()>128)blocked.remove(blocked.keySet().iterator().next());
        issued=null;issuedNode=null;route=List.of();index=0;nextPlan=age+20;
    }
    void arrived(BlockPos p,int age){
        if(p==null||!p.equals(issued))return;
        if(issuedNode!=null){visited.put(issuedNode,age+12000);while(visited.size()>256)visited.remove(visited.keySet().iterator().next());}
        issued=null;issuedNode=null;index++;
    }
    BlockPos next(int age,boolean wood){
        if(ATLAS==null)return null;
        World w=bot.world;BlockPos here=bot.getPosition();Alignment a=alignment(w,here);if(a==null)return null;
        blocked.entrySet().removeIf(e->e.getValue()<=age);visited.entrySet().removeIf(e->e.getValue()<=age);
        if(issued!=null&&bot.getDistanceSqToCenter(issued)>4&&w.isBlockLoaded(issued))return issued;
        if(pending!=null){if(!pending.isDone())return null;try{route=pending.getNow(List.of());}catch(RuntimeException e){route=List.of();}pending=null;index=0;}
        while(index<route.size()){
            var q=route.get(index);BlockPos p=new BlockPos(q.x()+a.x,a.y,q.z()+a.z);
            if(here.distanceSq(p)<9){index++;continue;}
            if(Math.hypot(p.getX()-here.getX(),p.getZ()-here.getZ())>=44){route=List.of();break;}
            BlockPos best=null;double cost=Double.MAX_VALUE;
            for(int[] off:new int[][]{{0,0},{3,0},{-3,0},{0,3},{0,-3},{5,5},{-5,-5}}){
                BlockPos candidate=p.add(off[0],0,off[1]);
                if(!road(w,candidate)||!SurvivorTerrain.stand(w,candidate))continue;
                double d=here.distanceSq(candidate);if(d<cost){best=candidate;cost=d;}
            }
            if(best!=null){issued=best;issuedNode=q;SurvivorTrace.event(bot,"city_atlas_waypoint","target="+best+" remaining="+(route.size()-index));return best;}
            blocked.put(q,age+1200);route=List.of();index=0;break;
        }
        if(age<nextPlan)return null;nextPlan=age+80;
        final var origin=new SurvivorCityAtlas.Point(here.getX()-a.x,here.getZ()-a.z);
        final var excluded=Set.copyOf(blocked.keySet());final var seen=Set.copyOf(visited.keySet());final SurvivorCityAtlas map=ATLAS;
        try{pending=CompletableFuture.supplyAsync(()->{
            var start=map.nearest(origin,48,excluded);if(start==null)return List.of();
            List<SurvivorCityAtlas.Site> sites=new ArrayList<>(wood?map.parks():map.buildings());
            sites.sort(Comparator.comparingInt(s->s.point().distance(origin)));
            int tried=0;
            for(var s:sites){
                if(s.point().distance(origin)<40)continue;
                var end=map.nearest(s.point(),64,excluded);if(end==null||seen.contains(end)||end.equals(start))continue;
                var path=map.route(start,end,excluded);if(path.size()>1)return path;
                if(++tried>=16)break;
            }
            return List.of();
        },SEARCH);}catch(RejectedExecutionException ignored){}
        return null;
    }
}
