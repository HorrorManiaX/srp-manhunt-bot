package com.x4yi.automata.manhunt;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.DamageSource;
import net.minecraft.util.text.translation.I18n;
import java.util.Locale;

/** Plain text for headless servers and the SFTP mailbox; never send an unresolved translation key. */
final class SurvivorDeathMessages {
    private SurvivorDeathMessages(){}
    static String format(EntityLivingBase victim,DamageSource source){
        String name=victim.getName();
        if(source==null)return name+" погиб (причина не зарегистрирована)";
        String type=source.getDamageType();
        if(type==null||type.isEmpty())type="unknown";
        String key=type.toLowerCase(Locale.ROOT);
        Entity attacker=source.getTrueSource();
        if(attacker==victim)attacker=null;
        if(attacker==null&&source.getImmediateSource()!=victim)attacker=source.getImmediateSource();
        String reason=switch(key){
            case "fall" -> "разбился при падении";
            case "inwall" -> "задохнулся в блоках";
            case "drown" -> "утонул";
            case "starve" -> "умер от голода";
            case "lava" -> "сгорел в лаве";
            case "infire","onfire","hotfloor" -> "сгорел";
            case "cactus" -> "погиб от кактуса";
            case "outofworld" -> "выпал из мира";
            case "flyintowall" -> "разбился о стену";
            case "wither" -> "погиб от иссушения";
            case "magic","indirectmagic" -> "погиб от магии";
            case "explosion","explosion.player" -> "погиб от взрыва";
            case "arrow","thrown","fireball" -> "погиб от снаряда";
            case "player","mob" -> "убит";
            case "parasite_mouth" -> "погиб от укуса паразита";
            case "generic","unknown" -> "погиб (общий урон)";
            default -> "погиб (урон: "+type+")";
        };
        if(attacker!=null){
            String killer=attacker.getName();
            if(killer.startsWith("entity.")&&killer.endsWith(".name")){
                String translated=I18n.translateToLocal(killer);
                if(!translated.equals(killer))killer=translated;
                else {var id=net.minecraft.entity.EntityList.getKey(attacker);if(id!=null)killer=id.toString();}
            }
            return name+" — "+reason+"; источник: "+killer;
        }
        return name+" "+reason;
    }
}
