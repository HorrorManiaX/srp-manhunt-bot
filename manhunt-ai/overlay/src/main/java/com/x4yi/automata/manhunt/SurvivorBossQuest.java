package com.x4yi.automata.manhunt;

import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.entity.boss.EntityWither;
import net.minecraft.entity.boss.EntityDragon;
import net.minecraft.entity.item.EntityEnderCrystal;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.nbt.NBTTagCompound;

/** Real boss objectives: place a vanilla Wither ritual, attack actual crystals and
 * dragon parts, and recover a fallen dragon egg using a torch.
 * Dragon combat priorities adapted from AltoClef KillEnderDragonTask (MIT).
 */
final class SurvivorBossQuest {
    private final SurvivorPlayer bot;
    private BlockPos altar,egg,eggSearch,endWaypoint;
    private int endWaypointUntil,endCursor;
    private boolean crystalsObserved(){return !bot.world.getEntitiesWithinAABB(EntityEnderCrystal.class,bot.getEntityBoundingBox().grow(80),e->!e.isDead).isEmpty();}
    private int siteIndex,nextSite,nextRitual,started,starsBefore,eggCursor,nextEgg;
    private boolean waitingWither;
    private String status="idle";
    private static final Item EGG=Item.getItemFromBlock(Blocks.DRAGON_EGG);
    private static final Item SAND=Item.getItemFromBlock(Blocks.SOUL_SAND);
    SurvivorBossQuest(SurvivorPlayer bot){this.bot=bot;}
    String status(){return status;}
    int count(Item item,int meta){int n=0;for(int i=0;i<36;i++){ItemStack s=bot.inventory.getStackInSlot(i);if(!s.isEmpty()&&s.getItem()==item&&(meta<0||s.getMetadata()==meta))n+=s.getCount();}return n;}
    boolean hasEgg(){return count(EGG,-1)>0;}
    boolean specimen(){return bot.arenaSpecimen()||count(net.minecraftforge.fml.common.registry.ForgeRegistries.ITEMS.getValue(new ResourceLocation("overlast:final_specimen")),-1)>0;}
    int starRequirement(){return (specimen()?0:2)+(bot.arenaBeacon()||count(Item.getItemFromBlock(Blocks.BEACON),-1)>0?0:1);}
    boolean needsStar(){return count(Items.NETHER_STAR,-1)<starRequirement();}
    boolean readyWither(){return needsStar()&&count(Items.SKULL,1)>=3&&count(SAND,-1)>=4;}
    boolean ritualActive(){return waitingWither||altar!=null;}
    boolean equipped(){return bot.getTotalArmorValue()>=12&&bot.hasLoadedGun()&&bot.getHealth()>=bot.getMaxHealth()*.85f&&bot.getFoodStats().getFoodLevel()>=16;}
    void save(NBTTagCompound n){
        if(altar!=null)n.setLong("witherAltar",altar.toLong());
        n.setBoolean("witherAwait",waitingWither);n.setInteger("witherStarsBefore",starsBefore);
    }
    void load(NBTTagCompound n){
        if(n.hasKey("witherAltar"))altar=BlockPos.fromLong(n.getLong("witherAltar"));
        waitingWither=n.getBoolean("witherAwait");starsBefore=n.getInteger("witherStarsBefore");
    }
    private boolean quietSite(BlockPos p){
        if(!bot.world.isBlockLoaded(p)||p.distanceSq(bot.homePosition())<32*32||p.distanceSq(bot.homePosition())>120*120)return false;
        if(!bot.world.getEntitiesWithinAABB(EntityPlayer.class,new net.minecraft.util.math.AxisAlignedBB(p).grow(48),e->!(e instanceof SurvivorPlayer)).isEmpty())return false;
        if(!bot.world.getEntitiesWithinAABB(EntityWither.class,new net.minecraft.util.math.AxisAlignedBB(p).grow(48)).isEmpty())return false;
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
            BlockPos q=p.add(x,0,z);
            if(!SurvivorTerrain.stand(bot.world,q)||!bot.world.canSeeSky(q.up(4)))return false;
            for(int y=0;y<=3;y++)if(!bot.world.isBlockLoaded(q.up(y))||!bot.world.isAirBlock(q.up(y))||!SurvivorPermissions.allowed(bot,q.up(y),true))return false;
        }
        return true;
    }
    private BlockPos approach(BlockPos p){
        BlockPos best=null;double score=Double.POSITIVE_INFINITY;
        for(EnumFacing f:EnumFacing.HORIZONTALS)for(int r=2;r<=4;r++)for(int dy:new int[]{0,-1,-2,1}){
            BlockPos q=p.offset(f,r).up(dy);if(!SurvivorTerrain.stand(bot.world,q))continue;
            double d=bot.getDistanceSqToCenter(q);if(d<score){best=q;score=d;}
        }
        return best;
    }
    private boolean skull(BlockPos p){
        if(!bot.world.isBlockLoaded(p)||bot.world.getBlockState(p).getBlock()!=Blocks.SKULL)return false;
        return bot.world.getTileEntity(p) instanceof net.minecraft.tileentity.TileEntitySkull s&&s.getSkullType()==1;
    }
    BlockPos witherPlan(int age){
        if(bot.world.provider.getDimension()!=0)return null;
        if(waitingWither){
            status="waiting for real Wither drop";
            if(count(Items.NETHER_STAR,-1)>starsBefore){waitingWither=false;altar=null;status="star recovered";return null;}
            if(started==0)started=age;
            if(age-started>3600&&bot.world.getEntitiesWithinAABB(EntityWither.class,bot.getEntityBoundingBox().grow(48)).isEmpty()){
                waitingWither=false;altar=null;status="Wither no longer observed";return null;
            }
            return altar!=null&&bot.getDistanceSqToCenter(altar)>20*20?approach(altar):null;
        }
        if(!equipped())return null;
        if(altar==null){
            if(!readyWither()||age<nextSite)return null;
            nextSite=age+20;BlockPos here=bot.getPosition();
            for(int i=0;i<12;i++){
                int k=Math.floorMod(siteIndex++,64);double a=(k%16)*Math.PI/8;int r=8+(k/16)*8;
                BlockPos q=here.add(Math.round(Math.cos(a)*r),0,Math.round(Math.sin(a)*r));
                for(int dy:new int[]{0,1,-1,3,-3})if(quietSite(q.up(dy))){altar=q.up(dy);starsBefore=count(Items.NETHER_STAR,-1);break;}
                if(altar!=null)break;
            }
            if(altar==null){status="no isolated safe Wither arena";return null;}
        }
        if(!bot.world.isBlockLoaded(altar)){status="wither altar unloaded";return null;}
        if(!bot.world.getEntitiesWithinAABB(EntityPlayer.class,new net.minecraft.util.math.AxisAlignedBB(altar).grow(48),e->!(e instanceof SurvivorPlayer)).isEmpty()){status="wither ritual paused: nearby player";return null;}
        if(bot.getDistanceSqToCenter(altar)>25){status="approaching isolated Wither arena";return approach(altar);}
        if(age<nextRitual)return bot.getPosition();nextRitual=age+20;
        BlockPos[] body={altar,altar.up(),altar.up().west(),altar.up().east()};
        for(BlockPos p:body){
            if(!bot.world.isBlockLoaded(p)||!SurvivorPermissions.allowed(bot,p,true))return null;
            if(bot.world.getBlockState(p).getBlock()==Blocks.SOUL_SAND)continue;
            if(!bot.world.isAirBlock(p)||count(SAND,-1)<1){status="ritual body incomplete";return null;}
            bot.requestJourneyBlock(p,new ResourceLocation("minecraft:soul_sand"));status="building Wither ritual";return null;
        }
        for(int x=-1;x<=1;x++){
            BlockPos p=altar.add(x,2,0);if(skull(p))continue;
            BlockPos support=p.down();
            if(!bot.world.isBlockLoaded(p)||!bot.world.isAirBlock(p)||!SurvivorPermissions.allowed(bot,p,true)||!SurvivorPermissions.interact(bot,support))return null;
            int slot=-1;for(int i=0;i<36;i++){ItemStack s=bot.inventory.getStackInSlot(i);if(!s.isEmpty()&&s.getItem()==Items.SKULL&&s.getMetadata()==1){slot=i;break;}}
            if(slot<0){status="ritual needs Wither skeleton skull";return null;}
            var trace=bot.world.rayTraceBlocks(bot.getPositionEyes(1F),new Vec3d(support).add(.5,.99,.5),false,true,false);
            if(bot.getDistanceSqToCenter(support)>16||trace==null||!support.equals(trace.getBlockPos())||trace.sideHit!=EnumFacing.UP)return approach(support);
            bot.equipInventorySlot(slot);bot.faceBlock(support);
            if(bot.interactionManager.processRightClickBlock(bot,bot.world,bot.getHeldItemMainhand(),EnumHand.MAIN_HAND,support,EnumFacing.UP,.5f,1,.5f)==EnumActionResult.SUCCESS){
                bot.swingArm(EnumHand.MAIN_HAND);
                if(x==1&&!skull(p)&&bot.world.getBlockState(altar).getBlock()!=Blocks.SOUL_SAND){waitingWither=true;started=age;status="Wither summoned via vanilla ritual";}
            }
            return bot.getPosition();
        }
        status="ritual complete; checking actual spawn";
        if(!bot.world.getEntitiesWithinAABB(EntityWither.class,new net.minecraft.util.math.AxisAlignedBB(altar).grow(16)).isEmpty()){waitingWither=true;started=age;}
        return null;
    }
    boolean dragonCombat(int age){
        if(bot.world.provider.getDimension()!=1||bot.getHealth()<bot.getMaxHealth()*.55f||bot.getFoodStats().getFoodLevel()<9)return false;
        EntityEnderCrystal crystal=null;double closest=48*48;
        for(var e:bot.world.getEntitiesWithinAABB(EntityEnderCrystal.class,bot.getEntityBoundingBox().grow(48))){
            double d=bot.getDistanceSq(e);if(!e.isDead&&d>64&&d<closest&&bot.canEntityBeSeen(e)){crystal=e;closest=d;}
        }
        if(crystal!=null&&bot.hasBowForBoss()&&bot.bossBow(crystal)){status="shooting End crystal";return true;}
        if(crystalsObserved())return false;
        EntityDragon dragon=null;closest=48*48;
        for(var e:bot.world.getEntitiesWithinAABB(EntityDragon.class,bot.getEntityBoundingBox().grow(48))){double d=bot.getDistanceSq(e);if(e.isEntityAlive()&&d<closest){dragon=e;closest=d;}}
        if(dragon==null)return false;
        var head=dragon.dragonPartHead;
        if(dragon.getPhaseManager().getCurrentPhase().getIsStationary()&&bot.getDistanceSq(head)<=8&&bot.canEntityBeSeen(head)&&bot.bestMelee()>=0){
            status="attacking perched dragon head";bot.bossMelee(head);return true;
        }
        if(bot.hasBowForBoss()&&bot.getDistanceSq(head)>9&&bot.getDistanceSq(head)<=48*48&&bot.canEntityBeSeen(head)){
            if(bot.bossBow(head)){status="shooting dragon";return true;}
        }
        return false;
    }
    BlockPos endPlan(int age){
        if(bot.world.provider.getDimension()!=1||hasEgg())return null;
        if(!bot.hasBowForBoss()&&crystalsObserved()){status="need ranged supplies for End crystals";return null;}
        if(crystalsObserved()){
            status="repositioning to visible End crystal";
            if(endWaypoint!=null&&age<endWaypointUntil&&bot.getDistanceSqToCenter(endWaypoint)>2&&SurvivorTerrain.stand(bot.world,endWaypoint))return endWaypoint;
            endWaypoint=null;long stop=System.nanoTime()+500_000L;
            var crystals=bot.world.getEntitiesWithinAABB(EntityEnderCrystal.class,bot.getEntityBoundingBox().grow(80),e->!e.isDead);
            crystals.sort(java.util.Comparator.comparingDouble(e->bot.getDistanceSq(e)));
            BlockPos here=bot.getPosition();double best=Double.POSITIVE_INFINITY;
            for(int i=0;i<24&&System.nanoTime()<stop;i++){
                int k=Math.floorMod(endCursor++,64);double angle=(k%16)*Math.PI/8;int radius=4+4*(k/16);
                BlockPos column=here.add(Math.round(Math.cos(angle)*radius),0,Math.round(Math.sin(angle)*radius));
                for(int dy:new int[]{0,1,-1,3,-3,6,-6}){
                    BlockPos q=column.up(dy);if(!SurvivorTerrain.stand(bot.world,q))continue;
                    var eye=new Vec3d(q).add(.5,bot.getEyeHeight(),.5);
                    for(int j=0;j<Math.min(8,crystals.size());j++){
                        var crystal=crystals.get(j);var point=new Vec3d(crystal.posX,crystal.posY+crystal.height*.5,crystal.posZ);
                        double d=eye.squareDistanceTo(point);if(d<64||d>48*48||bot.world.rayTraceBlocks(eye,point,false,true,false)!=null)continue;
                        double score=bot.getDistanceSqToCenter(q)+d*.1;if(score<best){best=score;endWaypoint=q;}
                    }
                }
            }
            if(endWaypoint!=null){endWaypointUntil=age+200;return endWaypoint;}
        }
        // Vanilla End portal/dragon arena is centered on the main island. Use loaded,
        // standable waypoints only; never teleport to the fountain or create terrain.
        if(bot.getPosition().getX()* (long)bot.getPosition().getX()+bot.getPosition().getZ()*(long)bot.getPosition().getZ()>32*32){
            if(endWaypoint!=null&&age<endWaypointUntil&&bot.getDistanceSqToCenter(endWaypoint)>2&&SurvivorTerrain.stand(bot.world,endWaypoint))return endWaypoint;
            BlockPos here=bot.getPosition(),best=null;double score=here.getX()*(double)here.getX()+here.getZ()*(double)here.getZ();
            double heading=Math.atan2(-bot.posZ,-bot.posX);long stop=System.nanoTime()+500_000L;
            for(double turn:new double[]{0,.4,-.4,.8,-.8,1.2,-1.2})for(int radius:new int[]{8,16,24}){
                if(System.nanoTime()>stop)break;
                BlockPos col=here.add(Math.round(Math.cos(heading+turn)*radius),0,Math.round(Math.sin(heading+turn)*radius));
                for(int dy:new int[]{0,1,-1,3,-3,6,-6,12,-12,16,-16}){
                    BlockPos p=col.up(dy);if(!SurvivorTerrain.stand(bot.world,p))continue;
                    double d=p.getX()*(double)p.getX()+p.getZ()*(double)p.getZ();if(d<score){score=d;best=p;}
                }
            }
            if(best!=null){endWaypoint=best;endWaypointUntil=age+200;status="approaching main End island";return best;}
        }
        for(var dragon:bot.world.getEntitiesWithinAABB(EntityDragon.class,bot.getEntityBoundingBox().grow(64))){
            if(!dragon.isEntityAlive())continue;
            if(dragon.getPhaseManager().getCurrentPhase().getIsStationary()){status="approaching perched dragon";return approach(dragon.dragonPartHead.getPosition());}
            status="waiting for dragon to perch";return bot.getPosition();
        }
        if(egg==null||!bot.world.isBlockLoaded(egg)||bot.world.getBlockState(egg).getBlock()!=Blocks.DRAGON_EGG){
            egg=null;
            if(age<nextEgg)return null;nextEgg=age+5;
            if(eggSearch==null||eggSearch.distanceSq(bot.getPosition())>100){eggSearch=bot.getPosition();eggCursor=0;}
            int size=33*33*17;long stop=System.nanoTime()+400_000L;
            for(int i=0;i<160&&System.nanoTime()<stop;i++){
                int k=eggCursor++%size;BlockPos p=eggSearch.add(k%33-16,(k/1089)%17-8,(k/33)%33-16);
                if(bot.world.isBlockLoaded(p)&&bot.world.getBlockState(p).getBlock()==Blocks.DRAGON_EGG){egg=p;break;}
            }
            if(egg==null){status="searching for actual dragon egg";return null;}
        }
        if(!SurvivorPermissions.interact(bot,egg)){status="dragon egg protected";return null;}
        BlockPos support=egg.down(),torch=egg.down(2);
        if(!bot.world.isBlockLoaded(support)||!bot.world.isBlockLoaded(torch))return null;
        if(bot.getDistanceSqToCenter(egg)>16)return approach(egg);
        if(bot.world.getBlockState(support).getBlock()==Blocks.BEDROCK||bot.world.getBlockState(torch).getBlock()==Blocks.BEDROCK){
            // Right clicking the vanilla egg relocates it naturally. Never set or give an egg ourselves.
            var trace=bot.world.rayTraceBlocks(bot.getPositionEyes(1F),new Vec3d(egg).add(.5,.5,.5),false,true,false);
            if(trace==null||!egg.equals(trace.getBlockPos()))return approach(egg);
            if(age>=nextRitual){nextRitual=age+40;bot.interactionManager.processRightClickBlock(bot,bot.world,bot.getHeldItemMainhand(),EnumHand.MAIN_HAND,egg,trace.sideHit,.5f,.5f,.5f);egg=null;eggCursor=0;}
            return bot.getPosition();
        }
        if(!bot.world.isAirBlock(torch)&&bot.world.getBlockState(torch).getBlock()!=Blocks.TORCH){if(bot.mineEggSupport(torch)){status="clearing torch cavity";return bot.getPosition();}return approach(torch);}
        if(bot.world.getBlockState(torch).getBlock()!=Blocks.TORCH){
            if(count(Item.getItemFromBlock(Blocks.TORCH),-1)==0){status="need torch for dragon egg";return null;}
            if(bot.requestJourneyBlock(torch,new ResourceLocation("minecraft:torch")))status="placing torch below egg";
            return null;
        }
        if(bot.mineEggSupport(support)){status="recovering egg using real falling-block mechanic";return bot.getPosition();}
        return approach(support);
    }
    ItemStack endSupply(){return egg!=null&&!hasEgg()&&count(Item.getItemFromBlock(Blocks.TORCH),-1)==0?new ItemStack(Item.getItemFromBlock(Blocks.TORCH)):ItemStack.EMPTY;}
}
