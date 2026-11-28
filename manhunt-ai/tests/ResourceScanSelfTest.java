package com.x4yi.automata.manhunt;
import java.util.HashSet;
import java.util.Arrays;
public final class ResourceScanSelfTest {
    public static void main(String[] args){
        var all=new HashSet<String>();
        for(int i=0;i<SurvivorExplorationPolicy.RESOURCE_SCAN_SIZE;i++){
            int[] p=SurvivorExplorationPolicy.resourceOffset(i);
            if(Math.abs(p[0])>12||Math.abs(p[1])>24||Math.abs(p[2])>12||!all.add(Arrays.toString(p)))throw new AssertionError("bad resource offset "+i);
        }
        if(all.size()!=25*25*49)throw new AssertionError("coverage");
        if(SurvivorExplorationPolicy.resourceOffset(0)[1]!=0||SurvivorExplorationPolicy.resourceOffset(625)[1]!=1||SurvivorExplorationPolicy.resourceOffset(1250)[1]!=-1)throw new AssertionError("vertical order");
        System.out.println("Vertical resource scan covers 30625 unique cells");
    }
}
