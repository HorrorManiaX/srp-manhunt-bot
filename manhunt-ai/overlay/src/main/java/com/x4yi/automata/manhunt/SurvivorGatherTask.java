package com.x4yi.automata.manhunt;

import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.monster.*;
import net.minecraft.entity.passive.*;
import net.minecraft.init.Items;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import com.x4yi.automata.compat.ManhuntCompat;

/** AltoClef-style resource subtasks for actual mob drops and vanilla bucket interactions.
 * Never manufactures drops, forces spawns, attacks owned animals or edits claims.
 */
final class SurvivorGatherTask {
    private final SurvivorPlayer bot;
    private Item wanted;
    private int meta,deadline,nextScan,cursor,nextAttack,waitingSince;
    private static final Item WOOL=Item.getItemFromBlock(Blocks.WOOL);
    private boolean peaceful(){return wanted==Items.MILK_BUCKET||wanted==Items.EGG||wanted==WOOL;}
    private int slot(Item item){for(int i=0;i<36;i++)if(!bot.inventory.getStackInSlot(i).isEmpty()&&bot.inventory.getStackInSlot(i).getItem()==item)return i;return -1;}
    private BlockPos origin,liquid,destination,exploreGoal;
    private final SurvivorExploreMemory explored=new SurvivorExploreMemory();
    private int exploreCursor,exploreUntil;
    private EntityLivingBase quarry;
    SurvivorGatherTask(SurvivorPlayer bot){this.bot=bot;}
    BlockPos destination(){return destination;}
    ItemStack wanted(){return wanted==null?ItemStack.EMPTY:new ItemStack(wanted,1,meta);}
    void routeFailed(BlockPos p){if(p!=null&&p.equals(destination)){explored.visit(p.getX(),p.getZ(),bot.ageTicks()+2400);clear();nextScan=0;}}
    boolean targets(EntityLivingBase e){return !peaceful()&&e!=null&&e==quarry&&e.isEntityAlive();}
    void clear(){wanted=null;quarry=null;liquid=null;origin=null;destination=null;exploreGoal=null;cursor=0;waitingSince=0;}
    static boolean supported(ItemStack stack){
        if(stack.isEmpty())return false;
        Item i=stack.getItem();
        return i==WOOL||i==Items.MILK_BUCKET||i==Items.EGG||i==Items.MAGMA_CREAM||i==Items.RABBIT_HIDE||i==Items.RABBIT||i==Items.RABBIT_FOOT||i==Items.GHAST_TEAR||i==Items.SHULKER_SHELL||i==Items.PRISMARINE_SHARD||i==Items.PRISMARINE_CRYSTALS||i==Items.WATER_BUCKET||i==Items.LAVA_BUCKET||i==Items.ENDER_PEARL||i==Items.BLAZE_ROD||i==Items.BONE||i==Items.ARROW||i==Items.STRING||i==Items.SPIDER_EYE||i==Items.GUNPOWDER||i==Items.ROTTEN_FLESH||i==Items.SLIME_BALL||i==Items.LEATHER||i==Items.FEATHER||i==Items.BEEF||i==Items.PORKCHOP||i==Items.CHICKEN||i==Items.MUTTON||i==Items.SKULL&&stack.getMetadata()==1;
    }
    private boolean matches(EntityLivingBase e){
        if(wanted==WOOL)return e instanceof EntitySheep sheep&&!sheep.getSheared()&&(meta==32767||sheep.getFleeceColor().getMetadata()==meta);
        if(wanted==Items.MILK_BUCKET)return e.getClass()==EntityCow.class;
        if(wanted==Items.EGG)return e.getClass()==EntityChicken.class;
        if(wanted==Items.MAGMA_CREAM)return e instanceof EntityMagmaCube;
        if(wanted==Items.RABBIT_HIDE||wanted==Items.RABBIT||wanted==Items.RABBIT_FOOT)return e.getClass()==EntityRabbit.class;
        if(wanted==Items.GHAST_TEAR)return e instanceof EntityGhast;
        if(wanted==Items.SHULKER_SHELL)return e instanceof EntityShulker;
        if(wanted==Items.PRISMARINE_SHARD||wanted==Items.PRISMARINE_CRYSTALS)return e instanceof EntityGuardian;
        if(wanted==Items.ENDER_PEARL)return e instanceof EntityEnderman;
        if(wanted==Items.BLAZE_ROD)return e instanceof EntityBlaze;
        if(wanted==Items.BONE)return e instanceof AbstractSkeleton;
        if(wanted==Items.STRING||wanted==Items.SPIDER_EYE)return e instanceof EntitySpider;
        if(wanted==Items.ARROW)return e instanceof net.minecraft.entity.monster.EntitySkeleton;
        if(wanted==Items.GUNPOWDER)return e instanceof EntityCreeper;
        if(wanted==Items.ROTTEN_FLESH)return e instanceof EntityZombie;
        if(wanted==Items.SLIME_BALL)return e instanceof EntitySlime&&!(e instanceof EntityMagmaCube);
        if(wanted==Items.SKULL)return e instanceof EntityWitherSkeleton;
        if(wanted==Items.LEATHER||wanted==Items.BEEF)return e.getClass()==EntityCow.class;
        if(wanted==Items.FEATHER||wanted==Items.CHICKEN)return e.getClass()==EntityChicken.class;
        if(wanted==Items.PORKCHOP)return e.getClass()==EntityPig.class;
        if(wanted==Items.MUTTON)return e.getClass()==EntitySheep.class;
        return false;
    }
    private boolean allowed(EntityLivingBase e){
        if(e==null||!e.isEntityAlive()||e.world!=bot.world||!matches(e)||!bot.world.isBlockLoaded(e.getPosition())||!SurvivorPermissions.allowed(bot,e.getPosition(),false))return false;
        if(e instanceof EntityAnimal animal){
            if(animal.isChild()||animal.hasCustomName()||animal.isInLove()||animal.getLeashed())return false;
            for(var p:bot.getServer().getPlayerList().getPlayers())if(p.world==bot.world&&p.getDistanceSq(animal)<100)return false;
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
                BlockPos p=e.getPosition().add(x,0,z);if(!bot.world.isBlockLoaded(p))return false;
                var b=bot.world.getBlockState(p).getBlock();
                if(b instanceof net.minecraft.block.BlockFence||b instanceof net.minecraft.block.BlockFenceGate||b instanceof net.minecraft.block.BlockWall)return false;
            }
        }
        return true;
    }
    private boolean liquidAt(BlockPos p){
        if(p==null||!bot.world.isBlockLoaded(p)||!SurvivorPermissions.allowed(bot,p,false)||!SurvivorPermissions.interact(bot,p))return false;
        var state=bot.world.getBlockState(p);
        return state.getBlock() instanceof BlockLiquid&&state.getMaterial()==(wanted==Items.WATER_BUCKET?Material.WATER:Material.LAVA)&&state.getValue(BlockLiquid.LEVEL)==0;
    }
    private int bucket(){for(int i=0;i<36;i++)if(!bot.inventory.getStackInSlot(i).isEmpty()&&bot.inventory.getStackInSlot(i).getItem()==Items.BUCKET)return i;return -1;}
    private BlockPos approach(BlockPos p){
        BlockPos best=null;double score=Double.POSITIVE_INFINITY;
        for(EnumFacing f:EnumFacing.HORIZONTALS)for(int r=1;r<=3;r++)for(int dy:new int[]{0,1,2,-1}){
            BlockPos q=p.offset(f,r).up(dy);if(!SurvivorTerrain.stand(bot.world,q))continue;
            Vec3d eye=new Vec3d(q).add(.5,bot.getEyeHeight(),.5),end=new Vec3d(p).add(.5,.3,.5);
            if(eye.squareDistanceTo(end)>20)continue;
            var hit=bot.world.rayTraceBlocks(eye,end,true,false,false);
            if(hit==null||!p.equals(hit.getBlockPos()))continue;
            double d=bot.getDistanceSqToCenter(q);if(d<score){best=q;score=d;}
        }
        return best;
    }
    private boolean explore(int age){
        BlockPos here=bot.getPosition();
        explored.visit(here.getX(),here.getZ(),bot.ageTicks()+1200);
        if(exploreGoal!=null){
            if(bot.getDistanceSqToCenter(exploreGoal)<9||age>=exploreUntil){
                explored.visit(exploreGoal.getX(),exploreGoal.getZ(),bot.ageTicks()+1200);
                exploreGoal=null;origin=null;cursor=0;
            }else {destination=exploreGoal;return true;}
        }
        long stop=System.nanoTime()+500_000L;
        for(int i=0;i<12&&System.nanoTime()<stop;i++){
            int[] off=SurvivorExplorationPolicy.waypoint(exploreCursor++);
            BlockPos col=here.add(off[0],0,off[1]);
            if(explored.recent(col.getX(),col.getZ(),bot.ageTicks()))continue;
            for(int dy:new int[]{0,1,-1,3,-3,6,-6,12,-12,20,-20}){
                BlockPos p=col.up(dy);
                if(!SurvivorTerrain.stand(bot.world,p)||SurvivorTerrain.safeExits(bot.world,p)==0)continue;
                exploreGoal=p;exploreUntil=age+500;destination=p;return true;
            }
        }
        destination=null;return false;
    }
    boolean plan(ItemStack need,int age){
        if(!supported(need)){clear();return false;}
        if(wanted!=need.getItem()||meta!=need.getMetadata()){clear();wanted=need.getItem();meta=need.getMetadata();deadline=age+600;nextScan=0;}
        if(bot.getHealth()<bot.getMaxHealth()*.65f||bot.getFoodStats().getFoodLevel()<10){destination=null;return false;}
        if(age>=deadline&&!(wanted==Items.EGG&&allowed(quarry)&&age-waitingSince<16000)){quarry=null;liquid=null;destination=null;origin=null;cursor=0;deadline=age+600;}
        if(wanted==Items.WATER_BUCKET||wanted==Items.LAVA_BUCKET){
            if(bucket()<0){clear();return false;}
            if(liquidAt(liquid)&&destination!=null)return true;
            liquid=null;destination=null;
            if(exploreGoal!=null&&bot.getDistanceSqToCenter(exploreGoal)>9&&age<exploreUntil){destination=exploreGoal;return true;}
            if(age<nextScan)return false;nextScan=age+3;
            if(origin==null||origin.distanceSq(bot.getPosition())>16){origin=bot.getPosition();cursor=0;}
            int size=SurvivorExplorationPolicy.SCAN_SIZE;
            long until=System.nanoTime()+400_000L;
            for(int n=0;n<128&&System.nanoTime()<until;n++){
                int[] o=SurvivorExplorationPolicy.scanOffset(Math.floorMod(cursor++,size));
                BlockPos p=origin.add(o[0],o[1],o[2]);if(!liquidAt(p))continue;
                BlockPos q=approach(p);if(q!=null){liquid=p;destination=q;exploreGoal=null;return true;}
            }
            if(cursor>=size){cursor=0;return explore(age);}
            if(SurvivorTerrain.stand(bot.world,origin)){destination=origin;return true;}
            return false;
        }
        if(peaceful()){
            if(wanted==WOOL&&slot(Items.SHEARS)<0||wanted==Items.MILK_BUCKET&&bucket()<0){clear();return false;}
        }else if(bot.bestMelee()<0&&!bot.hasLoadedGun()){clear();return false;}
        if(allowed(quarry)&&bot.getDistanceSq(quarry)<24*24){destination=wanted==Items.EGG&&bot.getDistanceSq(quarry)<16?bot.getPosition():quarry.getPosition();return true;}
        quarry=null;destination=null;
        if(age<nextScan)return exploreGoal!=null&&explore(age);nextScan=age+20;
        double score=24*24;
        for(EntityLivingBase e:bot.world.getEntitiesWithinAABB(EntityLivingBase.class,bot.getEntityBoundingBox().grow(24))){
            if(e==bot||!allowed(e)||!bot.canEntityBeSeen(e))continue;
            double d=bot.getDistanceSq(e);if(d<score){score=d;quarry=e;}
        }
        if(quarry==null)return explore(age);
        exploreGoal=null;destination=quarry.getPosition();waitingSince=age;return true;
    }
    boolean act(int age){
        if(liquidAt(liquid)&&bot.getDistanceSqToCenter(liquid)<=16){
            int slot=bucket();if(slot<0){clear();return false;}
            bot.equipInventorySlot(slot);bot.faceBlock(liquid);bot.moveForward=0;bot.moveStrafing=0;
            Vec3d from=bot.getPositionEyes(1F),to=from.add(bot.getLook(1F).scale(5));
            var hit=bot.world.rayTraceBlocks(from,to,true,false,false);
            if(hit==null||!liquid.equals(hit.getBlockPos()))return true;
            if(!SurvivorPermissions.allowed(bot,liquid,false)||!SurvivorPermissions.interact(bot,liquid)){clear();return false;}
            if(bot.interactionManager.processRightClick(bot,bot.world,bot.getHeldItemMainhand(),EnumHand.MAIN_HAND)==EnumActionResult.SUCCESS)clear();
            return true;
        }
        if(peaceful()){
            if(!allowed(quarry)){clear();return false;}
            if(wanted==Items.EGG&&bot.getDistanceSq(quarry)<16){bot.moveForward=0;bot.moveStrafing=0;return true;}
            if(bot.getDistanceSq(quarry)>6.25||!bot.canEntityBeSeen(quarry))return false;
            int slot=slot(wanted==WOOL?Items.SHEARS:Items.BUCKET);
            if(slot<0){clear();return false;}
            bot.equipInventorySlot(slot);bot.faceEntityForFood(quarry);bot.moveForward=0;bot.moveStrafing=0;
            if(age>=nextAttack){nextAttack=age+20;if(bot.interactOn(quarry,EnumHand.MAIN_HAND)==EnumActionResult.SUCCESS){bot.swingArm(EnumHand.MAIN_HAND);clear();}}
            return true;
        }
        if(!allowed(quarry)||ManhuntCompat.isHostile(quarry)||!(quarry instanceof EntityAnimal)||bot.getDistanceSq(quarry)>6.25||!bot.canEntityBeSeen(quarry))return false;
        int slot=bot.bestMelee();if(slot<0)return false;
        bot.equipInventorySlot(slot);bot.faceEntityForFood(quarry);bot.moveForward=0;bot.moveStrafing=0;
        if(age>=nextAttack&&bot.getCooledAttackStrength(0)>=.9f){nextAttack=age+15;bot.attackTargetEntityWithCurrentItem(quarry);bot.swingArm(EnumHand.MAIN_HAND);}
        return true;
    }
}
