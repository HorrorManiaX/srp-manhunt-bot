package com.x4yi.automata.manhunt;
/** Track only time spent attempting movement, not waiting for search or mining. */
final class SurvivorMovementWatch {
    private int blocked;
    private double x,y,z;
    private boolean initialized;
    boolean sample(boolean attempting,double px,double py,double pz){
        if(!initialized){initialized=true;x=px;y=py;z=pz;return false;}
        double dx=px-x,dy=py-y,dz=pz-z;
        x=px;y=py;z=pz;
        if(!attempting||dx*dx+dy*dy+dz*dz>=.000625){blocked=0;return false;}
        return ++blocked>=40;
    }
    private long node;
    private double bestDistance;
    private int since;
    private boolean watching;
    /** A route must advance even when steering emits zero movement. Digging has its own timeout. */
    boolean routeStalled(long next,double distance,int tick,boolean digging){
        if(!watching||node!=next||digging||distance<bestDistance-.08){
            watching=true;node=next;bestDistance=distance;since=tick;return false;
        }
        return tick-since>=80;
    }
    static boolean shouldRequest(boolean pending,boolean active,int tick,int due){
        return !pending&&!active&&tick>=due;
    }
    void reset(){blocked=0;initialized=false;watching=false;}
    static boolean stationary(boolean pending,boolean digging,boolean movingRoute,boolean localMoving,boolean working,int ticks){
        return !pending&&!digging&&!movingRoute&&!localMoving&&!working&&ticks>=120;
    }
}
