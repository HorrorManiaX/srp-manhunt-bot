package com.x4yi.automata.manhunt;
import java.util.UUID;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.storage.WorldSavedData;
/** Persistent, bounded knowledge. Stored with the world, not player chat or API services. */
public final class SurvivorMemory extends WorldSavedData {
    private static final String KEY="manhunt_ai_memory_v1";
    private NBTTagCompound agents=new NBTTagCompound(), sharedThreats=new NBTTagCompound(), structures=new NBTTagCompound();
    public SurvivorMemory() { super(KEY); }
    public SurvivorMemory(String name) { super(name); }
    static SurvivorMemory get(WorldServer world) {
        var storage=world.getPerWorldStorage();
        SurvivorMemory m=(SurvivorMemory)storage.getOrLoadData(SurvivorMemory.class,KEY);
        if(m==null){m=new SurvivorMemory();storage.setData(KEY,m);}
        return m;
    }
    private NBTTagCompound agent(UUID uuid, boolean create) {
        String key=uuid.toString();
        if(!agents.hasKey(key,10)) {
            if(!create || agents.getKeySet().size()>=128) return new NBTTagCompound();
            agents.setTag(key,new NBTTagCompound());
        }
        return agents.getCompoundTag(key);
    }
    private static String spatialKey(int dim,BlockPos p){return dim+":"+p.toLong();}
    private static void bounded(NBTTagCompound tag,int cap){
        while(tag.getKeySet().size()>cap){String oldest=null;long time=Long.MAX_VALUE;for(String k:tag.getKeySet()){long t=tag.getCompoundTag(k).getLong("tick");if(t<time){oldest=k;time=t;}}if(oldest==null)break;tag.removeTag(oldest);}
    }
    void routeFailure(UUID id,int dim,BlockPos pos,long now){
        var a=agent(id,true);var routes=a.getCompoundTag("routeMemory");String k=spatialKey(dim,pos);var n=routes.getCompoundTag(k);
        int prior=now-n.getLong("tick")>24000?0:n.getInteger("count");
        n.setInteger("count",Math.min(3,prior+1));n.setLong("tick",now);n.setLong("pos",pos.toLong());n.setInteger("dim",dim);routes.setTag(k,n);bounded(routes,192);a.setTag("routeMemory",routes);markDirty();
    }
    void routePenalties(UUID id,int dim,long now,it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap out){
        var r=agent(id,false).getCompoundTag("routeMemory");
        for(String k:r.getKeySet()){var n=r.getCompoundTag(k);long elapsed=now-n.getLong("tick");if(n.getInteger("dim")!=dim||elapsed<0||elapsed>24000)continue;
            BlockPos p=BlockPos.fromLong(n.getLong("pos"));long packed=com.x4yi.automata.navigation.PackedPos.pack(p.getX(),p.getY(),p.getZ());
            float penalty=Math.max(0,n.getInteger("count")*55-(elapsed/1200)*8);if(penalty>0)out.put(packed,Math.max(out.get(packed),penalty));
        }
    }
    private static BlockPos region(BlockPos p){return new BlockPos(Math.floorDiv(p.getX(),8)*8,Math.floorDiv(p.getY(),4)*4,Math.floorDiv(p.getZ(),8)*8);}
    void visitRegion(UUID id,int dim,BlockPos p,long now,boolean failed){
        var a=agent(id,true);var r=a.getCompoundTag("areas");String k=spatialKey(dim,region(p));var n=r.getCompoundTag(k);
        n.setLong("tick",now);n.setInteger("count",Math.min(8,(now-n.getLong("previous")>12000?0:n.getInteger("count"))+(failed?3:1)));n.setLong("previous",now);
        r.setTag(k,n);bounded(r,192);a.setTag("areas",r);markDirty();
    }
    int areaPenalty(UUID id,int dim,BlockPos p,long now){
        var n=agent(id,false).getCompoundTag("areas").getCompoundTag(spatialKey(dim,region(p)));long elapsed=now-n.getLong("tick");
        return elapsed<0||elapsed>24000?0:Math.max(0,n.getInteger("count")*12-(int)(elapsed/1200)*3);
    }
    void protectStructure(int dim,BlockPos p,long now){
        var n=new NBTTagCompound();n.setLong("tick",now);structures.setTag(spatialKey(dim,p),n);bounded(structures,8192);markDirty();
    }
    boolean protectedStructure(int dim,BlockPos p){return structures.hasKey(spatialKey(dim,p),10);}
    void forgetStructure(int dim,BlockPos p){String k=spatialKey(dim,p);if(structures.hasKey(k)){structures.removeTag(k);markDirty();}}
    void note(UUID id,String type,BlockPos pos,long tick) {
        if(!type.equals("wood")&&!type.equals("stone")&&!type.equals("danger")&&!type.equals("bench")) return;
        NBTTagCompound a=agent(id,true), entry=new NBTTagCompound();
        entry.setLong("pos",pos.toLong());entry.setLong("tick",tick);
        a.setTag(type,entry);markDirty();
    }
    BlockPos recall(UUID id,String type,long now,long ttl) {
        NBTTagCompound a=agent(id,false);
        if(!a.hasKey(type,10))return null;
        NBTTagCompound e=a.getCompoundTag(type);
        long elapsed=now-e.getLong("tick");
        return elapsed>=0 && elapsed<=ttl ? BlockPos.fromLong(e.getLong("pos")):null;
    }
    void count(UUID id,String kind) {
        if(!java.util.Set.of("mined","crafted","encounters","explored","placed","kills","deaths","loot","active_seconds").contains(kind))return;
        NBTTagCompound a=agent(id,true);a.setInteger(kind,Math.min(1000000,a.getInteger(kind)+1));markDirty();
    }
    void rememberSrpDamage(UUID id,String kind,float damage,BlockPos pos,long tick,boolean fatal){
        if(kind==null||kind.isEmpty()||!kind.matches("[a-z0-9_]{1,80}")||!Float.isFinite(damage))return;
        NBTTagCompound a=agent(id,true), stats=a.getCompoundTag("srpCombat");
        if(!stats.hasKey(kind,10)&&stats.getKeySet().size()>=128)return;
        NBTTagCompound e=stats.getCompoundTag(kind);
        e.setFloat("peak",Math.max(e.getFloat("peak"),Math.max(0,Math.min(10000,damage))));
        e.setInteger("hits",Math.min(100000,e.getInteger("hits")+1));
        if(fatal)e.setInteger("fatal",Math.min(10000,e.getInteger("fatal")+1));
        e.setLong("tick",tick);stats.setTag(kind,e);a.setTag("srpCombat",stats);
        if(fatal){
            NBTTagCompound danger=a.getCompoundTag("srpFatalSite");danger.setLong("pos",pos.toLong());danger.setLong("tick",tick);a.setTag("srpFatalSite",danger);
        }
        if(sharedThreats.hasKey(kind,10)||sharedThreats.getKeySet().size()<128){
            var common=sharedThreats.getCompoundTag(kind);
            common.setFloat("peak",Math.max(common.getFloat("peak"),Math.max(0,Math.min(10000,damage))));
            if(fatal)common.setInteger("fatal",Math.min(10000,common.getInteger("fatal")+1));
            common.setLong("tick",tick);sharedThreats.setTag(kind,common);
        }
        markDirty();
    }
    double sharedSrpDamage(String kind){
        var s=sharedThreats.getCompoundTag(kind);
        return s.getInteger("fatal")>0?s.getFloat("peak"):s.getFloat("peak")*.8;
    }
    double srpObservedDamage(UUID id,String kind){
        return agent(id,false).getCompoundTag("srpCombat").getCompoundTag(kind).getFloat("peak");
    }
    BlockPos srpFatalSite(UUID id,long tick){
        var a=agent(id,false);if(!a.hasKey("srpFatalSite",10))return null;
        var n=a.getCompoundTag("srpFatalSite");long elapsed=tick-n.getLong("tick");
        return elapsed>=0&&elapsed<12000?BlockPos.fromLong(n.getLong("pos")):null;
    }
    SurvivorSelfDiagnosis.Counters counters(UUID id){
        var a=agent(id,false);
        return new SurvivorSelfDiagnosis.Counters(a.getInteger("mined"),a.getInteger("crafted"),a.getInteger("placed"),a.getInteger("explored"),a.getInteger("loot"),a.getInteger("deaths"));
    }
    String diagnostic(UUID id){return agent(id,false).getString("lastDiagnostic");}
    boolean diagnosticDue(UUID id,String code,long now){
        var a=agent(id,false);
        long prev=a.getLong("diagnosticTick");
        return !a.hasKey("diagnosticTick")||now<prev||now-prev>=12000||!code.equals(a.getString("diagnosticCode"))&&now-prev>=2400;
    }
    void diagnostic(UUID id,String code,String report,long now){
        var a=agent(id,true);a.setString("lastDiagnostic",report);a.setString("diagnosticCode",code);a.setLong("diagnosticTick",now);markDirty();
    }
    String progress(UUID id){
        NBTTagCompound a=agent(id,false);
        return "mined="+a.getInteger("mined")+" crafted="+a.getInteger("crafted")+" explored="+a.getInteger("explored")+" placed="+a.getInteger("placed")+" kills="+a.getInteger("kills")+" deaths="+a.getInteger("deaths")+" loot_pickups="+a.getInteger("loot")+" tracked_minutes="+(a.getInteger("active_seconds")/60);
    }
    // Faction-scoped social memory. No raw chat or coordinates are persisted.
    void rememberConversation(UUID bot,UUID other,SurvivorChatPolicy.Side side,SurvivorChatPolicy.Topic topic){
        NBTTagCompound a=agent(bot,true), social=a.getCompoundTag("social");
        String k=other.toString();
        if(!social.hasKey(k,10)&&social.getKeySet().size()>=32)return;
        NBTTagCompound entry=social.getCompoundTag(k);
        if(!side.name().equals(entry.getString("side")))entry=new NBTTagCompound();
        entry.setString("side",side.name());entry.setString("topic",topic.name());
        entry.setInteger("turns",Math.min(10000,Math.max(0,entry.getInteger("turns"))+1));
        social.setTag(k,entry);a.setTag("social",social);markDirty();
    }
    String recallConversation(UUID bot,UUID other,SurvivorChatPolicy.Side side){
        NBTTagCompound entry=agent(bot,false).getCompoundTag("social").getCompoundTag(other.toString());
        if(!side.name().equals(entry.getString("side")))return "";
        int turns=entry.getInteger("turns");if(turns<=0)return "";
        String topic=entry.getString("topic");
        try{SurvivorChatPolicy.Topic.valueOf(topic);}catch(IllegalArgumentException ex){return "";}
        return "Ранее уже общались; число реплик: "+turns+"; последняя тема: "+topic+".";
    }
    record Mission(String kind,String item,int count,int priority,String issuer,String request,String result){}
    static SurvivorMemory missions(SurvivorPlayer bot){return get(bot.getServer().getWorld(0));}
    Mission mission(UUID id){
        var n=agent(id,false).getCompoundTag("adminMission");
        return new Mission(n.getString("kind"),n.getString("item"),n.getInteger("count"),n.getInteger("priority"),n.getString("issuer"),n.getString("request"),n.getString("result"));
    }
    void mission(UUID id,Mission v){
        var a=agent(id,true);var n=new NBTTagCompound();n.setString("kind",v.kind());n.setString("item",v.item());n.setInteger("count",v.count());n.setInteger("priority",v.priority());n.setString("issuer",v.issuer());n.setString("request",v.request());n.setString("result",v.result());a.setTag("adminMission",n);markDirty();
    }
    void missionResult(UUID id,String result){
        Mission v=mission(id);if(v.kind().isEmpty()||v.result().equals(result))return;
        mission(id,new Mission(v.kind(),v.item(),v.count(),v.priority(),v.issuer(),v.request(),result));
    }
    void clearMission(UUID id){agent(id,false).removeTag("adminMission");markDirty();}
    record StrategicPlan(String goal,int phase,long tick){}
    void storePlan(UUID id,String goal,int phase,long now){
        var a=agent(id,true);var plan=new NBTTagCompound();plan.setString("goal",goal);plan.setInteger("phase",phase);plan.setLong("tick",now);a.setTag("strategicPlan",plan);markDirty();
    }
    StrategicPlan strategicPlan(UUID id){var plan=agent(id,false).getCompoundTag("strategicPlan");return new StrategicPlan(plan.getString("goal"),plan.getInteger("phase"),plan.getLong("tick"));}
    void clearPlan(UUID id){var a=agent(id,false);if(a.hasKey("strategicPlan")){a.removeTag("strategicPlan");markDirty();}}
    void rememberNeural(UUID id,String goal,boolean accepted){
        NBTTagCompound a=agent(id,true);
        a.setString("neuralGoal",goal);a.setBoolean("neuralAccepted",accepted);
        markDirty();
    }
    void neuralOutcome(UUID id,String goal,boolean success){
        if(!goal.matches("[A-Z_]{1,32}"))return;
        var a=agent(id,true);var stats=a.getCompoundTag("neuralStats");var g=stats.getCompoundTag(goal);
        String field=success?"success":"failure";g.setInteger(field,Math.min(10000,g.getInteger(field)+1));
        stats.setTag(goal,g);a.setTag("neuralStats",stats);markDirty();
    }
    String neuralHistory(UUID id){
        NBTTagCompound a=agent(id,false);
        String goal=a.getString("neuralGoal");
        if(!goal.matches("[A-Z_]{1,32}"))return "none";
        var stats=a.getCompoundTag("neuralStats");StringBuilder result=new StringBuilder(goal);
        for(String key:new java.util.TreeSet<>(stats.getKeySet())){
            if(!key.matches("[A-Z_]{1,32}")||result.length()>700)continue;
            var g=stats.getCompoundTag(key);result.append(" ").append(key).append(":success=").append(g.getInteger("success")).append(",failure=").append(g.getInteger("failure"));
        }
        return result.toString();
    }
    @Override public void readFromNBT(NBTTagCompound nbt) {agents=nbt.getCompoundTag("agents");sharedThreats=nbt.getCompoundTag("sharedThreats");structures=nbt.getCompoundTag("structures");}
    @Override public NBTTagCompound writeToNBT(NBTTagCompound nbt) {nbt.setTag("agents",agents);nbt.setTag("sharedThreats",sharedThreats);nbt.setTag("structures",structures);return nbt;}
}
