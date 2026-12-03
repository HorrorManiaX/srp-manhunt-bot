package com.x4yi.automata.manhunt;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.storage.WorldSavedData;

/** Explicit park/resume snapshots; separate from authenticated player saves. */
public final class SurvivorRoster extends WorldSavedData {
    private static final String KEY="manhunt_ai_roster_v1";
    private NBTTagCompound parked=new NBTTagCompound(), recruited=new NBTTagCompound();
    public SurvivorRoster(){super(KEY);}
    public SurvivorRoster(String name){super(name);}
    private NBTTagCompound imported=new NBTTagCompound(), fatalities=new NBTTagCompound(), factions=new NBTTagCompound();
    private long nextHumanAdmission,nextVagrantAdmission;
    static boolean savedVagrant(NBTTagCompound n){return n!=null&&(n.getBoolean("vagrant")||n.getCompoundTag("cotesiaFaction").getBoolean("parasite"));}
    boolean vagrant(String key,NBTTagCompound n){return savedVagrant(n)||(!n.hasKey("vagrant")&&!n.hasKey("cotesiaFaction")&&factions.getCompoundTag(key).getBoolean("parasite"));}
    long nextAdmission(boolean vagrant){return vagrant?nextVagrantAdmission:nextHumanAdmission;}
    boolean admissionReady(boolean vagrant,long now){return SurvivorPopulationPolicy.factionReady(now,nextAdmission(vagrant));}
    void deferAdmission(boolean vagrant,long now){if(vagrant)nextVagrantAdmission=SurvivorPopulationPolicy.nextFactionJoin(nextVagrantAdmission,now);else nextHumanAdmission=SurvivorPopulationPolicy.nextFactionJoin(nextHumanAdmission,now);markDirty();}
    private static SurvivorRoster local(WorldServer world){
        var storage=world.getPerWorldStorage();
        SurvivorRoster roster=(SurvivorRoster)storage.getOrLoadData(SurvivorRoster.class,KEY);
        if(roster==null){roster=new SurvivorRoster();storage.setData(KEY,roster);}
        return roster;
    }
    static SurvivorRoster get(WorldServer world){
        WorldServer overworld=world.getMinecraftServer().getWorld(0);
        SurvivorRoster central=local(overworld==null?world:overworld);
        if(overworld==null||world==overworld)return central;
        String dim=Integer.toString(world.provider.getDimension());
        if(!central.imported.getBoolean(dim)){
            SurvivorRoster previous=local(world);
            if(previous!=central){
                for(String k:previous.names()){
                    NBTTagCompound old=previous.snapshot(k);
                    if(!old.hasKey("dimension"))old.setInteger("dimension",world.provider.getDimension());
                    NBTTagCompound current=central.snapshot(k);
                    if(current==null||old.getLong("checkpoint")>current.getLong("checkpoint"))central.parked.setTag(k,old);
                }
                for(String k:previous.recruited.getKeySet())if(previous.recruited(k))central.recruited.setBoolean(k,true);
            }
            central.imported.setBoolean(dim,true);central.markDirty();
        }
        return central;
    }
    static int dimension(NBTTagCompound n){return n.getInteger("dimension");}
    boolean recruited(String key){return recruited.getBoolean(key);}
    boolean died(String key){return fatalities.hasKey(key,10);}
    boolean retired(String key){
        var d=fatalities.getCompoundTag(key);
        return d.getBoolean("retired")||SurvivorPopulationPolicy.retire(d.getInteger("count"),d.getInteger("recentCount"));
    }
    java.util.Set<String> retiredNames(){
        var out=new java.util.TreeSet<String>();
        for(String k:fatalities.getKeySet())if(retired(k))out.add(k);
        return out;
    }
    NBTTagCompound death(String key){return fatalities.getCompoundTag(key).copy();}
    void recordDeath(String key,SurvivorPlayer bot,int seconds){recordDeath(key,bot,seconds,false);}
    void recordDeath(String key,SurvivorPlayer bot,int seconds,boolean escapeOffered){
        if(retired(key))return;
        var d=death(key);if(d.getBoolean("pending"))return;
        int count=Math.min(1000000,Math.max(0,d.getInteger("count"))+1);
        long now=System.currentTimeMillis();
        boolean vagrant=com.x4yi.automata.compat.ManhuntCompat.isParasite(bot);d.setBoolean("vagrant",vagrant);deferAdmission(vagrant,now);
        var recent=d.getTagList("recentDeaths",10);
        var kept=new NBTTagList();
        for(int i=0;i<recent.tagCount();i++){
            var entry=recent.getCompoundTagAt(i);long t=entry.getLong("time");
            if(t<=now&&now-t<=SurvivorPopulationPolicy.DEATH_WINDOW_MS)kept.appendTag(entry);
        }
        var entry=new NBTTagCompound();entry.setLong("time",now);kept.appendTag(entry);
        d.setTag("recentDeaths",kept);d.setInteger("recentCount",kept.tagCount());
        boolean retired=SurvivorPopulationPolicy.retire(count,kept.tagCount());
        d.setBoolean("retired",retired);
        d.setInteger("count",count);d.setLong("until",now+SurvivorPopulationPolicy.FACTION_JOIN_INTERVAL_MS);
        d.setBoolean("shortRespawn",true);d.setBoolean("hourlyRespawn",true);d.setString("name",bot.getName());
        d.setBoolean("srpEscapeOffered",escapeOffered);d.setBoolean("srpEscapeAttempted",false);d.removeTag("srpEscapeDestination");
        d.setLong("home",bot.homePosition().toLong());
        d.setBoolean("autonomous",bot.autonomousEnabled());d.setBoolean("industry",bot.industryEnabled());d.setBoolean("backfill",bot.backfillEnabled());
        BlockPos bed=bot.getBedLocation(0);if(bed!=null)d.setLong("bed",bed.toLong());else d.removeTag("bed");
        d.setLong("pos",bot.getPosition().toLong());d.setInteger("dim",bot.world.provider.getDimension());d.setBoolean("pending",!retired);
        d.setString("uuid",bot.getUniqueID().toString());
        d.setFloat("maxHp",bot.getMaxHealth());
        var faction=rememberFaction(key,bot);
        if(faction!=null)d.setTag("cotesiaFaction",faction);
        else if(factions.hasKey(key,10))d.setTag("cotesiaFaction",factions.getCompoundTag(key).copy());
        fatalities.setTag(key,d);recruited.setBoolean(key,true);if(retired)parked.removeTag(key);markDirty();
    }
    java.util.Set<String> pendingDeaths(){
        java.util.Set<String> out=new java.util.TreeSet<>();
        for(String key:fatalities.getKeySet())if(!retired(key)&&fatalities.getCompoundTag(key).getBoolean("pending"))out.add(key);
        return out;
    }
    void migrateRespawn(String key,int seconds){
        var d=fatalities.getCompoundTag(key);
        if(!d.getBoolean("pending")||d.getBoolean("hourlyRespawn"))return;
        d.setBoolean("hourlyRespawn",true);
        var recent=d.getTagList("recentDeaths",10);long last=0;
        for(int i=0;i<recent.tagCount();i++)last=Math.max(last,recent.getCompoundTagAt(i).getLong("time"));
        if(last<=0)last=System.currentTimeMillis();
        d.setLong("until",Math.max(d.getLong("until"),last+SurvivorPopulationPolicy.FACTION_JOIN_INTERVAL_MS));
        deferAdmission(vagrant(key,d),last);
        markDirty();
    }
    void markEscapeAttempt(String key,BlockPos destination){
        var d=fatalities.getCompoundTag(key);
        if(!d.getBoolean("pending"))return;
        d.setBoolean("srpEscapeAttempted",true);
        if(destination==null)d.removeTag("srpEscapeDestination");else d.setLong("srpEscapeDestination",destination.toLong());
        markDirty();
    }
    void acknowledgeRespawn(String key){if(!died(key))return;fatalities.getCompoundTag(key).setBoolean("pending",false);markDirty();}
    void markRecruited(String key){recruited.setBoolean(key,true);markDirty();}
    boolean contains(String key){return parked.hasKey(key,10);}
    boolean park(String key,SurvivorPlayer bot){
        if(retired(key)||(!contains(key)&&parked.getKeySet().size()>=32)||!bot.isEntityAlive())return false;
        NBTTagCompound n=new NBTTagCompound();
        n.setString("name",bot.getName());n.setBoolean("vagrant",com.x4yi.automata.compat.ManhuntCompat.isParasite(bot));
        n.setString("uuid",bot.getUniqueID().toString());
        n.setLong("home",bot.homePosition().toLong());
        n.setLong("position",bot.getPosition().toLong());
        n.setTag("inventory",bot.inventory.writeToNBT(new NBTTagList()));
        NBTTagCompound player=new NBTTagCompound();
        bot.writeToNBT(player); // Vanilla player data plus ForgeCaps and ForgeData.
        n.setTag("player",player);
        var faction=rememberFaction(key,bot);
        if(faction!=null)n.setTag("cotesiaFaction",faction);
        else if(factions.hasKey(key,10))n.setTag("cotesiaFaction",factions.getCompoundTag(key).copy());
        n.setInteger("dimension",bot.world.provider.getDimension());
        n.setLong("checkpoint",System.currentTimeMillis());bot.journey().save(n);bot.bosses().save(n);bot.arena().save(n);bot.schematic().save(n);bot.orders().save(n);bot.furnace().save(n);bot.revival().save(n);bot.saveCampaign(n);
        n.setFloat("health",bot.getHealth());
        bot.getFoodStats().writeNBT(n);
        n.setInteger("hotbar",bot.inventory.currentItem);
        n.setBoolean("autonomous",bot.autonomousEnabled());
        n.setBoolean("industry",bot.industryEnabled());n.setBoolean("backfill",bot.backfillEnabled());
        n.setString("goal",bot.technologyGoalId());
        if(!bot.collectGoal().isEmpty())n.setTag("collect",bot.collectGoal().writeToNBT(new NBTTagCompound()));
        parked.setTag(key,n);markDirty();return true;
    }
    private NBTTagCompound rememberFaction(String key,SurvivorPlayer bot){
        var saved=SurvivorFaction.capture(bot);
        if(saved!=null){factions.setTag(key,saved.copy());markDirty();}
        return saved;
    }
    boolean restoreFaction(String key,SurvivorPlayer bot,NBTTagCompound source,boolean legacyHuman){
        // The entity's loaded ForgeCaps are authoritative on ordinary reconnect.
        if(SurvivorFaction.assigned(bot)){rememberFaction(key,bot);return true;}
        if(SurvivorFaction.restore(bot,source.getCompoundTag("cotesiaFaction"))
            ||SurvivorFaction.restorePlayerData(bot,source.getCompoundTag("player"))
            ||SurvivorFaction.restore(bot,factions.getCompoundTag(key))
            ||SurvivorFaction.restore(bot,death(key).getCompoundTag("cotesiaFaction"))){
            rememberFaction(key,bot);return true;
        }
        if(legacyHuman&&recruited(key)&&SurvivorFaction.restoreLegacyHuman(bot)){
            rememberFaction(key,bot);return true;
        }
        return false;
    }
    NBTTagCompound snapshot(String key){return contains(key)?parked.getCompoundTag(key).copy():null;}
    void forget(String key){parked.removeTag(key);markDirty();}
    java.util.Set<String> names(){return new java.util.TreeSet<>(parked.getKeySet());}
    static java.util.UUID uuid(NBTTagCompound n){
        if(n.hasKey("uuid",8))try{return java.util.UUID.fromString(n.getString("uuid"));}catch(IllegalArgumentException ignored){}
        return java.util.UUID.nameUUIDFromBytes(("ManhuntAI:"+n.getString("name")).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    static BlockPos position(NBTTagCompound n){return BlockPos.fromLong(n.getLong("position"));}
    static BlockPos home(NBTTagCompound n){return BlockPos.fromLong(n.getLong("home"));}
    static void restore(SurvivorPlayer bot,NBTTagCompound n){
        if(n.hasKey("player",10)){
            NBTTagCompound player=n.getCompoundTag("player").copy();
            // Profile identity and world are controlled by the roster; relocation is applied by the caller.
            bot.readFromNBT(player);
            bot.getEntityData().setBoolean("ManhuntAIPlayer",true);
            bot.setGameType(net.minecraft.world.GameType.SURVIVAL);
        }else{
            bot.inventory.clear();
            bot.inventory.readFromNBT(n.getTagList("inventory",10));
        }
        bot.inventory.currentItem=Math.max(0,Math.min(8,n.getInteger("hotbar")));
        float health=n.getFloat("health");
        bot.setHealth(Float.isFinite(health)?Math.max(1,Math.min(bot.getMaxHealth(),health)):1);
        bot.getFoodStats().readNBT(n);
        bot.autonomous(n.getBoolean("autonomous"));
        bot.industry(n.getBoolean("industry"));bot.backfill(n.getBoolean("backfill"));
        String goal=n.getString("goal");
        if(!goal.isEmpty())bot.techGoal(new net.minecraft.util.ResourceLocation(goal));
        bot.journey().load(n);bot.bosses().load(n);bot.arena().load(n);bot.schematic().load(n);bot.orders().load(n);bot.furnace().load(n);bot.revival().load(n);if(n.hasKey("collect",10))bot.restoreCollect(new net.minecraft.item.ItemStack(n.getCompoundTag("collect")));bot.loadCampaign(n);bot.inventory.markDirty();
    }
    @Override public void readFromNBT(NBTTagCompound n){parked=n.getCompoundTag("parked");recruited=n.getCompoundTag("recruited");imported=n.getCompoundTag("imported");fatalities=n.getCompoundTag("fatalities");factions=n.getCompoundTag("factions");nextHumanAdmission=n.getLong("nextHumanAdmission");nextVagrantAdmission=n.getLong("nextVagrantAdmission");
        for(String k:fatalities.getKeySet()){var d=fatalities.getCompoundTag(k);var recent=d.getTagList("recentDeaths",10);for(int i=0;i<recent.tagCount();i++){long last=recent.getCompoundTagAt(i).getLong("time");if(last>0)deferAdmission(vagrant(k,d),last);}}}
    @Override public NBTTagCompound writeToNBT(NBTTagCompound n){n.setTag("parked",parked);n.setTag("recruited",recruited);n.setTag("imported",imported);n.setTag("fatalities",fatalities);n.setTag("factions",factions);n.setLong("nextHumanAdmission",nextHumanAdmission);n.setLong("nextVagrantAdmission",nextVagrantAdmission);return n;}
}
