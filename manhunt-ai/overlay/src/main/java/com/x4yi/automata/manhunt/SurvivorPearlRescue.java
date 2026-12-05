/*
 * Adapted from Automata TacticalUtilityController and BallisticsSolver.
 * Genuine vanilla player ender-pearl use; no direct teleport or damage bypass.
 */
package com.x4yi.automata.manhunt;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.*;
import net.minecraft.util.math.*;

final class SurvivorPearlRescue {
    private final SurvivorPlayer bot;
    private int next;
    SurvivorPearlRescue(SurvivorPlayer bot){this.bot=bot;}
    boolean tryRescue(int age,EntityLivingBase enemy){
        boolean falling=!bot.onGround&&!bot.isInWater()&&!bot.isElytraFlying()&&bot.fallDistance>7&&bot.motionY<-.5;
        boolean lava=bot.isInLava();
        boolean retreat=enemy!=null&&enemy.isEntityAlive()&&bot.getHealth()<bot.getMaxHealth()*.5&&bot.getDistanceSq(enemy)<36;
        if(!falling&&!lava&&!retreat||age<next||bot.getHealth()<=6||bot.getCooldownTracker().hasCooldown(Items.ENDER_PEARL))return false;
        next=age+20;
        int slot=-1;for(int i=0;i<36;i++){ItemStack s=bot.inventory.getStackInSlot(i);if(!s.isEmpty()&&s.getItem()==Items.ENDER_PEARL&&!bot.orders().protectsCargo(s)){slot=i;break;}}
        if(slot<0)return false;
        Vec3d eye=bot.getPositionEyes(1).add(0,-.1,0);
        BlockPos here=bot.getPosition();
        long deadline=System.nanoTime()+800_000L;
        for(int r:new int[]{6,10,14})for(int k=0;k<8;k++){
            if(System.nanoTime()>deadline)return false;
            double a=k*Math.PI/4;
            int x=here.getX()+(int)Math.round(Math.cos(a)*r),z=here.getZ()+(int)Math.round(Math.sin(a)*r);
            for(int dy:new int[]{0,2,-2,4,-4,6,-6,-10,-14}){
                if(System.nanoTime()>deadline)return false;
                BlockPos p=new BlockPos(x,here.getY()+dy,z);
                if(!SurvivorTerrain.stand(bot.world,p)||!bot.world.getWorldBorder().contains(p)||!SurvivorPermissions.allowed(bot,p,false))continue;
                if(retreat&&enemy!=null&&enemy.getDistanceSqToCenter(p)<100)continue;
                Vec3d destination=new Vec3d(p).add(.5,.05,.5);
                float[] aim=com.x4yi.automata.ai.jobs.BallisticsSolver.solveEnderPearlAngles(eye,destination);
                // Vanilla throwable launch includes a pitch offset of -20 degrees for pearls.
                float pitch=MathHelper.clamp(aim[1]+20,-89,89);
                if(!clearLanding(eye,aim[0],pitch,p))continue;
                if(bot.isHandActive())bot.resetActiveHand();
                bot.equipInventorySlot(slot);bot.rotationYaw=aim[0];bot.rotationYawHead=aim[0];bot.rotationPitch=pitch;
                if(bot.interactionManager.processRightClick(bot,bot.world,bot.getHeldItemMainhand(),EnumHand.MAIN_HAND)==EnumActionResult.SUCCESS){
                    next=age+100;bot.moveForward=0;bot.moveStrafing=0;return true;
                }
                return false;
            }
        }
        return false;
    }
    private boolean clearLanding(Vec3d p,float yaw,float pitch,BlockPos landing){
        double ry=Math.toRadians(yaw),rp=Math.toRadians(pitch);
        Vec3d v=new Vec3d(-Math.sin(ry)*Math.cos(rp),-Math.sin(Math.toRadians(pitch-20)),Math.cos(ry)*Math.cos(rp)).normalize().scale(1.5);
        v=v.add(bot.motionX,bot.onGround?0:bot.motionY,bot.motionZ);
        for(int i=0;i<35;i++){
            Vec3d q=p.add(v);
            if(!bot.world.isBlockLoaded(new BlockPos(q)))return false;
            var hit=bot.world.rayTraceBlocks(p,q,false,true,false);
            if(hit!=null)return hit.sideHit==EnumFacing.UP&&hit.getBlockPos().equals(landing.down());
            p=q;v=v.scale(.99).add(0,-.03,0);
        }
        return false;
    }
}
