/*
 * Opt-in server adaptation of Automata downed/revive and squad rescue.
 * Normal player death and totem behavior remain default; no invulnerability.
 */
package com.x4yi.automata.manhunt;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.init.Items;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.DamageSource;
import net.minecraft.util.math.BlockPos;
import com.x4yi.automata.compat.ManhuntCompat;

final class SurvivorRevival {
    private final SurvivorPlayer bot;
    private int downTicks,cooldown;
    private static Boolean enabled;
    SurvivorRevival(SurvivorPlayer bot){this.bot=bot;}
    static boolean enabled(){
        if(enabled==null){
            var f=new java.io.File(net.minecraftforge.fml.common.Loader.instance().getConfigDir(),"manhunt-ai.cfg");
            var c=new net.minecraftforge.common.config.Configuration(f);c.load();
            enabled=c.getBoolean("enableDownedRescue","survival",false,"Optional Automata-inspired AI rescue. False preserves ordinary player death. Downed AI can still be killed and need food from an ally within 20 seconds.");
            if(c.hasChanged())c.save();
        }
        return enabled;
    }
    boolean downed(){return downTicks>0;}
    boolean intercept(DamageSource source){
        if(!enabled()||downed()||cooldown>0||source==DamageSource.OUT_OF_WORLD||!bot.autonomousEnabled()||ManhuntCompat.isParasite(bot))return false;
        downTicks=400;cooldown=2400;bot.setHealth(1);bot.extinguish();bot.resetActiveHand();bot.cancelPlanning();bot.setSprinting(false);
        return true;
    }
    boolean tick(){
        if(cooldown>0)cooldown--;
        if(!downed())return false;
        bot.moveForward=0;bot.moveStrafing=0;bot.setSprinting(false);bot.setSneaking(true);
        if(--downTicks<=0||!enabled()){
            downTicks=1;bot.attackEntityFrom(DamageSource.OUT_OF_WORLD,10000F);return true;
        }
        if(bot.getHealth()>1)bot.setHealth(1);return true;
    }
    boolean aid(EntityPlayer helper,ItemStack food){
        if(!downed()||!enabled()||helper==bot||helper.world!=bot.world||!helper.isEntityAlive()||helper.getDistanceSq(bot)>9||!helper.canEntityBeSeen(bot)||food.isEmpty()||!bot.safeFood(food))return false;
        if(helper instanceof SurvivorPlayer ally){if(ally.revival().downed()||!ally.calmForSupply()||ally.orders().protectsCargo(food))return false;}
        else if(!ManhuntCompat.confirmedHuman(helper))return false;
        food.shrink(1);helper.inventory.markDirty();downTicks=0;bot.setSneaking(false);
        bot.setHealth(Math.max(2,bot.getMaxHealth()*.5f));bot.getFoodStats().addStats(2,.2f);return true;
    }
    BlockPos rescueDestination(){
        if(!enabled()||downed()||!bot.calmForSupply()||bot.getFoodStats().getFoodLevel()<12)return null;
        int foodSlot=-1;
        for(int i=0;i<36;i++){ItemStack s=bot.inventory.getStackInSlot(i);if(bot.safeFood(s)&&!bot.orders().protectsCargo(s)){foodSlot=i;break;}}
        if(foodSlot<0)return null;
        SurvivorPlayer best=null;double distance=256;
        for(SurvivorPlayer other:bot.world.getEntitiesWithinAABB(SurvivorPlayer.class,bot.getEntityBoundingBox().grow(16))){
            if(other==bot||!other.isEntityAlive()||!other.revival().downed()||!bot.canEntityBeSeen(other))continue;
            double d=bot.getDistanceSq(other);if(d<distance){best=other;distance=d;}
        }
        if(best==null)return null;
        if(distance<=9&&best.revival().aid(bot,bot.inventory.getStackInSlot(foodSlot)))return bot.getPosition();
        BlockPos p=best.getPosition();
        return SurvivorTerrain.stand(bot.world,p)?p:null;
    }
    void save(NBTTagCompound n){n.setInteger("rescueDownTicks",downTicks);n.setInteger("rescueCooldown",cooldown);}
    void load(NBTTagCompound n){downTicks=Math.max(0,Math.min(400,n.getInteger("rescueDownTicks")));cooldown=Math.max(0,Math.min(2400,n.getInteger("rescueCooldown")));}
}
