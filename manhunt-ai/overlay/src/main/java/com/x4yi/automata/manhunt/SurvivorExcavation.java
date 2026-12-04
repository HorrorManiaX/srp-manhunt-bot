/*
 * Server adaptation of Automata ExcavationJob, GPL-3.0-or-later.
 * Explicit bounded region; normal mining, real tool wear and permission checks.
 */
package com.x4yi.automata.manhunt;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.*;
import net.minecraft.block.state.IBlockState;

final class SurvivorExcavation {
    private final SurvivorPlayer bot;
    private BlockPos min,max,target,approach;
    private int w,h,l,total,cursor,mined,blocked,expires,attempts,next;
    SurvivorExcavation(SurvivorPlayer bot){this.bot=bot;}
    void clear(){min=max=target=approach=null;total=cursor=mined=blocked=attempts=next=0;}
    void start(BlockPos a,BlockPos b){
        BlockPos lo=new BlockPos(Math.min(a.getX(),b.getX()),Math.min(a.getY(),b.getY()),Math.min(a.getZ(),b.getZ()));
        BlockPos hi=new BlockPos(Math.max(a.getX(),b.getX()),Math.max(a.getY(),b.getY()),Math.max(a.getZ(),b.getZ()));
        int nw=hi.getX()-lo.getX()+1,nh=hi.getY()-lo.getY()+1,nl=hi.getZ()-lo.getZ()+1;
        int n=SurvivorExcavationPolicy.size(nw,nh,nl);
        if(lo.getY()<1||hi.getY()>254||!bot.world.getWorldBorder().contains(lo)||!bot.world.getWorldBorder().contains(hi))throw new IllegalArgumentException("Excavation outside bounds");
        clear();min=lo;max=hi;w=nw;h=nh;l=nl;total=n;
    }
    boolean complete(){return min!=null&&cursor>=total;}
    String status(){return "excavate "+cursor+"/"+total+" mined="+mined+" blocked="+blocked;}
    private void advance(boolean failed){if(failed)blocked++;cursor++;target=approach=null;attempts=0;}
    private boolean valid(BlockPos p){
        if(!bot.world.isBlockLoaded(p)||!SurvivorPermissions.allowed(bot,p,false))return false;
        IBlockState s=bot.world.getBlockState(p);
        return SurvivorPlayer.excavationAllowed(s,bot.world,p);
    }
    private BlockPos findApproach(BlockPos p){
        BlockPos best=null;double score=Double.POSITIVE_INFINITY;
        for(EnumFacing f:EnumFacing.HORIZONTALS)for(int r=1;r<=3;r++)for(int y:new int[]{0,1,-1,2,-2}){
            BlockPos q=p.offset(f,r).up(y);
            if(!SurvivorTerrain.stand(bot.world,q)||q.down().equals(p)||!bot.world.getWorldBorder().contains(q))continue;
            Vec3d from=new Vec3d(q).add(.5,bot.getEyeHeight(),.5),end=new Vec3d(p).add(.5,.5,.5);
            if(from.squareDistanceTo(end)>16)continue;
            var hit=bot.world.rayTraceBlocks(from,end,false,true,false);
            if(hit==null||!p.equals(hit.getBlockPos()))continue;
            double d=bot.getDistanceSqToCenter(q);if(d<score){score=d;best=q;}
        }
        return best;
    }
    void failed(BlockPos p,int age){
        if(target==null||approach==null||p==null||!p.equals(approach))return;
        approach=null;if(++attempts>=3)advance(true);next=age+10;
    }
    BlockPos plan(int age){
        if(min==null||complete())return null;
        if(target!=null){
            if(bot.world.isBlockLoaded(target)&&bot.world.isAirBlock(target)){advance(false);}
            else if(age>=expires){if(approach!=null)failed(approach,age);else advance(true);}
            else if(approach!=null)return approach;
        }
        if(age<next)return null;next=age+5;
        long stop=System.nanoTime()+500_000L;
        for(int i=0;i<32&&cursor<total&&System.nanoTime()<stop;i++){
            int[] o=SurvivorExcavationPolicy.offset(cursor,w,h,l);
            BlockPos p=min.add(o[0],o[1],o[2]);
            if(!bot.world.isBlockLoaded(p)){
                if(target==null){target=p;expires=age+400;}
                if(age>=expires)advance(true);return null;
            }
            if(bot.world.isAirBlock(p)){advance(false);continue;}
            if(!valid(p)){advance(true);continue;}
            BlockPos q=findApproach(p);
            if(q==null){advance(true);continue;}
            target=p;approach=q;expires=age+400;return q;
        }
        return null;
    }
    boolean act(int age){
        if(target==null||approach==null||!valid(target)||bot.getDistanceSqToCenter(target)>16)return false;
        if(target.equals(bot.getPosition().down())||bot.getEntityBoundingBox().intersects(new AxisAlignedBB(target)))return false;
        if(!bot.excavateBlock(target)){failed(approach,age);return false;}
        if(bot.world.isAirBlock(target)){mined++;advance(false);}
        return true;
    }
    void save(NBTTagCompound n){
        if(min==null)return;n.setLong("excavateMin",min.toLong());n.setLong("excavateMax",max.toLong());
        n.setInteger("excavateCursor",cursor);n.setInteger("excavateMined",mined);n.setInteger("excavateBlocked",blocked);
    }
    boolean load(NBTTagCompound n){
        try{
            if(!n.hasKey("excavateMin")||!n.hasKey("excavateMax"))return false;
            start(BlockPos.fromLong(n.getLong("excavateMin")),BlockPos.fromLong(n.getLong("excavateMax")));
            cursor=Math.max(0,Math.min(total,n.getInteger("excavateCursor")));
            mined=Math.max(0,Math.min(cursor,n.getInteger("excavateMined")));
            blocked=Math.max(0,Math.min(cursor-mined,n.getInteger("excavateBlocked")));return true;
        }catch(RuntimeException ex){clear();return false;}
    }
}
