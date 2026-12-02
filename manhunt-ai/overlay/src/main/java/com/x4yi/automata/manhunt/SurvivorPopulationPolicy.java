package com.x4yi.automata.manhunt;
/** Pure scheduling policy. Capacity is always bounded and recovery is deliberately slow. */
public final class SurvivorPopulationPolicy {
    private SurvivorPopulationPolicy(){}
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
    private static final String[] RECRUIT_NAMES={"Roman","Oleg","Maxim","Anna","Nikita","Daria","Kirill","Sofia","Ilya","Artem","Pavel","Irina","Mikhail","Nina","Anton","Vera"};
    public static String reinforcementName(int index){
        if(index<0)throw new IllegalArgumentException("negative recruit index");
        String base=RECRUIT_NAMES[index%RECRUIT_NAMES.length];
        int cycle=index/RECRUIT_NAMES.length;
        return cycle==0?base:base+Integer.toString(cycle,36);
    }
    public static int queueReinforcement(int active,int pending){
        return active>=0&&pending>=0&&active+pending<6?pending+1:pending;
    }
    public static int completeReinforcement(int pending){return Math.max(0,pending-1);}
    public static final int MAX_SEASON_DEATHS=12, MAX_RAPID_DEATHS=8;
    public static final long DEATH_WINDOW_MS=600_000L;
    public static boolean retire(int total,int recent){return total>=MAX_SEASON_DEATHS||recent>=MAX_RAPID_DEATHS;}
    public static int deathDelay(int deaths){return Math.min(24000,6000*Math.max(1,Math.min(4,deaths)));}
}
