package com.x4yi.automata.manhunt;

final class VagrantCeilingEscape {
    private static final double[] RANGES={.36,.62,.86};
    private static final double STEP=1/Math.sqrt(2);
    private static final double[][] DIRECTIONS={{0,-1},{1,0},{0,1},{-1,0},
        {STEP,-STEP},{STEP,STEP},{-STEP,STEP},{-STEP,-STEP}};
    static final double MAX_DROP=4.5;
    record Direction(double x,double z){}
    interface Space {boolean usable(double dx,double dz);}
    private VagrantCeilingEscape(){}
    static Direction select(Space space){
        for(double r:RANGES)for(double[] d:DIRECTIONS){
            double dx=r*d[0],dz=r*d[1];
            if(space.usable(dx,dz))return new Direction(dx,dz);
        }
        return null;
    }
    static boolean nativeLift(double vy,double vx,double vz){
        return Math.abs(vy-.15)<1e-5&&vx*vx+vz*vz<.001;
    }
    static boolean floor(double drop,boolean hazard){return !hazard&&drop>=0&&drop<=MAX_DROP;}
    static Direction input(Direction delta,double yawDegrees){
        double dir=Math.hypot(delta.x(),delta.z());
        if(dir<.02)return new Direction(0,0);
        double yaw=Math.toRadians(yawDegrees),sin=Math.sin(yaw),cos=Math.cos(yaw);
        double speed=.30/dir;
        return new Direction((delta.x()*cos+delta.z()*sin)*speed,(-delta.x()*sin+delta.z()*cos)*speed);
    }
}
