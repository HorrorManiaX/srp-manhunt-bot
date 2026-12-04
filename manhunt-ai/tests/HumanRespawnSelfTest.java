package com.x4yi.automata.manhunt;

import java.util.concurrent.atomic.AtomicInteger;
import static com.x4yi.automata.manhunt.HumanRespawnPolicy.*;

public final class HumanRespawnSelfTest {
    private static void must(boolean condition,String name){if(!condition)throw new AssertionError(name);}

    public static void main(String[] args){
        var origin=new Site(0,65,0);
        var death=new Site(-5,70,-5);
        var infectedRoof=new Site(0,73,0);
        var safe=new Site(8,65,0);
        // Replay the measured infected material immediately under the clear body on Y=73.
        var mouth=new Site(0,72,0);
        must(!admitRecruit(null,false,q->true),"fresh humans may not fall back to raw world spawn");
        must(!admitRecruit(infectedRoof,false,q->!q.equals(infectedRoof)),"fresh humans cannot bypass the safety test");
        must(admitRecruit(safe,false,safe::equals),"a certified loaded human site is admitted");
        must(admitRecruit(infectedRoof,true,q->false),"native vagrant admission is unchanged");
        must(!safeSite(infectedRoof,q->!q.equals(mouth),q->true,q->true),"collision-free infected roof is unsafe");
        must(!safeSite(safe,q->true,q->q.z()==0&&q.x()>=8,q->true),"one corridor isn't enough");
        must(!safeSite(safe,q->true,q->true,q->false),"living danger or occupancy rejects a clear site");
        must(safeSite(safe,q->true,q->true,q->true),"supported clean site with two exits is accepted");
        must(select(origin,10,null,q->q.equals(origin)).equals(origin),"healthy world spawn stays unchanged");

        var repeated=select(origin,10,death,q->q.equals(infectedRoof)||q.equals(safe));
        must(safe.equals(repeated),"skip returned roof adjacent to repeated death, choose clean bounded fallback");
        must(infectedRoof.equals(select(origin,10,null,infectedRoof::equals)),"support higher safe floors when needed");

        var budget=new AtomicInteger();
        must(select(origin,10000,null,q->{budget.incrementAndGet();return false;})==null,"no blind spawn if every spot is unsafe");
        must(budget.get()<=MAX_TESTS,"hard sampling budget");
        must(select(origin,4,null,q->q.x()==5)==null,"never exceeds configured spawn radius");
        must(select(origin,0,death,q->true)==null,"spawn radius zero doesn't bypass death-site safety");
        must(select(origin,0,null,q->q.x()!=0||q.z()!=0)==null,"spawn radius zero locks the spawn column");
        must(select(new Site(0,1,0),10,null,q->q.y()<1)==null,"never below world");
        must(select(new Site(0,253,0),10,null,q->q.y()>253)==null,"leave headroom at world ceiling");
        must(!usesSafeFallback(true,false,false)&&!usesSafeFallback(false,true,false)
            &&!usesSafeFallback(false,false,true)&&usesSafeFallback(false,false,false),
            "vagrant, native escape, and valid bed all retain standard behavior");
        System.out.println("HumanRespawnSelfTest: passed");
    }
}
