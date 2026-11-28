package com.x4yi.automata.manhunt;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ResourceLocation;
final class SurvivorParasiteTactics {
    private SurvivorParasiteTactics(){}
    static String path(EntityLivingBase e){if(e==null)return "";ResourceLocation id=EntityList.getKey(e);return id!=null&&id.getNamespace().equals("srparasites")?id.getPath():"";}
    static double attack(EntityLivingBase e){
        if(e==null)return 0;
        var a=e.getEntityAttribute(SharedMonsterAttributes.ATTACK_DAMAGE);
        return a==null?0:Math.max(0,a.getAttributeValue());
    }
    static boolean overwhelming(EntityLivingBase e,float ownHealth){
        String key=path(e);return !key.isEmpty()&&SurvivorSrpKnowledge.catastrophic(e.getHealth(),attack(e),ownHealth,SurvivorSrpKnowledge.profile(key).avoidMelee());
    }
    static boolean heavy(EntityLivingBase e){return e!=null&&(e.getMaxHealth()>=100||SurvivorSrpKnowledge.profile(path(e)).threat()==SurvivorSrpKnowledge.Threat.SIEGE);}
    static double minRange(EntityLivingBase e){
        if(e==null)return 3;
        if(e instanceof EntityPlayer)return 6;
        return SurvivorSrpKnowledge.separation(e.getHealth(),attack(e),20,SurvivorSrpKnowledge.profile(path(e)));
    }
    static boolean noMelee(EntityLivingBase e){return e!=null&&(heavy(e)||SurvivorSrpKnowledge.profile(path(e)).avoidMelee());}
    static double risk(EntityLivingBase e){return SurvivorSrpKnowledge.profile(path(e)).risk();}
    static String warning(EntityLivingBase e){
        if(e==null||path(e).isEmpty())return "";
        return switch(SurvivorSrpKnowledge.profile(path(e)).threat()){
            case CHARGE -> "Рывок! В сторону от линии атаки.";
            case SWEEP -> "Удар по площади, держим дистанцию.";
            case RANGED -> "Снаряды, ищите укрытие!";
            case PULL,AMBUSH -> "Опасное сближение, отходим.";
            case SUMMON -> "Призыватель, не даём окружить себя.";
            case AQUATIC -> "Не уходите в воду!";
            case EXPLOSIVE,CLOUD,WAVE -> "Опасная зона, покидаем её.";
            default -> heavy(e)?"Тяжелый паразит, ХП "+Math.round(e.getHealth())+". Отходим.":"";
        };
    }
}
