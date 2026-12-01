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
    void reset(){blocked=0;initialized=false;}
    static boolean stationary(boolean pending,boolean digging,boolean movingRoute,boolean localMoving,boolean working,int ticks){
        return !pending&&!digging&&!movingRoute&&!localMoving&&!working&&ticks>=120;
    }
}
