/*
 * Server-player adaptation of original Automata AerialCombatController and
 * WingFlightController. Wings FlightDefault physics are MIT-licensed upstream;
 * Automata integration GPL-3.0-or-later.
 */
package com.x4yi.automata.manhunt;
import com.x4yi.automata.ai.jobs.AerialCombatController;
import com.x4yi.automata.compat.ModCompatBridge;
import com.x4yi.automata.compat.WingsCompat;
import com.x4yi.automata.movement.WingFlightController;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.*;
import net.minecraft.world.WorldServer;
import net.minecraftforge.items.IItemHandler;

final class SurvivorFlight {
    private final SurvivorPlayer bot;
    private boolean flying,wings;
    private int nextEquipment,side;
    private static java.lang.reflect.Method baubles;
    private static boolean checkedBaubles;
    SurvivorFlight(SurvivorPlayer bot){this.bot=bot;side=(bot.getUniqueID().hashCode()&1)==0?1:-1;}
    private boolean equippedWings(){
        if(!WingsCompat.isLoaded())return false;
        for(ItemStack s:bot.getArmorInventoryList())if(WingsCompat.isWingsItem(s))return true;
        if(!checkedBaubles){
            checkedBaubles=true;
            try{baubles=Class.forName("baubles.api.BaublesApi").getMethod("getBaublesHandler",EntityPlayer.class);}
            catch(ReflectiveOperationException|LinkageError ignored){}
        }
        try{
            if(baubles!=null&&baubles.invoke(null,bot) instanceof IItemHandler handler)
                for(int i=0;i<Math.min(16,handler.getSlots());i++)if(WingsCompat.isWingsItem(handler.getStackInSlot(i)))return true;
        }catch(ReflectiveOperationException|LinkageError|RuntimeException ignored){}
        return false;
    }
    boolean tick(int age,EntityLivingBase target,boolean ranged,boolean safeToFight){
        if(age>=nextEquipment){nextEquipment=age+20;wings=equippedWings();}
        ItemStack chest=bot.getItemStackFromSlot(EntityEquipmentSlot.CHEST);
        boolean elytra=chest.getItem()==Items.ELYTRA&&chest.getItemDamage()<chest.getMaxDamage()-1;
        if(!wings&&!elytra){flying=false;return false;}
        if(bot.isInWater()||bot.isInLava()||bot.isRiding()){flying=false;return false;}
        int hunger=bot.getFoodStats().getFoodLevel();
        // Wings-style descent is available only with a real equipped wing item.
        if(wings&&!bot.isElytraFlying()&&hunger>=WingsCompat.DEFAULT_REQUIRED_LAND_SATIATION&&!bot.onGround){
            if(bot.motionY<0)bot.motionY*=WingFlightController.FALL_REDUCTION;
            bot.fallDistance=0;
        }
        if(elytra&&!bot.onGround&&bot.motionY<-.15&&!bot.isElytraFlying()&&bot.fallDistance>2)bot.setElytraFlying();
        boolean gliding=bot.isElytraFlying();
        if(!safeToFight||target==null||!target.isEntityAlive()||!bot.canEntityBeSeen(target)){
            flying=false;return false;
        }
        if(!wings&&!gliding)return false; // Elytra cannot take off from the ground unaided.
        boolean headroom=AerialCombatController.hasOpenSkyHeadroom((WorldServer)bot.world,bot.getPosition());
        boolean targetAir=ModCompatBridge.isModdedFlying(target)||!target.onGround&&target.fallDistance>1;
        boolean canFly=gliding||wings&&hunger>=WingsCompat.DEFAULT_REQUIRED_FLIGHT_SATIATION;
        var directive=ModCompatBridge.resolveTacticalDirective(target);
        if(!flying&&!gliding&&!targetAir&&!directive.avoidMeleeRush()&&bot.getDistanceSq(target)<16)return false;
        var tactic=AerialCombatController.selectTactic(true,canFly,headroom,targetAir,bot.getCooledAttackStrength(0)>=.9f,ranged,directive.avoidMeleeRush()||directive.fleeWhenSwelling(),!bot.onGround,bot.posY-target.posY);
        double x=target.posX,y=target.posY+target.height*.5,z=target.posZ;
        float power=1;
        switch(tactic){
            case GROUND_ONLY,EMERGENCY_LAND_LOW_SATIATION -> {flying=false;return false;}
            case AIR_VS_AIR_DOGFIGHT -> {x+=side*2.5;y+=target.height+1.5;z+=side*2.5;}
            case AIR_VS_GROUND_RANGED_HARASS -> {x+=side*6;y+=6.5;z-=side*6;power=.85f;}
            case AIR_CLIMB_RECOVER -> {x+=side*3.5;y+=5;z+=side*3.5;power=.9f;}
            case AIR_VS_GROUND_DIVE_STRIKE -> {}
        }
        if(bot.onGround&&!headroom)return false;
        double dx=x-bot.posX,dy=y-bot.posY-bot.getEyeHeight(),dz=z-bot.posZ;
        float yaw=(float)Math.toDegrees(Math.atan2(dz,dx))-90f,pitch=(float)-Math.toDegrees(Math.atan2(dy,Math.max(.001,Math.hypot(dx,dz))));
        float newYaw=bot.rotationYaw+MathHelper.clamp(MathHelper.wrapDegrees(yaw-bot.rotationYaw),-18f,18f);
        float newPitch=MathHelper.clamp(bot.rotationPitch+MathHelper.clamp(pitch-bot.rotationPitch,-16f,16f),-80f,80f);
        double[] d=gliding?new double[]{0,0,0}:WingFlightController.computeFlightDelta(newYaw,newPitch,power);
        double nx=bot.motionX+d[0],ny=bot.motionY+d[1],nz=bot.motionZ+d[2];
        BlockPos probe=new BlockPos(bot.posX+nx*2,bot.posY+ny*2,bot.posZ+nz*2);
        if(!bot.world.isBlockLoaded(probe)||!bot.world.getWorldBorder().contains(probe)||!bot.world.getCollisionBoxes(bot,bot.getEntityBoundingBox().offset(nx,ny,nz)).isEmpty()){
            flying=false;return false;
        }
        bot.rotationYaw=newYaw;bot.rotationYawHead=newYaw;bot.rotationPitch=newPitch;
        if(!gliding){if(bot.onGround)bot.launchWings();bot.motionX+=d[0];bot.motionY+=d[1];bot.motionZ+=d[2];if(age%20==0)bot.addExhaustion(.15f);}
        bot.moveForward=0;bot.moveStrafing=0;flying=true;return true;
    }
}
