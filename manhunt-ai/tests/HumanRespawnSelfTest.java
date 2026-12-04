package com.x4yi.automata.manhunt;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static com.x4yi.automata.manhunt.HumanRespawnPolicy.*;

public final class HumanRespawnSelfTest {
    private static void must(boolean condition,String name){if(!condition)throw new AssertionError(name);}

    public static void main(String[] args){
        var origin=new Site(0,65,0);
        var infectedRoof=new Site(0,73,0);
        var safe=new Site(8,65,0);
        var mouth=new Site(0,72,0);
        must(!admitRecruit(null,false,q->true),"fresh humans may not fall back to raw world spawn");
        must(!admitRecruit(infectedRoof,false,q->!q.equals(infectedRoof)),"fresh humans cannot bypass the safety test");
        must(admitRecruit(safe,false,safe::equals),"a certified loaded human site is admitted");
        must(!safeSite(infectedRoof,q->!q.equals(mouth),q->true,q->true),"collision-free infected roof is unsafe");
        must(!safeSite(safe,q->true,q->q.z()==0&&q.x()>=8,q->true),"one corridor isn't enough");
        must(!safeSite(safe,q->true,q->true,q->false),"living danger or occupancy rejects a clear site");
        must(safeSite(safe,q->true,q->true,q->true),"supported clean site with two exits is accepted");
        var deaths=List.of(new FatalSite(origin,true));
        must(!avoids(new Site(13,65,0),deaths),"repeat fatalities widen exclusion");
        must(avoids(new Site(20,65,0),deaths),"area outside repeat fatalities is not ruled out");
        must(!avoids(new Site(5,115,0),deaths),"changing floors doesn't return to the fatal column cluster");

        var considered=new HashSet<Site>();
        var columnBudget=new AtomicInteger();
        var forcedTest=new AtomicInteger();
        Site result=search(origin,0,deaths,c->{columnBudget.incrementAndGet();considered.add(c);return -1;},c->{forcedTest.incrementAndGet();return true;});
        must(result==null&&forcedTest.get()==0,"unloaded columns never reach material or collision probes");
        must(columnBudget.get()<=COLUMNS_PER_PASS,"hard column budget");
        must(considered.stream().allMatch(c->avoids(c,deaths)),"avoid repeated death site on all sampled floors");
        must(considered.stream().anyMatch(c->Math.max(Math.abs(c.x()),Math.abs(c.z()))>32),"sample distant loaded area on the first attempt");
        var after=new HashSet<Site>();
        search(origin,1,deaths,c->{after.add(c);return -1;},c->false);
        must(!after.equals(considered),"next attempt progresses instead of rescanning same columns");
        var loaded=after.iterator().next();
        var underRoof=new Site(loaded.x(),94,loaded.z());
        var tested=new AtomicInteger();
        must(underRoof.equals(search(origin,1,deaths,c->c.equals(loaded)?101:-1,c->{tested.incrementAndGet();return c.equals(underRoof);})),
            "find exact interior floor beneath sparse former height probes");
        must(tested.get()<=MAX_HEIGHTS,"hard height budget");
        for(int pass=0;pass<150;pass++)search(origin,pass,List.of(),c->{
            must(Math.max(Math.abs(c.x()),Math.abs(c.z()))<=MAX_RADIUS,"bounded horizontal search");
            return 255;
        },c->{must(c.y()>=1&&c.y()<=253,"vertical bounds");return false;});
        System.out.println("HumanRespawnSelfTest: passed");
    }
}
