package com.x4yi.automata.manhunt;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.block.Block;
import net.minecraft.block.BlockCrops;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/** Adaptation of AltoClef CollectCropTask and Automatone FarmProcess for 1.12.2.
 * Harvest mature crops only, replant with actual seeds, respect claims and nearby humans.
 */
final class SurvivorFarm {
    private final SurvivorPlayer bot;
    private BlockPos crop,replant,origin;
    private Item seed;
    private int cursor,next,deadline;
    SurvivorFarm(SurvivorPlayer bot){this.bot=bot;}
    void interrupt(){crop=null;origin=null;cursor=0;}
    private boolean permitted(BlockPos p,boolean place){
        if(!bot.world.isBlockLoaded(p)||!SurvivorPermissions.allowed(bot,p,place))return false;
        for(var player:bot.getServer().getPlayerList().getPlayers())if(player.world==bot.world&&player.getDistanceSqToCenter(p)<16*16)return false;
        return true;
    }
    private Item seed(Block b){
        if(b==Blocks.WHEAT)return Items.WHEAT_SEEDS;
        if(b==Blocks.CARROTS)return Items.CARROT;
        if(b==Blocks.POTATOES)return Items.POTATO;
        if(b==Blocks.BEETROOTS)return Items.BEETROOT_SEEDS;
        return null;
    }
    private int slot(Item item){if(item==null)return -1;for(int i=0;i<36;i++){ItemStack s=bot.inventory.getStackInSlot(i);if(!s.isEmpty()&&s.getItem()==item)return i;}return -1;}
    private boolean mature(BlockPos p){
        if(!bot.world.isBlockLoaded(p))return false;
        var s=bot.world.getBlockState(p);
        return s.getBlock() instanceof BlockCrops c&&seed(c)!=null&&c.isMaxAge(s)&&permitted(p,false)&&permitted(p,true);
    }
    BlockPos destination(){
        BlockPos p=replant!=null?replant:crop;
        if(p==null)return null;
        BlockPos best=null;double dist=Double.POSITIVE_INFINITY;
        for(var f:EnumFacing.HORIZONTALS)for(int r=1;r<=2;r++)for(int y:new int[]{0,1,-1}){
            BlockPos q=p.offset(f,r).up(y);
            if(!SurvivorTerrain.stand(bot.world,q))continue;
            double d=bot.getDistanceSqToCenter(q);if(d<dist){best=q;dist=d;}
        }
        return best;
    }
    void plan(int age,boolean stressed){
        if(stressed||bot.world.provider.getDimension()!=0){interrupt();return;}
        if(replant!=null){
            if(age>=deadline||!bot.world.isBlockLoaded(replant)||!bot.world.isAirBlock(replant)||bot.world.getBlockState(replant.down()).getBlock()!=Blocks.FARMLAND||!permitted(replant,true)){replant=null;seed=null;}
            else if(slot(seed)>=0)return;
            else return;
        }
        if(crop!=null&&age<deadline&&mature(crop))return;
        crop=null;
        if(age<next)return;next=age+10;
        if(origin==null||origin.distanceSq(bot.getPosition())>16){origin=bot.getPosition();cursor=0;}
        int size=17*17*5;long stop=System.nanoTime()+250_000L;
        for(int i=0;i<64&&System.nanoTime()<stop;i++){
            int k=Math.floorMod(cursor++,size);
            BlockPos p=origin.add(k%17-8,k/289-2,(k/17)%17-8);
            if(mature(p)){crop=p;deadline=age+240;return;}
        }
    }
    boolean act(int age){
        if(replant!=null){
            if(slot(seed)<0||bot.getDistanceSqToCenter(replant)>16||!permitted(replant,true))return false;
            BlockPos soil=replant.down();if(!permitted(soil,true))return false;
            var trace=bot.world.rayTraceBlocks(bot.getPositionEyes(1F),new Vec3d(soil).add(.5,.9,.5),false,true,false);
            if(trace==null||!soil.equals(trace.getBlockPos())||trace.sideHit!=EnumFacing.UP)return false;
            bot.equipInventorySlot(slot(seed));bot.faceBlock(soil);bot.moveForward=0;bot.moveStrafing=0;
            bot.interactionManager.processRightClickBlock(bot,bot.world,bot.getHeldItemMainhand(),EnumHand.MAIN_HAND,soil,EnumFacing.UP,.5f,1,.5f);
            if(!bot.world.isAirBlock(replant)){replant=null;seed=null;bot.swingArm(EnumHand.MAIN_HAND);}
            return true;
        }
        if(crop==null||!mature(crop)||bot.getDistanceSqToCenter(crop)>16)return false;
        var trace=bot.world.rayTraceBlocks(bot.getPositionEyes(1F),new Vec3d(crop).add(.5,.5,.5),false,false,false);
        if(trace==null||!crop.equals(trace.getBlockPos()))return false;
        bot.faceBlock(crop);bot.moveForward=0;bot.moveStrafing=0;
        var event=net.minecraftforge.common.ForgeHooks.onLeftClickBlock(bot,crop,trace.sideHit,trace.hitVec);
        if(event.isCanceled()||event.getUseBlock()==net.minecraftforge.fml.common.eventhandler.Event.Result.DENY||event.getUseItem()==net.minecraftforge.fml.common.eventhandler.Event.Result.DENY){crop=null;return false;}
        Item planting=seed(bot.world.getBlockState(crop).getBlock());
        if(bot.interactionManager.tryHarvestBlock(crop)){SurvivorMemory.get((net.minecraft.world.WorldServer)bot.world).count(bot.getUniqueID(),"mined");replant=crop;seed=planting;deadline=age+240;bot.swingArm(EnumHand.MAIN_HAND);}
        crop=null;return true;
    }
}
