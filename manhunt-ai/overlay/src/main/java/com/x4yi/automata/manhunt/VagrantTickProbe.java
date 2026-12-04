package com.x4yi.automata.manhunt;

/** One sampled tick, with no writes to world or physics state. */
final class VagrantTickProbe {
    boolean living,travel,move,moved;
    double x,y,z,vy;
    void begin(double x,double y,double z,double vy){
        this.x=x;this.y=y;this.z=z;this.vy=vy;living=travel=move=moved=false;
    }
    static boolean shifted(double x,double y,double z,double xx,double yy,double zz){
        return Math.abs(x-xx)+Math.abs(y-yy)+Math.abs(z-zz)>1e-6;
    }
    String finish(double xx,double yy,double zz,double afterVy){
        String stage=shifted(x,y,z,xx,yy,zz)?"POSITION_CHANGED":
            moved?"POSITION_RESET":!living?"NO_LIVING_UPDATE":!travel?"NO_TRAVEL":!move?"NO_MOVE":"MOVE_NO_DELTA";
        return stage+" dy="+(yy-y)+" vy="+vy+"->"+afterVy;
    }
}
