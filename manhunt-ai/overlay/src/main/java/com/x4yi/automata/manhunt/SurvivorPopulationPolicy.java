package com.x4yi.automata.manhunt;
/** Pure scheduling policy. Capacity is always bounded and recovery is deliberately slow. */
public final class SurvivorPopulationPolicy {
    private SurvivorPopulationPolicy(){}
    public static final long FACTION_JOIN_INTERVAL_MS=3_600_000L;
    public static long nextFactionJoin(long previous,long now){return Math.max(previous,now+FACTION_JOIN_INTERVAL_MS);}
    public static boolean factionReady(long now,long due){return now>=due;}
    public static boolean factionSlot(boolean vagrant,int humans,int vagrants,int target){return humans+vagrants<6&&(vagrant?vagrants==0:humans<Math.min(5,capacity(target)));}
    /** Non-owners may occupy only unreserved seats, including when a respawn is not due yet. */
    static boolean unreservedSlot(boolean vagrant,int humans,int vagrants,int target,int humanSeats,int vagrantSeats){
        int h=Math.min(Math.max(0,humanSeats),availableReturnSeats(false,humans,vagrants,target));
        int v=Math.min(Math.max(0,vagrantSeats),availableReturnSeats(true,humans+h,vagrants,target));
        return factionSlot(vagrant,humans+h,vagrants+v,target);
    }
    static int availableReturnSeats(boolean vagrant,int humans,int vagrants,int target){
        int factionFree=vagrant?1-vagrants:Math.min(5,capacity(target))-humans;
        return Math.max(0,Math.min(factionFree,6-humans-vagrants));
    }
    static int deathReturnsAfterRestart(boolean vagrant,int humans,int vagrants,int target,int humanRestarts,int vagrantRestarts){
        // Count only seats still physically available, so dormant humans can't suppress an empty vagrant seat.
        int h=Math.min(Math.max(0,humanRestarts),availableReturnSeats(false,humans,vagrants,target));
        int v=Math.min(Math.max(0,vagrantRestarts),availableReturnSeats(true,humans+h,vagrants,target));
        return availableReturnSeats(vagrant,humans+h,vagrants+v,target);
    }
    public static int joinDelay(java.util.Random random){return 1200+random.nextInt(10801);}
    public static int capacity(int requested){return Math.max(0,Math.min(6,requested));}
    public static boolean mayJoin(boolean enabled,boolean stressed,int active,int target,long now,long nextJoin){
        return enabled&&!stressed&&active<capacity(target)&&now>=nextJoin;
    }
    public static int retryDelay(int consecutiveFailures){return Math.min(6000,200*(1<<Math.min(5,Math.max(0,consecutiveFailures))));}
    public static int respawnSeconds(int requested){return Math.max(5,Math.min(300,requested));}
    public static boolean mayRespawn(boolean enabled,boolean paused,boolean suppressed,int active,int max,long now,long due){
        return enabled&&!paused&&!suppressed&&active<max&&now>=due;
    }
    private static final String[][] CREATOR_NAMES={
        {"Lololoshka","лололошка|лоло"},
        {"Dream","дрим"},
        {"EdisonPts","эдисон|эдисонптс"},
        {"ClownPierce","клоунпирс|клоун пирс|клоун"},
        {"Nerkin","неркин"},
        {"fruitberries","фрутберрис|фрутберри|фрут"},
        {"FixEye","фиксай|фикс"},
        {"Sapnap","сапнап"},
        {"Dilleron","диллерон|дилерон"},
        {"rekrap2","рекрап2|рекрап"},
        {"TheBrainDit","брейндит|брейн"},
        {"Ph1LzA","филза|фил"},
        {"Compot","компот"},
        {"Illumina","иллюмина|иллумина"},
        {"Zakviel","заквиель|заквиел"},
        {"Purpled","перплд|перплд|пурплд"},
        {"ShadowPriest","шэдоуприст|шедоуприст"},
        {"xNestorio","несторио|икснесторио"},
        {"DeMaster","демастер"},
        {"TapL","тапл"},
        {"AID","аид"},
        {"Huahwi","хуахви"},
        {"TheKreyk","крейк|зекрейк"},
        {"Wisp","висп"},
        {"BajanCanadian","баджан|баджанканадиан"},
        {"Grian","гриан|гриэн"},
        {"MumboJumbo","мамбо|мамбо джамбо"},
        {"EthosLab","этос|этослаб"},
        {"Docm77","докм77|док"},
        {"Keralis","кералис"},
        {"SB737","сб737|эсби737"},
        {"WadZee","вадзи|вадзи"},
        {"aCookieGod","кукигод|куки"},
        {"ParrotX2","паррот|парротх2"},
        {"SpokeIsHere","споук|спок"},
        {"MinuteTech","минуттек|минуттех"},
        {"FlameFrags","флеймфрагс|флейм"},
        {"SmallishBeans","смоллишбинс|джоэл"},
        {"Smajor1995","смейджор|скотт"},
        {"Tubbo","таббо|туббо"},
        {"TommyInnit","томмииннит|томми"},
        {"Fundy","фанди"},
        {"Punz","панз"},
        {"Antfrost","антфрост"},
        {"Hannahxxrose","ханна|ханнароуз"},
        {"PeteZahHutt","питзахат|пит"},
        {"Technoblade","техноблейд|техно"},
        {"BadBoyHalo","бэдбойхало|бэдбой"},
        {"Skeppy","скеппи"},
        {"FitMC","фитмс|фит"}
    };
    public static int creatorCount(){return CREATOR_NAMES.length;}
    public static String reinforcementName(int index){
        if(index<0)throw new IllegalArgumentException("negative recruit index");
        String base=CREATOR_NAMES[index%CREATOR_NAMES.length][0];
        int cycle=index/CREATOR_NAMES.length;
        return cycle==0?base:base.substring(0,Math.min(9,base.length()))+"_"+Integer.toString(cycle,36);
    }
    public static String creatorDonor(String name){
        for(String[] pair:CREATOR_NAMES){
            String base=pair[0],prefix=base.substring(0,Math.min(9,base.length()))+"_";
            if(name.equalsIgnoreCase(base)||name.regionMatches(true,0,prefix,0,prefix.length())&&name.substring(prefix.length()).matches("[0-9a-zA-Z]{1,3}"))return base;
        }
        return null;
    }
    public static String creatorAlias(String name){
        String donor=creatorDonor(name);if(donor==null)return "";
        for(String[] pair:CREATOR_NAMES)if(pair[0].equals(donor)){
            String suffix=name.equalsIgnoreCase(donor)?"":name.substring(Math.min(9,donor.length()));
            return "(?:"+pair[1]+")"+java.util.regex.Pattern.quote(suffix.toLowerCase(java.util.Locale.ROOT));
        }
        return "";
    }
    public static int queueReinforcement(int active,int pending){
        return active>=0&&pending>=0&&active+pending<6?pending+1:pending;
    }
    public static int completeReinforcement(int pending){return Math.max(0,pending-1);}
    public static final int MAX_SEASON_DEATHS=12;
    public static final long DEATH_WINDOW_MS=600_000L;
    public static boolean retire(int total,int recent){return total>=MAX_SEASON_DEATHS;}
    static boolean legacyRapidRetirement(int total,int recent,boolean pending,boolean recordedDeath){
        return recordedDeath&&!pending&&total>=8&&total<MAX_SEASON_DEATHS&&recent>=8;
    }
    static long respawnAt(long deathTime,int seconds,int nearbyDeaths){
        int cooldown=nearbyDeaths<2?0:Math.min(60,5<<Math.min(4,nearbyDeaths-1));
        return deathTime+1000L*Math.max(respawnSeconds(seconds),cooldown);
    }
    public static int deathDelay(int deaths){return Math.min(24000,6000*Math.max(1,Math.min(4,deaths)));}
}
