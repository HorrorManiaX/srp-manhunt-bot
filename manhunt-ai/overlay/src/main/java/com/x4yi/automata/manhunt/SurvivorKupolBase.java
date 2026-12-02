package com.x4yi.automata.manhunt;

import com.x4yi.automata.AutomataMod;
import java.util.*;
import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.Loader;

/** A persistent shared project, not four unrelated fortification orders.
 * All edits and resource use go through the existing player work/placement systems.
 * The only external commands are fixed, normal Clans player commands.
 */
final class SurvivorKupolBase {
    static final String KIND="KUPOL_BASE";
    private static final String CLAN="Kupol";
    private static final ResourceLocation OBSIDIAN=new ResourceLocation("minecraft:obsidian");
    private static final ResourceLocation LAVA=new ResourceLocation("minecraft:lava_bucket");
    private static final ResourceLocation OMT_BASE=new ResourceLocation("openmodularturrets:turret_base");
    private static final ResourceLocation OMT_HEAD=new ResourceLocation("openmodularturrets:disposable_item_turret");
    private record Plan(BlockPos center,int dim,int flags,String id){
        boolean clan(){return (flags&1)!=0;} boolean lava(){return (flags&2)!=0;} boolean turret(){return (flags&4)!=0;}
        String encode(){return center.getX()+","+center.getY()+","+center.getZ()+","+dim+","+flags+","+id;}
        static Plan decode(String s){try{String[] a=s.split(",");if(a.length!=6)return null;return new Plan(new BlockPos(Integer.parseInt(a[0]),Integer.parseInt(a[1]),Integer.parseInt(a[2])),Integer.parseInt(a[3]),Integer.parseInt(a[4]),a[5]);}catch(RuntimeException e){return null;}}
    }
    private static SurvivorMemory.Mission mission(SurvivorPlayer bot){return SurvivorMemory.missions(bot).mission(bot.getUniqueID());}
    static boolean active(SurvivorPlayer bot){var m=mission(bot);return KIND.equals(m.kind())&&!m.result().startsWith("выполнено");}
    static BlockPos center(SurvivorPlayer bot){var m=mission(bot);var p=KIND.equals(m.kind())?Plan.decode(m.item()):null;return p!=null&&p.center().getY()>0&&p.dim()==bot.world.provider.getDimension()?p.center():null;}
    static boolean matches(String raw){
        String s=SurvivorChatPolicy.normalize(raw);
        return s.contains("обсидиан")&&(s.contains("баз")||s.contains("убежищ")||s.contains("крепост"))
            &&s.matches(".*(?:сделай|сделайте|построй|постройте|строй|стройте|сооруди|соорудите|возведи|возведите|укрепи|укрепите|нужно построить|надо построить|поручаю построить|приказываю построить).*")
            &&!s.matches(".*(?:не надо|не нужно|не строй|не строи|не делай|не сдела|не постро).*")&&!SurvivorFastChat.hiveLure(raw);
    }
    private static int flags(String raw){String s=SurvivorChatPolicy.normalize(raw);return (s.matches(".*(?:clans|клан|приват).*")?1:0)|(s.contains("лав")?2:0)|(s.matches(".*(?:турел|omt).*")?4:0);}
    // 5x5, three wall levels and a roof, with a two-block-high northern entrance.
    private static List<BlockPos> shell(Plan p){
        ArrayList<BlockPos> out=new ArrayList<>();BlockPos c=p.center();
        for(int y=0;y<3;y++)for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
            if(Math.abs(x)!=2&&Math.abs(z)!=2)continue;
            if(x==0&&z==-2&&y<2)continue;
            out.add(c.add(x,y,z));
        }
        // Outside-in order: a roof tile is only queued when it has a genuine adjacent support.
        for(int r=2;r>=0;r--)for(int x=-r;x<=r;x++)for(int z=-r;z<=r;z++)
            if(Math.max(Math.abs(x),Math.abs(z))==r)out.add(c.add(x,3,z));
        return out;
    }
    private static List<BlockPos> lavaSites(Plan p){BlockPos c=p.center();return List.of(c.add(5,1,0),c.add(-5,1,0),c.add(0,1,5),c.add(-3,1,-5));}
    private static List<BlockPos> turretSites(Plan p){BlockPos c=p.center();return List.of(c.add(5,0,5),c.add(-5,0,5),c.add(5,0,-5),c.add(-5,0,-5));}
    private static List<BlockPos> basin(Plan p){
        ArrayList<BlockPos> out=new ArrayList<>();
        for(BlockPos q:lavaSites(p)){
            out.add(q.down());
            for(EnumFacing f:EnumFacing.HORIZONTALS)out.add(q.offset(f).down());
            for(EnumFacing f:EnumFacing.HORIZONTALS)out.add(q.offset(f));
        }
        return out;
    }
    private static boolean sameChunk(BlockPos a,BlockPos b){return (a.getX()>>4)==(b.getX()>>4)&&(a.getZ()>>4)==(b.getZ()>>4);}
    private static boolean obs(WorldServer w,BlockPos p){return w.isBlockLoaded(p)&&w.getBlockState(p).getBlock()==Blocks.OBSIDIAN;}
    private static boolean lava(WorldServer w,BlockPos p){return w.isBlockLoaded(p)&&w.getBlockState(p).getBlock()==Blocks.LAVA&&w.getBlockState(p).getValue(net.minecraft.block.BlockLiquid.LEVEL)==0;}
    private static boolean available(WorldServer w,BlockPos p){return w.isBlockLoaded(p)&&w.getWorldBorder().contains(p)&&w.isAirBlock(p);}
    private static boolean site(WorldServer w,Plan p,SurvivorPlayer leader,UUID clan)throws ReflectiveOperationException{
        BlockPos c=p.center();if(c.getY()<5||c.getY()>245)return false;
        if(!w.isBlockLoaded(c)||!SurvivorTerrain.stand(w,c))return false;
        if(p.clan()){UUID owner=ClanBridge.owner(w,c);if(owner!=null&&!owner.equals(clan))return false;}
        // Only the actual structure footprint and access need to be level, not the entire chunk.
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
            BlockPos q=c.add(x,0,z);
            if(!available(w,q)||!w.isBlockLoaded(q.down())||!w.getBlockState(q.down()).isFullCube()||!available(w,q.up()))return false;
            if(!p.clan()&&!SurvivorPermissions.allowed(leader,q,true))return false;
        }
        for(int z=-5;z<-2;z++)if(!SurvivorTerrain.stand(w,c.add(0,0,z)))return false;
        for(BlockPos q:shell(p))if(!available(w,q))return false;
        if(p.lava()){
            for(BlockPos q:basin(p))if(!available(w,q)||q.getY()==c.getY()&&(!w.isBlockLoaded(q.down())||!w.getBlockState(q.down()).isFullCube()))return false;
            for(BlockPos q:lavaSites(p)){
                if(!available(w,q))return false;
                for(BlockPos near:BlockPos.getAllInBoxMutable(q.add(-2,-1,-2),q.add(2,3,2)))
                    if(!w.isBlockLoaded(near)||w.getBlockState(near).getMaterial().getCanBurn())return false;
            }
        }
        if(p.turret())for(BlockPos q:turretSites(p)){
            if(!available(w,q)||!available(w,q.up())||!w.isBlockLoaded(q.down())||!w.getBlockState(q.down()).isFullCube())return false;
            boolean approach=false;for(EnumFacing f:EnumFacing.HORIZONTALS)if(SurvivorTerrain.stand(w,q.offset(f))){approach=true;break;}
            if(!approach)return false;
        }
        return true;
    }
    private static Plan findSite(SurvivorPlayer leader,List<SurvivorPlayer> team,int flags,UUID clan)throws ReflectiveOperationException{
        WorldServer w=(WorldServer)leader.world;String id=UUID.randomUUID().toString();
        BlockPos near=leader.homePosition();Set<Long> visited=new HashSet<>();
        for(BlockPos anchor:List.of(near,leader.getPosition())){
            for(int radius=0;radius<=3;radius++)for(int dx=-radius;dx<=radius;dx++)for(int dz=-radius;dz<=radius;dz++){
                if(Math.max(Math.abs(dx),Math.abs(dz))!=radius)continue;
                int x=((anchor.getX()>>4)+dx)*16+7,z=((anchor.getZ()>>4)+dz)*16+7;
                if(!visited.add(((long)x<<32)^(z&0xffffffffL)))continue;
                BlockPos col=new BlockPos(x,anchor.getY(),z);
                if(!w.isBlockLoaded(col))continue;
                int surface=w.getHeight(col).getY();
                for(int y:new int[]{surface,anchor.getY(),anchor.getY()+1,anchor.getY()-1,anchor.getY()+2,anchor.getY()-2}){
                    Plan p=new Plan(new BlockPos(x,y,z),w.provider.getDimension(),flags,id);
                    if(site(w,p,leader,clan))return p;
                }
            }
        }
        return null;
    }
    static Map<SurvivorPlayer,String> assign(Collection<SurvivorPlayer> bots,int level,String issuer,String raw){
        Map<SurvivorPlayer,String> replies=new LinkedHashMap<>();
        List<SurvivorPlayer> team=new ArrayList<>();
        for(SurvivorPlayer b:bots){
            if(!b.isEntityAlive())continue;
            var old=mission(b);
            if(!SurvivorAdminPolicy.canReplace(level,old.result().startsWith("выполнено")?0:old.priority()))replies.put(b,"Связан приказом старшего командования.");
            else team.add(b);
        }
        if(team.isEmpty())return replies;
        int flags=flags(raw);
        // Reissuing the same project resumes its saved mission, without moving the base.
        Plan plan=null;
        for(var b:team){var m=mission(b);if(KIND.equals(m.kind())&&!m.result().startsWith("выполнено")){var previous=Plan.decode(m.item());if(previous!=null&&previous.flags()==flags){plan=previous;break;}}}
        try{
            if(plan==null){
                SurvivorPlayer leader=team.stream().filter(b->b.world.provider.getDimension()==0).findFirst().orElse(team.get(0));
                UUID clan=(flags&1)!=0&&Loader.isModLoaded("clans")?ClanBridge.named():null;
                if((flags&1)!=0&&!Loader.isModLoaded("clans")){for(var b:team)replies.put(b,"Clans не установлен, приват поставить не могу.");return replies;}
                plan=findSite(leader,team,flags,clan);
            }
            if(plan==null){
                SurvivorPlayer leader=team.stream().filter(b->b.world.provider.getDimension()==0).findFirst().orElse(team.get(0));
                BlockPos here=leader.getPosition();
                plan=new Plan(new BlockPos(here.getX(),-1,here.getZ()),leader.world.provider.getDimension(),flags,UUID.randomUUID().toString());
            }
            int i=0;
            for(var b:team){
                var old=mission(b);
                if(KIND.equals(old.kind())&&old.item().equals(plan.encode())&&!old.result().startsWith("выполнено")){
                    replies.put(b,"Продолжаю общую миссию. "+old.result()+".");i++;continue;
                }
                b.resetKupolTasks();b.autonomous(true);b.industry(true);
                SurvivorMemory.missions(b).mission(b.getUniqueID(),new SurvivorMemory.Mission(KIND,plan.encode(),i++,level,issuer,raw.substring(0,Math.min(500,raw.length())),"назначена общая база; сбор отряда"));
                replies.put(b,plan.center().getY()<0?"Принял. Свободной площадки пока нет, начинаю разведку для общей базы.":b.world.provider.getDimension()!=plan.dim()?"Принял общую задачу. Сейчас в другом измерении, буду искать путь к отряду.":"Принял общую задачу. Работаем по единому плану, буду докладывать фактический прогресс.");
            }
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
            AutomataMod.LOGGER.warn("Kupol project setup failed",e);
            for(var b:team)replies.putIfAbsent(b,"Не могу начать общую задачу: ошибка проверки местности или Clans.");
        }
        return replies;
    }
    private static void result(SurvivorPlayer bot,String value){SurvivorMemory.missions(bot).missionResult(bot.getUniqueID(),value);}
    private static void status(List<SurvivorPlayer> team,String value){for(var b:team)result(b,value);}
    private static boolean supported(WorldServer w,BlockPos p){
        for(EnumFacing f:EnumFacing.values())if(w.isBlockLoaded(p.offset(f))&&w.getBlockState(p.offset(f)).isFullCube())return true;return false;
    }
    private static boolean carrying(SurvivorPlayer b,Item item){for(int i=0;i<36;i++){ItemStack s=b.inventory.getStackInSlot(i);if(!s.isEmpty()&&s.getItem()==item)return true;}return false;}
    private static void gather(SurvivorPlayer b,ResourceLocation id){ItemStack old=b.collectGoal();if(old.isEmpty()||!id.equals(old.getItem().getRegistryName()))b.collect(id,32767,1);}
    private static void go(SurvivorPlayer b,BlockPos p){if(!b.orders().active()){b.orders().go(p);b.cancelPlanning();}}
    private static boolean settled(SurvivorPlayer b,Plan p){
        if(b.world.provider.getDimension()!=p.dim()){
            if(b.journey().desired()!=p.dim()&&b.journey().desired()==Integer.MIN_VALUE)b.journey().request(p.dim());
            result(b,"ожидаю переход в измерение общей базы");return false;
        }
        b.journey().deferForRecovery(2400);
        // Once a worker has an actual assignment, let it travel for supplies.
        // Pulling it back every coordinator tick prevents mining diamonds/obsidian.
        boolean fieldJob=b.schematic().active()||!b.collectGoal().isEmpty()||b.projectTurretSite()!=null||b.projectLavaBusy();
        if(b.getDistanceSqToCenter(p.center())>24*24&&!fieldJob){go(b,p.center());result(b,"двигаюсь к общей базе");return false;}
        if(b.orders().active()){
            // Do not cancel the clan leader's approach every coordinator tick.
            if(!sameChunk(b.getPosition(),p.center())){result(b,"двигаюсь к участку общей базы");return false;}
            b.orders().clear();
        }
        return true;
    }
    static void tick(Collection<SurvivorPlayer> bots){
        Map<String,List<SurvivorPlayer>> groups=new LinkedHashMap<>();
        for(var b:bots)if(b.isEntityAlive()&&active(b))groups.computeIfAbsent(mission(b).item(),k->new ArrayList<>()).add(b);
        for(var e:groups.entrySet()){
            Plan p=Plan.decode(e.getKey());if(p==null){status(e.getValue(),"ошибка сохранённого плана");continue;}
            List<SurvivorPlayer> team=e.getValue();team.sort(Comparator.comparingInt(b->mission(b).count()));
            try{
                if(p.center().getY()<0){scout(p,team);continue;}
                advance(p,team);
            }catch(ReflectiveOperationException|RuntimeException|LinkageError ex){status(team,"этап остановлен: "+ex.getClass().getSimpleName());AutomataMod.LOGGER.warn("Kupol project stage failed",ex);}
        }
    }
    private static void scout(Plan p,List<SurvivorPlayer> team)throws ReflectiveOperationException{
        UUID clan=p.clan()?ClanBridge.named():null;
        // Bound survey frequency and rotate scouts; natural movement reveals more loaded chunks.
        int elapsed=team.get(0).ageTicks();
        if(Math.floorMod(elapsed/40,5)!=0)return;
        List<SurvivorPlayer> scouts=team.stream().filter(b->b.world.provider.getDimension()==p.dim()).toList();
        if(scouts.isEmpty()){for(var b:team){if(b.journey().desired()==Integer.MIN_VALUE)b.journey().request(p.dim());result(b,"ищу путь в измерение общей базы");}return;}
        SurvivorPlayer scout=scouts.get(Math.floorMod(elapsed/200,scouts.size()));
        Plan found=findSite(scout,team,p.flags(),clan);
        if(found!=null){
            for(var b:team){
                var old=mission(b);b.orders().clear();b.cancelPlanning();
                SurvivorMemory.missions(b).mission(b.getUniqueID(),new SurvivorMemory.Mission(KIND,found.encode(),old.count(),old.priority(),old.issuer(),old.request(),"площадка найдена; сбор отряда"));
            }
            return;
        }
        for(var b:scouts){
            result(b,"разведка: ищу свободную площадку под общую базу");
            if(b.orders().active()||!b.calmForSupply())continue;
            BlockPos here=b.getPosition();
            for(int i=0;i<8;i++){
                double angle=(i+elapsed/200+mission(b).count())*Math.PI/4;
                BlockPos col=here.add(Math.round(Math.cos(angle)*24),0,Math.round(Math.sin(angle)*24));
                if(!b.world.isBlockLoaded(col))continue;
                BlockPos q=b.world.getHeight(col);
                if(SurvivorTerrain.stand(b.world,q)&&b.world.getWorldBorder().contains(q)&&SurvivorPermissions.allowed(b,q,true)){go(b,q);break;}
            }
        }
    }
    private static void advance(Plan p,List<SurvivorPlayer> all)throws ReflectiveOperationException{
        ArrayList<SurvivorPlayer> ready=new ArrayList<>();
        for(var b:all)if(settled(b,p))ready.add(b);
        if(ready.isEmpty())return;
        WorldServer w=(WorldServer)ready.get(0).world;
        if(!w.isBlockLoaded(p.center())){status(ready,"ожидаю загрузку площадки");return;}
        if(p.clan()){
            String blocker=ClanBridge.prepare(p,all,ready);
            if(blocker!=null){status(ready,blocker);return;}
        }
        List<BlockPos> cells=new ArrayList<>(shell(p));if(p.lava())cells.addAll(basin(p));
        int done=0;Set<BlockPos> reserved=new HashSet<>();
        for(BlockPos q:cells)if(obs(w,q))done++;
        if(done<cells.size()){
            for(var b:ready){BlockPos q=b.schematic().projectCell();if(q!=null)reserved.add(q);}
            for(var b:ready){
                String progress="обсидиан "+done+"/"+cells.size();
                if(b.schematic().active()||b.hasBuildRequest()){result(b,progress+"; "+b.schematic().status());continue;}
                if(!b.calmForSupply()){result(b,progress+"; жду безопасного момента");continue;}
                BlockPos best=null;double score=Double.MAX_VALUE;
                for(BlockPos q:cells){
                    if(reserved.contains(q)||!available(w,q)||!supported(w,q)||!SurvivorPermissions.allowed(b,q,true))continue;
                    double d=b.getDistanceSqToCenter(q);if(d<score){score=d;best=q;}
                }
                if(best==null){result(b,progress+"; доступных точек нет, проверяю препятствия");continue;}
                reserved.add(best);
                try{b.schematic().startShape("fill",OBSIDIAN.toString(),0,1,1,1,best);result(b,progress+"; беру участок кладки");}
                catch(java.io.IOException ex){result(b,progress+"; "+ex.getMessage());}
            }
            return;
        }
        if(p.lava()){
            List<BlockPos> missing=new ArrayList<>();for(BlockPos q:lavaSites(p))if(!lava(w,q))missing.add(q);
            if(!missing.isEmpty()){
                Set<BlockPos> lavaReserved=new HashSet<>();
                for(var b:ready){BlockPos q=b.projectLavaTarget();if(q!=null)lavaReserved.add(q);}
                for(var b:ready){
                    if(b.projectLavaBusy()){result(b,"заполняю лавовую ловушку");continue;}
                    BlockPos q=null;
                    for(BlockPos candidate:missing)if(lavaReserved.add(candidate)){q=candidate;break;}
                    if(q==null){result(b,"обсидиановая база готова; помогаю с охраной периметра");continue;}
                    if(!carrying(b,Items.LAVA_BUCKET)){gather(b,LAVA);result(b,"добываю ведро лавы для защищённой ловушки");continue;}
                    if(b.calmForSupply()&&b.requestLava(q))result(b,"установлена задача заполнения лавовой ловушки");
                    else if(b.getDistanceSqToCenter(q)>100){go(b,p.center());result(b,"возвращаюсь с лавой к базе");}
                    else result(b,"ожидаю безопасный доступ к лавовой ловушке");
                }
                return;
            }
        }
        if(p.turret()){
            if(!Loader.isModLoaded("openmodularturrets")){status(ready,"база готова; Open Modular Turrets отсутствует");return;}
            List<BlockPos> sites=turretSites(p);int built=0;
            for(BlockPos q:sites)if(turretPlaced(w,q))built++;
            Set<BlockPos> assigned=new HashSet<>();
            Map<SurvivorPlayer,BlockPos> assignments=new LinkedHashMap<>();
            // Preserve a worker's current unfinished emplacement and avoid stealing a
            // teammate's reserved position when another turret finishes.
            for(var b:ready){
                BlockPos q=b.projectTurretSite();
                if(q!=null&&sites.contains(q)&&!b.projectTurretReady(q)&&(b.projectTurretOwns(q)||w.isBlockLoaded(q)&&w.isAirBlock(q))&&assigned.add(q))assignments.put(b,q);
            }
            for(var b:ready)if(!assignments.containsKey(b)){
                BlockPos q=null;
                for(BlockPos site:sites)if(!assigned.contains(site)&&b.projectTurretOwns(site)&&!b.projectTurretReady(site)){q=site;break;}
                if(q==null)for(BlockPos site:sites)if(!assigned.contains(site)&&!turretPlaced(w,site)&&w.isBlockLoaded(site)&&w.isAirBlock(site)){q=site;break;}
                if(q==null)for(BlockPos site:sites)if(!assigned.contains(site)&&b.projectTurretOwns(site)){q=site;break;}
                if(q!=null){assigned.add(q);assignments.put(b,q);}
            }
            for(var e:assignments.entrySet())if(e.getKey().calmForSupply())e.getKey().projectTurret(e.getValue());
            int operational=0;
            for(BlockPos q:sites)for(var b:ready)if(b.projectTurretReady(q)){operational++;break;}
            if(built<sites.size()||operational<sites.size()){
                status(ready,"турели установлены "+built+"/4; с подтверждённым питанием и боезапасом "+operational+"/4");
                return;
            }
            status(ready,"выполнено: обсидиановая база, "+(p.clan()?"приват Clans, ":"")+(p.lava()?"4 лавовые ловушки, ":"")+"4 турели с подтверждённым питанием и боезапасом");
        }else status(ready,"выполнено: общая обсидиановая база"+(p.clan()?", приват Clans":"")+(p.lava()?", 4 лавовые ловушки":""));
    }
    private static boolean turretPlaced(WorldServer w,BlockPos p){
        return w.isBlockLoaded(p)&&w.isBlockLoaded(p.up())&&OMT_BASE.equals(w.getBlockState(p).getBlock().getRegistryName())&&OMT_HEAD.equals(w.getBlockState(p.up()).getBlock().getRegistryName());
    }

    /** Clans 2.x legacy API. Membership and ownership are read back, never assumed.
     * Invitations use real AI UUIDs because AI agents deliberately are not in the vanilla PlayerList.
     * No /opclan, no forced leave, no overwriting other claims, no bypass of permission checks.
     */
    private static final class ClanBridge{
        private static final String ROOT="the_fireplace.clans.";
        private static Class<?> cls(String s)throws ClassNotFoundException{return Class.forName(ROOT+s);}
        private static Object call(String c,String m,Class<?>[] sig,Object... args)throws ReflectiveOperationException{return cls(c).getMethod(m,sig).invoke(null,args);}
        private static UUID named()throws ReflectiveOperationException{return (UUID)call("clan.metadata.ClanNames","getClanByName",new Class<?>[]{String.class},CLAN);}
        private static Collection<?> members(UUID id)throws ReflectiveOperationException{return (Collection<?>)call("clan.membership.PlayerClans","getClansPlayerIsIn",new Class<?>[]{UUID.class},id);}
        private static UUID owner(WorldServer w,BlockPos p)throws ReflectiveOperationException{
            Class<?> c=cls("legacy.api.ClaimAccessor");Object a=c.getMethod("getInstance").invoke(null);
            return (UUID)c.getMethod("getChunkClan",int.class,int.class,int.class).invoke(a,p.getX()>>4,p.getZ()>>4,w.provider.getDimension());
        }
        private static boolean perm(SurvivorPlayer b,String name)throws ReflectiveOperationException{
            return Boolean.TRUE.equals(call("legacy.util.PermissionManager","hasPermission",new Class<?>[]{EntityPlayerMP.class,String.class,boolean.class},b,"command.clans.clan."+name,true));
        }
        private static boolean rank(SurvivorPlayer b,UUID clan,String action)throws ReflectiveOperationException{
            Object p=call("clan.accesscontrol.ClanPermissions","get",new Class<?>[]{UUID.class},clan);
            return Boolean.TRUE.equals(p.getClass().getMethod("hasPerm",String.class,UUID.class).invoke(p,action,b.getUniqueID()));
        }
        private static boolean multi()throws ReflectiveOperationException{
            Object config=call("api.ClansAPI","getConfig",new Class<?>[0]);
            return Boolean.TRUE.equals(cls("legacy.abstraction.IConfig").getMethod("isAllowMultiClanMembership").invoke(config));
        }
        private static boolean otherPlayerClan(SurvivorPlayer b)throws ReflectiveOperationException{
            for(Object id:members(b.getUniqueID())){
                Object settings=call("clan.admin.AdminControlledClanSettings","get",new Class<?>[]{UUID.class},id);
                if(!Boolean.TRUE.equals(settings.getClass().getMethod("isServerOwned").invoke(settings)))return true;
            }
            return false;
        }
        private static void command(SurvivorPlayer b,String s){b.getServer().getCommandManager().executeCommand(b,s);}
        private static String prepare(Plan p,List<SurvivorPlayer> all,List<SurvivorPlayer> ready)throws ReflectiveOperationException{
            if(!Loader.isModLoaded("clans"))return "Clans отсутствует";
            UUID clan=named();
            if(clan==null){
                SurvivorPlayer leader=null;
                for(var b:ready)if(perm(b,"form")&&(multi()||!otherPlayerClan(b))){leader=b;break;}
                if(leader==null)return "нет бойца с правом создать клан";
                command(leader,"clan form "+CLAN);clan=named();
                if(clan==null||!members(leader.getUniqueID()).contains(clan))return "Clans отказал в создании клана";
            }
            SurvivorPlayer leader=null;
            for(var b:ready)if(members(b.getUniqueID()).contains(clan)&&perm(b,"invite")&&perm(b,"claim")&&rank(b,clan,"invite")&&rank(b,clan,"claim")){leader=b;break;}
            if(leader==null)return "нет бойца Купола с правом приглашать и приватить; чужой клан не захватываю";
            for(var b:all){
                UUID id=b.getUniqueID();if(members(id).contains(clan))continue;
                if(!perm(b,"accept")||!multi()&&otherPlayerClan(b))return "боец "+b.getName()+" не может вступить: права или другой клан";
                if(Boolean.TRUE.equals(call("player.InvitedPlayers","isBlockingAllInvites",new Class<?>[]{UUID.class},id)))return "у бойца отключены приглашения";
                Collection<?> blocked=(Collection<?>)call("player.InvitedPlayers","getBlockedClans",new Class<?>[]{UUID.class},id);
                if(blocked.contains(clan))return "боец блокирует приглашения Купола";
                call("player.InvitedPlayers","addInvite",new Class<?>[]{UUID.class,UUID.class},id,clan);
                command(b,"clan accept "+CLAN);
                if(!members(id).contains(clan))return "Clans не подтвердил вступление "+b.getName();
            }
            WorldServer w=(WorldServer)leader.world;UUID owner=owner(w,p.center());
            if(clan.equals(owner))return null;
            if(owner!=null)return "площадка уже принадлежит другому клану";
            if(!sameChunk(leader.getPosition(),p.center())){
                go(leader,p.center());return "клан собран; командир идёт приватить участок";
            }
            command(leader,"clan "+CLAN+" claim");
            return clan.equals(owner(w,p.center()))?null:"Clans не подтвердил приват: проверьте лимит, стоимость и правила территории";
        }
    }
}
