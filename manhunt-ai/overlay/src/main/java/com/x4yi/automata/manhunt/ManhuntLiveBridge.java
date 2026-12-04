package com.x4yi.automata.manhunt;

import com.google.gson.*;
import com.x4yi.automata.AutomataMod;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.command.*;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.*;
import net.minecraft.util.text.*;
import net.minecraft.world.*;
import net.minecraft.world.storage.WorldSavedData;

/** Authenticated outbound persistent connection; no socket or network wait on the tick thread. */
public final class ManhuntLiveBridge {
    private static final String BOOT=UUID.randomUUID().toString();
    private static final Map<String,JsonObject> pending=new LinkedHashMap<>();
    private static final Map<String,JsonObject> replies=new LinkedHashMap<>();
    private static final ExecutorService io=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"Manhunt-live-bridge");t.setDaemon(true);return t;});
    private static volatile WebSocket socket;
    private static volatile boolean connecting,configured,stopping;
    private static final java.util.concurrent.atomic.AtomicBoolean stopSent=new java.util.concurrent.atomic.AtomicBoolean();
    private static volatile long nextConnect;
    private static volatile MinecraftServer owner;
    private static String url="",token="";
    private static boolean fileMode;
    private static final Path mailbox=Path.of("config","manhunt-live");
    private static final java.util.concurrent.atomic.AtomicBoolean scanning=new java.util.concurrent.atomic.AtomicBoolean();
    private static void writeAtomic(Path target,String raw)throws java.io.IOException{
        Files.createDirectories(target.getParent());
        Path temp=Files.createTempFile(target.getParent(),".bridge-",".tmp");
        try{Files.writeString(temp,raw);try{Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
        catch(AtomicMoveNotSupportedException ex){Files.move(temp,target,StandardCopyOption.REPLACE_EXISTING);}}
        finally{Files.deleteIfExists(temp);}
    }
    private static void fileSend(JsonObject j){
        String kind=str(j,"kind"),id=str(j,"id");
        try{
            if(kind.equals("snapshot"))writeAtomic(mailbox.resolve("snapshot.json"),j.toString());
            else if(kind.equals("event")){
                // A scan can persist this event before its originally queued write runs.
                // All writes share one IO thread; never recreate a file after acknowledgment by SFTP.
                synchronized(pending){if(pending.get(id)!=j)return;}
                // Retry the same event at the same mailbox path, never a new file.
                long emitted=j.has("emitted_at")?j.get("emitted_at").getAsLong():0L;
                String filename=String.format(Locale.ROOT,"%019d-%s.json",emitted,id.replace(':','-'));
                writeAtomic(mailbox.resolve("events").resolve(filename),j.toString());
                synchronized(pending){pending.remove(id);}
            }else if(kind.equals("reply")&&id.matches("[A-Za-z0-9_-]{1,80}"))
                writeAtomic(mailbox.resolve("replies").resolve(id+".json"),j.toString());
        }catch(Exception e){AutomataMod.LOGGER.warn("Manhunt mailbox write failed: "+e.getClass().getSimpleName());}
    }
    private static void scanMailbox(){
        if(!scanning.compareAndSet(false,true))return;
        io.execute(()->{
            try{
                Path dir=mailbox.resolve("commands");Files.createDirectories(dir);
                Files.createDirectories(mailbox.resolve("events"));Files.createDirectories(mailbox.resolve("replies"));
                try(var paths=Files.list(dir)){
                    for(Path path:paths.filter(p->p.getFileName().toString().matches("[A-Za-z0-9_-]{1,80}\\.json")).limit(32).toList()){
                        try{
                            if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.size(path)>65536){Files.deleteIfExists(path);continue;}
                            JsonObject j=new JsonParser().parse(Files.readString(path)).getAsJsonObject();
                            String id=str(j,"id");
                            if(!path.getFileName().toString().equals(id+".json")||!BOOT.equals(str(j,"boot"))||!j.has("expires")||j.get("expires").getAsLong()<System.currentTimeMillis()){Files.deleteIfExists(path);continue;}
                            // Claim by removing the input before execution. An ambiguous timeout is never automatically replayed.
                            Files.delete(path);receive(j);
                        }catch(Exception e){Files.deleteIfExists(path);AutomataMod.LOGGER.warn("Manhunt mailbox command rejected: "+e.getClass().getSimpleName());}
                    }
                }
                // Retry only outgoing events that could not be persisted previously.
                List<JsonObject> retry; synchronized(pending){retry=new ArrayList<>(pending.values());}
                for(JsonObject j:retry)fileSend(j);
            }catch(Exception e){AutomataMod.LOGGER.warn("Manhunt mailbox scan failed: "+e.getClass().getSimpleName());}
            finally{scanning.set(false);}
        });
    }
    private static int ticks;
    private static String previous="";
    private static volatile long sequence;
    private static volatile String archiveWorld="";
    private static volatile JsonArray archivePlayers=new JsonArray();
    private static volatile boolean ready;
    private static boolean startAnnounced;
    private ManhuntLiveBridge(){}
    public static final class Identity extends WorldSavedData {
        private String id=UUID.randomUUID().toString();
        public Identity(){super("manhunt_live_world_id");}
        public Identity(String name){super(name);}
        public void readFromNBT(NBTTagCompound n){if(n.hasKey("id"))id=n.getString("id");}
        public NBTTagCompound writeToNBT(NBTTagCompound n){n.setString("id",id);return n;}
    }
    private static Identity identity(WorldServer w){
        var storage=w.getPerWorldStorage();var id=(Identity)storage.getOrLoadData(Identity.class,"manhunt_live_world_id");
        if(id==null){id=new Identity();storage.setData("manhunt_live_world_id",id);id.markDirty();storage.saveAllData();}
        return id;
    }
    private static void config(){
        if(configured)return;configured=true;
        Properties p=new Properties();
        try{Path path=Path.of("config","manhunt-live-bridge.properties");if(Files.exists(path))try(var in=Files.newInputStream(path)){p.load(in);}}catch(Exception e){AutomataMod.LOGGER.warn("Live bridge config unreadable",e);}
        url=System.getenv().getOrDefault("MANHUNT_BRIDGE_URL",p.getProperty("url","")).trim();
        token=System.getenv().getOrDefault("MANHUNT_BRIDGE_TOKEN",p.getProperty("token","")).trim();
        if(url.contains("YOUR-BOT-HOST")||token.startsWith("REPLACE_WITH_")){url="";token="";}
        if(!url.isEmpty()&&(!url.startsWith("wss://")&&!url.startsWith("ws://127.0.0.1:")&&!url.startsWith("ws://localhost:")||token.length()<32)){
            AutomataMod.LOGGER.error("Live bridge requires wss:// (or loopback ws://) and token >=32 chars");url="";
        }
        fileMode=url.isEmpty();
        if(fileMode)AutomataMod.LOGGER.info("Manhunt live bridge: automatic SFTP mailbox (no RCON or public bot URL required)");
    }
    static boolean enabled(){config();return true;}
    static void event(String type,String player,String text,boolean ai){
        event(type,player,text,ai,null,null,null);
    }
    static void advancement(WorldServer world,EntityPlayerMP player,String advancementId,String title){
        WorldServer overworld=world.getMinecraftServer().getWorld(0);
        event("advancement",player.getName(),title,true,identity(overworld==null?world:overworld).id,
            player.getUniqueID().toString(),advancementId);
    }
    private static void event(String type,String player,String text,boolean ai,String worldId,String botUuid,String advancementId){
        if(!enabled())return;
        JsonObject j=new JsonObject();j.addProperty("kind","event");j.addProperty("id",BOOT+":"+ ++sequence);j.addProperty("type",type);j.addProperty("boot",BOOT);j.addProperty("emitted_at",System.currentTimeMillis());j.addProperty("lifecycle_version",2);
        j.addProperty("player",player);j.addProperty("text",SurvivorChatBridge.clean(text));j.addProperty("ai",ai);
        if(advancementId!=null){
            j.addProperty("world_id",worldId);j.addProperty("bot_uuid",botUuid);j.addProperty("advancement_id",advancementId);
        }
        synchronized(pending){if(pending.size()>=4096){AutomataMod.LOGGER.warn("Live bridge outbox full; oldest event evicted");pending.remove(pending.keySet().iterator().next());}pending.put(j.get("id").getAsString(),j);}
        send(j);
    }
    private static void send(JsonObject j){
        if(fileMode){io.execute(()->fileSend(j));return;}
        if(socket==null)return;
        String raw=j.toString();
        io.execute(()->{WebSocket s=socket;if(s==null)return;try{s.sendText(raw,true).get(5,TimeUnit.SECONDS);}catch(Exception e){if(socket==s){socket=null;s.abort();}}});
    }
    private static void connect(){
        if(connecting||socket!=null||System.currentTimeMillis()<nextConnect||stopping)return;
        connecting=true;nextConnect=System.currentTimeMillis()+2500;
        io.execute(()->{
            try{
                WebSocket s=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build().newWebSocketBuilder()
                    .header("Authorization","Bearer "+token).connectTimeout(Duration.ofSeconds(5)).buildAsync(URI.create(url),new Listener()).get(8,TimeUnit.SECONDS);
                if(stopping){s.abort();return;}socket=s;previous="";
                synchronized(pending){for(JsonObject j:pending.values())send(j);}
                AutomataMod.LOGGER.info("Manhunt live bridge connected");
            }catch(Exception e){AutomataMod.LOGGER.debug("Manhunt live bridge reconnect: "+e.getClass().getSimpleName());}
            finally{connecting=false;}
        });
    }
    private static String str(JsonObject j,String k){return j.has(k)&&j.get(k).isJsonPrimitive()?j.get(k).getAsString():"";}
    private static final class Listener implements WebSocket.Listener {
        final StringBuilder buf=new StringBuilder();
        public void onOpen(WebSocket s){s.request(1);}
        public CompletionStage<?> onText(WebSocket s,CharSequence data,boolean last){
            if(buf.length()+data.length()>65536){s.abort();if(socket==s)socket=null;return CompletableFuture.completedFuture(null);}
            buf.append(data);if(last){String line=buf.toString();buf.setLength(0);try{receive(new JsonParser().parse(line).getAsJsonObject());}catch(RuntimeException ignored){}}
            s.request(1);return CompletableFuture.completedFuture(null);
        }
        public CompletionStage<?> onClose(WebSocket s,int status,String reason){if(socket==s)socket=null;return CompletableFuture.completedFuture(null);}
        public void onError(WebSocket s,Throwable e){if(socket==s)socket=null;}
    }
    private static void receive(JsonObject j){
        String kind=str(j,"kind"),id=str(j,"id");
        if(kind.equals("ack")){synchronized(pending){pending.remove(id);}return;}
        if(!kind.equals("command")||!id.matches("[A-Za-z0-9_-]{1,80}"))return;
        String command=str(j,"command");
        if(command.length()>8192||command.isBlank()||command.indexOf('\n')>=0||command.indexOf('\r')>=0)return;
        MinecraftServer server=owner;if(server==null)return;
        server.addScheduledTask(()->{
            JsonObject result=replies.get(id);
            if(result==null){
                Capture sender=new Capture(server);
                result=new JsonObject();result.addProperty("kind","reply");result.addProperty("id",id);
                try{int count=server.getCommandManager().executeCommand(sender,command);result.addProperty("success",count>0);result.addProperty("text",sender.text.toString());}
                catch(Exception e){result.addProperty("success",false);result.addProperty("text",e.getClass().getSimpleName()+": "+e.getMessage());}
                replies.put(id,result);while(replies.size()>1024)replies.remove(replies.keySet().iterator().next());
            }
            send(result);
        });
    }
    private static final class Capture implements ICommandSender{
        final MinecraftServer server;final StringBuilder text=new StringBuilder();
        Capture(MinecraftServer s){server=s;}
        public String getName(){return "ManhuntBridge";}
        public ITextComponent getDisplayName(){return new TextComponentString(getName());}
        public void sendMessage(ITextComponent msg){if(text.length()<32768){if(text.length()>0)text.append('\n');text.append(msg.getUnformattedText());}}
        public boolean canUseCommand(int level,String name){return true;}
        public BlockPos getPosition(){return server.getWorld(0).getSpawnPoint();}
        public Vec3d getPositionVector(){return new Vec3d(getPosition());}
        public World getEntityWorld(){return server.getWorld(0);}
        public Entity getCommandSenderEntity(){return null;}
        public boolean sendCommandFeedback(){return true;}
        public void setCommandStat(CommandResultStats.Type type,int amount){}
        public MinecraftServer getServer(){return server;}
    }
    // Cotesia's native capability is authoritative, not the vanilla scoreboard.
    // Read only: never replay faction selection or change a player's capability.
    private static String bridgeFaction(EntityPlayerMP player){
        if(net.minecraftforge.fml.common.Loader.isModLoaded("srpcotesia")){
            try{
                Object cap=Class.forName("com.srpcotesia.capability.CapabilityParasitePlayer")
                    .getMethod("get",net.minecraft.entity.player.EntityPlayer.class).invoke(null,player);
                if(cap==null)return "unknown";
                if(Boolean.TRUE.equals(cap.getClass().getMethod("isParasite").invoke(cap)))return "parasites";
                if(Boolean.TRUE.equals(cap.getClass().getMethod("hasMadeDecision").invoke(cap)))return "humans";
                return "none";
            }catch(ReflectiveOperationException|RuntimeException|LinkageError ex){return "unknown";}
        }
        var team=player.getTeam();
        if(team==null)return "none";
        String name=team.getName().toLowerCase(Locale.ROOT);
        if(name.equals("parasites")||name.equals("humans"))return name;
        return "none";
    }
    static void tick(MinecraftServer server,Collection<SurvivorPlayer> bots){
        if(!enabled()||server==null||server.getWorld(0)==null)return;
        owner=server;stopping=false;ManhuntTelegramHostControl.boot();if(fileMode){if(ticks%4==0)scanMailbox();}else connect();
        if(!startAnnounced){startAnnounced=true;event("server_started","","",false);}
        if(++ticks%20!=0||!fileMode&&socket==null)return;
        WorldServer w=server.getWorld(0);
        String worldId=identity(w).id;
        if(!worldId.equals(archiveWorld)){
            archiveWorld=worldId;archivePlayers=new JsonArray();ready=false;
            Path dir=w.getSaveHandler().getWorldDirectory().toPath();
            io.execute(()->loadArchive(dir,worldId));
        }
        JsonObject j=new JsonObject();j.addProperty("kind","snapshot");j.addProperty("boot",BOOT);j.addProperty("world_id",worldId);
        j.addProperty("world_root",w.getSaveHandler().getWorldDirectory().getName());j.addProperty("world_time",w.getTotalWorldTime());j.addProperty("sent_at",System.currentTimeMillis());
        j.addProperty("max_count",server.getPlayerList().getMaxPlayers());
        JsonArray names=new JsonArray(),players=new JsonArray();JsonObject kills=new JsonObject(),deaths=new JsonObject(),phases=new JsonObject(),teams=new JsonObject();
        JsonObject factions=new JsonObject(),gameModes=new JsonObject();
        JsonArray humans=new JsonArray(),parasites=new JsonArray();
        Set<String> onlineNames=new HashSet<>();
        List<EntityPlayerMP> participants=new ArrayList<>(server.getPlayerList().getPlayers());for(SurvivorPlayer b:bots)if(b.isEntityAlive())participants.add(b);
        for(EntityPlayerMP player:participants){
            String name=player.getName();if(!onlineNames.add(name.toLowerCase(Locale.ROOT)))continue;names.add(name);
            String faction=bridgeFaction(player);factions.addProperty(name,faction);
            if(faction.equals("humans"))humans.add(name);else if(faction.equals("parasites"))parasites.add(name);
            if(player.interactionManager!=null)gameModes.addProperty(name,player.interactionManager.getGameType().getID());
            var board=w.getScoreboard();
            for(String key:List.of("kills","deaths")){var obj=board.getObjective(key);if(obj!=null&&board.entityHasObjective(name,obj)){int v=board.getOrCreateScore(name,obj).getScorePoints();(key.equals("kills")?kills:deaths).addProperty(name,v);}}
            JsonObject row=new JsonObject();row.addProperty("name",name);row.addProperty("uuid",player.getUniqueID().toString());
            row.addProperty("ai",player instanceof SurvivorPlayer);
            row.addProperty("faction",faction);if(gameModes.has(name))row.add("gamemode",gameModes.get(name));
            try{
                var stats=player.getStatFile();
                int k=stats.readStat(net.minecraft.stats.StatList.PLAYER_KILLS),d=stats.readStat(net.minecraft.stats.StatList.DEATHS);
                if(!kills.has(name))kills.addProperty(name,k);if(!deaths.has(name))deaths.addProperty(name,d);
                row.addProperty("kills",kills.get(name).getAsInt());row.addProperty("deaths",deaths.get(name).getAsInt());
                row.addProperty("play_ticks",stats.readStat(net.minecraft.stats.StatList.PLAY_ONE_MINUTE));row.addProperty("last_seen",System.currentTimeMillis()/1000);
                players.add(row);
            }catch(RuntimeException ex){AutomataMod.LOGGER.debug("Bridge player stats unavailable: "+name);}
        }
        for(JsonElement entry:archivePlayers){
            JsonObject row=entry.getAsJsonObject();if(!onlineNames.contains(row.get("name").getAsString().toLowerCase(Locale.ROOT)))players.add(row);
        }
        j.add("players",players);j.addProperty("archive_ready",ready);
        for(var team:w.getScoreboard().getTeams()){JsonArray members=new JsonArray();for(String name:team.getMembershipCollection())members.add(name);teams.add(team.getName(),members);}
        teams.add("humans",humans);teams.add("parasites",parasites);
        j.add("factions",factions);j.add("game_modes",gameModes);j.addProperty("faction_schema",1);
        for(WorldServer dim:server.worlds)if(dim!=null){var s=SurvivorSrpPhase.state(dim);if(s.phase()<0)continue;JsonObject info=new JsonObject();info.addProperty("dimension",dim.provider.getDimension());info.addProperty("phase",s.phase());info.addProperty("generation",s.generation());phases.add(Integer.toString(dim.provider.getDimension()),info);}
        j.add("names",names);j.add("kills",kills);j.add("deaths",deaths);j.add("phases",phases);j.add("teams",teams);j.addProperty("count",names.size());
        send(j);
    }
    private static int stat(JsonObject o,String key){try{return o.has(key)?o.get(key).getAsInt():0;}catch(Exception ex){return 0;}}
    private static void loadArchive(Path dir,String id){
        JsonArray rows=new JsonArray();
        try{
            Path cache=Path.of("usercache.json");
            if(Files.isRegularFile(cache)&&Files.size(cache)<16_000_000){
                JsonArray profiles=new JsonParser().parse(Files.readString(cache)).getAsJsonArray();
                for(JsonElement e:profiles){
                    if(rows.size()>=512)break;
                    JsonObject p=e.getAsJsonObject();String uuid=str(p,"uuid"),name=str(p,"name");
                    if(!uuid.matches("[0-9a-fA-F-]{36}")||!name.matches("[A-Za-z0-9_]{1,16}"))continue;
                    Path statFile=dir.resolve("stats").resolve(uuid+".json");
                    if(!Files.isRegularFile(statFile)||Files.size(statFile)>2_000_000)continue;
                    try{
                        JsonObject data=new JsonParser().parse(Files.readString(statFile)).getAsJsonObject();
                        JsonObject row=new JsonObject();row.addProperty("name",name);row.addProperty("uuid",uuid);row.addProperty("kills",stat(data,"stat.playerKills"));row.addProperty("deaths",stat(data,"stat.deaths"));row.addProperty("play_ticks",stat(data,"stat.playOneMinute"));row.addProperty("last_seen",Files.getLastModifiedTime(statFile).toMillis()/1000);rows.add(row);
                    }catch(Exception ignored){}
                }
            }
        }catch(Exception ex){AutomataMod.LOGGER.debug("Bridge offline stats unavailable: "+ex.getClass().getSimpleName());}
        if(id.equals(archiveWorld)){archivePlayers=rows;ready=true;}
    }
    static void stop(){
        if(!stopSent.compareAndSet(false,true))return;
        if(enabled())event("server_stopping","","",false);
        stopping=true;owner=null;WebSocket s=socket;
        if(fileMode){try{io.submit(()->{try{Files.deleteIfExists(mailbox.resolve("snapshot.json"));}catch(Exception ignored){}}).get(2,TimeUnit.SECONDS);}catch(Exception ignored){}}
        if(s!=null)io.execute(()->{try{s.sendClose(1000,"server stopping").get(2,TimeUnit.SECONDS);}catch(Exception e){s.abort();}finally{if(socket==s)socket=null;}});
        ManhuntTelegramHostControl.stop();
    }
}
