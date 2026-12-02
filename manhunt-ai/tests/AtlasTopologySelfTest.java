package com.x4yi.automata.manhunt;
import java.util.BitSet;
public final class AtlasTopologySelfTest {
    private static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        BitSet walk=new BitSet(),ladder=new BitSet();
        for(int x=0;x<16;x++){walk.set(SurvivorAtlasTopology.cell(x,64,3));walk.set(SurvivorAtlasTopology.cell(x,70,3));}
        var separated=new SurvivorAtlasTopology(walk,ladder);
        check(separated.component(0,64,3)==separated.component(15,64,3));
        check(separated.component(0,64,3)!=separated.component(15,70,3));
        for(int y=64;y<=70;y++)ladder.set(SurvivorAtlasTopology.cell(8,y,3));
        var connected=new SurvivorAtlasTopology(walk,ladder);
        check(connected.component(0,64,3)==connected.component(15,70,3));
        check(connected.component(0,65,15)==0);
        check(connected.nearest(0,64,4)==connected.component(0,64,3));
        System.out.println("World atlas: isolated floors, ladder connectivity and nearest stance passed");
    }
}
