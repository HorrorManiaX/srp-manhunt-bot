package com.x4yi.automata.manhunt;
/** Separate, bounded patrol sampling for vagrants. */
final class VagrantPatrolPolicy {
    private VagrantPatrolPolicy(){}
    static boolean scan(int age,int next,boolean hasGoal,boolean arrived,boolean routeIdle){
        return routeIdle&&(hasGoal&&arrived||age>=next);
    }
    static int delay(boolean found,boolean stressed){return found?100:stressed?80:40;}
    static int samples(boolean stressed){return stressed?12:32;}
    /** Main-thread watch; a local recovery must never scan terrain every tick after failure. */
    static final class Recovery {
        private boolean tracking;
        private double x,y,z;
        private int since, attempts, until, nextProbe;
        void reset(){tracking=false;attempts=0;until=0;nextProbe=0;}
        boolean observe(int age,boolean movingIntent,double x,double y,double z){
            if(!movingIntent){reset();return false;}
            double dx=x-this.x,dy=y-this.y,dz=z-this.z;
            if(!tracking||dx*dx+dy*dy+dz*dz>=.16-1e-9){
                reset();tracking=true;this.x=x;this.y=y;this.z=z;since=age;
                return false;
            }
            if(age-since<(attempts>=2?600:80))return false;
            since=age;
            if(attempts<2)attempts++;
            until=age+60;
            nextProbe=age;
            return true;
        }
        boolean escalated(){return attempts>=2;}
        boolean mayTry(int age){return tracking&&age<until&&age>=nextProbe;}
        void attempted(int age,boolean stressed){nextProbe=age+(stressed?20:10);}
        boolean inWindow(int age){return tracking&&age<until;}
    }
}
