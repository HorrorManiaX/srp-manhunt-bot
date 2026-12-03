package com.x4yi.automata.manhunt;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.WorldServer;
import com.x4yi.automata.compat.ManhuntCompat;
import java.util.UUID;

/** Server adaptations of Automatone FollowProcess/GetToBlockProcess and AltoClef
 * StoreInContainerTask/PickupFromContainerTask. Explicit operator orders only.
 * Never teleport, modify other inventories outside the requested chest, or invent items.
 */
final class SurvivorOrders {
    private final SurvivorPlayer bot;
    private final SurvivorFarmProcess farm;
    private final SurvivorExploreProcess explore;
    private final SurvivorExcavation excavation;
    private final SurvivorWorldAtlas.Navigator atlas=new SurvivorWorldAtlas.Navigator();
    private BlockPos courierDestination;
    private int courierLoaded;
    private int farmRadius;
    private boolean farmFertilize;
    private SurvivorGoalOrder.Spec customGoal;
    private SurvivorRouteSearch.Cell customOrigin;
    private String customSpec="";
    private String mode="idle",status="idle";
    private BlockPos goal;
    private BlockPos transit;
    private int transitUntil;
    private final java.util.LinkedHashMap<BlockPos,Integer> rejectedTransit=new java.util.LinkedHashMap<>();
    private boolean rejectedTransit(BlockPos p){return p!=null&&rejectedTransit.getOrDefault(p,0)>bot.ageTicks();}
    private UUID follow;
    private String reconName="";
    private int reconSector,reconSeen=-1,reconSeenDim;
    private BlockPos reconLast;
    private boolean reconVisible;
    private int reconDistance;
    boolean observing(){return "observe".equals(mode);}
    boolean watched(EntityLivingBase e){return observing()&&e instanceof EntityPlayerMP&&e.getName().equalsIgnoreCase(reconName);}
    void observe(String name,int sector){
        clear();mode="observe";reconName=name;reconSector=sector;dim=bot.world.provider.getDimension();status="наблюдение за "+name;
    }
    void sampleRecon(){
        if(!observing())return;
        EntityPlayerMP p=bot.getServer().getPlayerList().getPlayerByUsername(reconName);
        reconVisible=p!=null&&p.world==bot.world&&p.isEntityAlive()&&!p.isSpectator()&&bot.getDistanceSq(p)<=10000&&(!p.isInvisible()||bot.getDistanceSq(p)<=16)&&bot.canEntityBeSeen(p);
        if(reconVisible){reconLast=p.getPosition().toImmutable();reconSeen=bot.ageTicks();reconSeenDim=p.world.provider.getDimension();reconDistance=Math.round(bot.getDistance(p));}
    }
    String reconReport(){
        if(!observing())return "";
        sampleRecon();
        EntityPlayerMP p=bot.getServer().getPlayerList().getPlayerByUsername(reconName);
        String result=p==null?"Цель "+reconName+" вне сети.":p.world!=bot.world?"Цель "+reconName+" в другом измерении.":reconVisible?"Визуальный контакт с "+reconName+", дистанция "+reconDistance+" блоков.":"Цель "+reconName+" онлайн, визуального контакта нет.";
        if(reconLast!=null)result+=" "+(reconVisible?"Наблюдаемая позиция":"Последняя подтверждённая позиция")+" "+reconLast.getX()+" "+reconLast.getY()+" "+reconLast.getZ()+", измерение "+reconSeenDim+(reconVisible?".":", контакт "+Math.max(0,(bot.ageTicks()-reconSeen)/20)+" сек назад.");
        return result+" "+status+".";
    }
    private BlockPos reconPlan(){
        sampleRecon();
        EntityPlayerMP p=bot.getServer().getPlayerList().getPlayerByUsername(reconName);
        if(p==null||p.isSpectator()||!p.isEntityAlive()){status="жду появления цели";return null;}
        if(p.world!=bot.world){status="цель в другом измерении; остаюсь на позиции";return null;}
        // Server-side cue identifies only the target's current chunk. Reports disclose
        // exact coordinates solely after genuine line-of-sight contact.
        BlockPos hint=reconVisible?p.getPosition():new BlockPos((p.getPosition().getX()>>4)*16+8,p.getPosition().getY(),(p.getPosition().getZ()>>4)*16+8);
        double range=bot.getDistance(p);
        if(reconVisible&&range>=SurvivorReconPolicy.minimum()&&range<=SurvivorReconPolicy.maximum()){status="удерживаю дистанцию и наблюдаю";bot.faceBlock(p.getPosition());return null;}
        double angle=Math.atan2(bot.posZ-hint.getZ()-.5,bot.posX-hint.getX()-.5);
        if(!reconVisible&&range>=40&&range<=75)angle+=((reconSector&1)==0?1:-1)*.7;
        BlockPos best=null;double score=Double.POSITIVE_INFINITY;
        for(double turn:new double[]{0,.35,-.35,.7,-.7,1.2,-1.2,2,-2}){
            double a=angle+turn+(reconSector%4-1.5)*.12;
            BlockPos col=new BlockPos(hint.getX()+.5+Math.cos(a)*56,hint.getY(),hint.getZ()+.5+Math.sin(a)*56);
            for(int dy:new int[]{0,1,-1,3,-3,6,-6,12,-12}){
                BlockPos q=col.up(dy);if(!bot.world.getWorldBorder().contains(q)||!SurvivorTerrain.stand(bot.world,q)||q.distanceSq(p.getPosition())<42*42)continue;
                double d=bot.getDistanceSqToCenter(q)+Math.abs(q.getY()-hint.getY())*4;
                if(d<score){score=d;best=q;}
            }
        }
        status=range<40?"увеличиваю дистанцию":reconVisible?"выдвигаюсь на позицию наблюдения":"ищу визуальный контакт с безопасного расстояния";
        if(best!=null)return toward(best);
        if(range<40)return null; // Never approach through an unverified close-range path.
        BlockPos far=new BlockPos(hint.getX()+.5+Math.cos(angle)*56,hint.getY(),hint.getZ()+.5+Math.sin(angle)*56);
        if(!bot.world.getWorldBorder().contains(far))return null;
        return toward(far);
    }
    private ItemStack transfer=ItemStack.EMPTY;
    private int remaining,dim,next,failures;
    SurvivorOrders(SurvivorPlayer bot){this.bot=bot;farm=new SurvivorFarmProcess(bot);explore=new SurvivorExploreProcess(bot);excavation=new SurvivorExcavation(bot);}
    String status(){return status;}
    boolean active(){return !"idle".equals(mode);}
    void clear(){transit=null;transitUntil=0;rejectedTransit.clear();reconName="";reconSector=0;reconLast=null;reconSeen=-1;reconVisible=false;atlas.clear();excavation.clear();courierDestination=null;courierLoaded=0;explore.clear();farm.clear();farmRadius=0;customGoal=null;customOrigin=null;customSpec="";mode="idle";status="idle";goal=null;follow=null;transfer=ItemStack.EMPTY;remaining=0;failures=0;next=0;lastDestination=null;}
    void go(BlockPos pos){clear();mode="goto";goal=pos;dim=bot.world.provider.getDimension();status="moving to "+pos;}
    boolean follow(EntityLivingBase entity){
        if(entity==null||entity==bot||entity.world!=bot.world||!entity.isEntityAlive()||ManhuntCompat.isHostile(entity))return false;
        clear();mode="follow";follow=entity.getUniqueID();dim=bot.world.provider.getDimension();status="following "+entity.getName();return true;
    }
    void chest(BlockPos pos,ItemStack item,boolean take,int count){
        clear();mode=take?"take":"store";goal=pos;dim=bot.world.provider.getDimension();transfer=item.copy();transfer.setCount(1);remaining=count;status=mode+" "+count+" "+item.getItem().getRegistryName();
    }
    void excavate(BlockPos a,BlockPos b){
        if(a.distanceSq(bot.getPosition())>128*128||b.distanceSq(bot.getPosition())>128*128)throw new IllegalArgumentException("Region too far");
        clear();excavation.start(a,b);mode="excavate";goal=a;dim=bot.world.provider.getDimension();status=excavation.status();
    }
    void courier(BlockPos source,BlockPos destination,ItemStack item,int count){
        if(source.equals(destination)||!bot.world.getWorldBorder().contains(source)||!bot.world.getWorldBorder().contains(destination))throw new IllegalArgumentException("Invalid courier route");
        chest(source,item,true,count);mode="courierTake";courierDestination=destination;courierLoaded=0;status="courier collecting";
    }
    boolean protectsCargo(ItemStack stack){return mode.startsWith("courier")&&match(stack);}
    void farm(BlockPos center,int radius,boolean fertilize){
        clear();mode="farm";goal=center;dim=bot.world.provider.getDimension();farmRadius=radius;farmFertilize=fertilize;farm.start(center,radius,fertilize);status="farm queued";
    }
    void explore(BlockPos center,int radius,String file,boolean invert)throws java.io.IOException{
        if(!bot.world.getWorldBorder().contains(center))throw new IllegalArgumentException("explore outside border");
        clear();explore.start(center,radius,file,invert);mode="explore";goal=center;dim=bot.world.provider.getDimension();status=explore.status();
    }
    private static SurvivorRouteSearch.Cell cell(BlockPos p){return new SurvivorRouteSearch.Cell(p.getX(),p.getY(),p.getZ());}
    void custom(String spec){
        var start=cell(bot.getPosition());var parsed=SurvivorGoalOrder.parse(spec,start);
        var p=parsed.anchor();BlockPos anchor=new BlockPos(p.x(),p.y(),p.z());
        if(!bot.world.getWorldBorder().contains(anchor))throw new IllegalArgumentException("goal outside world border");
        clear();mode="custom";customOrigin=start;customSpec=spec;customGoal=parsed;goal=anchor;dim=bot.world.provider.getDimension();status="custom goal "+spec;
    }
    SurvivorGoals.Goal navigationGoal(BlockPos anchor){
        return customGoal!=null&&goal!=null&&anchor!=null&&(goal.equals(anchor)||customSpec.startsWith("y "))?customGoal.predicate():null;
    }
    boolean exactNavigation(BlockPos anchor){return navigationGoal(anchor)!=null;}
    boolean wantsFarmLoot(ItemStack stack){return "farm".equals(mode)&&SurvivorFarmProcess.cropLoot(stack);}
    void routeFailed(BlockPos p,int age){atlas.failed(p,age);if("goto".equals(mode)&&p!=null){rejectedTransit.put(p.toImmutable(),age+400);while(rejectedTransit.size()>32)rejectedTransit.remove(rejectedTransit.keySet().iterator().next());transit=null;next=0;lastDestination=null;}if("farm".equals(mode)){farm.failed(p,age);next=0;lastDestination=null;}else if("explore".equals(mode)){explore.failed(p,age);next=0;lastDestination=null;}else if("excavate".equals(mode)){excavation.failed(p,age);next=0;lastDestination=null;}}
    void act(int age){if(dim!=bot.world.provider.getDimension())return;if("farm".equals(mode))farm.act(age);else if("excavate".equals(mode))excavation.act(age); }
    private boolean match(ItemStack item){
        return !item.isEmpty()&&!transfer.isEmpty()&&item.getItem()==transfer.getItem()&&(transfer.getMetadata()==32767||item.getMetadata()==transfer.getMetadata());
    }
    private BlockPos near(BlockPos p,int range,boolean visible){
        BlockPos best=null;double score=Double.POSITIVE_INFINITY;
        for(int dx=-range;dx<=range;dx++)for(int dz=-range;dz<=range;dz++)for(int dy:new int[]{0,1,-1}){
            if(dx*dx+dz*dz>range*range||visible&&dx==0&&dz==0)continue;
            BlockPos q=p.add(dx,dy,dz);if(!SurvivorTerrain.stand(bot.world,q))continue;
            if(visible){
                Vec3d eyes=new Vec3d(q).add(.5,bot.getEyeHeight(),.5),center=new Vec3d(p).add(.5,.5,.5);
                if(eyes.squareDistanceTo(center)>16)continue;
                var hit=bot.world.rayTraceBlocks(eyes,center,false,true,false);
                if(hit==null||!p.equals(hit.getBlockPos()))continue;
            }
            double d=bot.getDistanceSqToCenter(q);if(d<score){score=d;best=q;}
        }
        return best;
    }
    private BlockPos toward(BlockPos p){
        if(bot.getDistanceSqToCenter(p)<40*40&&bot.world.isBlockLoaded(p)&&!rejectedTransit(p)){BlockPos direct=SurvivorTerrain.stand(bot.world,p)?p:near(p,1,false);if(direct!=null&&!rejectedTransit(direct))return direct;}
        BlockPos mapped=atlas.next(bot,p);
        if(mapped!=null&&!rejectedTransit(mapped))return mapped;
        double angle=Math.atan2(p.getZ()+.5-bot.posZ,p.getX()+.5-bot.posX);
        BlockPos best=null;double score=bot.getPosition().distanceSq(p);
        for(double turn:new double[]{0,.35,-.35,.7,-.7,1.2,-1.2})for(int r:new int[]{24,16,8}){
            BlockPos col=bot.getPosition().add(Math.round(Math.cos(angle+turn)*r),0,Math.round(Math.sin(angle+turn)*r));
            for(int dy:new int[]{0,1,-1,3,-3,6,-6,12,-12}){
                BlockPos q=col.up(dy);if(rejectedTransit(q)||!SurvivorTerrain.stand(bot.world,q))continue;
                double d=q.distanceSq(p);if(d<score){score=d;best=q;}
            }
        }
        return best;
    }
    private BlockPos lastDestination;
    BlockPos plan(int age){
        if(!active())return null;
        if(!observing()&&dim!=bot.world.provider.getDimension()){status="waiting in assigned dimension "+dim;return null;}
        if(customGoal!=null&&customGoal.predicate().isInGoal(cell(bot.getPosition()))){clear();status="custom goal reached";return null;}
        if(age<next)return lastDestination;
        next=age+10;lastDestination=null;
        if(observing())return lastDestination=reconPlan();
        if("follow".equals(mode)){
            Entity e=((WorldServer)bot.world).getEntityFromUuid(follow);
            if(!(e instanceof EntityLivingBase living)||!living.isEntityAlive()||ManhuntCompat.isHostile(living)){status="follow target unavailable";return null;}
            if(bot.getDistanceSq(e)<=16){status="following within range";return null;}
            goal=e.getPosition();status="following "+e.getName();
            return lastDestination=toward(goal);
        }
        if(goal==null){clear();return null;}
        if("excavate".equals(mode)){
            lastDestination=excavation.plan(age);status=excavation.status();
            if(excavation.complete()){String result=status;clear();status=result+" finished";}
            return lastDestination;
        }
        if("explore".equals(mode)){
            lastDestination=explore.plan(age);status=explore.status();
            if(explore.complete()){clear();status="exploration complete";}
            return lastDestination;
        }
        if("custom".equals(mode)){
            status="custom goal "+customSpec;
            if(bot.getDistanceSqToCenter(goal)>40*40){
                // For vertical goals, keep a nearby snapshot anchor even when the final Y is far.
                if(customSpec.startsWith("y ")){
                    BlockPos here=bot.getPosition();return lastDestination=here.up(Math.max(-24,Math.min(24,goal.getY()-here.getY())));
                }
                return lastDestination=toward(goal);
            }
            return lastDestination=goal;
        }
        if("farm".equals(mode)){
            if(bot.getDistanceSqToCenter(goal)>(farmRadius+8)*(farmRadius+8)){status="approaching farm";return lastDestination=toward(goal);}
            lastDestination=farm.plan(age);status=farm.status();return lastDestination;
        }
        if("goto".equals(mode)){
            if(bot.getDistanceSqToCenter(goal)<4){clear();status="destination reached";return null;}
            status="moving to "+goal;
            // Keep a waypoint until reached, rejected or genuinely timed out, not every ten ticks.
            if(transit==null||bot.getDistanceSqToCenter(transit)<4||rejectedTransit(transit)||age>=transitUntil){transit=toward(goal);transitUntil=age+600;}
            if(transit==null)status="searching alternate passage to "+goal;
            return lastDestination=transit;
        }
        if(bot.getDistanceSqToCenter(goal)>40*40)return lastDestination=toward(goal);
        if(!bot.world.isBlockLoaded(goal)||!SurvivorPermissions.interact(bot,goal)){
            status="container unavailable or protected";return null;
        }
        var tile=bot.world.getTileEntity(goal);
        if(!SurvivorContainerTransfer.available(tile)){status="container locked, unopened, or unavailable";return null;}
        if(bot.getDistanceSqToCenter(goal)<=16&&bot.canEntityBeSeenChest(goal)){
            if(!SurvivorContainerTransfer.usable(bot,tile)){status="container out of reach";return null;}
            bot.faceBlock(goal);bot.moveForward=0;bot.moveStrafing=0;
            // Forge right-click event must allow access before server inventory operations.
            var hit=bot.world.rayTraceBlocks(bot.getPositionEyes(1F),new Vec3d(goal).add(.5,.5,.5),false,true,false);
            if(hit==null||!goal.equals(hit.getBlockPos()))return null;
            var event=net.minecraftforge.common.ForgeHooks.onRightClickBlock(bot,EnumHand.MAIN_HAND,goal,hit.sideHit,hit.hitVec);
            if(event.isCanceled()||event.getUseBlock()==net.minecraftforge.fml.common.eventhandler.Event.Result.DENY){status="chest interaction denied";return null;}
            var handler=SurvivorContainerTransfer.handler(tile,hit.sideHit);
            if(handler==null){status="no accessible item handler";return null;}
            boolean picking="take".equals(mode)||"courierTake".equals(mode);
            int moved=picking?SurvivorContainerTransfer.take(bot,handler,this::match,remaining):SurvivorContainerTransfer.store(bot,handler,this::match,remaining);
            if(moved>0){remaining-=moved;if("courierTake".equals(mode))courierLoaded+=moved;tile.markDirty();bot.inventory.markDirty();failures=0;}
            else failures++;
            if("courierTake".equals(mode)&&courierLoaded>0&&(remaining<=0||failures>=3)){
                mode="courierStore";goal=courierDestination;remaining=courierLoaded;next=0;failures=0;status="courier delivering "+remaining;return null;
            }
            if(remaining<=0){boolean courier="courierStore".equals(mode);clear();status=courier?"courier delivery complete":"transfer complete";return null;}
            status=mode+" remaining "+remaining+(moved==0?" (no space or matching items)":"");
            return null;
        }
        return lastDestination=near(goal,3,true);
    }
    private int take(IInventory chest){
        for(int i=0;i<chest.getSizeInventory();i++){
            ItemStack src=chest.getStackInSlot(i);if(!match(src))continue;
            ItemStack offer=src.copy();int n=Math.min(remaining,src.getCount());offer.setCount(n);
            bot.inventory.addItemStackToInventory(offer);
            int moved=n-offer.getCount();if(moved>0){chest.decrStackSize(i,moved);return moved;}
        }
        return 0;
    }
    private int store(IInventory chest){
        for(int i=0;i<36;i++){
            ItemStack src=bot.inventory.getStackInSlot(i);if(!match(src))continue;
            for(int j=0;j<chest.getSizeInventory();j++){
                ItemStack old=chest.getStackInSlot(j);if(!chest.isItemValidForSlot(j,src))continue;
                if(!old.isEmpty()&&(!ItemStack.areItemsEqual(old,src)||!ItemStack.areItemStackTagsEqual(old,src)))continue;
                int n=Math.min(Math.min(src.getCount(),remaining),Math.max(0,Math.min(chest.getInventoryStackLimit(),src.getMaxStackSize())-old.getCount()));
                if(n<=0)continue;
                ItemStack copy=old.isEmpty()?src.copy():old.copy();copy.setCount(old.getCount()+n);chest.setInventorySlotContents(j,copy);
                bot.inventory.decrStackSize(i,n);return n;
            }
        }
        return 0;
    }
    void save(NBTTagCompound n){
        if(!active())return;
        n.setString("orderMode",mode);n.setInteger("orderDimension",dim);
        if(goal!=null)n.setLong("orderGoal",goal.toLong());
        if(follow!=null)n.setString("orderFollow",follow.toString());
        if(!transfer.isEmpty())n.setTag("orderStack",transfer.writeToNBT(new NBTTagCompound()));
        n.setInteger("orderRemaining",remaining);
        if(observing()){n.setString("reconName",reconName);n.setInteger("reconSector",reconSector);}
        if("farm".equals(mode)){n.setInteger("orderFarmRadius",farmRadius);n.setBoolean("orderFarmFertilize",farmFertilize);}
        if("explore".equals(mode))explore.save(n);
        if("excavate".equals(mode))excavation.save(n);
        if(mode.startsWith("courier")&&courierDestination!=null){n.setLong("courierDestination",courierDestination.toLong());n.setInteger("courierLoaded",courierLoaded);}
        if(customGoal!=null&&customOrigin!=null){n.setString("orderCustomSpec",customSpec);n.setLong("orderCustomOrigin",new BlockPos(customOrigin.x(),customOrigin.y(),customOrigin.z()).toLong());}
    }
    void load(NBTTagCompound n){
        if(!n.hasKey("orderMode"))return;
        mode=n.getString("orderMode");if(!java.util.Set.of("goto","follow","take","store","farm","custom","explore","excavate","courierTake","courierStore","observe").contains(mode)){clear();return;}
        dim=n.getInteger("orderDimension");if(n.hasKey("orderGoal"))goal=BlockPos.fromLong(n.getLong("orderGoal"));
        if(n.hasKey("orderFollow"))try{follow=UUID.fromString(n.getString("orderFollow"));}catch(IllegalArgumentException e){clear();return;}
        if(observing()){reconName=n.getString("reconName");reconSector=n.getInteger("reconSector");if(!reconName.matches("[A-Za-z0-9_]{1,16}")){clear();return;}}
        if(n.hasKey("orderStack"))transfer=new ItemStack(n.getCompoundTag("orderStack"));
        if("excavate".equals(mode)&&(goal==null||!excavation.load(n))){clear();return;}
        if(mode.startsWith("courier")){if(goal==null||!n.hasKey("courierDestination")||transfer.isEmpty()){clear();return;}courierDestination=BlockPos.fromLong(n.getLong("courierDestination"));courierLoaded=Math.max(0,Math.min(64,n.getInteger("courierLoaded")));}
        if("explore".equals(mode)&&(goal==null||!explore.load(goal,n))){clear();return;}
        if("custom".equals(mode)){
            try{if(goal==null||!n.hasKey("orderCustomOrigin"))throw new IllegalArgumentException();customSpec=n.getString("orderCustomSpec");customOrigin=cell(BlockPos.fromLong(n.getLong("orderCustomOrigin")));customGoal=SurvivorGoalOrder.parse(customSpec,customOrigin);}
            catch(IllegalArgumentException e){clear();return;}
        }
        if("farm".equals(mode)){farmRadius=n.getInteger("orderFarmRadius");farmFertilize=n.getBoolean("orderFarmFertilize");if(goal==null||farmRadius<1||farmRadius>24){clear();return;}farm.start(goal,farmRadius,farmFertilize);}
        remaining=Math.max(0,Math.min(64,n.getInteger("orderRemaining")));if("follow".equals(mode)&&follow==null){clear();return;}
        if(("take".equals(mode)||"store".equals(mode)||mode.startsWith("courier"))&&(transfer.isEmpty()||remaining==0)){clear();return;}status="restored "+mode;
    }
}
