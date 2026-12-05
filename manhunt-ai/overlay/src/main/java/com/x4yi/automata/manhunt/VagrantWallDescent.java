package com.x4yi.automata.manhunt;

import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;

/** Applies only ordinary sneak and analog forward/strafe; the native player/Cotesia tick owns physics. */
final class VagrantWallDescent {
    private static final int ALIGN_LIMIT=82, TOTAL_LIMIT=330, RECONTACT_LIMIT=5;
    private final World world;
    private final VagrantCeilingSteering.Volume volume;
    private final VagrantWallDescentPlanner.Plan path;
    private final int started;
    private final double aim, wallAxis, initialFeet;
    private final float initialHealth;
    private final boolean originalSneak;
    private boolean aligned;
    private int airTicks;

    private VagrantWallDescent(SurvivorPlayer p,int age,VagrantCeilingSteering.Volume volume,VagrantWallDescentPlanner.Plan path) {
        world=p.world; this.volume=volume; this.path=path; started=age;
        aim=tangent(p.posX,p.posZ)+path.tangentOffset();
        wallAxis=normal(p.posX,p.posZ);
        initialFeet=p.posY;
        initialHealth=p.getHealth();
        originalSneak=p.isSneaking();
    }
    static VagrantWallDescent plan(SurvivorPlayer p,int age){
        if(p.onGround||p.isSneaking()||p.getHealth()<2||!VagrantCeilingEscape.nativeLift(p.motionY,p.motionX,p.motionZ))return null;
        var volume=VagrantCeilingSteering.volume(p.world);
        var plan=VagrantWallDescentPlanner.plan(volume,p.getEntityBoundingBox());
        return plan==null?null:new VagrantWallDescent(p,age,volume,plan);
    }
    private double normal(double x,double z){var n=path.toward();return x*n.x()+z*n.z();}
    private double tangent(double x,double z){var n=path.toward();return x*n.tangentX()+z*n.tangentZ();}
    private void input(SurvivorPlayer p,double toward,double along){
        var n=path.toward();
        double x=n.x()*toward+n.tangentX()*along,z=n.z()*toward+n.tangentZ()*along;
        double yaw=Math.toRadians(p.rotationYaw);
        p.moveStrafing=(float)(x*Math.cos(yaw)+z*Math.sin(yaw));
        p.moveForward=(float)(-x*Math.sin(yaw)+z*Math.cos(yaw));
        p.setSprinting(false);
    }
    private static double clamp(double d,double limit){return Math.max(-limit,Math.min(limit,d));}
    private boolean stop(SurvivorPlayer p){p.setSneaking(originalSneak);return false;}
    boolean tick(SurvivorPlayer p,int age,boolean intent){
        if(p.world!=world||!p.isEntityAlive()||p.onGround||p.isRiding()||p.capabilities.isFlying||p.isElytraFlying()
            ||p.isInWater()||p.isInLava()||p.isOnLadder()||p.hasNoGravity()
            ||p.isPotionActive(net.minecraft.init.MobEffects.LEVITATION))return stop(p);
        AxisAlignedBB box=p.getEntityBoundingBox();
        if(!volume.knownDry(box)||Math.abs(normal(p.posX,p.posZ)-wallAxis)>.16||p.posY<path.landingFeet()-.08)return stop(p);
        final var face=path.toward();
        boolean contact=VagrantWallDescentPlanner.wall(volume,box,face);
        boolean interrupted=!intent||p.getHealth()<initialHealth-.05f||age-started>TOTAL_LIMIT;
        double error=aim-tangent(p.posX,p.posZ);
        double speed=tangent(p.motionX,p.motionZ);
        double along=clamp(1.3*error-19*speed,aligned?.40:.65);
        if(!aligned){
            if(interrupted||age-started>ALIGN_LIMIT||Math.abs(p.posY-initialFeet)>.10||!contact)return stop(p);
            p.setSneaking(true);
            if(Math.abs(error)<.055&&Math.abs(speed)<.012&&Math.abs(p.motionY)<.025)aligned=true;
            input(p,.20,along);
            return true;
        }
        // If a valid cycle is interrupted mid-step, first close the small gap rather
        // than intentionally releasing the player down the entire shaft.
        if(contact){
            airTicks=0;
            if(interrupted||Math.abs(error)>.09||Math.abs(p.motionY)>.026
                ||!VagrantWallDescentPlanner.safeNextArc(volume,box,face,path.landingFeet()))return stop(p);
            p.setSneaking(true);
            input(p,-.30,along);
            return true;
        }
        if(++airTicks>RECONTACT_LIMIT)return stop(p);
        p.setSneaking(true);
        input(p,.85,along);
        return true;
    }
}
