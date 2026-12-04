/*
 * Manhunt EntityPlayerMP adapter for original Automata v1.2.0 combat algorithms.
 * GPL-3.0-or-later. Original Automata authors; server-player integration.
 */
package com.x4yi.automata.manhunt;
import com.x4yi.automata.ai.jobs.*;
import com.x4yi.automata.compat.ManhuntCompat;
import com.x4yi.automata.compat.ModCompatBridge;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.IProjectile;
import net.minecraft.entity.projectile.*;
import net.minecraft.util.math.*;
import java.util.*;

final class SurvivorAutomataCombat {
    private SurvivorAutomataCombat(){}
    static boolean friendly(Entity e){return e instanceof EntityLivingBase living&&!ManhuntCompat.isHostile(living);}
    static boolean projectile(Entity e,SurvivorPlayer bot){
        if(!e.isEntityAlive()||e.onGround)return false;
        if(e instanceof EntityArrow a)return a.shootingEntity!=bot&&!friendly(a.shootingEntity);
        if(e instanceof EntityFireball f)return f.shootingEntity!=bot&&!friendly(f.shootingEntity);
        if(e instanceof EntityThrowable t)return t.getThrower()!=bot&&!friendly(t.getThrower());
        return e instanceof EntityShulkerBullet||e instanceof IProjectile||ModCompatBridge.isModdedProjectile(e);
    }
    static double[] dodge(SurvivorPlayer bot,Entity e){
        if(!e.isEntityAlive()||!bot.canEntityBeSeen(e))return null;
        if(ModCompatBridge.isDirectionalGroundWave(e)){
            if(Math.abs(e.posY-bot.posY)>3)return null;
            double x=e.motionX,z=e.motionZ;
            if(x*x+z*z<.0009){x=e.posX-e.prevPosX;z=e.posZ-e.prevPosZ;}
            if(x*x+z*z<.0009){Vec3d look=e.getLookVec();x=look.x;z=look.z;}
            return WavePredictionDodgeController.computeWaveEscapeVector(bot.posX,bot.posZ,e.posX,e.posZ,x,z,Math.max(1.8,e.width*.5+bot.width*.5+1.25),bot.getEntityId());
        }
        if(e instanceof EntityLivingBase living&&ManhuntCompat.isHostile(living)&&bot.getDistanceSq(e)<=64&&ModCompatBridge.isCustomAoeAttacker(e)&&ModCompatBridge.getCustomAoeWindupProgress(e)>0){
            Vec3d look=e.getLookVec();return WavePredictionDodgeController.computeWaveEscapeVector(bot.posX,bot.posZ,e.posX,e.posZ,look.x,look.z,2.6,bot.getEntityId());
        }
        if(projectile(e,bot))return ProjectileDodgeController.computeLateralDodgeVector3D(bot.posX,bot.posY,bot.posZ,bot.width*.5,bot.height,e.posX,e.posY,e.posZ,e.motionX,e.motionY,e.motionZ);
        return null;
    }
    static float[] bowAim(SurvivorPlayer bot,EntityLivingBase enemy){
        return BallisticsSolver.solveBowAngles(bot.getPositionEyes(1),enemy);
    }
    /** Trace the actual ballistic arc (rather than only the chord) before release. */
    static boolean clearArc(SurvivorPlayer bot,EntityLivingBase target,float yaw,float pitch){return clearArc(bot,target,yaw,pitch,3);}
    static boolean clearArc(SurvivorPlayer bot,EntityLivingBase target,float yaw,float pitch,double speed){
        if(!Double.isFinite(speed)||speed<=0||speed>12)return false;
        Vec3d p=bot.getPositionEyes(1).add(0,-.1,0);
        double ry=Math.toRadians(yaw),rp=Math.toRadians(pitch);
        Vec3d velocity=new Vec3d(-Math.sin(ry)*Math.cos(rp)*speed,-Math.sin(rp)*speed,Math.cos(ry)*Math.cos(rp)*speed);
        var targetBox=target.getEntityBoundingBox().grow(.45);
        for(int tick=0;tick<20;tick++){
            Vec3d q=p.add(velocity);
            if(!bot.world.isBlockLoaded(new BlockPos(q)))return false;
            if(bot.world.rayTraceBlocks(p,q,false,true,false)!=null)return false;
            var sweep=new AxisAlignedBB(Math.min(p.x,q.x),Math.min(p.y,q.y),Math.min(p.z,q.z),Math.max(p.x,q.x),Math.max(p.y,q.y),Math.max(p.z,q.z)).grow(.5);
            for(EntityLivingBase other:bot.world.getEntitiesWithinAABB(EntityLivingBase.class,sweep)){
                if(other==bot||other==target||ManhuntCompat.isHostile(other))continue;
                var box=other.getEntityBoundingBox().grow(.35);
                if(box.contains(p)||box.calculateIntercept(p,q)!=null)return false;
            }
            var predicted=targetBox.offset(target.motionX*tick*.85,target.motionY*tick*.5,target.motionZ*tick*.85);
            if(predicted.contains(p)||predicted.calculateIntercept(p,q)!=null)return true;
            p=q;velocity=velocity.scale(.99).add(0,-.05,0);
        }
        return false;
    }
}
