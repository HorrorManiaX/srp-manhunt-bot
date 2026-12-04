package com.x4yi.automata.manhunt;
import java.util.LinkedHashMap;
/** Detect oscillating incomplete routes independently of physical movement. */
final class SurvivorRouteProgress {
    private record Sample(double best,int since,int misses){}
    private final LinkedHashMap<Long,Sample> goals=new LinkedHashMap<>();
    boolean partial(long goal,double distance,int tick){
        Sample s=goals.get(goal);
        if(s==null||tick-s.since>2400||distance<s.best-.75){
            goals.put(goal,new Sample(distance,tick,0));
            while(goals.size()>32)goals.remove(goals.keySet().iterator().next());
            return false;
        }
        int misses=s.misses+1;
        if(misses>=4&&tick-s.since>=100){
            goals.put(goal,new Sample(s.best,tick,0));return true;
        }
        goals.put(goal,new Sample(s.best,s.since,misses));return false;
    }
}
