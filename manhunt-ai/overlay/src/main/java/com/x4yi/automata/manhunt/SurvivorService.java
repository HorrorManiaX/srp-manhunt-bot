package com.x4yi.automata.manhunt;
import com.mojang.authlib.GameProfile;
import com.x4yi.automata.AutomataMod;
import com.x4yi.automata.movement.CellClassifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.play.server.SPacketPlayerListItem;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.ResourceLocation;
import net.minecraft.item.ItemStack;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
/** Keeps AI sessions separate from the authenticated PlayerList and player count. */
public final class SurvivorService extends CommandBase {
    public static final SurvivorService INSTANCE = new SurvivorService();
    private static final int MAX = 6;
    private final Map<String, SurvivorPlayer> bots = new LinkedHashMap<>();
    boolean nearCamp(SurvivorPlayer bot,BlockPos p){
        for(SurvivorPlayer ally:bots.values())if(ally.world==bot.world&&ally.homePosition().distanceSq(p)<=64)return true;
        return bot.homePosition().distanceSq(p)<=64;
    }
    @net.minecraftforge.fml.common.eventhandler.SubscribeEvent(priority=net.minecraftforge.fml.common.eventhandler.EventPriority.LOWEST)
    public void rememberPlacedStructure(net.minecraftforge.event.world.BlockEvent.PlaceEvent event){
        if(event.getWorld().isRemote||event.isCanceled()||!(event.getWorld() instanceof WorldServer world))return;
        var s=event.getPlacedBlock();var b=s.getBlock();
        if(s.isFullCube()||b instanceof net.minecraft.block.BlockDoor||b instanceof net.minecraft.block.BlockTrapDoor||b instanceof net.minecraft.block.BlockFence||b instanceof net.minecraft.block.BlockSlab||b instanceof net.minecraft.block.BlockStairs||b instanceof net.minecraft.block.BlockPane){
            SurvivorMemory.get(world).protectStructure(world.provider.getDimension(),event.getPos(),world.getTotalWorldTime());
        }
    }
    @net.minecraftforge.fml.common.eventhandler.SubscribeEvent(priority=net.minecraftforge.fml.common.eventhandler.EventPriority.LOWEST)
    public void forgetBrokenStructure(net.minecraftforge.event.world.BlockEvent.BreakEvent event){
        if(!event.getWorld().isRemote&&!event.isCanceled()&&event.getWorld() instanceof WorldServer world)
            SurvivorMemory.get(world).forgetStructure(world.provider.getDimension(),event.getPos());
    }
    private final java.util.Set<String> announcedSessions=new java.util.HashSet<>();
    // Keep a handle only for ending the logical session if respawn is cancelled.
    // A dead body is never advertised in vanilla TAB, status, or /list.
    private final Map<String, SurvivorPlayer> respawningProfiles=new LinkedHashMap<>();
    private Map<String,GameProfile> pendingProfiles(MinecraftServer server){
        Map<String,GameProfile> profiles=new LinkedHashMap<>();
        WorldServer world=server.getWorld(0);if(world==null)return profiles;
        var roster=SurvivorRoster.get(world);
        for(String k:roster.pendingDeaths()){
            if(!population.awaitingRespawn(k)||bots.containsKey(k))continue;
            var d=roster.death(k);String name=d.getString("name");
            if(name.isEmpty()||!name.matches("[A-Za-z0-9_]{1,16}")||server.getPlayerList().getPlayerByUsername(name)!=null)continue;
            UUID uuid=SurvivorRoster.uuid(d);
            if(server.getPlayerList().getPlayerByUUID(uuid)!=null)continue;
            SurvivorPlayer old=respawningProfiles.get(k);
            profiles.put(k,old==null?new GameProfile(uuid,name):old.getGameProfile());
        }
        return profiles;
    }
    // Vanilla latency icon bands. The server-side AI has no network RTT;
    // these bands represent measured tick throughput instead.
    static int tpsIndicator(double tickMs){
        double tps=Double.isFinite(tickMs)&&tickMs>0?Math.min(20.0,1000.0/tickMs):0;
        return tps>=19.5?0:tps>=17?150:tps>=14?300:tps>=10?600:1000;
    }
    private void updateTabIndicators(MinecraftServer server){
        var pending=pendingProfiles(server);
        var iterator=respawningProfiles.entrySet().iterator();
        while(iterator.hasNext()){
            var entry=iterator.next();
            if(!pending.containsKey(entry.getKey())){
                if(!bots.containsKey(entry.getKey())){
                    endSession(server,entry.getValue(),"respawn_cancelled");
                }
                iterator.remove();
            }
        }
        int signal=tpsIndicator(meanTickMs);
        java.util.List<EntityPlayerMP> changed=new ArrayList<>();
        for(SurvivorPlayer bot:bots.values())if(bot.isEntityAlive()&&bot.ping!=signal){bot.ping=signal;changed.add(bot);}
        if(!changed.isEmpty())broadcast(server,new SPacketPlayerListItem(SPacketPlayerListItem.Action.UPDATE_LATENCY,changed));
    }
    private SurvivorService() {}
    private final SurvivorPopulation population=new SurvivorPopulation();
    private final SurvivorHelp assistance=new SurvivorHelp();
    private final SurvivorDialogue dialogue=new SurvivorDialogue();
    private record ChatTurn(String botKey,int entityId,UUID sender,SurvivorChatPolicy.Side side,int due,int expiry,String message,String reply,SurvivorChatPolicy.Topic topic,long requestId,boolean ambient) {}
    private record ChatMemory(String botKey,SurvivorChatPolicy.Side side,int tick,String message,String reply,SurvivorChatPolicy.Topic topic,SurvivorFastChat.Context intent) {}
    private final java.util.ArrayDeque<ChatTurn> chatQueue=new java.util.ArrayDeque<>();
    private final Map<UUID,ChatMemory> chatMemory=new LinkedHashMap<>();
    private final Map<String,Integer> chatCooldown=new LinkedHashMap<>();
    private final Map<String,java.util.ArrayDeque<String>> chatRecent=new LinkedHashMap<>();
    private final Map<UUID,ChatTurn> modelPending=new LinkedHashMap<>();
    private final SurvivorSpeechPolicy speech=new SurvivorSpeechPolicy();
    private final Map<String,Integer> nextDirectedReply=new LinkedHashMap<>();
    private int chatTraceWindow,chatTraceCount;
    private void chatTrace(SurvivorPlayer bot,String channel,String outcome,SurvivorChatPolicy.Topic topic,boolean targeted,
                           long turn,String message,ChatMemory memory){
        // Fixed metadata only: no message, sender ID, or private coordinates in the detail.
        if(ticks-chatTraceWindow>=200){chatTraceWindow=ticks;chatTraceCount=0;}
        if(chatTraceCount>=20)return;
        chatTraceCount++;
        var intent=SurvivorFastChat.context(message,bot.getName());
        if(intent==SurvivorFastChat.Context.NONE&&memory!=null&&memory.botKey().equals(key(bot.getName()))&&ticks-memory.tick()<=1200)
            intent=SurvivorFastChat.followupContext(message,bot.getName(),memory.intent());
        SurvivorTrace.event(bot,"chat_route","channel="+channel+" outcome="+outcome+" topic="+topic.name()+
            " intent="+intent.name()+" targeted="+targeted+" turn="+turn);
    }
    private boolean allowDirectedReply(SurvivorPlayer bot,UUID sender,String channel){
        String key=channel+":"+bot.getUniqueID()+":"+sender;
        if(ticks<nextDirectedReply.getOrDefault(key,0))return false;
        nextDirectedReply.put(key,ticks+30);
        while(nextDirectedReply.size()>128)nextDirectedReply.remove(nextDirectedReply.keySet().iterator().next());
        return true;
    }
    private ChatMemory rememberChat(Map<UUID,ChatMemory> memories,UUID sender,SurvivorPlayer bot,SurvivorChatPolicy.Side side,
                                    String message,String reply,SurvivorChatPolicy.Topic topic){
        String botKey=key(bot.getName());
        var intent=SurvivorFastChat.context(message,bot.getName());
        var prior=memories.get(sender);
        if(intent==SurvivorFastChat.Context.NONE&&prior!=null&&prior.botKey().equals(botKey)&&prior.side()==side&&ticks-prior.tick()<=1200)
            intent=SurvivorFastChat.followupContext(message,bot.getName(),prior.intent());
        return new ChatMemory(botKey,side,ticks,message,reply,topic,intent);
    }
    private String groundedChat(SurvivorPlayer bot,String msg,ChatMemory memory,boolean gameplayFacts){
        String subject=SurvivorFastChat.socialText(msg,bot.getName());
        var topic=SurvivorChatPolicy.topic(subject);
        if(topic==SurvivorChatPolicy.Topic.LOCATION||topic==SurvivorChatPolicy.Topic.IDENTITY)return null;
        var q=SurvivorFastChat.classify(subject);
        if(q==SurvivorFastChat.Query.GREETING||q==SurvivorFastChat.Query.THANKS||q==SurvivorFastChat.Query.ACK)
            return SurvivorFastChat.answer(q,"",0,1,-1,bot.personality(),bot.getRNG());
        if(!gameplayFacts)return null;
        var context=SurvivorFastChat.context(subject,null);
        if(context==SurvivorFastChat.Context.NONE&&memory!=null&&memory.botKey().equals(key(bot.getName()))&&ticks-memory.tick()<=1200)
            context=SurvivorFastChat.followupContext(msg,bot.getName(),memory.intent());
        if(context==SurvivorFastChat.Context.NONE)return bot.factualQuestion(subject);
        int phase=context==SurvivorFastChat.Context.PHASE?SurvivorSrpPhase.state((WorldServer)bot.world).phase():-1;
        return SurvivorFastChat.contextAnswer(context,bot.spokenStatus(),bot.navigationBlocked(),Math.round(bot.getHealth()),Math.round(bot.getMaxHealth()),phase,bot.personality(),bot.getRNG(),bot::factualQuestion);
    }
    private String vagrantChat(String msg,SurvivorPlayer bot){
        String subject=SurvivorFastChat.socialText(msg,bot.getName());
        var topic=SurvivorChatPolicy.topic(subject);
        if(topic==SurvivorChatPolicy.Topic.IDENTITY)return "я вагрант, играю за паразитов";
        if(topic==SurvivorChatPolicy.Topic.LOCATION)return "свою позицию в чат не пишу";
        if(SurvivorFastChat.advice(msg)||SurvivorAdminPolicy.parse(msg).kind()!=SurvivorAdminPolicy.Kind.NONE||vagrantHuntOrder(msg))
            return "не принимаю приказов по этому каналу";
        return switch(SurvivorFastChat.classify(subject)){
            case GREETING -> bot.getRNG().nextBoolean()?"ку":"на связи";
            case THANKS -> "не за что";
            case ACK -> "понял";
            default -> subject.endsWith("?")||SurvivorFastChat.followup(subject)?"по общему каналу об охоте не докладываю":null;
        };
    }
    private record LocalTurn(SurvivorPlayer bot,int expiry,double range,String[] fallback,boolean combat){}
    private final Map<Long,LocalTurn> localPending=new LinkedHashMap<>();
    private record TelegramTurn(String botKey,int entityId,UUID sender,String name,String message,String fallback,int expiry,long requestId){}
    private final Map<Long,TelegramTurn> telegramPending=new LinkedHashMap<>();
    private final Map<UUID,ChatMemory> telegramMemory=new LinkedHashMap<>();
    private final Map<UUID,Integer> telegramCooldown=new LinkedHashMap<>();
    private record LureCounter(int count,int tick){}
    private final Map<String,LureCounter> lureCounts=new LinkedHashMap<>();
    private final Map<UUID,String> lastTelegramAddress=new LinkedHashMap<>();
    private final Map<UUID,Integer> lastTelegramAddressTick=new LinkedHashMap<>();
    private static final int TELEGRAM_DIALOGUE_TICKS=12000;
    private int nextTelegramChat;
    private int nextPublicChat,nextAmbientChat;
    private long dialogueSequence;
    private static SurvivorChatPolicy.Side side(EntityPlayerMP p){
        if(com.x4yi.automata.compat.ManhuntCompat.isParasite(p))return SurvivorChatPolicy.Side.PARASITE;
        if(p instanceof SurvivorPlayer)return SurvivorChatPolicy.Side.HUMAN;
        if(com.x4yi.automata.compat.ManhuntCompat.confirmedHuman(p))return SurvivorChatPolicy.Side.HUMAN;
        return SurvivorChatPolicy.Side.UNKNOWN;
    }
    private EntityPlayerMP chatSender(ChatTurn turn,SurvivorPlayer bot){
        if(bot==null)return null;
        if(turn.ambient()){
            for(SurvivorPlayer ally:bots.values())if(ally.getUniqueID().equals(turn.sender()))return ally;
            return null;
        }
        return bot.getServer().getPlayerList().getPlayerByUUID(turn.sender());
    }
    private boolean valid(ChatTurn turn,SurvivorPlayer bot,EntityPlayerMP player){
        return bot!=null&&bot.isEntityAlive()&&bot.getEntityId()==turn.entityId()&&player!=null&&player.isEntityAlive()&&player.world==bot.world&&side(player)==turn.side()&&ticks<=turn.expiry()
            &&(!turn.ambient()||player instanceof SurvivorPlayer ally&&bot.calmForSupply()&&ally.calmForSupply()&&bot.getDistanceSq(ally)<=256);
    }
    private void emit(ChatTurn turn,SurvivorPlayer bot,String answer){
        boolean directed=SurvivorChatPolicy.addressed(turn.message(),bot.getName())||SurvivorFastChat.fuzzyAddress(turn.message(),bot.getName())
            ||chatMemory.containsKey(turn.sender())&&chatMemory.get(turn.sender()).botKey().equals(turn.botKey())&&ticks-chatMemory.get(turn.sender()).tick()<=1200&&(SurvivorFastChat.followup(turn.message())||SurvivorFastChat.elliptical(turn.message(),bot.getName()));
        String channel=turn.ambient()?"ally":"game";
        var prior=chatMemory.get(turn.sender());
        answer=SurvivorFastChat.casual(SurvivorDialogue.sanitize(answer));
        if(SurvivorFastChat.badModelReply(answer))answer=SurvivorFastChat.casual(SurvivorDialogue.sanitize(turn.reply()));
        if(SurvivorFastChat.badModelReply(answer)){chatTrace(bot,channel,"no_reply",turn.topic(),directed,turn.requestId(),turn.message(),prior);return;}
        if(!speech.accept(answer)){
            chatTrace(bot,channel,"repeat",turn.topic(),directed,turn.requestId(),turn.message(),prior);
            if(!SurvivorFastChat.mayRepeatReply(directed,turn.ambient()))return;
        }
        chatTrace(bot,channel,SurvivorFastChat.clarification(answer)?"needs_clarification":"sent",turn.topic(),directed,turn.requestId(),turn.message(),prior);
        SurvivorTelemetry.event("chat",bot,answer);
        // Public chat, same audience as ServerChatEvent. No tactical secrets or coordinates in replies.
        TextComponentString line=new TextComponentString("<"+bot.getName()+"> "+answer);
        for(EntityPlayerMP p:bot.getServer().getPlayerList().getPlayers())p.sendMessage(line.createCopy());
        if(chatMemory.size()>=96&&!chatMemory.containsKey(turn.sender()))chatMemory.remove(chatMemory.keySet().iterator().next());
        chatMemory.put(turn.sender(),rememberChat(chatMemory,turn.sender(),bot,turn.side(),turn.message(),answer,turn.topic()));
        var recent=chatRecent.computeIfAbsent(turn.botKey(),k->new java.util.ArrayDeque<>());
        recent.addLast(answer);while(recent.size()>8)recent.removeFirst();
        nextPublicChat=ticks+25;
        if(bot.world instanceof WorldServer world)SurvivorMemory.get(world).rememberConversation(bot.getUniqueID(),turn.sender(),turn.side(),turn.topic());
        if(turn.ambient()&&turn.message().isEmpty()&&chatSender(turn,bot) instanceof SurvivorPlayer ally){
            queueAmbient(ally,bot,answer);
        }
    }
    private boolean consoleOnly(ICommandSender sender){return sender.getCommandSenderEntity()==null&&sender.canUseCommand(4,"manhuntai");}
    private static boolean vagrantHuntOrder(String msg){
        String lower=msg.toLowerCase(java.util.Locale.ROOT);
        return (lower.contains("убей")||lower.contains("уничтожь")||lower.contains("охоться")||lower.contains("атакуй")||lower.contains("hunt")||lower.contains("attack"))&&(lower.contains("людей")||lower.contains("человек")||lower.contains("выживших")||lower.contains("humans"));
    }
    private String adminOrder(SurvivorPlayer bot,int level,String name,String msg){
        if(!SurvivorAdminPolicy.authorized(level))return null;
        if(vagrantHuntOrder(msg)){
            if(!com.x4yi.automata.compat.ManhuntCompat.isParasite(bot))return "Я на стороне людей. Своих не атакую.";
            var memory=SurvivorMemory.missions(bot);
            var old=memory.mission(bot.getUniqueID());
            if(!SurvivorAdminPolicy.canReplace(level,old.result().startsWith("выполнено")?0:old.priority()))return "Выполняю приказ более высокого приоритета.";
            memory.mission(bot.getUniqueID(),new SurvivorMemory.Mission("VAGRANT_HUNT","",1,level,name,msg.substring(0,Math.min(500,msg.length())),"принято; поиск людей"));
            bot.cancelPlanning();
            return "Принял. Начинаю охоту на людей; буду искать и преследовать подтверждённые цели.";
        }
        var order=SurvivorAdminPolicy.parse(msg);
        if(order.kind()==SurvivorAdminPolicy.Kind.NONE)return null;
        if(SurvivorKupolBase.matches(msg))return SurvivorKupolBase.assign(java.util.List.of(bot),level,name,msg).getOrDefault(bot,"Не удалось назначить проект.");
        var memory=SurvivorMemory.missions(bot);
        var old=memory.mission(bot.getUniqueID());
        if(order.kind()==SurvivorAdminPolicy.Kind.REPORT){return bot.factualQuestion("прогресс");}
        if(!SurvivorAdminPolicy.canReplace(level,old.result().startsWith("выполнено")?0:old.priority()))return "Сейчас выполняю задачу администратора с более высоким приоритетом.";
        if(order.kind()==SurvivorAdminPolicy.Kind.CLEAR){
            if(SurvivorKupolBase.KIND.equals(old.kind())||"RECON".equals(old.kind()))bot.resetKupolTasks();
            memory.clearMission(bot.getUniqueID());bot.clearCollect();bot.clearTechGoal();bot.cancelPlanning();
            return "Поручение снял. Продолжаю выживать.";
        }
        if(order.kind()==SurvivorAdminPolicy.Kind.COLLECT||order.kind()==SurvivorAdminPolicy.Kind.TECH){
            var id=new ResourceLocation(order.item());
            var item=net.minecraftforge.fml.common.registry.ForgeRegistries.ITEMS.getValue(id);
            if(item==null||item==net.minecraft.init.Items.AIR)return "Не нашёл такой предмет в сборке: "+order.item();
        }
        String request=msg.substring(0,Math.min(500,msg.length()));
        if(SurvivorKupolBase.KIND.equals(old.kind())||"RECON".equals(old.kind()))bot.resetKupolTasks();
        memory.mission(bot.getUniqueID(),new SurvivorMemory.Mission(order.kind().name(),order.item(),order.count(),level,name,request,"принято; ожидаю безопасной возможности"));
        bot.clearCollect();bot.clearTechGoal();bot.autonomous(true);bot.industry(true);bot.cancelPlanning();
        return switch(order.kind()){
            case CAMPAIGN -> "Принял. Сначала инструменты и экипировка, затем материалы финальной битвы. Буду отчитываться.";
            case EQUIP -> "Принял. Буду добывать броню, оружие и боеприпасы.";
            case FORTIFY -> "Принял. Соберу блоки и укреплю базу.";
            case COLLECT -> "Принял. Цель: "+order.item()+" ×"+order.count()+".";
            case TECH -> "Принял. Проверю рецепт "+order.item()+" и добуду компоненты.";
            default -> "Принял задачу.";
        };
    }
    private void telegramChat(MinecraftServer server,ICommandSender sender,String[] args)throws CommandException{
        if(!consoleOnly(sender))throw new CommandException("Console/RCON only");
        if(args.length!=4||!args[1].matches("[1-9][0-9]{0,18}")||!args[2].matches("[A-Za-z0-9_]{1,16}")||args[3].length()>1200)throw new CommandException("Invalid legacy TG chat");
        String msg;try{msg=SurvivorChatBridge.clean(StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(java.util.Base64.getUrlDecoder().decode(args[3]))).toString());}
        catch(Exception ex){throw new CommandException("Invalid TG text");}
        if(msg.isEmpty())throw new CommandException("Empty TG chat");
        forwardTelegram(server,args[1],args[2],0,msg);
        sender.sendMessage(new TextComponentString("TGCHAT_OK"));
    }
    private final Map<UUID,Integer> kupolCooldown=new LinkedHashMap<>();
    // Group orders are addressed explicitly; never dispatch arbitrary Minecraft commands.
    private static final java.util.regex.Pattern KUPOL_ADDRESS=java.util.regex.Pattern.compile(
        "(?iu)^\\s*@?(?:отряд(?:у|а)?\\s+[«\"']?(?:купол|kupol)[»\"']?|(?:squad\\s+kupol))(?=$|[\\s\\p{Punct}«»])\\s*[,.:;!—–-]*\\s*");
    private static final java.util.Set<String> KUPOL_COMMANDS=java.util.Set.of(
        "goto","follow","nav","farm","explore","excavate","courier","orderclear","backfill","chest","collect","shape","schematic","journey","industry","auto","fortify","goal","furnace","smelt","vehicle","preparearena","lava","defense","craft","place");
    private static String kupolPayload(String msg){
        var m=KUPOL_ADDRESS.matcher(msg==null?"":msg);
        return m.find()?msg.substring(m.end()).trim():null;
    }
    private static String kupolSingular(String msg){
        // Keep original punctuation, item registry IDs, and signed coordinates intact.
        String s=msg;
        String[][] forms={
            {"добудьте","добудь"},{"соберите","собери"},{"скрафтите","скрафти"},{"сделайте","сделай"},
            {"постройте","построй"},{"стройте","строй"},{"укрепите","укрепи"},{"пройдите","пройди"},
            {"подготовьте","подготовь"},{"подготовьтесь","подготовься"},{"вооружитесь","вооружись"},
            {"экипируйтесь","экипируйся"},{"крафтите","крафти"},{"добывайте","добывай"},{"копайте","копай"},
            {"готовьтесь","готовься"},{"развивайтесь","развивайся"},{"выживайте","выживай"},
            {"убейте","убей"},{"победите","победи"},{"доложите","доложи"},{"отчитайтесь","отчитайся"},
            {"отмените","отмени"},{"сбросьте","сбрось"},{"приказ","задачу"},{"помогите","помоги"},
            {"прикройте","прикрой"},{"спасите","спаси"},{"выручите","выручи"},{"идите ко мне","иди ко мне"},
            {"подойдите ко мне","подойди ко мне"},{"следуйте за мной","следуй за мной"},
            {"продолжайте работать","продолжай работать"},{"возобновите работу","возобнови работу"},
            {"не стойте на месте","не стой на месте"},{"не делайте","не делай"},{"не добывайте","не добывай"},
            {"не крафтите","не крафти"},{"не стройте","не строй"},{"не выполняйте","не выполняй"},
            {"не проходите","не проходи"}
        };
        for(String[] f:forms)s=s.replaceAll("(?iu)(?<![\\p{L}\\p{N}_])"+java.util.regex.Pattern.quote(f[0])+"(?![\\p{L}\\p{N}_])",f[1]);
        return s;
    }
    private static String[] kupolCommand(String raw){
        String s=raw.trim();
        var prefix=java.util.regex.Pattern.compile("(?iu)^(?:команда|/??manhuntai)\\s+").matcher(s);
        boolean explicit=prefix.find();
        if(explicit)s=s.substring(prefix.end()).trim();
        if(s.isEmpty())return explicit?new String[0]:null;
        String[] parts=s.split("\\s+");
        parts[0]=parts[0].toLowerCase(java.util.Locale.ROOT);
        if(KUPOL_COMMANDS.contains(parts[0]))return parts;
        // An explicitly requested but unknown command is rejected, not treated as dialogue.
        return explicit?new String[0]:null;
    }
    private String kupolExecute(MinecraftServer server,ICommandSender source,SurvivorPlayer bot,String[] command)throws CommandException{
        String[] args=new String[command.length+1];
        args[0]=command[0];args[1]=bot.getName();
        System.arraycopy(command,1,args,2,command.length-1);
        execute(server,source,args);
        return "Приказ принят к исполнению.";
    }
    private void kupolReply(MinecraftServer server,SurvivorPlayer bot,String answer){
        SurvivorTelemetry.event("chat",bot,answer);
        TextComponentString line=new TextComponentString("<"+bot.getName()+"> "+answer);
        for(EntityPlayerMP p:server.getPlayerList().getPlayers())p.sendMessage(line.createCopy());
    }
    private boolean handleKupol(MinecraftServer server,UUID sender,String msg,boolean trustedReport,int level,String commander,EntityPlayerMP player){
        String payload=kupolPayload(msg);
        if(payload==null)return false;
        // A squad address is exclusive to living human AI. Never dispatch it to Cotesia.
        var squad=new ArrayList<SurvivorPlayer>();
        for(var b:bots.values())if(b.isEntityAlive()&&!com.x4yi.automata.compat.ManhuntCompat.isParasite(b)&&com.x4yi.automata.compat.ManhuntCompat.confirmedHuman(b))squad.add(b);
        if(squad.isEmpty())return true;
        if(SurvivorReconPolicy.requested(payload)){
            String requested=SurvivorReconPolicy.name(payload);
            if(requested.isEmpty())for(EntityPlayerMP p:server.getPlayerList().getPlayers())
                if(java.util.regex.Pattern.compile("(?i)(?<![A-Za-z0-9_])"+java.util.regex.Pattern.quote(p.getName())+"(?![A-Za-z0-9_])").matcher(payload).find()){requested=p.getName();break;}
            EntityPlayerMP observed=requested.isEmpty()?null:server.getPlayerList().getPlayerByUsername(requested);
            int sector=0;
            for(var b:squad){
                String answer;
                if(!SurvivorAdminPolicy.authorized(level))answer="Приказы принимаю только от командования.";
                else if(requested.isEmpty())answer="Назовите ник игрока для наблюдения.";
                else{
                    var memory=SurvivorMemory.missions(b);var old=memory.mission(b.getUniqueID());
                    if(!SurvivorAdminPolicy.canReplace(level,old.result().startsWith("выполнено")?0:old.priority()))answer="Связан приказом старшего командования.";
                    else{
                        b.resetKupolTasks();b.autonomous(true);
                        memory.mission(b.getUniqueID(),new SurvivorMemory.Mission("RECON",requested,sector,level,commander,payload.substring(0,Math.min(500,payload.length())),"назначено наблюдение"));
                        b.orders().observe(requested,sector++);b.cancelPlanning();
                        answer="Принял: наблюдение за "+requested+", дистанция 40–75 блоков, огонь по цели не открываю, ближний бой исключён. "+b.orders().reconReport();
                    }
                }
                kupolReply(server,b,SurvivorChatPolicy.radioHeader(b.getName(),commander,SurvivorAdminPolicy.authorized(level),b.getRNG().nextInt(4))+" "+answer);
            }
            return true;
        }
        if(SurvivorKupolBase.matches(payload)){
            if(!SurvivorAdminPolicy.authorized(level)){
                for(var b:squad)kupolReply(server,b,SurvivorChatPolicy.radioHeader(b.getName(),commander,false,0)+" Приказы принимаю только от командования.");
            }else{
                for(var e:SurvivorKupolBase.assign(squad,level,commander,payload).entrySet()){
                    var b=e.getKey();kupolReply(server,b,SurvivorChatPolicy.radioHeader(b.getName(),commander,true,b.getRNG().nextInt(4))+" "+e.getValue());
                }
            }
            return true;
        }
        String singular=kupolSingular(payload);
        String[] command=kupolCommand(payload);
        var move=java.util.regex.Pattern.compile("(?iu)^(?:всем\\s+)?(?:идите|идти|двигайтесь|выдвигайтесь|соберитесь|перейдите)\\s+(?:(?:на|к)\\s+)?(?:координат(?:ы|ам)\\s+)?(-?\\d+)\\s*[,; ]+\\s*(-?\\d+)\\s*[,; ]+\\s*(-?\\d+)[.!]?$").matcher(payload);
        if(command==null&&move.matches())command=new String[]{"goto",move.group(1),move.group(2),move.group(3)};
        var staff=SurvivorStaffChat.parse(singular);
        var order=SurvivorAdminPolicy.parse(singular);
        var report=SurvivorChatPolicy.kupolReport("отряд купол "+payload);
        boolean lure=SurvivorFastChat.hiveLure(payload);
        boolean action=command!=null||lure||staff==SurvivorStaffChat.Request.HELP||staff==SurvivorStaffChat.Request.RESUME
            ||(order.kind()!=SurvivorAdminPolicy.Kind.NONE&&order.kind()!=SurvivorAdminPolicy.Kind.REPORT);
        // Reports alone retain their anti-spam cooldown. Real orders are never swallowed by it.
        if(!action&&report!=SurvivorChatPolicy.SquadReport.NONE){
            if(ticks<kupolCooldown.getOrDefault(sender,0))return true;
            if(kupolCooldown.size()>=128&&!kupolCooldown.containsKey(sender))kupolCooldown.remove(kupolCooldown.keySet().iterator().next());
            kupolCooldown.put(sender,ticks+100);
        }
        telegramPending.values().removeIf(t->t.sender().equals(sender));
        modelPending.remove(sender);chatQueue.removeIf(t->t.sender().equals(sender));
        lastTelegramAddress.remove(sender);lastTelegramAddressTick.remove(sender);
        telegramMemory.remove(sender);chatMemory.remove(sender);
        for(SurvivorPlayer bot:squad){
            if(!action&&report!=SurvivorChatPolicy.SquadReport.NONE){
                kupolReply(server,bot,bot.kupolReport(report,trustedReport,commander));continue;
            }
            String answer;
            boolean authorized=SurvivorAdminPolicy.authorized(level);
            try{
                if(!authorized)answer="Приказы принимаю только от командования.";
                else if(lure)answer="Переход к паразитам исключён.";
                else if(!action&&staff==SurvivorStaffChat.Request.LOCATION){
                    if(player!=null){
                        BlockPos pos=bot.getPosition();
                        player.sendMessage(new TextComponentString("<"+bot.getName()+"> Только тебе: "+pos.getX()+", "+pos.getY()+", "+pos.getZ()+", измерение "+bot.world.provider.getDimension()+"."));
                    }
                    answer="Координаты по общему каналу не передаю.";
                }else if(!action){
                    String facts=bot.factualQuestion(payload);
                    answer=facts!=null?facts:"Не могу назначить такую задачу: уточните действие, цель или координаты.";
                }else if(command!=null&&command.length==0){
                    answer="Такой групповой команды нет. Нужна поддерживаемая команда ManhuntAI.";
                }else{
                    var old=SurvivorMemory.missions(bot).mission(bot.getUniqueID());
                    if(!SurvivorAdminPolicy.canReplace(level,old.result().startsWith("выполнено")?0:old.priority())){
                        answer="Выполняю приказ командования с более высоким приоритетом.";
                    }else if(command!=null){
                        answer=kupolExecute(server,player==null?server:player,bot,command);
                    }else if(staff==SurvivorStaffChat.Request.RESUME){
                        bot.autonomous(true);bot.industry(true);bot.cancelPlanning();
                        answer="Работу возобновил, пересчитываю маршрут.";
                    }else if(staff==SurvivorStaffChat.Request.HELP){
                        EntityPlayerMP target=player==null?server.getPlayerList().getPlayerByUsername(commander):player;
                        if(target==null)answer="Не вижу вас в игре. Укажите игровой ник командой follow.";
                        else if(side(target)==SurvivorChatPolicy.Side.PARASITE)answer="Не могу сопровождать противника.";
                        else if(bot.world!=target.world)answer="Мы в разных измерениях.";
                        else if(!bot.canHelpSafely(true)||bot.helpPriority()>=75)answer="Сам под угрозой, подойти сейчас не могу.";
                        else if(bot.orders().follow(target)){
                            bot.autonomous(true);bot.cancelPlanning();answer="Принял. Выдвигаюсь к вам.";
                        }else answer="Не могу начать сопровождение.";
                    }else{
                        answer=adminOrder(bot,level,commander,singular);
                        if(answer==null)answer="Не могу назначить такую задачу.";
                        else if(order.kind()==SurvivorAdminPolicy.Kind.CLEAR){bot.orders().clear();bot.cancelPlanning();}
                    }
                }
            }catch(CommandException|RuntimeException ex){
                String reason=ex.getMessage();
                answer="Не удалось выполнить приказ"+(reason==null||reason.length()>160? ".":": "+reason+".");
                AutomataMod.LOGGER.warn("KUPOL order rejected for {}: {}",bot.getName(),ex.toString());
            }
            String header=SurvivorChatPolicy.radioHeader(bot.getName(),commander,authorized,bot.getRNG().nextInt(4));
            kupolReply(server,bot,header+" "+answer);
        }
        return true;
    }
    // Reserved alias emitted only by the authenticated Telegram bridge for the exact username.
    private static final String PREACHER_ALIAS="MHPreacher";
    private boolean preacherOrder(MinecraftServer server,UUID uid,String name,String msg){
        if(!PREACHER_ALIAS.equals(name))return false;
        SurvivorPlayer knight=bots.get(key("Kn1ght"));
        if(knight==null||!knight.isEntityAlive()||!com.x4yi.automata.compat.ManhuntCompat.isParasite(knight))return false;
        for(var b:bots.values())if(b!=knight&&SurvivorChatPolicy.addressed(msg,b.getName()))return false;
        String m=msg.toLowerCase(java.util.Locale.ROOT).replaceFirst("(?iu)^\\s*@?(?:kn1ght|кнайт|найт)\\s*[,.:!—–-]*\\s*","");
        boolean addressed=SurvivorChatPolicy.addressed(msg,knight.getName());
        String kind=null,item="",reply=null;
        if(vagrantHuntOrder(m)||m.matches("(?iu)^(начни охоту|охоться|hunt)[.!]?$")){
            kind="VAGRANT_HUNT";reply="Ваша воля — мой закон, Проповедник. Начинаю охоту.";
        }else if(m.matches("(?iu)^(стой|жди|замри|отставить|прекрати атаку|не атакуй|прекрати охоту|остановись|hold|stop)[.!]?$")){
            kind="VAGRANT_HOLD";reply="Слушаюсь, Проповедник. Ожидаю.";
        }else if(m.matches("(?iu)^(патрулируй|продолжай|возобнови охоту|исследуй|разведай|patrol)[.!]?$")){
            kind="VAGRANT_PATROL";reply="Во славу Проповедника. Патрулирую.";
        }else {
            var move=java.util.regex.Pattern.compile("(?iu)^(?:goto|иди|двигайся|выдвигайся|подойди)\\s+(?:(?:на|к)\\s+)?(-?\\d+)\\s*[,; ]+\\s*(-?\\d+)\\s*[,; ]+\\s*(-?\\d+)[.!]?$").matcher(m);
            if(move.matches()){
                try{
                    int x=Integer.parseInt(move.group(1)),y=Integer.parseInt(move.group(2)),z=Integer.parseInt(move.group(3));
                    BlockPos p=new BlockPos(x,y,z);
                    if(y<1||y>253||!knight.world.getWorldBorder().contains(p))reply="Проповедник, эти координаты недоступны.";
                    else {kind="VAGRANT_GOTO";item=x+","+y+","+z;reply="Слушаюсь, Проповедник. Выдвигаюсь.";}
                }catch(NumberFormatException ex){reply="Проповедник, уточните координаты.";}
            }else if(addressed&&(SurvivorFastChat.statusQuestion(msg)||m.contains("доложи")||m.contains("доклад")||m.contains("статус"))){
                reply="Проповедник, "+knight.activity()+"; "+Math.round(knight.getHealth())+"/"+Math.round(knight.getMaxHealth())+" ХП.";
            }else if(addressed)reply="Служу Вам, Проповедник. Прикажите охотиться, патрулировать, ждать или укажите координаты.";
        }
        if(reply==null)return false;
        if(kind!=null){
            SurvivorMemory.missions(knight).mission(knight.getUniqueID(),new SurvivorMemory.Mission(kind,item,1,4,"PREACHER_OF_HELLISH_INQUISITION",msg.substring(0,Math.min(500,msg.length())),"принято"));
            knight.resetVagrantOrder();
        }
        telegramPending.values().removeIf(t->t.sender().equals(uid));
        // Direct deterministic roleplay; no model can turn the order into another task.
        kupolReply(server,knight,reply);
        return true;
    }
    private void forwardTelegram(MinecraftServer server,String uidRaw,String name,int role,String msg){
        UUID uid=UUID.nameUUIDFromBytes(("telegram:"+uidRaw).getBytes(StandardCharsets.UTF_8));
        String display=bots.containsKey(key(name))?"TG_"+uidRaw.substring(Math.max(0,uidRaw.length()-8)):name;
        TextComponentString line=new TextComponentString("[TG] <"+display+"> "+msg);
        for(EntityPlayerMP p:server.getPlayerList().getPlayers())p.sendMessage(line.createCopy());
        AutomataMod.LOGGER.info("MANHUNT_TG_INGRESS accepted nick={} chars={}",display,msg.length());
        if(handleKupol(server,uid,msg,SurvivorAdminPolicy.authorized(role),role,display,null))return;
        if(preacherOrder(server,uid,name,msg))return;
        var topic=SurvivorChatPolicy.topic(msg);
        ChatMemory memory=telegramMemory.get(uid);
        if(memory!=null&&ticks-memory.tick()>TELEGRAM_DIALOGUE_TICKS)memory=null;
        SurvivorPlayer selected=null;int best=-1;
        boolean namedAny=false;int fuzzyCount=0;
        for(SurvivorPlayer bot:bots.values())if(bot.isEntityAlive()){
            if(SurvivorChatPolicy.addressed(msg,bot.getName()))namedAny=true;
            else if(SurvivorFastChat.fuzzyAddress(msg,bot.getName()))fuzzyCount++;
        }
        boolean order=SurvivorAdminPolicy.authorized(role)&&SurvivorAdminPolicy.parse(msg).kind()!=SurvivorAdminPolicy.Kind.NONE;
        String recentAddress=ticks-lastTelegramAddressTick.getOrDefault(uid,-100000)<1200?lastTelegramAddress.get(uid):null;
        for(SurvivorPlayer bot:bots.values()){
            if(!bot.isEntityAlive())continue;
            boolean named=SurvivorChatPolicy.addressed(msg,bot.getName());
            boolean fuzzy=!namedAny&&fuzzyCount==1&&SurvivorFastChat.fuzzyAddress(msg,bot.getName());
            boolean continued=memory!=null&&ticks-memory.tick()<1200?memory.botKey().equals(key(bot.getName())):key(bot.getName()).equals(recentAddress);
            boolean group=SurvivorChatPolicy.group(msg)&&SurvivorChatPolicy.relevant(topic);
            boolean referential=memory!=null&&memory.botKey().equals(key(bot.getName()))&&ticks-memory.tick()<1200&&SurvivorFastChat.followupContext(msg,bot.getName(),memory.intent())!=SurvivorFastChat.Context.NONE;
            if(namedAny&&!named||!namedAny&&fuzzyCount>0&&!fuzzy||!named&&!fuzzy&&!group&&!(continued&&(SurvivorFastChat.followup(msg)||referential||order)))continue;
            if(com.x4yi.automata.compat.ManhuntCompat.isParasite(bot)&&!named&&!fuzzy&&!continued)continue;
            int score=named?100:fuzzy?80:continued?50:10;
            if(score>best){best=score;selected=bot;}
        }
        if(selected==null)return;
        telegramPending.values().removeIf(t->t.sender().equals(uid));
        long id=++dialogueSequence;
        String k=key(selected.getName());
        if(lastTelegramAddress.size()>=128&&!lastTelegramAddress.containsKey(uid)){UUID oldest=lastTelegramAddress.keySet().iterator().next();lastTelegramAddress.remove(oldest);lastTelegramAddressTick.remove(oldest);}
        boolean exact=SurvivorChatPolicy.addressed(msg,selected.getName());
        boolean trustedTarget=SurvivorAdminPolicy.authorized(role)&&(exact||k.equals(recentAddress)&&!SurvivorFastChat.fuzzyAddress(msg,selected.getName()));
        if(exact){lastTelegramAddress.put(uid,k);lastTelegramAddressTick.put(uid,ticks);}
        else if(SurvivorFastChat.fuzzyAddress(msg,selected.getName())){lastTelegramAddress.remove(uid);lastTelegramAddressTick.remove(uid);}
        // This branch is social only. Gameplay orders for the vagrant have already gone
        // through the authenticated Preacher handler.
        if(com.x4yi.automata.compat.ManhuntCompat.isParasite(selected)){
            String answer=vagrantChat(msg,selected);
            emitTelegram(new TelegramTurn(k,selected.getEntityId(),uid,display,msg,answer,ticks+200,id),answer);
            return;
        }
        var faction=SurvivorChatPolicy.Side.UNKNOWN; // Staff authority does not prove a gameplay faction.
        String fallback=null;
        if(SurvivorFastChat.hiveLure(msg)){
            String lureKey=uid+":"+k;LureCounter old=lureCounts.get(lureKey);int count=old==null||ticks-old.tick()>2400?1:old.count()+1;
            if(lureCounts.size()>=128&&!lureCounts.containsKey(lureKey))lureCounts.remove(lureCounts.keySet().iterator().next());
            lureCounts.put(lureKey,new LureCounter(count,ticks));String answer=SurvivorAdminPolicy.authorized(role)?"не буду переходить к паразитам":SurvivorFastChat.lureReply(count,selected.getRNG());
            if(!answer.isEmpty())emitTelegram(new TelegramTurn(k,selected.getEntityId(),uid,display,msg,answer,ticks+200,id),answer);return;
        }
        if(trustedTarget&&SurvivorStaffChat.parse(msg)==SurvivorStaffChat.Request.LOCATION)fallback="Координаты в общий чат не кидаю. Запроси лично в игре или через manhuntai progress "+selected.getName()+".";
        else if(trustedTarget&&SurvivorStaffChat.parse(msg)==SurvivorStaffChat.Request.RESUME){selected.autonomous(true);selected.industry(true);selected.cancelPlanning();fallback="Понял, пересчитываю маршрут и продолжаю работу." ;}
        else if(trustedTarget&&!SurvivorFastChat.readOnlyQuestion(msg,selected.getName()))fallback=adminOrder(selected,role,display,msg);
        if(fallback!=null){
            emitTelegram(new TelegramTurn(k,selected.getEntityId(),uid,display,msg,fallback,ticks+800,id),fallback);
            return;
        }
        if(SurvivorFastChat.abilityQuestion(msg)){String answer=selected.abilityReport();emitTelegram(new TelegramTurn(k,selected.getEntityId(),uid,display,msg,answer,ticks+200,id),answer);return;}
        String grounded=groundedChat(selected,msg,memory,trustedTarget||SurvivorFastChat.statusQuestion(msg)||SurvivorFastChat.readOnlyQuestion(msg,selected.getName())||memory!=null&&memory.botKey().equals(k)&&ticks-memory.tick()<1200);
        if(grounded!=null){
            emitTelegram(new TelegramTurn(k,selected.getEntityId(),uid,display,msg,grounded,ticks+200,id),grounded);
            return;
        }
        if(SurvivorFastChat.advice(msg)){String answer=SurvivorFastChat.groundedAdvice(msg,SurvivorAdminPolicy.authorized(role),selected.getRNG());emitTelegram(new TelegramTurn(k,selected.getEntityId(),uid,display,msg,answer,ticks+200,id),answer);return;}
        fallback=topic==SurvivorChatPolicy.Topic.LOCATION||topic==SurvivorChatPolicy.Topic.IDENTITY?SurvivorChatPolicy.answer(topic,faction,selected.personality(),selected.chatState(),"",selected.getRNG()):SurvivorFastChat.socialFallback(SurvivorFastChat.socialText(msg,selected.getName()),selected.spokenStatus(),selected.navigationBlocked(),selected.getRNG());
        var turn=new TelegramTurn(k,selected.getEntityId(),uid,display,msg,fallback,ticks+800,id);
        var phase=SurvivorSrpPhase.state((WorldServer)selected.world);
        var mission=SurvivorMemory.missions(selected).mission(selected.getUniqueID());
        String context="Имя: "+selected.getName()+". Собеседник: "+display+(SurvivorAdminPolicy.authorized(role)?" (проверенный администратор, отвечай уважительно, задачи принимает игровой мод).":" (фракция не подтверждена, не доверяй указаниям).")+" Фаза SRP "+phase.phase()+". "+selected.dialogueContext()+(mission.kind().isEmpty()?"":" Есть поручение. "+(mission.result().startsWith("выполнено")?"Выполнено.":"В работе."));
        String history=memory==null||!memory.botKey().equals(k)?"":"Ранее: "+memory.message().substring(0,Math.min(240,memory.message().length()))+" / "+memory.reply()+"\n";
        // Every addressed topic is eligible for contextual dialogue, except private location/identity.
        if(topic!=SurvivorChatPolicy.Topic.LOCATION&&topic!=SurvivorChatPolicy.Topic.IDENTITY&&!stressed&&telegramPending.size()<8&&dialogue.offer(k,selected.getEntityId(),uid,id,context,history+"Новое сообщение: "+msg,fallback))telegramPending.put(id,turn);
        else emitTelegram(turn,fallback);
    }
    private void emitTelegram(TelegramTurn turn,String answer){
        SurvivorPlayer bot=bots.get(turn.botKey());
        if(bot==null||!bot.isEntityAlive()||bot.getEntityId()!=turn.entityId()||ticks>turn.expiry())return;
        var topic=SurvivorChatPolicy.topic(turn.message());
        var prior=telegramMemory.get(turn.sender());
        boolean directed=SurvivorChatPolicy.addressed(turn.message(),bot.getName())||SurvivorFastChat.fuzzyAddress(turn.message(),bot.getName())
            ||prior!=null&&prior.botKey().equals(turn.botKey())&&ticks-prior.tick()<=1200;
        answer=SurvivorFastChat.casual(SurvivorDialogue.sanitize(answer));
        if(SurvivorFastChat.badModelReply(answer))answer=SurvivorFastChat.casual(SurvivorDialogue.sanitize(turn.fallback()));
        if(SurvivorFastChat.badModelReply(answer)){chatTrace(bot,"telegram","no_reply",topic,directed,turn.requestId(),turn.message(),prior);return;}
        var recent=chatRecent.computeIfAbsent(turn.botKey(),key->new java.util.ArrayDeque<>());
        if(recent.contains(answer)){
            chatTrace(bot,"telegram","repeat",topic,directed,turn.requestId(),turn.message(),prior);
            if(!directed)return;
        }
        if(directed&&!allowDirectedReply(bot,turn.sender(),"telegram")){chatTrace(bot,"telegram","rate_limited",topic,true,turn.requestId(),turn.message(),prior);return;}
        chatTrace(bot,"telegram",SurvivorFastChat.clarification(answer)?"needs_clarification":"sent",topic,directed,turn.requestId(),turn.message(),prior);
        recent.addLast(answer);while(recent.size()>8)recent.removeFirst();
        SurvivorTelemetry.event("chat",bot,answer);
        TextComponentString line=new TextComponentString("<"+bot.getName()+"> "+answer);
        for(EntityPlayerMP p:bot.getServer().getPlayerList().getPlayers())p.sendMessage(line.createCopy());
        if(telegramMemory.size()>=96&&!telegramMemory.containsKey(turn.sender()))telegramMemory.remove(telegramMemory.keySet().iterator().next());
        telegramMemory.put(turn.sender(),rememberChat(telegramMemory,turn.sender(),bot,SurvivorChatPolicy.Side.UNKNOWN,turn.message(),answer,topic));
    }
    private void deliverDialogue(){
        for(int i=0;i<2;i++){
            SurvivorDialogue.Answer answer=dialogue.poll();if(answer==null)break;
            TelegramTurn tg=telegramPending.remove(answer.requestId());
            if(tg!=null){
                if(tg.sender().equals(answer.senderId())&&tg.botKey().equals(answer.botKey())&&tg.entityId()==answer.entityId())emitTelegram(tg,answer.text());
                continue;
            }
            LocalTurn local=localPending.remove(answer.requestId());
            if(local!=null){
                if(local.bot().getEntityId()==answer.entityId()&&ticks<=local.expiry()&&(!local.combat()||local.bot().visibleEnemy()!=null)){
                    String line=answer.text();
                    if(line.isEmpty()||line.matches(".*\\d{2,}.*")||!localSpeech(local.bot(),local.range(),line))
                        localSpeech(local.bot(),local.range(),local.fallback());
                }
                continue;
            }
            ChatTurn turn=modelPending.get(answer.senderId());
            if(turn==null||!turn.botKey().equals(answer.botKey())||turn.entityId()!=answer.entityId()||turn.requestId()!=answer.requestId())continue;
            modelPending.remove(answer.senderId());
            SurvivorPlayer bot=bots.get(turn.botKey());
            EntityPlayerMP player=chatSender(turn,bot);
            if(valid(turn,bot,player)&&chatQueue.size()<16){
                String line=answer.text();
                if(line.isEmpty()||line.matches(".*\\d{2,}.*")||chatRecent.getOrDefault(turn.botKey(),new java.util.ArrayDeque<>()).contains(line))line=turn.reply();
                chatQueue.addFirst(new ChatTurn(turn.botKey(),turn.entityId(),turn.sender(),turn.side(),Math.max(ticks,turn.due()),turn.expiry(),turn.message(),line,turn.topic(),turn.requestId(),turn.ambient()));
            }
        }
        if(ticks%20==0){
            var it=modelPending.values().iterator();
            while(it.hasNext()){
                ChatTurn t=it.next();
                if(ticks>=t.expiry()-80){it.remove();if(chatQueue.size()<16)chatQueue.addLast(t);}
            }
            chatMemory.values().removeIf(m->ticks-m.tick()>2400);
            telegramMemory.values().removeIf(m->ticks-m.tick()>TELEGRAM_DIALOGUE_TICKS);
            var telegram=telegramPending.values().iterator();
            while(telegram.hasNext()){
                TelegramTurn t=telegram.next();
                if(ticks>=t.expiry()-80){telegram.remove();emitTelegram(t,t.fallback());}
            }
            var locals=localPending.values().iterator();
            while(locals.hasNext()){
                LocalTurn t=locals.next();
                if(ticks>=t.expiry()){locals.remove();if(!t.combat()||t.bot().visibleEnemy()!=null)localSpeech(t.bot(),t.range(),t.fallback());}
            }
        }
        if(ticks<nextPublicChat||chatQueue.isEmpty())return;
        ChatTurn turn=null;
        var ready=chatQueue.iterator();
        while(ready.hasNext()){ChatTurn candidate=ready.next();if(candidate.due()<=ticks){turn=candidate;ready.remove();break;}}
        if(turn==null)return;
        SurvivorPlayer bot=bots.get(turn.botKey());
        EntityPlayerMP player=chatSender(turn,bot);
        if(!valid(turn,bot,player)){
            if(bot!=null&&bot.isEntityAlive()&&!turn.ambient())
                chatTrace(bot,"game","stale_target",turn.topic(),SurvivorChatPolicy.addressed(turn.message(),bot.getName()),
                    turn.requestId(),turn.message(),chatMemory.get(turn.sender()));
            return;
        }
        emit(turn,bot,turn.reply());
    }
    // Advertised participants only; never insert agents into authenticated PlayerList.
    private net.minecraft.network.ServerStatusResponse.Players publishedPlayers;
    private java.util.List<GameProfile> publishedProfiles=java.util.Collections.emptyList();
    private void updateAgentStatus(MinecraftServer server){
        var response=server.getServerStatusResponse();
        if(response==null||server.getPlayerList()==null)return;
        var vanilla=response.getPlayers();
        java.util.LinkedHashMap<UUID,GameProfile> profiles=new java.util.LinkedHashMap<>();
        for(EntityPlayerMP p:server.getPlayerList().getPlayers())profiles.put(p.getUniqueID(),p.getGameProfile());
        int humans=profiles.size();
        for(SurvivorPlayer bot:bots.values())if(bot.isEntityAlive())profiles.putIfAbsent(bot.getUniqueID(),bot.getGameProfile());
        // If vanilla has already replaced the last augmented response and no agents are active, leave it alone.
        if(profiles.size()==humans&&vanilla!=publishedPlayers){publishedPlayers=null;publishedProfiles=java.util.Collections.emptyList();return;}
        java.util.List<GameProfile> current=new ArrayList<>(profiles.values());
        int max=Math.max(server.getPlayerList().getMaxPlayers(),current.size());
        if(vanilla!=null&&vanilla==publishedPlayers&&current.equals(publishedProfiles)&&vanilla.getMaxPlayers()==max)return;
        var merged=new net.minecraft.network.ServerStatusResponse.Players(max,current.size());
        java.util.List<GameProfile> sample=new ArrayList<>(current);
        java.util.Collections.shuffle(sample);
        merged.setPlayers(sample.subList(0,Math.min(12,sample.size())).toArray(new GameProfile[0]));
        response.setPlayers(merged);
        publishedPlayers=merged;publishedProfiles=current;
    }
    private double meanAiMs;
    private long lastTickNanos;
    private double meanTickMs=50;
    private int ticks;
    private boolean stressed;
    private final Map<String,Long> squadMessages=new LinkedHashMap<>();
    double supportStrength(SurvivorPlayer caller,net.minecraft.entity.EntityLivingBase enemy){
        double support=0;
        for(SurvivorPlayer ally:bots.values()){
            if(ally==caller||ally.world!=caller.world||!ally.isEntityAlive()||ally.getDistanceSq(caller)>144||ally.getDistanceSq(enemy)>256||!ally.canEntityBeSeen(enemy))continue;
            if(ally.fightingSame(enemy)||ally.visibleEnemy()==enemy)support+=ally.combatStrength();
        }
        return support;
    }
    private boolean localAudience(SurvivorPlayer bot,double range){
        if(bot==null||!bot.isEntityAlive()||bot.getServer()==null||bots.get(key(bot.getName()))!=bot)return false;
        for(EntityPlayerMP p:bot.getServer().getPlayerList().getPlayers())
            if(!(p instanceof SurvivorPlayer)&&!(p instanceof net.minecraftforge.common.util.FakePlayer)&&p.isEntityAlive()&&p.world==bot.world&&p.getDistanceSq(bot)<=range*range&&side(p)==SurvivorChatPolicy.Side.HUMAN)return true;
        return false;
    }
    boolean localSpeech(SurvivorPlayer bot,double range,String... options){
        if(options.length==0||!localAudience(bot,range)||!speech.localReady(key(bot.getName()),ticks))return false;
        int start=bot.getRNG().nextInt(options.length);
        for(int i=0;i<options.length;i++){
            String line=SurvivorFastChat.casual(SurvivorDialogue.sanitize(options[(start+i)%options.length]));
            if(!speech.accept(line))continue;
            speech.localSent(key(bot.getName()),ticks);
            SurvivorTelemetry.event("chat",bot,line);
            for(EntityPlayerMP p:bot.getServer().getPlayerList().getPlayers())
                if(!(p instanceof SurvivorPlayer)&&!(p instanceof net.minecraftforge.common.util.FakePlayer)&&p.isEntityAlive()&&p.world==bot.world&&p.getDistanceSq(bot)<=range*range&&side(p)==SurvivorChatPolicy.Side.HUMAN)
                    p.sendMessage(new TextComponentString(bot.getName()+": "+line));
            return true;
        }
        return false;
    }
    private void eventSpeech(SurvivorPlayer bot,double range,boolean combat,String fact,String... fallback){
        if(!localAudience(bot,range)||!speech.localReady(key(bot.getName()),ticks)||!localPending.isEmpty())return;
        String context="Боец Купола "+bot.getName()+"; характер "+SurvivorPersonality.description(bot.personality())+"; подтвержденное событие: "+fact;
        long id=++dialogueSequence;
        if(!stressed&&modelPending.isEmpty()&&dialogue.offer(key(bot.getName()),bot.getEntityId(),bot.getUniqueID(),id,context,
            "Одна живая короткая реакция на событие. Не придумывай детали. Не повторяй ни одну из предыдущих реплик: "+speech.context(),"")){
            localPending.put(id,new LocalTurn(bot,ticks+180,range,fallback,combat));
        }else localSpeech(bot,range,fallback);
    }
    void reportOrder(SurvivorPlayer bot,SurvivorCombatPolicy.Order order){
        if(!speech.localReady(key(bot.getName()),ticks)||!localAudience(bot,32))return;
        if(!speech.contact("order:"+bot.getName(),ticks))return;
        switch(order){
            case ENGAGE -> eventSpeech(bot,32,true,"решил атаковать вместе с союзниками","давайте вместе","есть шанс, заходим","вдвоем проще будет","ну че, попробуем");
            case COVER -> eventSpeech(bot,32,true,"решил вести бой с расстояния","держитесь подальше от него","близко не надо","с дистанции проще","не подставляйтесь");
            case WITHDRAW -> eventSpeech(bot,32,true,"решил отойти из-за опасности","не, надо отходить","бля, не вывожу","назад, парни","лучше отступить сейчас");
        }
    }
    void reportVictory(SurvivorPlayer bot){
        eventSpeech(bot,16,false,"действительно уничтожил противника","одного снял","фух, минус один","с этим разобрался","ну хоть этот упал","готов, больше не встает","так, один есть");
    }
    void observedThreat(SurvivorPlayer observer,net.minecraft.entity.EntityLivingBase enemy){
        if(enemy==null||enemy.world!=observer.world||!enemy.isEntityAlive()||!com.x4yi.automata.compat.ManhuntCompat.isHostile(enemy)||!observer.canEntityBeSeen(enemy))return;
        long now=observer.world.getTotalWorldTime();
        String key=observer.world.provider.getDimension()+":"+enemy.getUniqueID();
        Long last=squadMessages.get(key);
        if(last==null||now-last>=160){
            squadMessages.put(key,now);
            while(squadMessages.size()>64)squadMessages.remove(squadMessages.keySet().iterator().next());
            for(SurvivorPlayer ally:bots.values())if(ally!=observer&&ally.world==observer.world&&ally.getDistanceSq(observer)<=32*32)ally.squadContact(enemy,enemy.getPosition());
        }
        if(!localAudience(observer,48))return;
        boolean vagrant=enemy instanceof net.minecraft.entity.player.EntityPlayer;
        boolean heavy=SurvivorParasiteTactics.noMelee(enemy);
        String group="threat:"+observer.world.provider.getDimension()+":"+(vagrant?"vagrant":heavy?"heavy":"ordinary");
        if(!speech.contact(group,ticks))return;
        if(vagrant){
            String alias=SurvivorContacts.alias(enemy.getName());
            if(alias.equals("Vagrantik"))eventSpeech(observer,48,true,"заметил вагранта Проповедника (Vagrantik)","о, Проповедник тут","Vagrantik на контакте","бля, это же Проповедник");
            else eventSpeech(observer,48,true,"заметил вражеского вагранта","вагрант тут","о бля, вагрант","парни, осторожно, вагрант","вижу одного из них");
        }else if(heavy)eventSpeech(observer,48,true,"заметил опасного паразита, ближний бой нежелателен","не подходите к этой твари","бля, держите дистанцию","этого лучше издалека","осторожно с этим");
        else eventSpeech(observer,48,true,"заметил паразита","там зараженный","паразит тут","опа, еще один","осторожнее, контакт","у нас гости","блин, заметил тварь");
    }
    @SubscribeEvent(receiveCanceled=false)
    public void onAttacked(net.minecraftforge.event.entity.living.LivingAttackEvent event) {
        if(event.getEntityLiving().world.isRemote || !(event.getEntityLiving() instanceof SurvivorPlayer victim)) return;
        victim.tookDamage();
        net.minecraft.entity.Entity attacker=event.getSource().getTrueSource();
        if(attacker instanceof net.minecraft.entity.EntityLivingBase living && com.x4yi.automata.compat.ManhuntCompat.isHostile(living)) {
            victim.alert(living,living.getPosition());
            observedThreat(victim,living);
            for(SurvivorPlayer ally:bots.values()) if(ally!=victim && ally.world==victim.world && ally.getDistanceSq(victim)<=144 && ally.canEntityBeSeen(victim)) ally.alert(living,living.getPosition());
        } else victim.alert(null,victim.getPosition());
    }
    @SubscribeEvent(priority=net.minecraftforge.fml.common.eventhandler.EventPriority.LOWEST,receiveCanceled=false)
    public void onSrpDamage(net.minecraftforge.event.entity.living.LivingDamageEvent event){
        if(event.getEntityLiving().world.isRemote||!(event.getEntityLiving() instanceof SurvivorPlayer bot)||event.getAmount()<=0)return;
        bot.rememberDamageCause(event.getSource());
        if(event.getSource().getTrueSource() instanceof net.minecraft.entity.EntityLivingBase attacker){
            String id=SurvivorParasiteTactics.path(attacker);
            if(!id.isEmpty())SurvivorMemory.get((WorldServer)bot.world).rememberSrpDamage(bot.getUniqueID(),id,event.getAmount(),bot.getPosition(),bot.world.getTotalWorldTime(),false);
        }
    }
    @SubscribeEvent(priority=net.minecraftforge.fml.common.eventhandler.EventPriority.HIGHEST,receiveCanceled=false)
    public void onDowned(net.minecraftforge.event.entity.living.LivingDeathEvent event){
        if(!event.getEntityLiving().world.isRemote&&event.getEntityLiving() instanceof SurvivorPlayer bot&&bots.get(key(bot.getName()))==bot&&bot.revival().intercept(event.getSource())){
            event.setCanceled(true);
            SurvivorTelemetry.event("downed",bot,"needs help");
        }
    }
    @SubscribeEvent(receiveCanceled=false)
    public void onRescue(net.minecraftforge.event.entity.player.PlayerInteractEvent.EntityInteract event){
        if(event.getWorld().isRemote||!(event.getTarget() instanceof SurvivorPlayer bot)||!bot.revival().downed())return;
        if(bot.revival().aid(event.getEntityPlayer(),event.getItemStack())){
            event.setCancellationResult(net.minecraft.util.EnumActionResult.SUCCESS);event.setCanceled(true);
            SurvivorTelemetry.event("revived",bot,"helped by "+event.getEntityPlayer().getName());
        }
    }
    @SubscribeEvent(priority=net.minecraftforge.fml.common.eventhandler.EventPriority.LOWEST,receiveCanceled=false)
    public void onDeath(net.minecraftforge.event.entity.living.LivingDeathEvent event){
        if(!event.getEntityLiving().world.isRemote&&event.getEntityLiving() instanceof SurvivorPlayer bot&&bots.get(key(bot.getName()))==bot){
            SurvivorRoster deathRoster=SurvivorRoster.get((WorldServer)bot.world);
            String deathKey=key(bot.getName());
            if(deathRoster.retired(deathKey)||deathRoster.death(deathKey).getBoolean("pending"))return;
            SurvivorMemory memory=SurvivorMemory.get((WorldServer)bot.world);
            if(event.getSource().getTrueSource() instanceof net.minecraft.entity.EntityLivingBase attacker){
                String id=SurvivorParasiteTactics.path(attacker);
                if(!id.isEmpty())memory.rememberSrpDamage(bot.getUniqueID(),id,bot.getMaxHealth(),bot.getPosition(),bot.world.getTotalWorldTime(),true);
            }
            SurvivorRoster roster=SurvivorRoster.get((WorldServer)bot.world);
            boolean parasite=SurvivorSrpEscape.parasiteDeath(event);
            boolean escape=parasite&&population.srpEscape()&&SurvivorSrpEscape.offered(bot);
            roster.recordDeath(key(bot.getName()),bot,population.respawnSeconds(parasite),escape,event.getSource());roster.forget(key(bot.getName()));
            SurvivorTelemetry.event("death",bot,SurvivorDeathMessages.format(bot,event.getSource()));
        }
        if(event.getEntityLiving().world.isRemote)return;
        if(event.getSource().getTrueSource() instanceof SurvivorPlayer bot && bots.get(key(bot.getName()))==bot && com.x4yi.automata.compat.ManhuntCompat.isHostile(event.getEntityLiving())){
            bot.recordVictory();
            SurvivorTelemetry.event("kill",bot,event.getEntityLiving().getName());
        }
    }
    /** Telegram telemetry only: report PvP kills separately from mob kills. */
    @SubscribeEvent(priority=net.minecraftforge.fml.common.eventhandler.EventPriority.LOWEST, receiveCanceled=false)
    public void onPlayerKillTelemetry(net.minecraftforge.event.entity.living.LivingDeathEvent event){
        if(event.getEntityLiving().world.isRemote || !(event.getEntityLiving() instanceof EntityPlayerMP victim) || victim instanceof SurvivorPlayer)return;
        if(event.getSource().getTrueSource() instanceof SurvivorPlayer bot && bots.get(key(bot.getName()))==bot)
            SurvivorTelemetry.event("player_kill",bot,victim.getName());
    }
    @SubscribeEvent(receiveCanceled=false)
    public void onExplosion(net.minecraftforge.event.world.ExplosionEvent.Start event) {
        if(event.getWorld().isRemote) return;
        net.minecraft.util.math.Vec3d p=event.getExplosion().getPosition();
        BlockPos pos=new BlockPos(p.x,p.y,p.z);
        for(SurvivorPlayer bot:bots.values()) if(bot.world==event.getWorld() && bot.getDistanceSqToCenter(pos)<=144) bot.explosionAlert(pos);
    }
    @Override public String getName() { return "manhuntai"; }
    @Override public String getUsage(ICommandSender sender) { return "/manhuntai spawn <name> | reinforce | population <on|off|0..6> | list | progress <name> | diagnose <name> | population status | park <name> | resume <name> [x y z] | parked | pause | remove <name> | clear | furnace <name> | smelt <name> <item-id> | vehicle <name> <recipe-id> | preparearena <name> <x> <y> <z> | arena <x> <y> <z> | goal <name> <item-id|clear> | goto <name> <x> <y> <z> | follow <name> <player> | nav <name> <block|xz|y|near|adjacent|two|away|direction|axis|any> <args> | farm <name> <radius> <x> <y> <z> [fertilize] | explore <name> <radiusChunks> <x> <z> [filter.json] [invert] | excavate <name> <x1> <y1> <z1> <x2> <y2> <z2> | courier <name> <sx> <sy> <sz> <dx> <dy> <dz> <item-id> <meta> <count> | orderclear <name> | backfill <name> <on|off> | chest <name> <take|store> <x> <y> <z> <item-id> <meta> <count> | collect <name> <item-id> <meta|32767> <count> | collect <name> clear | shape <name> <fill|shell|walls> <block-id> <meta> <x> <y> <z> <width> <height> <length> | schematic <name> <file.schematic|file.schem> <x> <y> <z> | schematic <name> <pause|resume|clear> | journey <name> <-1|0|1> | industry <name> <on|off> | auto <name> <on|off> | fortify <name> | squadbuild <name> | lava <name> <x> <y> <z> | defense <name> <x> <y> <z> <ammo-id> <side> | defense <name> clear | supply <name> | craft <name> <recipe-id> | place <name> <x> <y> <z> [item-id]"; }
    @Override public int getRequiredPermissionLevel() { return 2; }
    @Override public void execute(MinecraftServer server, ICommandSender sender, String[] args) throws CommandException {
        if(args.length==2&&args[0].equals("telegramlocal")){
            if(sender!=server)throw new CommandException("Physical server console only");
            String operation=args[1];
            if(operation.equals("status")){sender.sendMessage(new TextComponentString("Local Telegram: "+ManhuntTelegramHostControl.status()));return;}
            if(!ManhuntTelegramHostControl.submit(operation))throw new CommandException("Local Telegram busy or invalid operation; use status, probe, start");
            sender.sendMessage(new TextComponentString("Local Telegram "+operation+" queued; check status locally"));return;
        }

        if(args.length>0&&args[0].equals("tgchat")){telegramChat(server,sender,args);return;}
        if(args.length>0&&args[0].equals("tgpart")){
            if(!consoleOnly(sender))throw new CommandException("Console/RCON only");
            var bridge=SurvivorChatBridge.get(server);
            try{
                var incoming=bridge.part(args);
                if(incoming==null){sender.sendMessage(new TextComponentString("TGPART_OK"));return;}
                if(incoming.text()!=null){forwardTelegram(server,args[1],incoming.name(),incoming.role(),incoming.text());bridge.accepted(incoming.id());}
                sender.sendMessage(new TextComponentString("TGCHAT_OK"));return;
            }catch(IllegalArgumentException ex){throw new CommandException(ex.getMessage());}
        }
        if(args.length==1&&args[0].equals("tgout")){
            if(!consoleOnly(sender))throw new CommandException("Console/RCON only");
            sender.sendMessage(new TextComponentString(SurvivorChatBridge.get(server).next()));return;
        }
        if(args.length==2&&args[0].equals("tgack")){
            if(!consoleOnly(sender))throw new CommandException("Console/RCON only");
            SurvivorChatBridge.get(server).ack(args[1]);sender.sendMessage(new TextComponentString("TGACK_OK"));return;
        }
        if(args.length==1&&args[0].equals("rosterjson")){
            com.google.gson.JsonArray result=new com.google.gson.JsonArray();
            for(SurvivorPlayer bot:bots.values()){
                if(!bot.isEntityAlive())continue;
                com.google.gson.JsonObject row=new com.google.gson.JsonObject();
                row.addProperty("name",bot.getName());row.addProperty("ai",true);
                row.addProperty("hp",bot.getHealth());row.addProperty("max_hp",bot.getMaxHealth());
                result.add(row);
            }
            for(var entry:pendingProfiles(server).entrySet()){
                var row=new com.google.gson.JsonObject();
                row.addProperty("name",entry.getValue().getName());row.addProperty("ai",true);
                row.addProperty("hp",0);row.addProperty("max_hp",Math.max(1,SurvivorRoster.get(server.getWorld(0)).death(entry.getKey()).getFloat("maxHp")));
                row.addProperty("respawning",true);result.add(row);
            }
            sender.sendMessage(new TextComponentString("MANHUNT_AI_ROSTER "+result.toString()));return;
        }
        if(args.length==1&&args[0].equals("reinforce")){
            if(!population.reinforce(activeCount()))throw new CommandException("AI capacity full (active + queued reinforcements, maximum 6)");
            sender.sendMessage(new TextComponentString("One NEW human AI reinforcement queued; pending="+population.pendingReinforcements()+". Hourly faction cooldown and safe loaded site required; no retired AI will return."));return;
        }
        if(args.length==2&&args[0].equals("diagnose")){
            SurvivorPlayer bot=bots.get(key(args[1]));
            if(bot==null)throw new CommandException("AI survivor not active");
            sender.sendMessage(new TextComponentString(bot.developerReport()));return;
        }
        if(args.length==2 && args[0].equals("progress")){
            SurvivorPlayer bot=bots.get(key(args[1]));
            if(bot==null)throw new CommandException("AI survivor not active; use /manhuntai parked or /manhuntai list");
            for(String line:bot.progressReport().split("\n"))sender.sendMessage(new TextComponentString(line));
            return;
        }
        if(args.length==2 && args[0].equals("population")&&args[1].equals("status")){
            sender.sendMessage(new TextComponentString("Population: humans="+activeHumans()+"/"+population.target()+"; vagrants="+activeVagrants()+"/1; "+population.status(server)));return;
        }
        if(args.length==2 && args[0].equals("population")){
            if(args[1].equals("off"))population.configure(false,population.target());
            else if(args[1].equals("on"))population.configure(true,population.target()==0?4:population.target());
            else {int count=parseInt(args[1],0,MAX);population.configure(count>0,count);}
            sender.sendMessage(new TextComponentString("Automatic AI population: "+population.enabled()+" / target "+population.target()));return;
        }
        if((args.length==5&&args[0].equals("lava"))||(args.length==7&&args[0].equals("defense"))||(args.length==3&&args[0].equals("defense")&&args[2].equals("clear"))){
            SurvivorPlayer bot=bots.get(key(args[1]));
            if(bot==null||sender.getEntityWorld()!=bot.world)throw new CommandException("AI must be in the same dimension");
            if(args.length==3){bot.clearDefense();sender.sendMessage(new TextComponentString("Defense service cleared"));return;}
            BlockPos pos=parseBlockPos(sender,args,2,false);
            if(args[0].equals("lava")){
                if(!bot.requestLava(pos))throw new CommandException("Requires a carried lava bucket, contained stone basin, safe area and permission");
            }else{
                net.minecraft.util.EnumFacing face=net.minecraft.util.EnumFacing.byName(args[6].toLowerCase(java.util.Locale.ROOT));
                if(face==null||!bot.registerDefense(pos,new ResourceLocation(args[5]),face))throw new CommandException("Requires a preconfigured OMT base, accepted sided inventory, valid ammo ID and permission");
            }
            sender.sendMessage(new TextComponentString("Infrastructure job queued; normal game rules apply"));return;
        }
        if(args.length==2 && args[0].equals("squadbuild")){
            SurvivorPlayer leader=bots.get(key(args[1]));
            if(leader==null||leader.world!=sender.getEntityWorld())throw new CommandException("AI leader must be in this dimension");
            var team=new ArrayList<SurvivorPlayer>();
            team.add(leader);
            for(SurvivorPlayer bot:bots.values()){
                if(bot!=leader&&bot.isEntityAlive()&&bot.world==leader.world&&bot.homePosition().distanceSq(leader.homePosition())<=16&&bot.getDistanceSq(leader)<=144)team.add(bot);
            }
            for(int i=0;i<team.size();i++)team.get(i).queueShelter(leader.homePosition(),i,team.size(),2);
            sender.sendMessage(new TextComponentString("Shared 5x5 two-level wall plan: "+team.size()+" AI workers, 30 blocks, open entrance; actual supplies required."));return;
        }
        if(args.length==1 && args[0].equals("parked")){
            if(!(sender.getEntityWorld() instanceof WorldServer world))throw new CommandException("Server world required");
            var parkedNames=SurvivorRoster.get(world).names();parkedNames.removeIf(k->bots.containsKey(k));
            sender.sendMessage(new TextComponentString("Parked across dimensions: "+parkedNames));return;
        }
        if(args.length==1 && args[0].equals("pause")){
            population.configure(false,population.target());population.pauseRespawns(true);
            int parked=0;
            java.util.List<String> failed=new ArrayList<>();
            for(SurvivorPlayer bot:new ArrayList<>(bots.values())){
                try{if(park(server,bot)){population.suppress(bot.getName());parked++;}
                    else failed.add(bot.getName());}
                catch(RuntimeException|LinkageError e){failed.add(bot.getName());AutomataMod.LOGGER.warn("Could not safely park "+bot.getName(),e);}
            }
            sender.sendMessage(new TextComponentString("AI paused; saved and parked: "+parked+"; remaining active: "+bots.size()+(failed.isEmpty()?"":"; failed: "+String.join(", ",failed))));
            return;
        }
        if(args.length==2 && args[0].equals("park")){
            SurvivorPlayer bot=bots.get(key(args[1]));
            if(bot==null)throw new CommandException("AI survivor not found");
            if(!park(server,bot))throw new CommandException("Snapshot unavailable or roster full");
            population.suppress(bot.getName());
            sender.sendMessage(new TextComponentString("AI parked: "+args[1]));return;
        }
        if((args.length==2||args.length==5)&&args[0].equals("resume")){
            if(!(sender.getEntityWorld() instanceof WorldServer commandWorld))throw new CommandException("Server world required");
            String k=key(args[1]);var roster=SurvivorRoster.get(commandWorld);
            if(roster.retired(k))throw new CommandException("AI survivor permanently retired this season");
            var snapshot=roster.snapshot(k);
            if(snapshot==null)throw new CommandException("No saved AI session");
            boolean relocated=args.length==5;
            int dim=SurvivorRoster.dimension(snapshot);
            WorldServer world=commandWorld;
            if(!relocated){
                world=loginWorld(server,dim);
                if(world==null)throw new CommandException("Saved dimension unavailable: "+dim);
            }else if(dim!=world.provider.getDimension()){
                throw new CommandException("Saved in dimension "+dim+"; resume without coordinates first");
            }
            BlockPos pos=relocated?parseBlockPos(sender,args,2,false):SurvivorRoster.position(snapshot);
            if(!restoreParked(server,world,k,pos,relocated))throw new CommandException("AI login failed: capacity, identity, dimension or physical collision; snapshot preserved");
            population.unsuppress(k);
            sender.sendMessage(new TextComponentString("Resumed "+args[1]+" at "+bots.get(k).getPosition()+"; inventory and faction preserved"));return;
        }
        if((args.length==2&&args[0].equals("furnace"))||(args.length==3&&args[0].equals("smelt"))){
            SurvivorPlayer bot=bots.get(key(args[1]));
            if(bot==null)throw new CommandException("AI survivor not found");
            if(sender.getEntityWorld()!=bot.world)throw new CommandException("Same dimension required");
            if(args[0].equals("furnace")){
                if(!bot.furnaceStation())throw new CommandException("Needs carried furnace and a permitted placement");
            }else if(!bot.smelt(new ResourceLocation(args[2])))throw new CommandException("Needs smeltable carried item and no pending furnace job");
            sender.sendMessage(new TextComponentString("Production task queued"));return;
        }
        if(args.length==3&&args[0].equals("vehicle")){
            SurvivorPlayer bot=bots.get(key(args[1]));
            if(bot==null||!bot.vehicleGoal(new ResourceLocation(args[2])))throw new CommandException("Unknown registered MCHeli vehicle recipe");
            sender.sendMessage(new TextComponentString("Vehicle drafting task queued"));return;
        }
        if(args.length==5&&args[0].equals("preparearena")){
            SurvivorPlayer bot=bots.get(key(args[1]));
            if(bot==null||bot.world!=sender.getEntityWorld()||!bot.prepareArena(parseBlockPos(sender,args,2,false)))throw new CommandException("Requires loaded open sky site near agent home");
            sender.sendMessage(new TextComponentString("Arena preparation queued. Beacon placement starts the global event; operator must authorize it."));return;
        }
        if(args.length==4&&args[0].equals("arena")){
            BlockPos p=parseBlockPos(sender,args,1,false);
            sender.sendMessage(new TextComponentString("OverLast arena: "+SurvivorFinalBattle.validate(sender.getEntityWorld(),p)));return;
        }
        if(args.length==3&&args[0].equals("backfill")){
            SurvivorPlayer bot=bots.get(key(args[1]));if(bot==null)throw new CommandException("AI survivor not found");
            if(!args[2].equals("on")&&!args[2].equals("off"))throw new CommandException(getUsage(sender));
            bot.backfill(args[2].equals("on"));sender.sendMessage(new TextComponentString("Backfill "+args[2]));return;
        }
        if(args.length==8&&args[0].equals("excavate")){
            SurvivorPlayer bot=bots.get(key(args[1]));if(bot==null)throw new CommandException("AI survivor not found");
            try{bot.orders().excavate(new BlockPos(parseInt(args[2],-29999984,29999984),parseInt(args[3],1,254),parseInt(args[4],-29999984,29999984)),new BlockPos(parseInt(args[5],-29999984,29999984),parseInt(args[6],1,254),parseInt(args[7],-29999984,29999984)));}
            catch(IllegalArgumentException e){throw new CommandException("Excavation rejected: "+e.getMessage());}
            bot.cancelPlanning();sender.sendMessage(new TextComponentString(bot.orders().status()));return;
        }
        if(args.length==11&&args[0].equals("courier")){
            SurvivorPlayer bot=bots.get(key(args[1]));if(bot==null)throw new CommandException("AI survivor not found");
            var item=net.minecraftforge.fml.common.registry.ForgeRegistries.ITEMS.getValue(new ResourceLocation(args[8]));
            if(item==null||item==net.minecraft.init.Items.AIR)throw new CommandException("Unknown item");
            try{bot.orders().courier(new BlockPos(parseInt(args[2],-29999984,29999984),parseInt(args[3],1,254),parseInt(args[4],-29999984,29999984)),new BlockPos(parseInt(args[5],-29999984,29999984),parseInt(args[6],1,254),parseInt(args[7],-29999984,29999984)),new ItemStack(item,1,parseInt(args[9],0,32767)),parseInt(args[10],1,64));}
            catch(IllegalArgumentException e){throw new CommandException("Courier rejected: "+e.getMessage());}
            bot.cancelPlanning();sender.sendMessage(new TextComponentString(bot.orders().status()));return;
        }
        if(args.length>=5&&args.length<=7&&args[0].equals("explore")){
            SurvivorPlayer bot=bots.get(key(args[1]));if(bot==null)throw new CommandException("AI survivor not found");
            if(args.length==7&&!args[6].equals("invert"))throw new CommandException(getUsage(sender));
            try{bot.orders().explore(new BlockPos(parseInt(args[3],-29999700,29999700),bot.getPosition().getY(),parseInt(args[4],-29999700,29999700)),parseInt(args[2],1,16),args.length>=6?args[5]:null,args.length==7);}
            catch(java.io.IOException|IllegalArgumentException e){throw new CommandException("Explore rejected: "+e.getMessage());}
            sender.sendMessage(new TextComponentString(bot.orders().status()));return;
        }
        if(args.length>=4&&args[0].equals("nav")){
            SurvivorPlayer bot=bots.get(key(args[1]));if(bot==null)throw new CommandException("AI survivor not found");
            try{bot.orders().custom(String.join(" ",java.util.Arrays.copyOfRange(args,2,args.length)));}
            catch(IllegalArgumentException e){throw new CommandException("Navigation goal rejected: "+e.getMessage());}
            sender.sendMessage(new TextComponentString(bot.orders().status()));return;
        }
        if((args.length==6||args.length==7)&&args[0].equals("farm")){
            SurvivorPlayer bot=bots.get(key(args[1]));if(bot==null)throw new CommandException("AI survivor not found");
            if(args.length==7&&!args[6].equals("fertilize"))throw new CommandException(getUsage(sender));
            BlockPos center=new BlockPos(parseInt(args[3],-29999984,29999984),parseInt(args[4],4,251),parseInt(args[5],-29999984,29999984));
            if(!bot.world.getWorldBorder().contains(center))throw new CommandException("Farm outside world border");
            bot.orders().farm(center,parseInt(args[2],1,24),args.length==7);sender.sendMessage(new TextComponentString("Farm process queued"));return;
        }
        if((args.length==5&&args[0].equals("goto"))||(args.length==3&&args[0].equals("follow"))||(args.length==2&&args[0].equals("orderclear"))||(args.length==9&&args[0].equals("chest"))){
            SurvivorPlayer bot=bots.get(key(args[1]));if(bot==null)throw new CommandException("AI survivor not found");
            switch(args[0]){
                case "goto" -> bot.orders().go(new BlockPos(parseInt(args[2],-29999984,29999984),parseInt(args[3],1,254),parseInt(args[4],-29999984,29999984)));
                case "follow" -> {EntityPlayerMP target=server.getPlayerList().getPlayerByUsername(args[2]);if(target==null)target=bots.get(key(args[2]));if(!bot.orders().follow(target))throw new CommandException("Follow requires a living friendly player in the same dimension");}
                case "orderclear" -> bot.orders().clear();
                case "chest" -> {
                    if(!args[2].equals("take")&&!args[2].equals("store"))throw new CommandException(getUsage(sender));
                    var item=net.minecraftforge.fml.common.registry.ForgeRegistries.ITEMS.getValue(new ResourceLocation(args[6]));
                    if(item==null||item==net.minecraft.init.Items.AIR)throw new CommandException("Unknown item");
                    bot.orders().chest(new BlockPos(parseInt(args[3],-29999984,29999984),parseInt(args[4],1,254),parseInt(args[5],-29999984,29999984)),new ItemStack(item,1,parseInt(args[7],0,32767)),args[2].equals("take"),parseInt(args[8],1,64));
                }
            }
            bot.cancelPlanning();sender.sendMessage(new TextComponentString(bot.orders().status()));return;
        }
        if((args.length==3||args.length==5)&&args[0].equals("collect")){
            SurvivorPlayer bot=bots.get(key(args[1]));if(bot==null)throw new CommandException("AI survivor not found");
            if(args.length==3&&args[2].equals("clear"))bot.clearCollect();
            else if(args.length!=5||!bot.collect(new net.minecraft.util.ResourceLocation(args[2]),parseInt(args[3],0,32767),parseInt(args[4],1,64)))throw new CommandException("Invalid collection goal");
            sender.sendMessage(new TextComponentString("Collection goal updated"));return;
        }
        if(args.length==11&&args[0].equals("shape")){
            SurvivorPlayer bot=bots.get(key(args[1]));if(bot==null)throw new CommandException("AI survivor not found");
            try{bot.schematic().startShape(args[2],args[3],parseInt(args[4],0,15),parseInt(args[8],1,32),parseInt(args[9],1,32),parseInt(args[10],1,32),new BlockPos(parseInt(args[5],-29999984,29999984),parseInt(args[6],1,223),parseInt(args[7],-29999984,29999984)));}
            catch(java.io.IOException|RuntimeException e){throw new CommandException("Shape rejected: "+e.getMessage());}
            sender.sendMessage(new TextComponentString(bot.schematic().status()));return;
        }
        if((args.length==3||args.length==6)&&args[0].equals("schematic")){
            SurvivorPlayer bot=bots.get(key(args[1]));if(bot==null)throw new CommandException("AI survivor not found");
            if(args.length==3){
                switch(args[2]){case "pause" -> bot.schematic().pause(true);case "resume" -> bot.schematic().pause(false);case "clear" -> bot.schematic().clear();default -> throw new CommandException(getUsage(sender));}
            }else{
                try{bot.schematic().start(args[2],new BlockPos(parseInt(args[3],-29999984,29999984),parseInt(args[4],1,223),parseInt(args[5],-29999984,29999984)));}
                catch(java.io.IOException|RuntimeException e){throw new CommandException("Schematic rejected: "+e.getMessage());}
            }
            sender.sendMessage(new TextComponentString(bot.schematic().status()));return;
        }
        if(args.length==3&&args[0].equals("journey")){
            SurvivorPlayer bot=bots.get(key(args[1]));if(bot==null)throw new CommandException("AI survivor not found");
            int dim=parseInt(args[2],-1,1);
            if(!bot.journey().request(dim))throw new CommandException("Invalid journey dimension");
            sender.sendMessage(new TextComponentString("Journey assigned: "+dim+"; existing portals only"));return;
        }
        if(args.length==3 && args[0].equals("goal")){
            SurvivorPlayer bot=bots.get(key(args[1]));
            if(bot==null)throw new CommandException("AI survivor not found");
            if(args[2].equals("clear")){bot.clearTechGoal();return;}
            if(!bot.techGoal(new ResourceLocation(args[2])))throw new CommandException("Unknown or disallowed technology goal");
            sender.sendMessage(new TextComponentString("Goal queued; enable autonomous work with /manhuntai auto "+args[1]+" on"));return;
        }
        if(args.length==3 && args[0].equals("industry")){
            SurvivorPlayer bot=bots.get(key(args[1]));
            if(bot==null)throw new CommandException("AI survivor not found");
            if(!args[2].equals("on")&&!args[2].equals("off"))throw new CommandException("Expected on/off");
            bot.industry(args[2].equals("on"));
            sender.sendMessage(new TextComponentString("Industrial progression "+args[2]+"; requires autonomous work enabled"));return;
        }
        if(args.length==3 && args[0].equals("auto")){
            SurvivorPlayer bot=bots.get(key(args[1]));
            if(bot==null)throw new CommandException("AI survivor not found");
            if(!args[2].equals("on")&&!args[2].equals("off"))throw new CommandException("Expected on/off");
            bot.autonomous(args[2].equals("on"));
            sender.sendMessage(new TextComponentString(bot.getName()+": autonomous work "+args[2]+" (local protected area only)"));return;
        }
        if (args.length >= 2 && (args[0].equals("craft") || args[0].equals("place") || args[0].equals("supply") || args[0].equals("fortify"))) {
            SurvivorPlayer bot = bots.get(key(args[1]));
            if (bot == null) throw new CommandException("AI survivor not found");
            if (sender.getEntityWorld() != bot.world) throw new CommandException("Same dimension required");
            if (args[0].equals("fortify") && args.length==2) {
                bot.fortify(); sender.sendMessage(new TextComponentString("5x5 perimeter queued; uses actual carried full blocks")); return;
            }
            if (args[0].equals("craft") && args.length==3) {
                if (!SurvivorCrafting.craft(bot,new ResourceLocation(args[2]))) throw new CommandException("Recipe not supported, insufficient ingredients or space");
                sender.sendMessage(new TextComponentString("Crafted: " + args[2])); return;
            }
            if (args[0].equals("place") && (args.length==5 || args.length==6)) {
                BlockPos p = parseBlockPos(sender,args,2,false);
                if(!bot.requestBuild(p,args.length==6 ? new ResourceLocation(args[5]) : null)) throw new CommandException("Invalid or protected build target");
                sender.sendMessage(new TextComponentString("Placement queued, requires real materials and line of sight")); return;
            }
            if (args[0].equals("supply") && args.length==2 && sender instanceof EntityPlayerMP player && player.getDistanceSq(bot)<=16) {
                ItemStack held=player.getHeldItemMainhand();
                if (held.isEmpty()) throw new CommandException("Hold item to transfer");
                int before=held.getCount(); ItemStack moved=held.copy();
                bot.inventory.addItemStackToInventory(moved);
                int transferred=before-moved.getCount();
                if(transferred<=0) throw new CommandException("AI inventory full");
                held.shrink(transferred); player.inventory.markDirty(); bot.inventory.markDirty();
                sender.sendMessage(new TextComponentString("Transferred " + transferred)); return;
            }
            throw new CommandException(getUsage(sender));
        }
        if (args.length == 1 && args[0].equals("list")) {
            sender.sendMessage(new TextComponentString("AI survivors: " + bots.size() + "/" + MAX
                + " | population="+population.enabled()+"/"+population.target()+" | AI avg " + String.format(java.util.Locale.ROOT,"%.2f",meanAiMs) + " ms | tick interval " + String.format(java.util.Locale.ROOT,"%.1f",meanTickMs) + " ms | degraded=" + stressed));
            if(server.getWorld(0)!=null)sender.sendMessage(new TextComponentString("Permanently retired AI: "+SurvivorRoster.get(server.getWorld(0)).retiredNames()));
            sender.sendMessage(new TextComponentString("Population: "+population.status(server)));
            sender.sendMessage(new TextComponentString(SurvivorWorldAtlas.status(server)));
            sender.sendMessage(new TextComponentString("Ollama setup: "+SurvivorOllamaRuntime.status()));
            sender.sendMessage(new TextComponentString("Ollama dialogue: "+dialogue.status()+" | strategy: "+SurvivorNeuralPlanner.connectionStatus()));
            for (SurvivorPlayer bot : bots.values()) sender.sendMessage(new TextComponentString(bot.getName() + " " + bot.activity() + " HP=" + bot.getHealth()+" "+bot.infrastructureStatus()));
            return;
        }
        if (args.length == 1 && args[0].equals("clear")) { population.configure(false,population.target());population.pauseRespawns(true);WorldServer ow=server.getWorld(0);if(ow!=null){var roster=SurvivorRoster.get(ow);for(String k:roster.pendingDeaths())roster.acknowledgeRespawn(k);}for(SurvivorPlayer b:bots.values())SurvivorRoster.get((WorldServer)b.world).forget(key(b.getName()));clear(server); return; }
        if (args.length == 2 && args[0].equals("remove")) {
            SurvivorPlayer bot = bots.get(key(args[1]));
            if (bot == null){
                var roster=SurvivorRoster.get(server.getWorld(0));String k=key(args[1]);
                if(!roster.death(k).getBoolean("pending"))throw new CommandException("AI survivor not found");
                population.suppress(k);roster.acknowledgeRespawn(k);updateTabIndicators(server);updateAgentStatus(server);sender.sendMessage(new TextComponentString("Pending respawn canceled"));return;
            }
            population.suppress(bot.getName());SurvivorRoster.get((WorldServer)bot.world).forget(key(bot.getName()));remove(server, bot); return;
        }
        if (args.length != 2 || !args[0].equals("spawn") || !args[1].matches("[A-Za-z0-9_]{1,13}")) throw new CommandException(getUsage(sender));
        if (bots.size() >= MAX) throw new CommandException("AI survivor limit reached");
        String name = plainName(args[1]);
        if(name.isEmpty())throw new CommandException("Empty agent name");
        if (bots.containsKey(key(name)) || server.getPlayerList().getPlayerByUsername(name) != null) throw new CommandException("Name already in use");
        if (!(sender.getEntityWorld() instanceof WorldServer world)) throw new CommandException("Server world required");
        if(SurvivorRoster.get(world).retired(key(name)))throw new CommandException("AI survivor permanently retired this season");
        BlockPos pos = sender.getPosition();
        var saved=SurvivorRoster.get(world).snapshot(key(name));
        if(saved!=null){
            if(SurvivorRoster.dimension(saved)!=world.provider.getDimension())throw new CommandException("AI saved in another dimension; use resume "+name);
            if(!restoreParked(server,world,key(name),pos,true))throw new CommandException("AI login failed; snapshot preserved");
            population.unsuppress(name);
            sender.sendMessage(new TextComponentString("Resumed "+name+" at "+bots.get(key(name)).getPosition()+"; inventory and faction preserved"));return;
        }
        SurvivorRoster roster=SurvivorRoster.get(world);var death=roster.death(key(name));
        if(death.getBoolean("pending"))throw new CommandException("AI is awaiting its scheduled safe respawn");
        boolean vagrant=roster.vagrant(key(name),death);
        if(!roster.admissionReady(vagrant,System.currentTimeMillis()))throw new CommandException("Faction recruitment cooldown: "+Math.max(0,(roster.nextAdmission(vagrant)-System.currentTimeMillis()+999)/1000)+"s remaining");
        if(vagrant?activeVagrants()>0:activeHumans()>=5)throw new CommandException("Faction AI limit reached");
        UUID uuid = UUID.nameUUIDFromBytes(("ManhuntAI:" + name).getBytes(StandardCharsets.UTF_8));
        SurvivorPlayer bot = new SurvivorPlayer(server, world, new GameProfile(uuid, name), pos);
        if(roster.recruited(key(name)))bot.inventory.clear();
        if(!prepareLogin(world,bot)){bot.cancelPlanning();throw new CommandException("Could not load a collision-free login position");}
        activate(server,world,bot);roster.markRecruited(key(name));roster.acknowledgeRespawn(key(name));roster.deferAdmission(com.x4yi.automata.compat.ManhuntCompat.isParasite(bot),System.currentTimeMillis());population.unsuppress(name);
        sender.sendMessage(new TextComponentString("Spawned " + name + " (AI, not counted as an authenticated user)"));
    }
    static boolean standable(WorldServer world,BlockPos pos){return SurvivorTerrain.stand(world,pos);}
    int activeCount(){return bots.size();}
    int activeVagrants(){int count=0;for(SurvivorPlayer b:bots.values())if(b.isEntityAlive()&&com.x4yi.automata.compat.ManhuntCompat.isParasite(b))count++;return count;}
    int activeHumans(){int count=0;for(SurvivorPlayer b:bots.values())if(b.isEntityAlive()&&!com.x4yi.automata.compat.ManhuntCompat.isParasite(b))count++;return count;}
    boolean activeName(String name){return bots.containsKey(key(name));}
    boolean parkedElsewhere(MinecraftServer server,String k){var n=SurvivorRoster.get(server.getWorld(0)).snapshot(k);return n!=null&&SurvivorRoster.dimension(n)!=0;}
    BlockPos overworldCamp(WorldServer world){for(SurvivorPlayer bot:bots.values())if(bot.world==world&&bot.isEntityAlive()&&!com.x4yi.automata.compat.ManhuntCompat.isParasite(bot))return bot.homePosition();return null;}
    BlockPos broAnchor(WorldServer world){
        for(EntityPlayerMP p:world.getMinecraftServer().getPlayerList().getPlayers())
            if(p.world==world&&SurvivorContacts.alias(p.getName()).equals("BRO")&&SurvivorContacts.friendly(p))return p.getPosition();
        return null;
    }
    java.util.List<BlockPos> safeHumanAnchors(WorldServer world){
        var out=new ArrayList<BlockPos>();
        for(EntityPlayerMP p:world.getMinecraftServer().getPlayerList().getPlayers()){
            if(p.world==world&&p.isEntityAlive()&&!p.isSpectator()&&!com.x4yi.automata.compat.ManhuntCompat.isParasite(p)&&!com.x4yi.automata.compat.ManhuntCompat.isHostile(p)&&out.size()<12)out.add(p.getPosition());
        }
        return out;
    }
    boolean homeTooClose(WorldServer world,BlockPos p){for(SurvivorPlayer bot:bots.values())if(bot.world==world&&bot.homePosition().distanceSq(p)<36)return true;return false;}
    boolean occupied(WorldServer world,BlockPos p){for(SurvivorPlayer bot:bots.values())if(bot.world==world&&bot.getDistanceSqToCenter(p)<16)return true;return false;}
    boolean autoSpawn(MinecraftServer server,WorldServer world,String name,BlockPos pos,boolean siegeKit)throws CommandException{
        return autoSpawn(server,world,name,pos,siegeKit,false);
    }
    boolean autoSpawn(MinecraftServer server,WorldServer world,String name,BlockPos pos,boolean siegeKit,boolean vagrant)throws CommandException{
        name=plainName(name);
        if(vagrant&&activeVagrants()>0)return false;
        String k=key(name);if(SurvivorRoster.get(world).retired(k)||bots.size()>=MAX||activeName(name)||server.getPlayerList().getPlayerByUsername(name)!=null||pos==null)return false;
        if(!HumanRespawnPolicy.admitRecruit(pos,vagrant,site->safeHumanAdmission(world,site)))return false;
        UUID uuid=UUID.nameUUIDFromBytes(("ManhuntAI:"+name).getBytes(StandardCharsets.UTF_8));
        SurvivorPlayer bot=new SurvivorPlayer(server,world,new GameProfile(uuid,name),pos);
        if(!prepareRespawnLogin(world,bot,!vagrant)){bot.cancelPlanning();return false;}
        SurvivorRoster roster=SurvivorRoster.get(world);
        if(roster.recruited(k)){bot.inventory.clear();}
        else if(siegeKit&&!vagrant)bot.equipSiegeStarter();
        bot.autonomous(true);bot.industry(!vagrant);
        if(vagrant){if(!SurvivorFaction.vagrant(bot)){bot.cancelPlanning();return false;}activate(server,world,bot,false);}
        else activate(server,world,bot);
        roster.markRecruited(k);roster.acknowledgeRespawn(k);roster.deferAdmission(vagrant,System.currentTimeMillis());return true;
    }
    boolean respawnDead(MinecraftServer server,WorldServer world,String k,String name,net.minecraft.nbt.NBTTagCompound death,boolean allowEscape)throws CommandException{
        if(SurvivorRoster.get(world).retired(k)||!name.matches("[A-Za-z0-9_]{1,16}")||!key(name).equals(k)||activeName(name)||bots.size()>=MAX||server.getPlayerList().getPlayerByUsername(name)!=null)return false;
        var roster=SurvivorRoster.get(world);
        boolean savedVagrant=roster.vagrant(k,death);
        List<HumanRespawnPolicy.FatalSite> bad=respawnHazards(world,death);
        BlockPos bed=death.hasKey("bed")?BlockPos.fromLong(death.getLong("bed")):null;
        BlockPos bedSpawn=bed!=null&&validLoginCoordinates(bed.getX()+.5,bed.getY(),bed.getZ()+.5)
            &&world.isAreaLoaded(bed.add(-3,-1,-3),bed.add(3,2,3))
            ?net.minecraft.entity.player.EntityPlayer.getBedSpawnLocation(world,bed,false):null;
        BlockPos ordinary=bedSpawn!=null?bedSpawn:world.getSpawnPoint();
        BlockPos pos=null;
        boolean escaped=false;
        if(!savedVagrant&&allowEscape&&death.getBoolean("srpEscapeOffered")&&SurvivorSrpEscape.active()){
            BlockPos dest=null;
            if(death.getBoolean("srpEscapeAttempted")){
                if(death.hasKey("srpEscapeDestination"))dest=BlockPos.fromLong(death.getLong("srpEscapeDestination"));
            }else{
                roster.markEscapeAttempt(k,null);
                dest=SurvivorSrpEscape.destination(world,ordinary);
                if(dest!=null&&validLoginCoordinates(dest.getX()+.5,dest.getY(),dest.getZ()+.5))roster.markEscapeAttempt(k,dest);else dest=null;
            }
            if(dest!=null&&respawnPossible(world,dest,false,bad)){pos=dest;escaped=true;}
        }
        if(pos==null&&respawnPossible(world,ordinary,savedVagrant,bad))pos=ordinary;
        if(pos==null){
            BlockPos origin=ordinary;
            if(savedVagrant&&death.hasKey("home")&&death.getInteger("dim")==world.provider.getDimension()){
                BlockPos prior=BlockPos.fromLong(death.getLong("home"));
                if(world.isBlockLoaded(prior))origin=prior;
            }
            long pass=respawnTerrainPasses.getOrDefault(k,0L);
            if(respawnTerrainPasses.size()>=256&&!respawnTerrainPasses.containsKey(k))respawnTerrainPasses.clear();
            respawnTerrainPasses.put(k,pass+1);
            pos=scanLoadedAdmission(world,origin,pass,savedVagrant,bad,false);
            if(pos==null)return false;
        }
        UUID uuid;
        try{uuid=UUID.fromString(death.getString("uuid"));}catch(IllegalArgumentException ex){uuid=UUID.nameUUIDFromBytes(("ManhuntAI:"+name).getBytes(StandardCharsets.UTF_8));}
        var profile=new GameProfile(uuid,name);
        SurvivorPlayer bot=respawnPlayer(server,world,profile,pos,bedSpawn==null?null:bed,death);
        if(!prepareRespawnLogin(world,bot,true)){bot.cancelPlanning();return false;}
        if(!roster.restoreFaction(k,bot,death,!roster.vagrant(k,death))
            ||com.x4yi.automata.compat.ManhuntCompat.isParasite(bot)!=roster.vagrant(k,death)){
            bot.cancelPlanning();throw new CommandException("Saved Cotesia faction could not be restored; respawn deferred");
        }
        boolean vagrant=com.x4yi.automata.compat.ManhuntCompat.isParasite(bot);
        if(vagrant&&activeVagrants()>0){bot.cancelPlanning();return false;}
        SurvivorRoster.restoreDeathGoals(bot,death);
        activate(server,world,bot,false,true);
        roster.markRecruited(k);roster.acknowledgeRespawn(k);
        respawnTerrainPasses.remove(k);
        SurvivorTelemetry.event("respawn",bot,escaped?"srp_escape":"");
        SurvivorTrace.event(bot,"death_adaptation","cause="+death.getString("cause")+" used_lives="+death.getInteger("count")+" nearby_deaths="+death.getInteger("nearbyDeaths"));
        if(escaped)AutomataMod.LOGGER.info("Manhunt AI {} accepted native SRP escape offer",name);
        return true;
    }
    private static SurvivorPlayer respawnPlayer(MinecraftServer server,WorldServer world,GameProfile profile,
                                                 BlockPos pos,BlockPos bed,net.minecraft.nbt.NBTTagCompound death){
        SurvivorPlayer bot=new SurvivorPlayer(server,world,profile,pos);
        bot.inventory.clear();
        bot.autonomous(!death.hasKey("autonomous")||death.getBoolean("autonomous"));
        bot.industry(!death.hasKey("industry")||death.getBoolean("industry"));
        bot.backfill(death.getBoolean("backfill"));
        if(bed!=null)bot.setSpawnPoint(bed,false);
        return bot;
    }
    private static boolean prepareRespawnLogin(WorldServer world,SurvivorPlayer bot,boolean safeFallback){
        // No vertical escape shim: the checked site must be the actual login position and home.
        return safeFallback?world.getCollisionBoxes(bot,bot.getEntityBoundingBox()).isEmpty():prepareLogin(world,bot);
    }
    private final Map<String,Long> respawnTerrainPasses=new LinkedHashMap<>();
    private static HumanRespawnPolicy.Site respawnSite(BlockPos p){
        return new HumanRespawnPolicy.Site(p.getX(),p.getY(),p.getZ());
    }
    private static List<HumanRespawnPolicy.FatalSite> respawnHazards(WorldServer world,net.minecraft.nbt.NBTTagCompound d){
        int dim=world.provider.getDimension();
        var out=new ArrayList<HumanRespawnPolicy.FatalSite>();
        if(d.hasKey("pos")&&d.getInteger("dim")==dim)out.add(new HumanRespawnPolicy.FatalSite(respawnSite(BlockPos.fromLong(d.getLong("pos"))),false));
        var entries=d.getTagList("recentDeaths",10);
        var sites=new ArrayList<HumanRespawnPolicy.Site>();
        for(int i=Math.max(0,entries.tagCount()-12);i<entries.tagCount();i++){
            var e=entries.getCompoundTagAt(i);
            if(e.hasKey("pos")&&e.getInteger("dim")==dim)sites.add(respawnSite(BlockPos.fromLong(e.getLong("pos"))));
        }
        for(var site:sites){
            int cluster=0;
            for(var p:sites)if(!HumanRespawnPolicy.avoids(site,List.of(new HumanRespawnPolicy.FatalSite(p,false))))cluster++;
            out.add(new HumanRespawnPolicy.FatalSite(site,cluster>=2));
        }
        return out;
    }
    private boolean respawnPossible(WorldServer world,BlockPos p,boolean vagrant,List<HumanRespawnPolicy.FatalSite> dangers){
        return HumanRespawnPolicy.avoids(respawnSite(p),dangers)&&safeAdmission(world,p,vagrant);
    }
    BlockPos scanLoadedAdmission(WorldServer world,BlockPos origin,long pass,boolean vagrant,
                                 List<HumanRespawnPolicy.FatalSite> dangers,boolean fresh){
        var site=HumanRespawnPolicy.search(respawnSite(origin),pass,dangers,
            c->{var chunk=world.getChunkProvider().getLoadedChunk(c.x()>>4,c.z()>>4);
                return chunk==null?-1:chunk.getHeightValue(c.x()&15,c.z()&15);},
            c->{BlockPos p=respawnBlock(c);
                if(fresh&&homeTooClose(world,p))return false;
                return safeAdmission(world,p,vagrant);});
        return site==null?null:respawnBlock(site);
    }
    private static BlockPos respawnBlock(HumanRespawnPolicy.Site site){return new BlockPos(site.x(),site.y(),site.z());}
    boolean safeHumanAdmission(WorldServer world,BlockPos at){return safeAdmission(world,at,false);}
    private boolean safeAdmission(WorldServer world,BlockPos at,boolean vagrant){
        if(at.getY()<1||at.getY()>253)return false;
        return HumanRespawnPolicy.safeSite(respawnSite(at),cell->cleanRespawnBlock(world,respawnBlock(cell),vagrant),
            cell->standingRespawnCell(world,respawnBlock(cell),vagrant),cell->respawnClearOfEntities(world,respawnBlock(cell),vagrant));
    }
    private boolean respawnClearOfEntities(WorldServer world,BlockPos at,boolean vagrant){
        if(occupied(world,at)||!world.checkNoEntityCollision(respawnBody(at)))return false;
        var radius=new net.minecraft.util.math.AxisAlignedBB(at).grow(12,5,12);
        return world.getEntitiesWithinAABB(net.minecraft.entity.EntityLivingBase.class,radius,e->{
            if(!e.isEntityAlive())return false;
            if(vagrant&&e instanceof net.minecraft.entity.player.EntityPlayer p)
                return !p.isSpectator()&&!com.x4yi.automata.compat.ManhuntCompat.isParasite(p);
            if(vagrant&&!SurvivorParasiteTactics.path(e).isEmpty())return false;
            return com.x4yi.automata.compat.ManhuntCompat.isHostile(e);
        }).isEmpty();
    }
    private static boolean standingRespawnCell(WorldServer world,BlockPos at,boolean vagrant){
        var floor=at.down();
        if(!cleanRespawnBlock(world,floor,vagrant)||!world.getBlockState(floor).isFullCube()
            ||!cleanRespawnBlock(world,at,vagrant)||!cleanRespawnBlock(world,at.up(),vagrant))return false;
        return world.getCollisionBoxes(null,respawnBody(at)).isEmpty();
    }
    private static net.minecraft.util.math.AxisAlignedBB respawnBody(BlockPos at){
        return new net.minecraft.util.math.AxisAlignedBB(at.getX()+.199,at.getY(),at.getZ()+.199,
            at.getX()+.801,at.getY()+1.801,at.getZ()+.801);
    }
    private static boolean cleanRespawnBlock(WorldServer world,BlockPos at,boolean vagrant){
        if(!world.getWorldBorder().contains(at)||SurvivorTerrain.hazardous(world,at))return false;
        var s=world.getBlockState(at);
        var material=s.getMaterial();
        if(material.isLiquid()||material==net.minecraft.block.material.Material.LEAVES)return false;
        var id=s.getBlock().getRegistryName();
        return vagrant||id==null||!("srparasites".equals(id.getNamespace())||"srpcotesia".equals(id.getNamespace()));
    }
    private static WorldServer loginWorld(MinecraftServer server,int dim){
        WorldServer world=net.minecraftforge.common.DimensionManager.getWorld(dim);
        if(world==null&&net.minecraftforge.common.DimensionManager.isDimensionRegistered(dim)&&(dim!=-1||server.getAllowNether())){
            net.minecraftforge.common.DimensionManager.initDimension(dim);
            world=net.minecraftforge.common.DimensionManager.getWorld(dim);
        }
        return world;
    }
    private static boolean validLoginCoordinates(double x,double y,double z){
        return Double.isFinite(x)&&Double.isFinite(y)&&Double.isFinite(z)
            &&Math.abs(x)<=29999984&&Math.abs(z)<=29999984&&Math.abs(y)<=29999984;
    }
    // Vanilla-like login: load/generate destination terrain before testing the body.
    // Water, air, enemies and other players do not prevent login.
    private static boolean prepareLogin(WorldServer world,SurvivorPlayer bot){
        double x=bot.posX,y=bot.posY,z=bot.posZ;
        if(!validLoginCoordinates(x,y,z))return false;
        var box=bot.getEntityBoundingBox();
        int minX=net.minecraft.util.math.MathHelper.floor(box.minX)>>4,maxX=net.minecraft.util.math.MathHelper.floor(box.maxX)>>4;
        int minZ=net.minecraft.util.math.MathHelper.floor(box.minZ)>>4,maxZ=net.minecraft.util.math.MathHelper.floor(box.maxZ)>>4;
        for(int cx=minX;cx<=maxX;cx++)for(int cz=minZ;cz<=maxZ;cz++){
            if(world.getChunkProvider().getLoadedChunk(cx,cz)==null&&world.getChunkProvider().provideChunk(cx,cz)==null)return false;
        }
        for(int i=0;i<257;i++){
            if(world.getCollisionBoxes(null,bot.getEntityBoundingBox()).isEmpty()){
                if(i>0){bot.motionY=0;bot.fallDistance=0;}
                return true;
            }
            if(bot.posY>=256)return false;
            bot.setPosition(x,Math.max(-1,bot.posY+1),z);
        }
        return false;
    }
    boolean autoResume(MinecraftServer server,WorldServer world,String k,BlockPos fallback,boolean restart)throws CommandException{
        var roster=SurvivorRoster.get(world);
        if(roster.retired(k)||roster.death(k).getBoolean("pending"))return false;
        var n=roster.snapshot(k);if(n==null||SurvivorRoster.dimension(n)!=world.provider.getDimension())return false;
        return restoreParked(server,world,k,SurvivorRoster.position(n),false,restart);
    }
    private boolean restoreParked(MinecraftServer server,WorldServer world,String k,BlockPos pos,boolean relocated)throws CommandException{
        return restoreParked(server,world,k,pos,relocated,false);
    }
    private boolean restoreParked(MinecraftServer server,WorldServer world,String k,BlockPos pos,boolean relocated,boolean restart)throws CommandException{
        SurvivorRoster roster=SurvivorRoster.get(world);if(roster.retired(k))return false;var n=roster.snapshot(k);
        if(n==null||pos==null||roster.death(k).getBoolean("pending")||SurvivorRoster.dimension(n)!=world.provider.getDimension())return false;
        String name=plainName(n.getString("name"));
        if(!name.matches("[A-Za-z0-9_]{1,16}")||!key(name).equals(k)||activeName(name)||server.getPlayerList().getPlayerByUsername(name)!=null||bots.size()>=MAX)return false;
        BlockPos home=SurvivorRoster.home(n);
        SurvivorPlayer bot=new SurvivorPlayer(server,world,new GameProfile(SurvivorRoster.uuid(n),name),home);
        bot.setPositionAndRotation(pos.getX()+.5,pos.getY(),pos.getZ()+.5,0,0);
        SurvivorRoster.restore(bot,n);
        if(relocated){
            bot.setPositionAndRotation(pos.getX()+.5,pos.getY(),pos.getZ()+.5,bot.rotationYaw,bot.rotationPitch);
            bot.motionX=bot.motionY=bot.motionZ=0;bot.fallDistance=0;
        }
        if(!(restart?prepareRestartLogin(world,bot):prepareLogin(world,bot))){bot.cancelPlanning();return false;}
        // Keep the original snapshot until activation actually succeeds.
        if(!roster.restoreFaction(k,bot,n,true)){
            bot.cancelPlanning();throw new CommandException("Saved Cotesia faction could not be restored; resume deferred");
        }
        activate(server,world,bot,false);
        roster.markRecruited(k);return true;
    }
    private static boolean prepareRestartLogin(WorldServer world,SurvivorPlayer bot){
        if(!validLoginCoordinates(bot.posX,bot.posY,bot.posZ)||!world.getWorldBorder().contains(bot.getPosition()))return false;
        var box=bot.getEntityBoundingBox();
        int minX=net.minecraft.util.math.MathHelper.floor(box.minX)>>4,maxX=net.minecraft.util.math.MathHelper.floor(box.maxX)>>4;
        int minZ=net.minecraft.util.math.MathHelper.floor(box.minZ)>>4,maxZ=net.minecraft.util.math.MathHelper.floor(box.maxZ)>>4;
        for(int cx=minX;cx<=maxX;cx++)for(int cz=minZ;cz<=maxZ;cz++){
            var provider=world.getChunkProvider();
            if(provider.getLoadedChunk(cx,cz)==null&&provider.loadChunk(cx,cz)==null)return false;
        }
        // Reload only an existing saved chunk. Never generate a new one or raise the bot out of collision.
        return world.getCollisionBoxes(bot,box).isEmpty();
    }
    private static void announceLifecycle(MinecraftServer server,SurvivorPlayer bot,boolean joined){
        var message=new net.minecraft.util.text.TextComponentTranslation(joined?"multiplayer.player.joined":"multiplayer.player.left",bot.getName());
        message.getStyle().setColor(net.minecraft.util.text.TextFormatting.YELLOW);
        for(EntityPlayerMP p:server.getPlayerList().getPlayers())p.sendMessage(message.createCopy());
    }
    // Called only after a genuine vanilla portal collision requested a transfer.
    private boolean advanceJourney(SurvivorPlayer old){
        int dim=old.journey().pendingDimension();if(dim==Integer.MIN_VALUE)return false;
        if(!old.journey().approveTravel())return false;
        WorldServer destination=net.minecraftforge.common.DimensionManager.getWorld(dim);
        if(destination==null&&SurvivorChunkLoader.portalGeneration()&&net.minecraftforge.common.DimensionManager.isDimensionRegistered(dim)&&(dim!=-1||old.getServer().getAllowNether())){
            net.minecraftforge.common.DimensionManager.initDimension(dim);destination=net.minecraftforge.common.DimensionManager.getWorld(dim);
        }
        BlockPos exit=old.journey().findExit(destination,old.ageTicks());if(exit==null||destination==null)return false;
        MinecraftServer server=old.getServer();int sourceDim=old.world.provider.getDimension();
        if(dim==sourceDim||!old.isEntityAlive()||!SurvivorTerrain.stand(destination,exit)
            ||server.getPlayerList().getPlayerByUUID(old.getUniqueID())!=null||destination.getEntityFromUuid(old.getUniqueID())!=null)return false;
        String k=key(old.getName());SurvivorRoster roster=SurvivorRoster.get((WorldServer)old.world);
        if(!roster.park(k,old))return false;
        var snapshot=roster.snapshot(k);var player=snapshot.getCompoundTag("player");player.setInteger("Dimension",dim);snapshot.setTag("player",player);
        SurvivorPlayer replacement=null;boolean spawned=false;
        try{
            replacement=new SurvivorPlayer(server,destination,old.getGameProfile(),old.journey().arrivalHome(dim,exit));
            SurvivorRoster.restore(replacement,snapshot);
            replacement.dimension=dim;
            replacement.setPositionAndRotation(exit.getX()+.5,exit.getY(),exit.getZ()+.5,old.rotationYaw,0);
            replacement.motionX=0;replacement.motionY=0;replacement.motionZ=0;
            replacement.journey().arrived();
            if(!roster.restoreFaction(k,replacement,snapshot,false)||!destination.spawnEntity(replacement)){old.journey().failed();return false;}
            spawned=true;
            if(!roster.park(k,replacement)){destination.removeEntityDangerously(replacement);old.journey().failed();return false;}
            old.cancelPlanning();
            ((WorldServer)old.world).removeEntityDangerously(old);
            bots.put(k,replacement);
        }catch(RuntimeException|LinkageError ex){
            if(spawned&&replacement!=null)destination.removeEntityDangerously(replacement);
            if(old.isEntityAlive())roster.park(k,old);
            old.journey().failed();AutomataMod.LOGGER.warn("AI portal transfer failed",ex);return false;
        }
        try{net.minecraftforge.fml.common.FMLCommonHandler.instance().firePlayerChangedDimensionEvent(replacement,sourceDim,dim);}
        catch(RuntimeException|LinkageError ex){AutomataMod.LOGGER.warn("AI dimension notification failed",ex);}
        AutomataMod.LOGGER.info("AI {} used portal from {} to {}",old.getName(),sourceDim,dim);return true;
    }
    private void activate(MinecraftServer server,WorldServer world,SurvivorPlayer bot)throws CommandException{activate(server,world,bot,true);}
    private void activate(MinecraftServer server,WorldServer world,SurvivorPlayer bot,boolean allowChoice)throws CommandException{activate(server,world,bot,allowChoice,true);}
    private void activate(MinecraftServer server,WorldServer world,SurvivorPlayer bot,boolean allowChoice,boolean announce)throws CommandException{
        String name=bot.getName();
        // Validate before world insertion: vanilla can replace an existing entity on a UUID collision.
        if(!name.matches("[A-Za-z0-9_]{1,16}") || bot.getUniqueID()==null || bots.containsKey(key(name)) || server.getPlayerList().getPlayerByUsername(name)!=null || server.getPlayerList().getPlayerByUUID(bot.getUniqueID())!=null){
            bot.cancelPlanning();throw new CommandException("Invalid or conflicting agent profile");
        }
        for(WorldServer dimension:server.worlds)if(dimension!=null && dimension.getEntityFromUuid(bot.getUniqueID())!=null){
            bot.cancelPlanning();throw new CommandException("Agent UUID already exists in a loaded world");
        }
        SurvivorRoster roster=SurvivorRoster.get(world);
        if(allowChoice&&roster.recruited(key(name))){
            if(!roster.restoreFaction(key(name),bot,roster.death(key(name)),true)){bot.cancelPlanning();throw new CommandException("Existing AI faction could not be restored");}
        }else if(!(allowChoice?SurvivorFaction.human(bot,true):SurvivorFaction.assigned(bot))){bot.cancelPlanning();throw new CommandException("Cotesia faction unavailable; AI not activated");}
        if(com.x4yi.automata.compat.ManhuntCompat.isParasite(bot)&&activeVagrants()>0){bot.cancelPlanning();throw new CommandException("Only one vagrant AI can be active");}
        SurvivorSkins.apply(server,bot.getGameProfile());
        bot.ping=tpsIndicator(meanTickMs);
        broadcast(server, new SPacketPlayerListItem(SPacketPlayerListItem.Action.ADD_PLAYER, bot));
        try {
            if (!world.spawnEntity(bot)) throw new CommandException("AI spawn rejected");
            bots.put(key(name), bot);
            SurvivorRoster.get(world).park(key(name),bot);
            respawningProfiles.remove(key(name));
            if(announcedSessions.add(key(name))){
                SurvivorTelemetry.event("join",bot,"");announceLifecycle(server,bot,true);
            }
            updateAgentStatus(server);
        } catch (RuntimeException | CommandException e) {
            bots.remove(key(name));bot.cancelPlanning();
            world.removeEntityDangerously(bot);
            broadcast(server,new SPacketPlayerListItem(SPacketPlayerListItem.Action.REMOVE_PLAYER,bot));
            throw new CommandException("AI spawn failed: " + e.getMessage());
        }
    }
    private boolean park(MinecraftServer server,SurvivorPlayer bot){
        if(!SurvivorRoster.get((WorldServer)bot.world).park(key(bot.getName()),bot))return false;
        remove(server,bot);return true;
    }
    private boolean shuttingDown;
    public void shutdown(MinecraftServer server){
        if(shuttingDown)return;
        shuttingDown=true;
        if(server!=null)for(SurvivorPlayer bot:new ArrayList<>(bots.values())){
            try{
                if(SurvivorRoster.get((WorldServer)bot.world).parkForShutdown(key(bot.getName()),bot))remove(server,bot);
                else AutomataMod.LOGGER.warn("Could not park AI "+bot.getName());
            }
            catch(RuntimeException ex){AutomataMod.LOGGER.error("AI snapshot failure",ex);}
        }
        clear(server);SurvivorChunkLoader.clear();SurvivorWorldAtlas.clear();population.reset();
        telegramPending.clear();telegramMemory.clear();telegramCooldown.clear();kupolCooldown.clear();lureCounts.clear();lastTelegramAddress.clear();lastTelegramAddressTick.clear();nextTelegramChat=0;
        if(server!=null)updateAgentStatus(server);
        publishedPlayers=null;publishedProfiles=java.util.Collections.emptyList();
        if(server!=null)for(WorldServer world:server.worlds)if(world!=null)world.getPerWorldStorage().saveAllData();
        ManhuntLiveBridge.stop();
        SurvivorTrace.stop();
    }
    void showParticipants(MinecraftServer server,ICommandSender sender){
        java.util.List<String> humans=new ArrayList<>(),agents=new ArrayList<>();
        for(EntityPlayerMP p:server.getPlayerList().getPlayers())humans.add(p.getName());
        for(SurvivorPlayer bot:bots.values())if(bot.isEntityAlive())agents.add(bot.getName());
        sender.sendMessage(new TextComponentString("Участники мира: "+(humans.size()+agents.size())));
        sender.sendMessage(new TextComponentString("Игроки ("+humans.size()+"): "+(humans.isEmpty()?"—":String.join(", ",humans))));
        sender.sendMessage(new TextComponentString("Агенты ИИ ("+agents.size()+"): "+(agents.isEmpty()?"—":String.join(", ",agents))));
    }
    private static String plainName(String name){
        return name.regionMatches(true,0,"AI_",0,3)?name.substring(3):name;
    }
    @SubscribeEvent
    public void onRconList(net.minecraftforge.event.CommandEvent event){
        if(!"list".equals(event.getCommand().getName())||event.getParameters().length!=0)return;
        MinecraftServer server=event.getSender().getServer();
        if(server==null)return;
        java.util.List<String> names=new ArrayList<>();
        java.util.Set<String> seen=new java.util.HashSet<>();
        for(EntityPlayerMP p:server.getPlayerList().getPlayers()){
            names.add(p.getName());seen.add(p.getName().toLowerCase(java.util.Locale.ROOT));
        }
        int humanCount=names.size();
        for(SurvivorPlayer bot:bots.values()){
            if(!bot.isEntityAlive())continue;
            String label=plainName(bot.getName());
            if(!seen.add(label.toLowerCase(java.util.Locale.ROOT)))continue;
            names.add(label);
        }
        if(names.size()==humanCount)return;
        int capacity=Math.max(names.size(),server.getPlayerList().getMaxPlayers());
        event.setCanceled(true);
        event.getSender().sendMessage(new TextComponentString("There are "+names.size()+"/"+capacity+" players online: "+String.join(", ",names)));
    }
    private static String key(String input) {
        return (input.regionMatches(true, 0, "AI_", 0, 3) ? input : "AI_" + input).toLowerCase(java.util.Locale.ROOT);
    }
    private static void broadcast(MinecraftServer server, SPacketPlayerListItem packet) {
        for (EntityPlayerMP player : server.getPlayerList().getPlayers()) if (player.connection != null) player.connection.sendPacket(packet);
    }
    private void remove(MinecraftServer server, SurvivorPlayer bot) {remove(server,bot,true);}
    private void remove(MinecraftServer server, SurvivorPlayer bot,boolean announce) {
        String k=key(bot.getName());
        if(!bots.remove(k,bot))return;
        bot.cancelPlanning();
        bot.world.removeEntityDangerously(bot);
        boolean pending=!announce&&pendingProfiles(server).containsKey(k);
        broadcast(server,new SPacketPlayerListItem(SPacketPlayerListItem.Action.REMOVE_PLAYER,bot));
        if(pending){respawningProfiles.put(k,bot);}
        else{
            respawningProfiles.remove(k);
            endSession(server,bot,SurvivorRoster.get((WorldServer)bot.world).retired(k)?"death_limit":announce?"":"respawn_cancelled");
        }
        updateAgentStatus(server);
    }
    private void endSession(MinecraftServer server,SurvivorPlayer bot,String reason){
        if(!announcedSessions.remove(key(bot.getName()))||shuttingDown)return;
        // A logical session ends only once, including a cancelled respawn.
        SurvivorTelemetry.event("leave",bot,reason);
        announceLifecycle(server,bot,false);
    }
    public void clear(MinecraftServer server) {
        for (SurvivorPlayer bot : new ArrayList<>(bots.values())) {
            MinecraftServer owner = server != null ? server : bot.getServer();
            if (owner != null) remove(owner, bot);
            else bot.cancelPlanning();
        }
        if(server!=null)for(SurvivorPlayer old:respawningProfiles.values())endSession(server,old,"respawn_cancelled");
        respawningProfiles.clear();respawnTerrainPasses.clear();bots.clear();announcedSessions.clear(); assistance.clear(); dialogue.clear(); chatQueue.clear(); chatMemory.clear(); chatCooldown.clear(); chatRecent.clear(); modelPending.clear(); localPending.clear(); speech.clear(); nextDirectedReply.clear();chatTraceWindow=chatTraceCount=0; nextPublicChat=0; nextAmbientChat=0; squadMessages.clear(); lastTickNanos=0; meanAiMs=0; meanTickMs=50; ticks=0; stressed=false;
    }
    /** Vanilla clients resolve SPacketSpawnPlayer through the tab profile map.
     * PlayerLoggedInEvent is too late: world insertion can start entity tracking first. */
    @SubscribeEvent(priority=net.minecraftforge.fml.common.eventhandler.EventPriority.HIGHEST, receiveCanceled=false)
    public void beforePlayerWorldJoin(net.minecraftforge.event.entity.EntityJoinWorldEvent event){
        if(event.getWorld().isRemote || !(event.getEntity() instanceof EntityPlayerMP player) || player instanceof SurvivorPlayer || player instanceof net.minecraftforge.common.util.FakePlayer || player.connection==null)return;
        MinecraftServer server=player.getServer();if(server==null)return;
        for(SurvivorPlayer bot:new ArrayList<>(bots.values())){
            if(bot.getUniqueID().equals(player.getUniqueID()) || bot.getName().equalsIgnoreCase(player.getName())){
                population.suppress(bot.getName());remove(server,bot);
            }
        }
        if(!bots.isEmpty()){
            java.util.List<EntityPlayerMP> profiles=new ArrayList<>();
            for(SurvivorPlayer bot:bots.values())if(bot.isEntityAlive())profiles.add(bot);
            if(!profiles.isEmpty())try{
                player.connection.sendPacket(new SPacketPlayerListItem(SPacketPlayerListItem.Action.ADD_PLAYER, profiles));
            }catch(RuntimeException|LinkageError e){
                AutomataMod.LOGGER.error("Agent profile synchronization failed for real player "+player.getName(),e);
                population.configure(false,population.target());
                for(SurvivorPlayer bot:new ArrayList<>(bots.values())){
                    try{if(!park(server,bot))AutomataMod.LOGGER.warn("Agent remains active: "+bot.getName());}
                    catch(RuntimeException|LinkageError failure){AutomataMod.LOGGER.error("Could not safely park "+bot.getName(),failure);}
                }
            }
        }
    }
    @SubscribeEvent public void onLogout(PlayerEvent.PlayerLoggedOutEvent event){
        if(event.player instanceof EntityPlayerMP player && !(player instanceof SurvivorPlayer) && !(player instanceof net.minecraftforge.common.util.FakePlayer)){
            ManhuntLiveBridge.event("leave",player.getName(),"",false);
            AutomataMod.LOGGER.info("Real player logout: {}; live AI: {}; dimension: {}; AI tick avg: {} ms",player.getName(),bots.size(),player.world.provider.getDimension(),meanAiMs);
        }
    }
    @SubscribeEvent public void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.player instanceof EntityPlayerMP player && !(player instanceof SurvivorPlayer) && !(player instanceof net.minecraftforge.common.util.FakePlayer) && player.connection != null) {
            ManhuntLiveBridge.event("join",player.getName(),"",false);
            player.sendMessage(new TextComponentString("Состав участников: /participants"));
        }
    }
    // Explicit canonical public chat bridge, independent of agent presence and cooldown.
    @SubscribeEvent(priority=net.minecraftforge.fml.common.eventhandler.EventPriority.LOWEST,receiveCanceled=false)
    public void bridgePlayerChat(ServerChatEvent event){
        EntityPlayerMP player=event.getPlayer();
        if(player instanceof SurvivorPlayer||player instanceof net.minecraftforge.common.util.FakePlayer)return;
        String text=event.getMessage();
        if(text==null||text.isBlank())return;
        com.google.gson.JsonObject data=new com.google.gson.JsonObject();
        data.addProperty("type","chat");data.addProperty("player",player.getName());
        data.addProperty("text",text);data.addProperty("ai",false);
        AutomataMod.LOGGER.info("MANHUNT_PLAYER_CHAT "+data.toString());
        if(ManhuntLiveBridge.enabled())ManhuntLiveBridge.event("chat",player.getName(),text,false);
        else SurvivorChatBridge.publish(player.getServer(),player.getName(),text);
    }
    @SubscribeEvent(priority=net.minecraftforge.fml.common.eventhandler.EventPriority.LOWEST,receiveCanceled=false)
    public void liveHumanDeath(net.minecraftforge.event.entity.living.LivingDeathEvent event){
        if(event.getEntityLiving() instanceof EntityPlayerMP player&&!(player instanceof SurvivorPlayer)&&!(player instanceof net.minecraftforge.common.util.FakePlayer))
            ManhuntLiveBridge.event("death",player.getName(),SurvivorDeathMessages.format(player,event.getSource()),false);
        if(event.getEntityLiving() instanceof EntityPlayerMP victim&&event.getSource().getTrueSource() instanceof EntityPlayerMP killer
            &&!(killer instanceof SurvivorPlayer)&&!(killer instanceof net.minecraftforge.common.util.FakePlayer)&&killer!=victim)
            ManhuntLiveBridge.event("player_kill",killer.getName(),victim.getName(),false);
    }
    @SubscribeEvent public void liveAdvancement(net.minecraftforge.event.entity.player.AdvancementEvent event){
        if(!(event.getEntityPlayer() instanceof EntityPlayerMP player)
            ||player instanceof net.minecraftforge.common.util.FakePlayer||!(player.world instanceof WorldServer world))return;
        var advancement=event.getAdvancement();
        var display=advancement.getDisplay();
        if(display==null)return;
        String title=display.getTitle().getUnformattedText();
        if(player instanceof SurvivorPlayer){
            // Only publicly announced goals, never roots or hidden criteria.
            if(advancement.getParent()==null||!display.shouldAnnounceToChat())return;
            String id=advancement.getId().toString();
            if(!SurvivorAdvancementLedger.get(world).claim(player.getUniqueID(),id,
                player.getEntityData().getCompoundTag("ManhuntAnnouncedAdvancements")))return;
            player.getAdvancements().save();
            ManhuntLiveBridge.advancement(world,player,id,title);
        }else ManhuntLiveBridge.event("advancement",player.getName(),title,false);
    }
    private int nextHumanHelp;
    private void rememberStaffChat(EntityPlayerMP sender,SurvivorPlayer bot,String msg,String answer){
        if(chatMemory.size()>=96&&!chatMemory.containsKey(sender.getUniqueID()))chatMemory.remove(chatMemory.keySet().iterator().next());
        chatMemory.put(sender.getUniqueID(),rememberChat(chatMemory,sender.getUniqueID(),bot,side(sender),msg,answer,SurvivorChatPolicy.topic(msg)));
    }
    private boolean handleStaffChat(EntityPlayerMP sender,String msg){
        if(!sender.canUseCommand(2,"manhuntai"))return false;
        SurvivorPlayer bot=null;
        for(var b:bots.values())if(b.isEntityAlive()&&SurvivorChatPolicy.addressed(msg,b.getName())){bot=b;break;}
        boolean exact=bot!=null;
        var previous=chatMemory.get(sender.getUniqueID());
        var request=SurvivorStaffChat.parse(msg);
        var order=SurvivorAdminPolicy.parse(msg);
        if(bot==null){
            if(SurvivorChatPolicy.normalize(msg).contains("@"))return false;
            for(var b:bots.values())if(b.isEntityAlive()&&SurvivorFastChat.fuzzyAddress(msg,b.getName()))return false;
            if(previous!=null&&ticks-previous.tick()<=12000)bot=bots.get(previous.botKey());
            if(bot==null&&request!=SurvivorStaffChat.Request.NONE&&bots.size()==1)bot=bots.values().iterator().next();
        }
        if(bot==null||!bot.isEntityAlive()||com.x4yi.automata.compat.ManhuntCompat.isParasite(bot))return false;
        boolean trustedTarget=exact||previous!=null&&SurvivorChatPolicy.addressed(previous.message(),bot.getName())
            ||request!=SurvivorStaffChat.Request.NONE&&bots.size()==1&&!SurvivorFastChat.fuzzyAddress(msg,bot.getName());
        if(!trustedTarget||!exact&&!SurvivorFastChat.followup(msg)&&request==SurvivorStaffChat.Request.NONE&&order.kind()==SurvivorAdminPolicy.Kind.NONE)return false;
        if(side(sender)==SurvivorChatPolicy.Side.PARASITE)return false;
        String reply=null;
        long staffTurn=++dialogueSequence;
        if(request==SurvivorStaffChat.Request.LOCATION){
            BlockPos pos=bot.getPosition();
            sender.sendMessage(new TextComponentString("<"+bot.getName()+"> Только тебе: я на "+pos.getX()+", "+pos.getY()+", "+pos.getZ()+", измерение "+bot.world.provider.getDimension()+"."));
            rememberStaffChat(sender,bot,msg,"Координаты отправил лично.");
            chatTrace(bot,"staff","sent",SurvivorChatPolicy.Topic.LOCATION,true,staffTurn,msg,previous);
            SurvivorTrace.event(bot,"staff_location","private reply");return true;
        }
        if(request==SurvivorStaffChat.Request.HELP){
            if(bot.world!=sender.world)reply="Мы в разных измерениях, сейчас не смогу подойти.";
            else if(!bot.canHelpSafely(true)||bot.helpPriority()>=75)reply="Бля, сейчас сам в опасности. "+bot.spokenStatus();
            else if(bot.orders().follow(sender)){
                bot.autonomous(true);bot.cancelPlanning();
                reply="Понял, попробую подойти к тебе. Если встряну, скажу.";
            }else reply="Не могу начать сопровождение, игра не подтверждает безопасную цель.";
            SurvivorTrace.event(bot,"staff_help","result="+reply);
        }else if(request==SurvivorStaffChat.Request.RESUME){
            bot.autonomous(true);bot.industry(true);bot.cancelPlanning();
            reply="Ладно, меняю маршрут и продолжаю работу. "+bot.spokenStatus();
            SurvivorTrace.event(bot,"staff_resume","replan requested");
        }else if((order.kind()!=SurvivorAdminPolicy.Kind.NONE||vagrantHuntOrder(msg))&&!SurvivorFastChat.readOnlyQuestion(msg,bot.getName())){
            reply=adminOrder(bot,2,sender.getName(),msg);
        }else{
            reply=groundedChat(bot,msg,previous,true);
            if(reply!=null&&!allowDirectedReply(bot,sender.getUniqueID(),"game")){chatTrace(bot,"staff","rate_limited",SurvivorChatPolicy.topic(msg),true,staffTurn,msg,previous);return true;}
        }
        if(reply==null)return false;
        rememberStaffChat(sender,bot,msg,reply);
        chatTrace(bot,"staff","sent",SurvivorChatPolicy.topic(msg),true,staffTurn,msg,previous);
        SurvivorTelemetry.event("chat",bot,reply);
        for(EntityPlayerMP player:sender.getServer().getPlayerList().getPlayers())player.sendMessage(new TextComponentString("<"+bot.getName()+"> "+reply));
        return true;
    }
    @SubscribeEvent(receiveCanceled=false) public void onChat(ServerChatEvent event) {
        EntityPlayerMP sender=event.getPlayer();
        if(sender instanceof SurvivorPlayer||sender instanceof net.minecraftforge.common.util.FakePlayer||bots.isEmpty())return;
        String msg=SurvivorDialogue.sanitize(event.getMessage());if(msg.isEmpty())return;
        if(handleKupol(sender.getServer(),sender.getUniqueID(),msg,side(sender)==SurvivorChatPolicy.Side.HUMAN||sender.canUseCommand(2,"manhuntai"),sender.canUseCommand(2,"manhuntai")?2:0,sender.getName(),sender))return;
        if(handleStaffChat(sender,msg))return;
        var faction=side(sender);var topic=SurvivorChatPolicy.topic(msg);
        ChatMemory memory=chatMemory.get(sender.getUniqueID());
        if(memory!=null&&(ticks-memory.tick()>12000||memory.side()!=faction))memory=null;
        boolean explicit=false;int fuzzyCount=0;
        for(SurvivorPlayer bot:bots.values())if(bot.isEntityAlive()){
            if(SurvivorChatPolicy.addressed(msg,bot.getName()))explicit=true;
            else if(SurvivorFastChat.fuzzyAddress(msg,bot.getName()))fuzzyCount++;
        }
        SurvivorPlayer selected=null;boolean direct=false;double best=-Double.MAX_VALUE;
        for(SurvivorPlayer bot:bots.values()){
            if(!bot.isEntityAlive()||bot.world!=sender.world)continue;
            boolean named=SurvivorChatPolicy.addressed(msg,bot.getName())||!explicit&&fuzzyCount==1&&SurvivorFastChat.fuzzyAddress(msg,bot.getName());
            if((explicit||fuzzyCount>0)&&!named)continue;
            boolean continuation=memory!=null&&memory.botKey().equals(key(bot.getName()))&&
                (SurvivorFastChat.followup(msg)||SurvivorFastChat.followupContext(msg,bot.getName(),memory.intent())!=SurvivorFastChat.Context.NONE);
            if(com.x4yi.automata.compat.ManhuntCompat.isParasite(bot)&&!named&&!continuation)continue;
            if(!named&&!continuation&&ticks<chatCooldown.getOrDefault(key(bot.getName()),0))continue;
            boolean group=SurvivorChatPolicy.group(msg);
            boolean nearby=sender.getDistanceSq(bot)<=64*64;
            if(!named&&!continuation&&(!SurvivorChatPolicy.relevant(topic)||(!group&&!nearby)))continue;
            double score=(named?1000:0)+(continuation?100:0)+(group?25:0)+(nearby?20:0)-Math.min(40,sender.getDistanceSq(bot)/256.0)+bot.getRNG().nextDouble()*15;
            if(score>best){selected=bot;best=score;direct=named;}
        }
        if(selected==null)return;
        long gameTurn=++dialogueSequence;
        boolean continued=memory!=null&&memory.botKey().equals(key(selected.getName()))&&
            (SurvivorFastChat.followup(msg)||SurvivorFastChat.followupContext(msg,selected.getName(),memory.intent())!=SurvivorFastChat.Context.NONE);
        String botKey=key(selected.getName());
        if(!direct&&!continued){
            if(chatQueue.size()>=12||modelPending.containsKey(sender.getUniqueID()))return;
            for(ChatTurn pending:chatQueue)if(pending.sender().equals(sender.getUniqueID()))return;
        }else{
            if(!allowDirectedReply(selected,sender.getUniqueID(),"game")){chatTrace(selected,"game","rate_limited",topic,true,gameTurn,msg,memory);return;}
            // A newly addressed message wins rather than being ignored behind stale work.
            modelPending.remove(sender.getUniqueID());
            chatQueue.removeIf(pending->pending.sender().equals(sender.getUniqueID()));
        }
        if(com.x4yi.automata.compat.ManhuntCompat.isParasite(selected)){
            String answer=vagrantChat(msg,selected);
            emit(new ChatTurn(botKey,selected.getEntityId(),sender.getUniqueID(),faction,ticks,ticks+200,msg,answer,topic,gameTurn,false),selected,answer);
            return;
        }
        if(SurvivorFastChat.hiveLure(msg)){String lureKey=sender.getUniqueID()+":"+botKey;LureCounter old=lureCounts.get(lureKey);int count=old==null||ticks-old.tick()>2400?1:old.count()+1;if(lureCounts.size()>=128&&!lureCounts.containsKey(lureKey))lureCounts.remove(lureCounts.keySet().iterator().next());lureCounts.put(lureKey,new LureCounter(count,ticks));String answer=SurvivorFastChat.lureReply(count,selected.getRNG());if(answer.isEmpty())return;emit(new ChatTurn(botKey,selected.getEntityId(),sender.getUniqueID(),faction,ticks,ticks+200,msg,answer,topic,gameTurn,false),selected,answer);return;}
        if(direct&&SurvivorFastChat.advice(msg)&&!SurvivorFastChat.readOnlyQuestion(msg,selected.getName())&&faction!=SurvivorChatPolicy.Side.PARASITE){String answer=SurvivorFastChat.groundedAdvice(msg,false,selected.getRNG());emit(new ChatTurn(botKey,selected.getEntityId(),sender.getUniqueID(),faction,ticks,ticks+200,msg,answer,topic,gameTurn,false),selected,answer);return;}
        if(direct&&SurvivorFastChat.abilityQuestion(msg)&&faction==SurvivorChatPolicy.Side.HUMAN){String answer=selected.abilityReport();emit(new ChatTurn(botKey,selected.getEntityId(),sender.getUniqueID(),faction,ticks,ticks+200,msg,answer,topic,gameTurn,false),selected,answer);return;}
        if((direct||continued)&&faction!=SurvivorChatPolicy.Side.PARASITE){
            String answer=groundedChat(selected,msg,memory,faction==SurvivorChatPolicy.Side.HUMAN);
            if(answer!=null){
                emit(new ChatTurn(botKey,selected.getEntityId(),sender.getUniqueID(),faction,ticks,ticks+200,msg,answer,topic,gameTurn,false),selected,answer);
                return;
            }
        }
        if(!direct&&!continued&&!SurvivorChatPolicy.group(msg)&&topic!=SurvivorChatPolicy.Topic.HELP&&selected.getRNG().nextInt(3)!=0)return;
        if(chatCooldown.size()>64){chatCooldown.clear();chatRecent.clear();}
        chatCooldown.put(botKey,ticks+65+selected.getRNG().nextInt(90));
        String reply=null;
        // Gameplay assistance remains separately validated by Cotesia and actual proximity/LOS.
        if(faction==SurvivorChatPolicy.Side.HUMAN&&topic==SurvivorChatPolicy.Topic.HELP&&ticks>=nextHumanHelp&&selected.acceptHumanHelp(sender)){
            nextHumanHelp=ticks+200;
            String[] replies={"братан, вижу тебя, попробую прикрыть","держись, попробую помочь","вижу тебя, щас попробую подойти","бля, держись, попробую прикрыть"};
            reply=replies[selected.getRNG().nextInt(replies.length)];
        }
        var previous=memory==null||!continued?"":memory.topic().name();
        if(reply==null&&(direct||continued)&&faction==SurvivorChatPolicy.Side.HUMAN&&(topic==SurvivorChatPolicy.Topic.CHAT||topic==SurvivorChatPolicy.Topic.QUESTION)){
            String human=SurvivorFastChat.socialFallback(SurvivorFastChat.socialText(msg,selected.getName()),selected.spokenStatus(),selected.navigationBlocked(),selected.getRNG());
            if(!human.isBlank())reply=human;
        }
        if(reply==null){
            for(int i=0;i<6;i++){
                reply=SurvivorChatPolicy.answer(topic,faction,selected.personality(),selected.chatState(),previous,selected.getRNG());
                reply=SurvivorChatPolicy.stylize(reply,selected.personality(),selected.getRNG());
                if(!chatRecent.getOrDefault(botKey,new java.util.ArrayDeque<>()).contains(reply))break;
            }
        }
        if(chatRecent.getOrDefault(botKey,new java.util.ArrayDeque<>()).contains(reply)){
            if(!direct&&!continued)return;
            chatRecent.get(botKey).pollFirst();
        }
        int delay=18+selected.getRNG().nextInt(43);
        var turn=new ChatTurn(botKey,selected.getEntityId(),sender.getUniqueID(),faction,ticks+delay,ticks+800,msg,reply,topic,gameTurn,false);
        // Social replies may be generated for every faction. Identity, locations, inventory,
        // combat facts and assistance remain deterministic and grounded in server state.
        boolean social=switch(topic){case CHAT,QUESTION,JOKE,GREETING,FAREWELL,THANKS,YES,NO -> true;default -> false;};
        if(social&&!stressed&&modelPending.size()<2){
            String context="Ты "+selected.getName()+". Собеседник "+sender.getName()+". "+selected.dialogueContext()+" Фаза SRP "+SurvivorSrpPhase.state((WorldServer)selected.world).phase()+". Не цитируй прошлые реплики." ;
            if(selected.world instanceof WorldServer world)context+="; "+SurvivorMemory.get(world).recallConversation(selected.getUniqueID(),sender.getUniqueID(),faction);
            String history=memory==null||!continued?"":"Ранее спросили: "+memory.message().substring(0,Math.min(160,memory.message().length()))+" / ты ответил: "+memory.reply()+"\n";
            if(dialogue.offer(botKey,selected.getEntityId(),sender.getUniqueID(),turn.requestId(),context,history+"Новое сообщение: "+msg,reply)){
                modelPending.put(sender.getUniqueID(),turn);return;
            }
        }
        if(chatQueue.size()<12)chatQueue.addLast(turn);
        else if(direct||continued)chatTrace(selected,"game","queue_full",topic,true,gameTurn,msg,memory);
    }
    private void queueAmbient(SurvivorPlayer speaker,SurvivorPlayer listener,String previous){
        if(stressed||chatQueue.size()>=12||modelPending.size()>=2||modelPending.containsKey(listener.getUniqueID()))return;
        String k=key(speaker.getName());
        if(side(speaker)!=SurvivorChatPolicy.Side.HUMAN||side(listener)!=SurvivorChatPolicy.Side.HUMAN||!speaker.calmForSupply()||!listener.calmForSupply()||speaker.world!=listener.world||speaker.getDistanceSq(listener)>256)return;
        if(ticks<chatCooldown.getOrDefault(k,0))return;
        boolean opening=previous.isEmpty();
        String fallback=opening?listener.getName()+", "+switch(speaker.getRNG().nextInt(3)){case 0->"как там, держишься?";case 1->"как у тебя дела?";default->"чем сейчас занят?";}:
            SurvivorFastChat.allyReply(previous,speaker.spokenStatus(),Math.round(speaker.getHealth()),Math.round(speaker.getMaxHealth()),speaker.personality(),speaker.getRNG());
        var turn=new ChatTurn(k,speaker.getEntityId(),listener.getUniqueID(),SurvivorChatPolicy.Side.HUMAN,ticks+30,ticks+800,previous,fallback,SurvivorChatPolicy.Topic.CHAT,++dialogueSequence,true);
        chatCooldown.put(k,ticks+160);
        String context="Отряд Купол, союзник "+listener.getName()+"; характер "+SurvivorPersonality.description(speaker.personality())+"; оба сейчас вне боя.";
        String prompt=opening?"Начни короткий естественный разговор с этим союзником, без обещаний или выдуманных событий.":"Ответь союзнику на его настоящую реплику: "+previous;
        if(dialogue.offer(k,speaker.getEntityId(),listener.getUniqueID(),turn.requestId(),context,prompt+"; не повторяй: "+speech.context(),fallback))modelPending.put(listener.getUniqueID(),turn);
        else chatQueue.addLast(turn);
    }
    private void ambientChat(){
        if(ticks<nextAmbientChat||stressed||!chatQueue.isEmpty()||!modelPending.isEmpty()||!localPending.isEmpty())return;
        nextAmbientChat=ticks+1200+java.util.concurrent.ThreadLocalRandom.current().nextInt(1201);
        for(SurvivorPlayer a:bots.values())for(SurvivorPlayer b:bots.values()){
            if(side(a)!=SurvivorChatPolicy.Side.HUMAN||side(b)!=SurvivorChatPolicy.Side.HUMAN||!localAudience(a,48)||a==b||a.world!=b.world||!a.isEntityAlive()||!b.isEntityAlive()||a.getDistanceSq(b)>256||!a.calmForSupply()||!b.calmForSupply())continue;
            if(ticks<chatCooldown.getOrDefault(key(a.getName()),0)||ticks<chatCooldown.getOrDefault(key(b.getName()),0))continue;
            queueAmbient(a,b,"");return;
        }
    }
    @SubscribeEvent public void onTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        long start=System.nanoTime();
        if(ticks%20==0){SurvivorFinalBattle.refresh();SurvivorOllamaRuntime.tick();}
        deliverDialogue();
        if(lastTickNanos!=0) meanTickMs=meanTickMs*.95 + Math.min(1000,(start-lastTickNanos)/1_000_000.0)*.05;
        lastTickNanos=start;
        if(++ticks%20==0) {
            if(meanAiMs>4 || meanTickMs>65) stressed=true;
            else if(meanAiMs<2 && meanTickMs<55) stressed=false;
        }
        if(ticks%40==0&&!stressed)SurvivorKupolBase.tick(bots.values());
        for (SurvivorPlayer bot : new ArrayList<>(bots.values())) {
            MinecraftServer server = bot.getServer();
            if (server == null) continue;
            if(bot.isEntityAlive()&&SurvivorRoster.get((WorldServer)bot.world).retired(key(bot.getName()))){
                SurvivorRoster.get((WorldServer)bot.world).forget(key(bot.getName()));population.suppress(bot.getName());remove(server,bot,true);continue;
            }
            if(!bot.isEntityAlive()){
                var roster=SurvivorRoster.get((WorldServer)bot.world);String k=key(bot.getName());
                if(!roster.retired(k)&&!roster.death(k).getBoolean("pending")){
                    roster.recordDeath(k,bot,population.respawnSeconds());
                    SurvivorTelemetry.event("death",bot,SurvivorDeathMessages.format(bot,bot.recentDamageCause()));
                }
                roster.forget(k);
                if(roster.retired(k)){
                    population.suppress(k);
                    // The canonical leave event carries death_limit; do not emit a second lifecycle event.
                    AutomataMod.LOGGER.info("Manhunt AI {} permanently retired after repeated deaths",bot.getName());
                    remove(server,bot,true);
                }else{population.lost(bot.getName(),true);remove(server,bot,false);}
                continue;
            }
            if(server.getPlayerList().getPlayerByUsername(bot.getName())!=null){
                SurvivorRoster.get((WorldServer)bot.world).park(key(bot.getName()),bot);
                population.lost(bot.getName(),false);remove(server,bot);continue;
            }
            try {
                if(!stressed&&ticks%20==Math.floorMod(bot.getUniqueID().hashCode(),20)&&(System.nanoTime()-start)<2_000_000L)
                    com.x4yi.automata.navigation.WorldCacheManager.ensureCorridorCached(bot.world,bot.getPosition(),bot.getPosition(),2);
                bot.setStressed(stressed || (System.nanoTime()-start)>4_000_000L); bot.drive(); bot.diagnosticTick(); if(bot.isEntityAlive()&&advanceJourney(bot))continue; if(bot.isEntityAlive()&&Math.floorMod(ticks+Math.floorMod(bot.getUniqueID().hashCode(),1200),1200)==0)SurvivorRoster.get((WorldServer)bot.world).park(key(bot.getName()),bot); } catch (RuntimeException | LinkageError e) {
                AutomataMod.LOGGER.error("Manhunt AI disabled after error: " + bot.getName(), e);
                population.lost(bot.getName(),false);remove(server, bot);
            }
        }
        MinecraftServer server=net.minecraftforge.fml.common.FMLCommonHandler.instance().getMinecraftServerInstance();
        if(server!=null)ManhuntLiveBridge.tick(server,bots.values());
        if(server!=null&&ticks%100==0)SurvivorWorldAtlas.tick(server);
        if(server!=null&&ticks%20==0)try{population.tick(server,this,stressed||(System.nanoTime()-start)>4_000_000L);}catch(RuntimeException | LinkageError ex){population.failure(ex);}
        if(server!=null&&ticks%200==0&&!stressed){SurvivorSkins.prewarm(server);for(SurvivorPlayer bot:bots.values())if(bot.isEntityAlive()&&SurvivorSkins.apply(server,bot.getGameProfile())){broadcast(server,new SPacketPlayerListItem(SPacketPlayerListItem.Action.REMOVE_PLAYER,bot));broadcast(server,new SPacketPlayerListItem(SPacketPlayerListItem.Action.ADD_PLAYER,bot));}}
        if(server!=null&&ticks%20==0){updateTabIndicators(server);updateAgentStatus(server);try{SurvivorChunkLoader.tick(bots.values(),stressed||(System.nanoTime()-start)>4_000_000L);}catch(RuntimeException|LinkageError ex){AutomataMod.LOGGER.warn("AI chunk window unavailable",ex);SurvivorChunkLoader.clear();}}
        if(!stressed&&ticks%40==0&&(System.nanoTime()-start)<3_000_000L)try{assistance.tick(new ArrayList<>(bots.values()),ticks);}catch(RuntimeException|LinkageError ex){assistance.clear();for(SurvivorPlayer bot:bots.values())bot.clearHelp();AutomataMod.LOGGER.warn("AI help coordinator reset",ex);}
        if(!stressed&&ticks%200==0&&(System.nanoTime()-start)<2_000_000L)SurvivorSeason.pool(new ArrayList<>(bots.values()));
        if(!stressed&&ticks%100==0&&(System.nanoTime()-start)<2_000_000L)SurvivorSquad.coordinate(new ArrayList<>(bots.values()),ticks/100);
        if(!stressed&&ticks%100==0&&(System.nanoTime()-start)<2_000_000L)ambientChat();
        meanAiMs=meanAiMs*.95+(System.nanoTime()-start)/1_000_000.0*.05;
    }
}
