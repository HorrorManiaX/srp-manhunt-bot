package com.x4yi.automata.manhunt;
import com.x4yi.automata.compat.ManhuntCompat;
import com.x4yi.automata.compat.ModCompatBridge;
import net.minecraft.entity.*;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.math.*;
import java.util.*;

/** Predict several concurrent threats, choose a legal movement input, never alter damage or velocity.
 * Bounded snapshot from loaded entities; no forced chunks, no omniscient target search. */
final class SurvivorSrpEvasion {
    private final SurvivorPlayer bot;
    private static final double[] COS=new double[16],SIN=new double[16];
    static{for(int i=0;i<16;i++){COS[i]=Math.cos(i*Math.PI/8);SIN[i]=Math.sin(i*Math.PI/8);}}
    private record Danger(double x,double y,double z,double vx,double vy,double vz,double radius,boolean projectile,double weight){}
    private final ArrayList<Danger> threats=new ArrayList<>(24);
    private int nextScan,until;
    private double[] preferred;
    SurvivorSrpEvasion(SurvivorPlayer bot){this.bot=bot;}
    private boolean visible(Entity e){return bot.canEntityBeSeen(e)||bot.getDistanceSq(e)<9;}
    boolean urgent(int age){return age<until&&!threats.isEmpty();}
    void scan(int age,boolean stressed){
        if(age<nextScan)return;
        boolean high=SurvivorSrpPhase.state((net.minecraft.world.WorldServer)bot.world).phase()>=5;
        nextScan=age+(stressed?5:urgent(age)?1:high?2:4);
        threats.clear();preferred=null;
        var entities=bot.world.getEntitiesWithinAABBExcludingEntity(bot,bot.getEntityBoundingBox().grow(18,10,18));
        entities.sort(Comparator.comparingDouble(bot::getDistanceSq));
        int checked=0;
        for(Entity e:entities){
            if(++checked>80||threats.size()>=24)break;
            if(e.isDead)continue;
            var id=EntityList.getKey(e);
            String key=id!=null&&"srparasites".equals(id.getNamespace())?id.getPath():"";
            var p=SurvivorSrpKnowledge.profile(key);
            if(e instanceof EntityLivingBase living&&ManhuntCompat.isHostile(living)&&!key.isEmpty()&&p.threat()!=SurvivorSrpKnowledge.Threat.PROJECTILE&&p.threat()!=SurvivorSrpKnowledge.Threat.WAVE&&p.threat()!=SurvivorSrpKnowledge.Threat.CLOUD){
                if(!visible(e)||Math.abs(e.posY-bot.posY)>Math.max(6,e.height+2))continue;
                double attack=Math.max(SurvivorParasiteTactics.attack(living),bot.observedSrpDamage(key));
                boolean lethal=SurvivorSrpKnowledge.catastrophic(living.getHealth(),attack,bot.getHealth(),p.avoidMelee());
                boolean wind=ModCompatBridge.isCustomAoeAttacker(e)&&ModCompatBridge.getCustomAoeWindupProgress(e)>0;
                double dx=bot.posX-e.posX,dz=bot.posZ-e.posZ;
                double vx=e.motionX,vz=e.motionZ;
                if(vx*vx+vz*vz<.002){vx=e.posX-e.prevPosX;vz=e.posZ-e.prevPosZ;}
                double radius=e.width*.5+bot.width*.5+(wind?5:p.threat()==SurvivorSrpKnowledge.Threat.CHARGE?3.8:lethal?3:1.5);
                double dist=Math.hypot(dx,dz);
                if((lethal||wind||p.avoidMelee())&&(dist<radius+3||SurvivorSrpKnowledge.closest(dx,dz,-vx,-vz,10)<radius+1)){
                    threats.add(new Danger(e.posX,e.posY,e.posZ,vx,e.motionY,vz,radius,false,lethal?4:2.5));
                    if(wind||p.threat()==SurvivorSrpKnowledge.Threat.CHARGE){
                        var dodge=SurvivorAutomataCombat.dodge(bot,e);
                        if(dodge!=null)preferred=dodge;
                        else if(vx*vx+vz*vz>.015){double n=Math.hypot(vx,vz);preferred=new double[]{-vz/n,vx/n};}
                    }
                }
                continue;
            }
            boolean wave=ModCompatBridge.isDirectionalGroundWave(e)||p.threat()==SurvivorSrpKnowledge.Threat.WAVE;
            boolean projectile=SurvivorAutomataCombat.projectile(e,bot)||p.threat()==SurvivorSrpKnowledge.Threat.PROJECTILE;
            boolean area=p.threat()==SurvivorSrpKnowledge.Threat.CLOUD||p.threat()==SurvivorSrpKnowledge.Threat.EXPLOSIVE||com.x4yi.automata.ai.ExplosiveHazardDetector.isStaticAreaHazard(e)||com.x4yi.automata.ai.ExplosiveHazardDetector.isExplosiveHazard(e);
            if(!wave&&!projectile&&!area||!visible(e))continue;
            double vx=e.motionX,vz=e.motionZ,vy=e.motionY;
            if(vx*vx+vz*vz<.0001){vx=e.posX-e.prevPosX;vz=e.posZ-e.prevPosZ;}
            double r=Math.max(1.0,e.width*.5+bot.width*.5+(wave?2.4:area?3:1.0));
            if(wave&&Math.abs(e.posY-bot.posY)>3)continue;
            if(!wave&&projectile&&Math.abs(e.posY-bot.posY)>4+Math.abs(vy)*10)continue;
            double dx=bot.posX-e.posX,dz=bot.posZ-e.posZ;
            if(SurvivorSrpKnowledge.closest(dx,dz,-vx,-vz,12)>r+2.5)continue;
            threats.add(new Danger(e.posX,e.posY,e.posZ,vx,vy,vz,r,projectile&&!wave&&!area,wave?4:area?3:2.5));
            double[] dir=SurvivorAutomataCombat.dodge(bot,e);if(dir!=null)preferred=dir;
        }
        if(!threats.isEmpty())until=age+8;else until=age;
    }
    double[] direction(int age){
        if(!urgent(age))return null;
        double best=-Double.MAX_VALUE;int index=-1;
        for(int i=0;i<16;i++){
            double dx=COS[i],dz=SIN[i];
            if(!SurvivorTerrain.safeStep(bot.world,bot.posX,bot.posY,bot.posZ,dx*.9,dz*.9))continue;
            double score=0,worst=Double.MAX_VALUE;
            // Conservative sprint prediction; evaluate initial movement and future margin.
            for(Danger t:threats){
                double rx=bot.posX-t.x,rz=bot.posZ-t.z;
                double margin=Double.MAX_VALUE;
                for(int tick:new int[]{2,4,6,9}){
                    double py=bot.posY+.85-(t.y+t.vy*tick);
                    if(t.projectile&&Math.abs(py)>bot.height+1)continue;
                    double x=rx+dx*.24*tick-t.vx*tick,z=rz+dz*.24*tick-t.vz*tick;
                    margin=Math.min(margin,Math.hypot(x,z)-t.radius);
                }
                if(margin==Double.MAX_VALUE)continue;
                worst=Math.min(worst,margin);
                score+=Math.max(-20,Math.min(10,margin))*t.weight;
                if(margin<0)score-=50*t.weight;
            }
            if(worst!=Double.MAX_VALUE)score+=Math.max(-20,Math.min(10,worst))*4;
            if(preferred!=null)score+=3*Math.abs(dx*preferred[0]+dz*preferred[1]);
            if(SurvivorTerrain.safeStep(bot.world,bot.posX,bot.posY,bot.posZ,dx*1.7,dz*1.7))score+=4;
            if(score>best){best=score;index=i;}
        }
        return index<0?null:new double[]{COS[index],SIN[index]};
    }
}
