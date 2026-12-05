package com.x4yi.automata.manhunt;
import java.util.Set;

/** Compact, deterministic field guide. Distances are AI safety margins, NOT SRP attack ranges.
 * Registry keys from SRP 1.10.9; unknown variants inherit family behavior.
 * Live HP, damage, speed and visible attack state take precedence over wiki defaults. */
public final class SurvivorSrpKnowledge {
    private SurvivorSrpKnowledge(){}
    public enum Threat { CONTACT, CHARGE, SWEEP, RANGED, PULL, AMBUSH, SUMMON, AQUATIC, FLYING, SIEGE, EXPLOSIVE, CLOUD, PROJECTILE, WAVE, UNKNOWN }
    public record Profile(Threat threat,double spacing,double risk,boolean avoidMelee,boolean coverUseful){}
    private static final Set<String> SIEGE=Set.of("draconite","overseer","vigilante","warden","marauder","monarch","grunt","wraith","bogle","haunter","crux","architect","succor","seizer","seeker","host","hostii","heed","thrall","kyphosis","sentry","worm","anc_dreadnaut","anc_overlord","anc_dreadnaut_ten","anc_pod","carrier_colony","dispatcherten","sim_dragone","airscrew");
    private static final Set<String> PROJECTILES=Set.of("pullingball","webball","spineball","nadeball","salivaball","ballball","ancientball","homming","antiinfestedblock","biomassball","missile","balltall","ballmall","kirin","nade","gore");
    public static Profile profile(String path){
        if(path==null||path.isEmpty())return new Profile(Threat.UNKNOWN,3,1,false,true);
        if(path.equals("wave")||path.equals("waveshock"))return new Profile(Threat.WAVE,8,3,true,false);
        if(PROJECTILES.contains(path))return new Profile(Threat.PROJECTILE,6,2.2,true,true);
        if(path.equals("cloudtoxic")||path.equals("orb")||path.equals("source")||path.equals("scent")||path.equals("biomass"))return new Profile(Threat.CLOUD,9,2.4,true,false);
        if(path.equals("bomb")||path.startsWith("bomber")||path.startsWith("carrier"))return new Profile(Threat.EXPLOSIVE,16,2.2,true,true);
        if(SIEGE.contains(path)||path.startsWith("anc_")||path.startsWith("pure_")||path.startsWith("beckon")||path.startsWith("dispatcher")||path.startsWith("rooter")||path.equals("cruxa")||path.equals("dredge")||path.equals("herd")||path.equals("worm_carrier"))return new Profile(Threat.SIEGE,32,3,true,false);
        boolean adapted=path.startsWith("ada_"),primitive=path.startsWith("pri_");
        String kind=adapted||primitive?path.substring(4):path;
        double k=adapted?1.6:1;
        return switch(kind){
            case "reeker" -> new Profile(Threat.CHARGE,adapted?30:16,1.8*k,true,false);
            case "longarms","bolster" -> new Profile(Threat.SWEEP,adapted?24:12,1.6*k,true,false);
            case "yelloweye" -> new Profile(Threat.RANGED,adapted?30:18,1.5*k,true,true);
            case "arachnida" -> new Profile(Threat.PULL,adapted?26:14,1.5*k,true,true);
            case "manducater","burrower","tozoon","viscera" -> new Profile(Threat.AMBUSH,adapted?22:12,1.5*k,true,false);
            case "summoner" -> new Profile(Threat.SUMMON,adapted?30:16,1.65*k,true,true);
            case "devourer","sim_squid" -> new Profile(Threat.AQUATIC,adapted?24:12,1.5*k,true,true);
            case "sim_enderman","fer_enderman","mar_enderman" -> new Profile(Threat.AMBUSH,14,1.7,true,false);
            case "hi_skeleton" -> new Profile(Threat.RANGED,14,1.5,true,true);
            case "sim_bigspider","sim_bear","fer_bear","mar_bear","hi_golem" -> new Profile(Threat.CONTACT,12,1.7,true,true);
            case "vermin","gnat","hi_blaze" -> new Profile(Threat.FLYING,adapted?24:10,1.4*k,adapted,true);
            default -> new Profile(Threat.CONTACT,adapted?24:primitive?12:6,adapted?2.4:primitive?1.5:1.15,adapted||primitive,true);
        };
    }
    public static boolean catastrophic(double hp,double attack,double ownHealth,boolean elite){
        return hp>=Math.max(180,ownHealth*8)||attack>=Math.max(8,ownHealth*.55)||(elite&&hp>=Math.max(100,ownHealth*5));
    }
    public static double separation(double hp,double attack,double ownHealth,Profile p){
        return Math.min(64,Math.max(p.spacing(),catastrophic(hp,attack,ownHealth,p.avoidMelee())?36:0));
    }
    /** Minimum planar separation during a bounded predicted movement interval. */
    public static double closest(double dx,double dz,double vx,double vz,double horizon){
        double speed=vx*vx+vz*vz;
        double t=speed<1e-9?0:Math.max(0,Math.min(horizon,-(dx*vx+dz*vz)/speed));
        return Math.hypot(dx+vx*t,dz+vz*t);
    }
    public static double margin(double dx,double dz,double vx,double vz,double radius,double horizon){
        return closest(dx,dz,vx,vz,horizon)-radius;
    }
}
