package com.x4yi.automata.manhunt;
public final class ExploreMemorySelfTest {
    public static void main(String[] args){
        var m=new SurvivorExploreMemory();
        m.visit(-1,-1,100);
        if(!m.recent(-8,-8,99)||m.recent(0,0,99)||m.recent(-1,-1,100))throw new AssertionError("chunk-cell floor division and expiry");
        for(int i=0;i<300;i++)m.visit(i*8,0,500);
        if(m.size()!=256||m.recent(0,0,1)||!m.recent(299*8,0,1))throw new AssertionError("bounded history");
        System.out.println("Exploration memory expiry and capacity passed");
    }
}
