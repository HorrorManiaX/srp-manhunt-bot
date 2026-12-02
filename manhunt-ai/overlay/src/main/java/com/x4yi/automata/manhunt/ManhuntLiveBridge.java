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
    private static volatile long nextConnect;
    private static volatile MinecraftServer owner;
    private static String url="",token="";
    private static int ticks;
    private static String previous="";
    private static volatile long sequence;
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
        if(!url.isEmpty()&&(!url.startsWith("wss://")&&!url.startsWith("ws://127.0.0.1:")&&!url.startsWith("ws://localhost:")||token.length()<32)){
            AutomataMod.LOGGER.error("Live bridge requires wss:// (or loopback ws://) and token >=32 chars");url="";
        }
    }
    static boolean enabled(){config();return !url.isEmpty();}
    static void event(String type,String player,String text,boolean ai){
        if(!enabled())return;
        JsonObject j=new JsonObject();j.addProperty("kind","event");j.addProperty("id",BOOT+":"+ ++sequence);j.addProperty("type",type);
        j.addProperty("player",player);j.addProperty("text",SurvivorChatBridge.clean(text));j.addProperty("ai",ai);
        synchronized(pending){if(pending.size()>=4096){AutomataMod.LOGGER.warn("Live bridge outbox full; oldest event evicted");pending.remove(pending.keySet().iterator().next());}pending.put(j.get("id").getAsString(),j);}
        send(j);
    }
    private static void send(JsonObject j){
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
            buf.append(data);if(last){String line=buf.toString();buf.setLength(0);try{receive(JsonParser.parseString(line).getAsJsonObject());}catch(RuntimeException ignored){}}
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
    static void tick(MinecraftServer server,Collection<SurvivorPlayer> bots){
        if(!enabled()||server==null||server.getWorld(0)==null)return;
        owner=server;stopping=false;connect();
        if(++ticks%20!=0||socket==null)return;
        WorldServer w=server.getWorld(0);
        JsonObject j=new JsonObject();j.addProperty("kind","snapshot");j.addProperty("boot",BOOT);j.addProperty("world_id",identity(w).id);
        j.addProperty("world_root",w.getSaveHandler().getWorldDirectory().getName());j.addProperty("world_time",w.getTotalWorldTime());
        j.addProperty("max_count",server.getPlayerList().getMaxPlayers());
        JsonArray names=new JsonArray();JsonObject kills=new JsonObject(),deaths=new JsonObject(),phases=new JsonObject(),teams=new JsonObject();
        List<EntityPlayerMP> participants=new ArrayList<>(server.getPlayerList().getPlayers());for(SurvivorPlayer b:bots)if(b.isEntityAlive())participants.add(b);
        for(EntityPlayerMP player:participants){
            String name=player.getName();names.add(name);
            var board=w.getScoreboard();
            for(String key:List.of("kills","deaths")){var obj=board.getObjective(key);if(obj!=null&&board.entityHasObjective(name,obj)){int v=board.getOrCreateScore(name,obj).getScorePoints();(key.equals("kills")?kills:deaths).addProperty(name,v);}}
        }
        for(var team:w.getScoreboard().getTeams()){JsonArray members=new JsonArray();for(String name:team.getMembershipCollection())members.add(name);teams.add(team.getName(),members);}
        for(WorldServer dim:server.worlds)if(dim!=null){var s=SurvivorSrpPhase.state(dim);if(s.phase()<0)continue;JsonObject info=new JsonObject();info.addProperty("dimension",dim.provider.getDimension());info.addProperty("phase",s.phase());info.addProperty("generation",s.generation());phases.add(Integer.toString(dim.provider.getDimension()),info);}
        j.add("names",names);j.add("kills",kills);j.add("deaths",deaths);j.add("phases",phases);j.add("teams",teams);j.addProperty("count",participants.size());
        send(j);
    }
    static void stop(){
        stopping=true;owner=null;WebSocket s=socket;socket=null;
        if(s!=null)io.execute(()->{try{s.sendClose(1000,"server stopping").get(2,TimeUnit.SECONDS);}catch(Exception e){s.abort();}});
    }
}
