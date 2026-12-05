package com.x4yi.automata.manhunt;
import com.x4yi.automata.coordination.SquadBlackboard;
import com.x4yi.automata.coordination.SquadRegistry;
import net.minecraft.entity.EntityLivingBase;
final class SurvivorSquadCombat {
    private final SurvivorPlayer bot;
    private int target=-1,dimension=Integer.MIN_VALUE;
    SurvivorSquadCombat(SurvivorPlayer bot){this.bot=bot;}
    private SquadBlackboard board(){return SquadRegistry.getBoard(bot.world.provider.getDimension(),null,"manhunt-human");}
    void clear(){
        if(target>=0&&dimension==bot.world.provider.getDimension()){
            board().releaseTarget(bot.getEntityId(),target);board().releaseAttackTurn(bot.getEntityId(),target,bot.world.getTotalWorldTime());
        }
        target=-1;
    }
    double priority(EntityLivingBase enemy){
        long now=bot.world.getTotalWorldTime();
        return board().getPriorityMultiplier(enemy.getEntityId(),now)*(1+.12*board().getAssignedMeleeCount(enemy.getEntityId(),bot.getEntityId(),bot.getDistanceSq(enemy),now));
    }
    void observe(EntityLivingBase enemy,double weight){
        board().reportPriorityTarget(bot.getEntityId(),enemy.getEntityId(),weight,bot.world.getTotalWorldTime(),40);
    }
    boolean claim(EntityLivingBase enemy,boolean ranged,int slots){
        int d=bot.world.provider.getDimension();
        if(d!=dimension||target!=enemy.getEntityId()){clear();dimension=d;target=enemy.getEntityId();}
        long now=bot.world.getTotalWorldTime();
        if(now%40==0)board().pruneExpired(now);
        return board().tryClaimTarget(bot.getEntityId(),target,ranged,bot.getDistanceSq(enemy),Math.max(1,slots),now,20);
    }
    boolean attack(EntityLivingBase enemy,boolean focus){
        return board().tryClaimAttackTurn(bot.getEntityId(),enemy.getEntityId(),bot.world.getTotalWorldTime(),5,focus);
    }
    void afterAttack(EntityLivingBase enemy){board().releaseAttackTurn(bot.getEntityId(),enemy.getEntityId(),bot.world.getTotalWorldTime());}
    double flank(EntityLivingBase enemy){return board().getAssignedFlankAngleRad(bot.getEntityId(),enemy.getEntityId(),bot.world.getTotalWorldTime());}
}
