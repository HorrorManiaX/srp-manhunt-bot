package com.x4yi.automata.manhunt;
/** Separate, bounded patrol sampling for vagrants. */
final class VagrantPatrolPolicy {
    private VagrantPatrolPolicy(){}
    static boolean scan(int age,int next,boolean hasGoal,boolean arrived,boolean routeIdle){
        return routeIdle&&(hasGoal&&arrived||age>=next);
    }
    static int delay(boolean found,boolean stressed){return found?100:stressed?80:40;}
    static int samples(boolean stressed){return stressed?12:32;}
}
