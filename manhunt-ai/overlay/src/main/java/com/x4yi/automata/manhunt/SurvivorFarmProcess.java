/*
 * Server adaptation of Automatone FarmProcess (LGPL-3.0-or-later).
 * Original Baritone contributors; adapted to Forge 1.12.2 server player interactions.
 */
package com.x4yi.automata.manhunt;

import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.block.Block;
import net.minecraft.block.BlockCrops;
import net.minecraft.block.BlockNetherWart;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/** A persistent-area farm process, independent of emergency food acquisition.
 * Only acts on existing crops/soil and only with real supplies. */
final class SurvivorFarmProcess {
    private final SurvivorPlayer bot;
    private BlockPos center,target,approach;
    private int radius,cursor,next,expires,nextAction;
    private boolean fertilize;
    private SurvivorFarmPolicy.Action action=SurvivorFarmPolicy.Action.NONE;
    private Item seed;
    private final java.util.LinkedHashMap<BlockPos,Integer> rejected=new java.util.LinkedHashMap<>();
    SurvivorFarmProcess(SurvivorPlayer bot){this.bot=bot;}
    void start(BlockPos center,int radius,boolean fertilize){
        this.center=center.toImmutable();this.radius=radius;this.fertilize=fertilize;cursor=next=nextAction=0;rejected.clear();clearTarget();
    }
    void clear(){center=null;rejected.clear();clearTarget();}
    private void clearTarget(){target=null;approach=null;seed=null;action=SurvivorFarmPolicy.Action.NONE;}
    String status(){return target==null?"scanning farm":action+" "+target;}
    boolean inArea(BlockPos p){return center!=null&&SurvivorFarmPolicy.inArea(p.getX()-center.getX(),p.getY()-center.getY(),p.getZ()-center.getZ(),radius);}
    void failed(BlockPos p,int age){
        if(p!=null&&p.equals(approach)&&target!=null){rejected.put(target,age+400);while(rejected.size()>64)rejected.remove(rejected.keySet().iterator().next());clearTarget();}
    }
    private boolean permitted(BlockPos p,boolean place){
        if(!inArea(p)||!bot.world.isBlockLoaded(p)||!bot.world.getWorldBorder().contains(p)||!SurvivorPermissions.allowed(bot,p,place)||!SurvivorPermissions.interact(bot,p))return false;
        for(var human:bot.getServer().getPlayerList().getPlayers())if(human!=bot&&human.world==bot.world&&human.getDistanceSqToCenter(p)<64)return false;
        return true;
    }
    private int slot(Item item,int meta){
        if(item==null)return -1;
        for(int i=0;i<36;i++){ItemStack s=bot.inventory.getStackInSlot(i);if(!s.isEmpty()&&s.getItem()==item&&(meta<0||s.getMetadata()==meta))return i;}
        return -1;
    }
    private static Item cropSeed(Block b){
        if(b==Blocks.WHEAT)return Items.WHEAT_SEEDS;
        if(b==Blocks.CARROTS)return Items.CARROT;
        if(b==Blocks.POTATOES)return Items.POTATO;
        if(b==Blocks.BEETROOTS)return Items.BEETROOT_SEEDS;
        if(b==Blocks.NETHER_WART)return Items.NETHER_WART;
        return null;
    }
    private Item seedFor(Block soil){
        if(soil==Blocks.SOUL_SAND)return slot(Items.NETHER_WART,-1)>=0?Items.NETHER_WART:null;
        if(soil!=Blocks.FARMLAND)return null;
        for(Item item:new Item[]{Items.WHEAT_SEEDS,Items.BEETROOT_SEEDS,Items.CARROT,Items.POTATO,Items.MELON_SEEDS,Items.PUMPKIN_SEEDS})if(slot(item,-1)>=0)return item;
        return null;
    }
    private SurvivorFarmPolicy.Action classify(BlockPos p){
        if(!bot.world.isBlockLoaded(p)||!bot.world.isBlockLoaded(p.down()))return SurvivorFarmPolicy.Action.NONE;
        var state=bot.world.getBlockState(p);Block b=state.getBlock(),below=bot.world.getBlockState(p.down()).getBlock();
        boolean mature=b instanceof BlockCrops c&&c.isMaxAge(state)||b==Blocks.NETHER_WART&&state.getValue(BlockNetherWart.AGE)==3||b==Blocks.PUMPKIN||b==Blocks.MELON_BLOCK||(b==Blocks.REEDS||b==Blocks.CACTUS)&&below==b;
        if(mature&&permitted(p,false))return SurvivorFarmPolicy.Action.HARVEST;
        if(b==Blocks.AIR&&seedFor(below)!=null&&permitted(p,true)&&permitted(p.down(),true))return SurvivorFarmPolicy.Action.PLANT;
        if(fertilize&&b instanceof BlockCrops c&&!c.isMaxAge(state)&&slot(Items.DYE,15)>=0&&permitted(p,true))return SurvivorFarmPolicy.Action.FERTILIZE;
        return SurvivorFarmPolicy.Action.NONE;
    }
    private BlockPos findApproach(BlockPos p,SurvivorFarmPolicy.Action a){
        BlockPos hitPos=a==SurvivorFarmPolicy.Action.PLANT?p.down():p;
        BlockPos best=null;double distance=Double.POSITIVE_INFINITY;
        for(EnumFacing f:EnumFacing.HORIZONTALS)for(int r=1;r<=3;r++)for(int dy:new int[]{0,1,-1}){
            BlockPos q=p.offset(f,r).up(dy);if(!SurvivorTerrain.stand(bot.world,q)||bot.world.getBlockState(q.down()).getBlock()==Blocks.FARMLAND)continue;
            Vec3d eyes=new Vec3d(q).add(.5,bot.getEyeHeight(),.5),end=new Vec3d(hitPos).add(.5,a==SurvivorFarmPolicy.Action.PLANT?.93:.35,.5);
            if(eyes.squareDistanceTo(end)>16)continue;
            var trace=bot.world.rayTraceBlocks(eyes,end,false,false,false);
            if(trace==null||!hitPos.equals(trace.getBlockPos())||a==SurvivorFarmPolicy.Action.PLANT&&trace.sideHit!=EnumFacing.UP)continue;
            double d=bot.getDistanceSqToCenter(q);if(d<distance){best=q;distance=d;}
        }
        return best;
    }
    BlockPos plan(int age){
        if(center==null)return null;
        if(target!=null&&age<expires&&classify(target)==action)return approach;
        if(target!=null&&age>=expires)failed(approach,age);
        clearTarget();
        if(age<next)return null;next=age+5;
        int size=SurvivorFarmPolicy.size(radius);long stop=System.nanoTime()+350_000L;
        for(int i=0;i<96&&System.nanoTime()<stop;i++){
            int[] off=SurvivorFarmPolicy.offset(Math.floorMod(cursor++,size),radius);
            BlockPos p=center.add(off[0],off[1],off[2]);
            if(!inArea(p)||rejected.getOrDefault(p,0)>age)continue;
            var a=classify(p);if(a==SurvivorFarmPolicy.Action.NONE)continue;
            BlockPos q=findApproach(p,a);if(q==null)continue;
            target=p;approach=q;action=a;expires=age+300;
            if(a==SurvivorFarmPolicy.Action.PLANT)seed=seedFor(bot.world.getBlockState(p.down()).getBlock());
            return approach;
        }
        return null;
    }
    boolean act(int age){
        if(target==null||age<nextAction||classify(target)!=action||bot.getDistanceSqToCenter(target)>16)return false;
        BlockPos p=target,hitPos=action==SurvivorFarmPolicy.Action.PLANT?p.down():p;
        Vec3d end=new Vec3d(hitPos).add(.5,action==SurvivorFarmPolicy.Action.PLANT?.93:.35,.5);
        var hit=bot.world.rayTraceBlocks(bot.getPositionEyes(1F),end,false,false,false);
        if(hit==null||!hitPos.equals(hit.getBlockPos())||action==SurvivorFarmPolicy.Action.PLANT&&hit.sideHit!=EnumFacing.UP)return false;
        bot.faceBlock(hitPos);bot.moveForward=0;bot.moveStrafing=0;nextAction=age+8;
        if(action==SurvivorFarmPolicy.Action.HARVEST){
            Item previous=cropSeed(bot.world.getBlockState(p).getBlock());
            var event=net.minecraftforge.common.ForgeHooks.onLeftClickBlock(bot,p,hit.sideHit,hit.hitVec);
            if(event.isCanceled()||event.getUseBlock()==net.minecraftforge.fml.common.eventhandler.Event.Result.DENY||event.getUseItem()==net.minecraftforge.fml.common.eventhandler.Event.Result.DENY){failed(approach,age);return false;}
            if(bot.interactionManager.tryHarvestBlock(p)){
                bot.swingArm(EnumHand.MAIN_HAND);SurvivorMemory.get((net.minecraft.world.WorldServer)bot.world).count(bot.getUniqueID(),"mined");
                if(previous!=null&&slot(previous,-1)>=0&&classify(p)==SurvivorFarmPolicy.Action.PLANT){action=SurvivorFarmPolicy.Action.PLANT;seed=previous;return true;}
                clearTarget();return true;
            }
            failed(approach,age);return false;
        }
        int held=action==SurvivorFarmPolicy.Action.FERTILIZE?slot(Items.DYE,15):slot(seed,-1);
        if(held<0){clearTarget();return false;}
        bot.equipInventorySlot(held);
        Vec3d v=hit.hitVec.subtract(new Vec3d(hitPos));
        var result=bot.interactionManager.processRightClickBlock(bot,bot.world,bot.getHeldItemMainhand(),EnumHand.MAIN_HAND,hitPos,hit.sideHit,(float)v.x,(float)v.y,(float)v.z);
        if(result==net.minecraft.util.EnumActionResult.SUCCESS){bot.swingArm(EnumHand.MAIN_HAND);clearTarget();return true;}
        failed(approach,age);return false;
    }
    static boolean cropLoot(ItemStack s){
        if(s.isEmpty())return false;Item i=s.getItem();
        return i==Items.WHEAT||i==Items.WHEAT_SEEDS||i==Items.BEETROOT||i==Items.BEETROOT_SEEDS||i==Items.CARROT||i==Items.POTATO||i==Items.MELON||i==Items.MELON_SEEDS||i==Items.PUMPKIN_SEEDS||i==Items.NETHER_WART||i==Items.REEDS||i==Item.getItemFromBlock(Blocks.CACTUS)||i==Item.getItemFromBlock(Blocks.PUMPKIN);
    }
}
