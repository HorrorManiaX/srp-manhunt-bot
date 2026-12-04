package com.x4yi.automata.manhunt;
import java.io.File;
import java.util.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.fml.common.Loader;
import com.x4yi.automata.compat.ManhuntCompat;
import com.x4yi.automata.AutomataMod;

/** Server-side population director. Never logs in a remote account or alters the real player count. */
final class SurvivorPopulation {
    private static final String[] NAMES={"Alex","Boris","Mira","Viktor","Lena","Denis"};
    private final Set<String> suppressed=new HashSet<>();
    private final Map<String,Long> cooldown=new HashMap<>();
    private final Map<String,Long> respawnSearchRetry=new HashMap<>();
    private final Map<String,Integer> deaths=new HashMap<>();
    private Configuration config;
    private boolean enabled, siegeKit,autoRespawn,respawnsPaused,srpEscape,autoVagrants;
    private int target,failures,respawnSeconds,respawnCursor,srpRespawnSeconds;
    private long nextRespawn,nextRestore=100,nextRestartRestore;
    private final Random random=new Random();
    private long tick,nextJoin=SurvivorPopulationPolicy.joinDelay(random),nextVagrantAttempt=100;
    private BlockPos camp;
    private int pendingReinforcements;
    private long nextReinforcement;
    private String reinforcementStatus="idle";
    private int sample,candidateCursor,resumeCursor;
    private String status="initializing";
    String status(){return status+"; next_attempt_ticks="+Math.max(0,nextJoin-tick)+"; failures="+failures+"; reinforce_pending="+pendingReinforcements+"; reinforce="+reinforcementStatus;}
    String status(MinecraftServer server){WorldServer w=server.getWorld(0);if(w==null)return status();var roster=SurvivorRoster.get(w);long now=System.currentTimeMillis();return status()+"; human_cooldown_s="+Math.max(0,(roster.nextAdmission(false)-now+999)/1000)+"; vagrant_cooldown_s="+Math.max(0,(roster.nextAdmission(true)-now+999)/1000);}
    void init(){
        if(config!=null)return;
        config=new Configuration(new File(Loader.instance().getConfigDir(),"manhunt-ai.cfg"));
        config.load();
        enabled=config.getBoolean("enabled","population",true,"Automatically start clearly labelled AI survivors in loaded overworld areas.");
        target=config.getInt("target","population",4,0,6,"Desired human AI population (up to 5 when reserving a vagrant slot).");
        autoVagrants=config.getBoolean("autoVagrants","population",true,"Automatically recruit at most one vagrant AI using the native Cotesia choice.");
        siegeKit=config.getBoolean("siegeStarterKit","population",true,"One-time equipped survivor kit for already infected worlds; no repeated kit after death.");
        autoRespawn=config.getBoolean("autoRespawn","population",true,"Respawn dead AI independently of automatic recruitment.");
        respawnSeconds=config.getInt("respawnSeconds","population",15,5,300,"Seconds before an existing AI can respawn.");
        srpEscape=config.getBoolean("srpEscape","population",true,"Accept native SRP escape-on-death offers for AI.");
        srpRespawnSeconds=config.getInt("srpRespawnSeconds","population",5,5,300,"Respawn delay after SRP-caused death when escape system is enabled; short delay allows the native six-deaths-per-minute threshold.");
        respawnsPaused=config.getBoolean("respawnsPaused","population",false,"Pause existing AI respawns (set by /manhuntai pause; cleared by population on).");
        if(config.hasChanged())config.save();
    }
    boolean enabled(){init();return enabled;}
    boolean awaitingRespawn(String key){init();return autoRespawn&&!respawnsPaused&&!suppressed.contains(canonical(key));}
    int target(){init();return target;}
    int respawnSeconds(){init();return respawnSeconds;}
    boolean srpEscape(){init();return srpEscape;}
    int respawnSeconds(boolean parasite){init();return parasite&&srpEscape?srpRespawnSeconds:respawnSeconds;}
    void pauseRespawns(boolean value){init();respawnsPaused=value;config.get("population","respawnsPaused",false).set(value);config.save();}
    void configure(boolean value,int count){
        init();enabled=value;target=SurvivorPopulationPolicy.capacity(count);
        if(!value){pendingReinforcements=0;reinforcementStatus="cancelled";}
        config.get("population","enabled",true).set(enabled);
        config.get("population","target",4).set(target);config.save();
        if(value){pauseRespawns(false);suppressed.clear();nextJoin=tick+SurvivorPopulationPolicy.joinDelay(random);failures=0;}
    }
    private static String canonical(String n){return (n.regionMatches(true,0,"AI_",0,3)?n:"AI_"+n).toLowerCase(Locale.ROOT);}
    boolean reinforce(int active){
        init();
        int updated=SurvivorPopulationPolicy.queueReinforcement(active,pendingReinforcements);
        if(updated==pendingReinforcements)return false;
        if(pendingReinforcements==0){nextReinforcement=tick+20;failures=0;}
        pendingReinforcements=updated;reinforcementStatus="queued";return true;
    }
    int pendingReinforcements(){return pendingReinforcements;}
    private String freshName(MinecraftServer server,WorldServer world,SurvivorService service){
        SurvivorRoster roster=SurvivorRoster.get(world);
        for(int i=0;i<65536;i++){
            String name=SurvivorPopulationPolicy.reinforcementName(i),k=canonical(name);
            if(roster.recruited(k)||roster.died(k)||roster.contains(k)||roster.retired(k)||suppressed.contains(k)
                ||service.activeName(name)||server.getPlayerList().getPlayerByUsername(name)!=null
                ||server.getPlayerList().getPlayerByUsername("AI_"+name)!=null)continue;
            return name;
        }
        return null;
    }
    private void tickReinforcement(MinecraftServer server,WorldServer world,SurvivorService service,boolean stressed,Seats seats){
        if(tick<nextReinforcement)return;
        if(world!=null&&!SurvivorRoster.get(world).admissionReady(false,System.currentTimeMillis())){reinforcementStatus="human recruitment cooldown";nextReinforcement=tick+100;return;}
        if(stressed||world==null||service.activeCount()>=6||service.activeHumans()>=5||!seats.allow(false,service,seats.humans()>0?humanTarget():5)){
            reinforcementStatus=stressed?"waiting for server load":world==null?"waiting for overworld":"waiting for free slot";
            nextReinforcement=tick+100;return;
        }
        try{
            for(WorldServer loaded:server.worlds)if(loaded!=null)SurvivorRoster.get(loaded);
            String name=freshName(server,world,service);
            if(name==null){reinforcementStatus="no unused name";nextReinforcement=tick+6000;return;}
            BlockPos site=pickSite(world,service,true,false);
            if(site!=null&&service.autoSpawn(server,world,name,site,siegeKit)){
                if(camp==null)camp=site;
                pendingReinforcements=SurvivorPopulationPolicy.completeReinforcement(pendingReinforcements);
                reinforcementStatus="joined "+name;status=reinforcementStatus;failures=0;
                nextReinforcement=tick+72000;
                nextJoin=Math.max(nextJoin,tick+72000);
                AutomataMod.LOGGER.info("Manhunt AI reinforcement joined: {}; remaining requests: {}",name,pendingReinforcements);
                return;
            }
            reinforcementStatus="waiting for safe loaded site";
        }catch(Exception|LinkageError ex){
            reinforcementStatus="retry: "+ex.getClass().getSimpleName();
            if(failures==0)AutomataMod.LOGGER.warn("Manhunt AI reinforcement failed",ex);
        }
        nextReinforcement=tick+SurvivorPopulationPolicy.retryDelay(++failures);
    }
    void suppress(String name){suppressed.add(canonical(name));}
    void unsuppress(String name){String k=canonical(name);suppressed.remove(k);cooldown.remove(k);}
    void lost(String name,boolean death){
        String k=canonical(name);
        if(death){cooldown.remove(k);}
        else cooldown.put(k,tick+6000);
    }
    void reset(){config=null;tick=0;nextRespawn=0;nextRestore=100;nextRestartRestore=0;nextVagrantAttempt=100;respawnCursor=0;respawnSearchRetry.clear();nextJoin=SurvivorPopulationPolicy.joinDelay(random);failures=0;camp=null;pendingReinforcements=0;nextReinforcement=0;reinforcementStatus="idle";sample=0;candidateCursor=0;resumeCursor=0;suppressed.clear();cooldown.clear();deaths.clear();}
    void tick(MinecraftServer server,SurvivorService service,boolean stressed){
        tick+=20;init();
        WorldServer ow=server.getWorld(0);
        if(ow!=null)SurvivorRoster.get(ow).promoteLegacyRestartCohort(System.currentTimeMillis());
        Seats seats=returnSeats(ow,service);
        if(enabled&&!stressed&&ow!=null&&seats.hasRestart()&&tick>=nextRestartRestore&&service.activeCount()<6){
            nextRestartRestore=tick+20;
            if(restoreSaved(server,ow,service,seats,true)){status="restored restart session";failures=0;return;}
        }
        if(ow!=null&&autoRespawn&&!respawnsPaused&&tick>=nextRespawn&&service.activeCount()<6){
            nextRespawn=tick+20;
            if(respawn(server,ow,service,stressed,seats))return;
        }
        if(pendingReinforcements>0)tickReinforcement(server,ow,service,stressed,seats);
        // Saved players reconnect independently of randomized new recruit timing.
        if(enabled&&!stressed&&ow!=null&&tick>=nextRestore&&service.activeCount()<6){
            nextRestore=tick+100;
            if(restoreSaved(server,ow,service,seats,false)){status="restored saved session";failures=0;return;}
        }
        if(ow!=null&&enabled&&!stressed&&autoVagrants&&target>0&&Loader.isModLoaded("srpcotesia")&&tick>=nextVagrantAttempt&&SurvivorPopulationPolicy.factionSlot(true,service.activeHumans(),service.activeVagrants(),target)){
            nextVagrantAttempt=tick+1200;
            if(SurvivorRoster.get(ow).admissionReady(true,System.currentTimeMillis())&&seats.allow(true,service,target)){
                String name=freshName(server,ow,service);BlockPos site=pickSite(ow,service,false,true);
                try{if(name!=null&&site!=null&&service.autoSpawn(server,ow,name,site,false,true)){status="vagrant joined "+name;return;}}
                catch(Exception|LinkageError ex){AutomataMod.LOGGER.warn("Manhunt AI vagrant recruitment deferred",ex);}
            }
        }
        if(tick<nextJoin)return;
        if(ow!=null&&!SurvivorRoster.get(ow).admissionReady(false,System.currentTimeMillis())){status="human recruitment cooldown";return;}
        if(!seats.allow(false,service,target)||!SurvivorPopulationPolicy.mayJoin(enabled,stressed,service.activeHumans(),target,tick,nextJoin)){status=!enabled?"disabled":stressed?"server load":service.activeCount()>=target?"full":"waiting";return;}
        WorldServer world=server.getWorld(0);
        if(world==null){status="overworld unavailable";nextJoin=tick+200;return;}
        for(WorldServer loaded:server.worlds)if(loaded!=null)SurvivorRoster.get(loaded);
        status="no eligible candidate";
        // Exactly one new recruit attempt per pass; saved sessions use their own login timer.
        for(int attempt=0;attempt<SurvivorPopulationPolicy.creatorCount();attempt++){
            String full=SurvivorPopulationPolicy.reinforcementName(Math.floorMod(candidateCursor++,SurvivorPopulationPolicy.creatorCount())),k=canonical(full);
            if(suppressed.contains(k)||cooldown.getOrDefault(k,0L)>tick||service.activeName(full)||(server.getPlayerList().getPlayerByUsername(full)!=null||server.getPlayerList().getPlayerByUsername("AI_"+full)!=null))continue;
            try{
                SurvivorRoster roster=SurvivorRoster.get(world);
                if(roster.retired(k)||roster.recruited(k)||roster.contains(k))continue;
                if(service.parkedElsewhere(server,k)){status="parked "+full+" in another dimension";continue;}
                var death=roster.death(k);
                if(death.getBoolean("pending")){status="respawn pending for "+full;continue;}
                BlockPos site=pickSite(world,service,false,false);
                if(site==null){status="waiting for safe loaded site";break;}
                if(service.autoSpawn(server,world,full,site,siegeKit)){if(camp==null)camp=site;success();return;}status="spawn denied for "+full;
            }catch(Exception | LinkageError ex){
                cooldown.put(k,tick+6000);
                status="candidate "+full+" failed: "+ex.getClass().getSimpleName();
                AutomataMod.LOGGER.warn("Manhunt AI population candidate failed: "+full,ex);
            }
            break;
        }
        nextJoin=tick+SurvivorPopulationPolicy.retryDelay(++failures);
    }
    private int humanTarget(){return Math.max(1,Math.min(5,target));}
    private record Seats(int humanDeaths,int vagrantDeaths,int humanRestarts,int vagrantRestarts){
        int humans(){return humanDeaths+humanRestarts;}
        int vagrants(){return vagrantDeaths+vagrantRestarts;}
        boolean hasRestart(){return humanRestarts>0||vagrantRestarts>0;}
        boolean allow(boolean vagrant,SurvivorService service,int target){
            return SurvivorPopulationPolicy.unreservedSlot(vagrant,service.activeHumans(),service.activeVagrants(),target,humans(),vagrants());
        }
        int deathsAllowed(boolean vagrant,SurvivorService service,int target){
            return SurvivorPopulationPolicy.deathReturnsAfterRestart(vagrant,service.activeHumans(),service.activeVagrants(),target,humanRestarts,vagrantRestarts);
        }
    }
    private Seats returnSeats(WorldServer world,SurvivorService service){
        if(world==null)return new Seats(0,0,0,0);
        SurvivorRoster roster=SurvivorRoster.get(world);
        int humans=0,vagrants=0,humanRestarts=0,vagrantRestarts=0;
        if(autoRespawn&&!respawnsPaused)for(String k:roster.pendingDeaths()){
            if(suppressed.contains(k)||service.activeName(k)||!roster.ownsReturnSeat(k))continue;
            if(roster.pendingVagrant(k))vagrants++;else humans++;
        }
        if(enabled)for(String k:roster.names()){
            if(suppressed.contains(k)||service.activeName(k)||!roster.ownsRestartSeat(k))continue;
            if(roster.restartVagrant(k))vagrantRestarts++;else humanRestarts++;
        }
        return new Seats(Math.min(humanTarget(),humans),Math.min(1,vagrants),Math.min(Math.min(5,target),humanRestarts),Math.min(1,vagrantRestarts));
    }
    private boolean restoreSaved(MinecraftServer server,WorldServer world,SurvivorService service,Seats seats,boolean restartOnly){
        SurvivorRoster roster=SurvivorRoster.get(world);
        var keys=new ArrayList<>(roster.names());
        if(restartOnly){
            keys.removeIf(k->!roster.ownsRestartSeat(k)||suppressed.contains(k)||service.activeName(k));
            keys.sort(java.util.Comparator.comparingLong(roster::restartSeatTime).thenComparing(java.util.Comparator.naturalOrder()));
            int humans=SurvivorPopulationPolicy.availableReturnSeats(false,service.activeHumans(),service.activeVagrants(),target);
            int vagrants=SurvivorPopulationPolicy.availableReturnSeats(true,service.activeHumans(),service.activeVagrants(),target);
            var oldest=new ArrayList<String>();
            for(String k:keys){
                if(roster.restartVagrant(k)){if(vagrants>0){oldest.add(k);vagrants--;}}
                else if(humans>0){oldest.add(k);humans--;}
            }
            keys=oldest;
        }
        if(keys.isEmpty())return false;
        for(int i=0;i<keys.size();i++){
            String k=keys.get(restartOnly?i:Math.floorMod(resumeCursor++,keys.size()));
            if(roster.ownsRestartSeat(k)!=restartOnly)continue;
            if(suppressed.contains(k)||cooldown.getOrDefault(k,0L)>tick||roster.retired(k)||service.activeName(k)||roster.death(k).getBoolean("pending"))continue;
            var saved=roster.snapshot(k);
            if(saved==null)continue;
            boolean vagrant=roster.vagrant(k,saved);
            boolean slot=restartOnly?SurvivorPopulationPolicy.factionSlot(vagrant,service.activeHumans(),service.activeVagrants(),target):seats.allow(vagrant,service,target);
            if(!slot)continue;
            try{
                int dim=SurvivorRoster.dimension(saved);
                WorldServer targetWorld=net.minecraftforge.common.DimensionManager.getWorld(dim);
                if(!restartOnly&&targetWorld==null&&net.minecraftforge.common.DimensionManager.isDimensionRegistered(dim)&&(dim!=-1||server.getAllowNether())){net.minecraftforge.common.DimensionManager.initDimension(dim);targetWorld=net.minecraftforge.common.DimensionManager.getWorld(dim);}
                if(targetWorld!=null&&service.autoResume(server,targetWorld,k,null,restartOnly))return true;
                if(restartOnly)cooldown.put(k,tick+40);
            }catch(Exception|LinkageError ex){
                cooldown.put(k,tick+6000);
                AutomataMod.LOGGER.warn("Manhunt AI saved agent restore deferred: "+k,ex);
            }
            // Bound world work to one attempted restoration per pass.
            break;
        }
        return false;
    }
    private boolean respawn(MinecraftServer server,WorldServer world,SurvivorService service,boolean stressed,Seats seats){
        SurvivorRoster roster=SurvivorRoster.get(world);
        var keys=new ArrayList<>(roster.pendingDeaths());
        respawnSearchRetry.keySet().retainAll(keys);
        if(keys.isEmpty()||stressed)return false;
        var owned=new ArrayList<String>();var unowned=new ArrayList<String>();
        for(String k:keys)(roster.ownsReturnSeat(k)?owned:unowned).add(k);
        // When migrating overbooked slots, don't evict a living bot. Allocate each newly
        // open seat to the oldest claimant of that faction, even if its own retry is delayed.
        owned.sort(java.util.Comparator.comparingLong(roster::returnSeatTime).thenComparing(java.util.Comparator.naturalOrder()));
        int humans=seats.deathsAllowed(false,service,humanTarget());
        int vagrants=seats.deathsAllowed(true,service,humanTarget());
        var dueOwners=new ArrayList<String>();
        for(String k:owned){
            if(suppressed.contains(k)||service.activeName(k))continue;
            if(roster.pendingVagrant(k)){if(vagrants>0){dueOwners.add(k);vagrants--;}}
            else if(humans>0){dueOwners.add(k);humans--;}
        }
        var ownedAttempt=tryRespawns(server,world,service,roster,seats,dueOwners,true);
        if(ownedAttempt!=RespawnAttempt.NONE)return true;
        return tryRespawns(server,world,service,roster,seats,unowned,false)==RespawnAttempt.RETURNED;
    }
    private enum RespawnAttempt{NONE,RETURNED,DEFERRED}
    private RespawnAttempt tryRespawns(MinecraftServer server,WorldServer world,SurvivorService service,
                                SurvivorRoster roster,Seats seats,ArrayList<String> keys,boolean ownsSeat){
        long now=System.currentTimeMillis();
        for(int i=0;i<keys.size();i++){
            String k=keys.get(ownsSeat?i:Math.floorMod(respawnCursor++,keys.size()));
            roster.migrateRespawn(k,respawnSeconds);
            var d=roster.death(k);
            boolean vagrant=roster.vagrant(k,d);
            if(tick<respawnSearchRetry.getOrDefault(k,0L))continue;
            if(!SurvivorPopulationPolicy.factionSlot(vagrant,service.activeHumans(),service.activeVagrants(),humanTarget()))continue;
            if(!ownsSeat&&!seats.allow(vagrant,service,humanTarget()))continue;
            if(!SurvivorPopulationPolicy.mayRespawn(autoRespawn,respawnsPaused,suppressed.contains(k)||roster.retired(k),service.activeCount(),6,now,d.getLong("until"))||service.activeName(k)||roster.contains(k))continue;
            String name=d.getString("name");
            if(name.isEmpty()){
                name=k.startsWith("ai_")?k.substring(3):k;
                for(String reserved:NAMES)if(canonical(reserved).equals(k)){name=reserved;break;}
            }
            if(server.getPlayerList().getPlayerByUsername(name)!=null||
                server.getPlayerList().getPlayerByUUID(SurvivorRoster.uuid(d))!=null)continue;
            try{
                if(service.respawnDead(server,world,k,name,d,srpEscape)){
                    respawnSearchRetry.remove(k);
                    status="respawned "+name;return RespawnAttempt.RETURNED;
                }
                status="respawn waiting for safe site: "+name;
            }catch(Exception|LinkageError ex){
                status="respawn failed: "+name+" ("+ex.getClass().getSimpleName()+")";
                AutomataMod.LOGGER.warn("Manhunt AI respawn deferred: "+name,ex);
            }
            // No safe local site is not a new death or admission. Back off world scanning only.
            respawnSearchRetry.put(k,tick+40);
            // The caller must not run a second terrain probe after a failed reserved attempt.
            return RespawnAttempt.DEFERRED;
        }
        return RespawnAttempt.NONE;
    }
    void failure(Throwable ex){
        nextJoin=tick+6000;
        status="director error";if(++failures==1)AutomataMod.LOGGER.warn("Manhunt AI population director temporarily paused",ex);
    }
    private void success(){failures=0;status="joined";nextJoin=tick+72000+random.nextInt(1201);}
    private long extendedRecruitPass;
    private BlockPos pickSite(WorldServer world,SurvivorService service,boolean reinforcement,boolean vagrant){
        BlockPos origin=camp!=null?camp:service.overworldCamp(world);
        if(origin!=null)camp=origin;
        if(origin==null||reinforcement){BlockPos bro=service.broAnchor(world);if(bro!=null)origin=bro;}
        if(origin==null)origin=world.getSpawnPoint();
        // After unsuccessful searches, expand to loaded areas around actual online humans.
        if(failures>=2 && (sample/16)%2==0){
            var humans=service.safeHumanAnchors(world);
            if(!humans.isEmpty())origin=humans.get(Math.floorMod(sample/24,humans.size()));
        }
        BlockPos best=null;int bestScore=-1;
        for(int i=0;i<16;i++){
            int k=sample++ & 255;
            int radius=camp!=null&&failures<2?6+(k/16)%12:8+(k/16)*6;
            double angle=(k%16)*Math.PI/8;
            BlockPos column=origin.add(Math.round(Math.cos(angle)*radius),0,Math.round(Math.sin(angle)*radius));
            if(!world.isBlockLoaded(column))continue;
            int top=world.getHeight(column).getY();
            // A city rooftop is not necessarily the safest place. Try loaded floors below it too.
            for(int y:new int[]{origin.getY(),origin.getY()+1,origin.getY()-1,top,top-4,top-8,top-12,origin.getY()+4,origin.getY()-4}){
                BlockPos p=new BlockPos(column.getX(),y,column.getZ());
                if(y<2||y>253||!SurvivorService.standable(world,p)||service.occupied(world,p)||service.homeTooClose(world,p))continue;
                var floor=world.getBlockState(p.down());
                if(floor.getMaterial()==net.minecraft.block.material.Material.LEAVES||floor.getMaterial().isLiquid()||floor.getBlock()==net.minecraft.init.Blocks.MAGMA||floor.getBlock()==net.minecraft.init.Blocks.CACTUS)continue;
                int walkable=0;
                for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)if(SurvivorService.standable(world,p.add(x,0,z)))walkable++;
                if(walkable<(failures>=2?9:14))continue;
                int exits=SurvivorTerrain.safeExits(world,p);
                if(exits<(failures>=2?1:2))continue;
                int elevation=SurvivorTerrain.elevation(world,p);
                int cover=0;
                for(int h=2;h<=5;h++)if(world.isBlockLoaded(p.up(h))&&world.getBlockState(p.up(h)).isFullCube()){cover=12;break;}
                int score=walkable+cover+elevation*5+exits*3;
                if(score<=bestScore)continue;
                if(!world.getEntitiesWithinAABB(EntityLivingBase.class,new AxisAlignedBB(p).grow(failures>=4?12:failures>=2?16:24),e->e.isEntityAlive()&&ManhuntCompat.isHostile(e)).isEmpty())continue;
                if(!world.getEntitiesWithinAABB(net.minecraft.entity.player.EntityPlayer.class,new AxisAlignedBB(p).grow(4),e->!(e instanceof SurvivorPlayer)).isEmpty())continue;
                if(!vagrant&&!service.safeHumanAdmission(world,p))continue;
                best=p;bestScore=score;
            }
        }
        if(best==null&&!vagrant){
            // Preserve all safety checks on exact admission and resume sparse coverage next pass.
            best=service.scanLoadedAdmission(world,origin,extendedRecruitPass++,false,java.util.List.of(),true);
        }
        return best;
    }
}
