/*
 * Adapted from Automata LumberjackJob's connected-log work queue (GPL-3.0-or-later).
 * Live server-player version; no custom fake-player inventory or free blocks.
 */
package com.x4yi.automata.manhunt;
import java.util.*;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.item.*;
import net.minecraft.util.*;
import net.minecraft.util.math.*;

final class SurvivorTreeCare {
    private final SurvivorPlayer bot;
    private final com.x4yi.automata.ai.jobs.BlockWorkQueue logs=new com.x4yi.automata.ai.jobs.BlockWorkQueue(128);
    private final LinkedHashMap<BlockPos,Integer> roots=new LinkedHashMap<>();
    private int dimension=Integer.MIN_VALUE;
    SurvivorTreeCare(SurvivorPlayer bot){this.bot=bot;}
    private void dimension(){int d=bot.world.provider.getDimension();if(d!=dimension){logs.clear();roots.clear();dimension=d;}}
    private static boolean log(Block b){return b==Blocks.LOG||b==Blocks.LOG2;}
    private boolean nearLeaves(BlockPos p){
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)for(int dy=0;dy<=5;dy++){
            BlockPos q=p.add(dx,dy,dz);
            if(!bot.world.isBlockLoaded(q))continue;
            Block b=bot.world.getBlockState(q).getBlock();
            if(b==Blocks.LEAVES||b==Blocks.LEAVES2)return true;
        }
        return false;
    }
    void harvested(BlockPos p,IBlockState old,boolean natural){
        dimension();Block b=old.getBlock();if(!log(b)||!natural)return;
        if(bot.world.isBlockLoaded(p.down())){
            Block soil=bot.world.getBlockState(p.down()).getBlock();
            if(soil==Blocks.DIRT||soil==Blocks.GRASS){
                int species=b.damageDropped(old)+(b==Blocks.LOG2?4:0);
                roots.put(p.toImmutable(),species);
                while(roots.size()>12)roots.remove(roots.keySet().iterator().next());
            }
        }
        for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            if(dx==0&&dy==0&&dz==0)continue;
            BlockPos q=p.add(dx,dy,dz);
            if(!bot.world.isBlockLoaded(q)||!log(bot.world.getBlockState(q).getBlock())||!SurvivorPermissions.allowed(bot,q,false))continue;
            if(!logs.contains(q.toLong()))logs.append(q.toLong());
        }
    }
    boolean natural(BlockPos p,IBlockState state){return log(state.getBlock())&&nearLeaves(p);}
    BlockPos nextLog(){dimension();return logs.isEmpty()?null:BlockPos.fromLong(logs.poll());}
    boolean replant(){
        dimension();
        if(roots.isEmpty())return false;
        var it=roots.entrySet().iterator();
        while(it.hasNext()){
            var e=it.next();BlockPos p=e.getKey(),soil=p.down();
            if(bot.getDistanceSqToCenter(p)>16||!bot.world.isBlockLoaded(p)||!bot.world.isBlockLoaded(soil)||!bot.world.isBlockLoaded(p.up()))continue;
            if(!bot.world.isAirBlock(p)){it.remove();continue;}
            if(!bot.world.isAirBlock(p.up()))continue;
            Block b=bot.world.getBlockState(soil).getBlock();
            if(b!=Blocks.DIRT&&b!=Blocks.GRASS){it.remove();continue;}
            if(!SurvivorPermissions.allowed(bot,p,true)||!SurvivorPermissions.interact(bot,soil)){it.remove();continue;}
            int slot=-1;
            for(int i=0;i<36;i++){ItemStack s=bot.inventory.getStackInSlot(i);if(!s.isEmpty()&&s.getItem()==Item.getItemFromBlock(Blocks.SAPLING)&&s.getMetadata()==e.getValue()){slot=i;break;}}
            if(slot<0)continue;
            Vec3d end=new Vec3d(soil).add(.5,.99,.5);
            var hit=bot.world.rayTraceBlocks(bot.getPositionEyes(1),end,false,false,false);
            if(hit==null||!soil.equals(hit.getBlockPos())||hit.sideHit!=EnumFacing.UP)continue;
            bot.equipInventorySlot(slot);bot.faceBlock(soil);bot.moveForward=0;bot.moveStrafing=0;
            if(bot.interactionManager.processRightClickBlock(bot,bot.world,bot.getHeldItemMainhand(),EnumHand.MAIN_HAND,soil,EnumFacing.UP,.5f,.99f,.5f)==EnumActionResult.SUCCESS){
                it.remove();bot.swingArm(EnumHand.MAIN_HAND);return true;
            }
        }
        return false;
    }
    static boolean sapling(ItemStack s){return !s.isEmpty()&&s.getItem()==Item.getItemFromBlock(Blocks.SAPLING);}
}
