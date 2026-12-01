package com.x4yi.automata.manhunt;
public final class RetirementSelfTest {
    public static void main(String[] args){
        if(SurvivorPopulationPolicy.retire(11,7))throw new AssertionError("premature retirement");
        if(!SurvivorPopulationPolicy.retire(12,0))throw new AssertionError("season death limit");
        if(!SurvivorPopulationPolicy.retire(8,8))throw new AssertionError("rapid death limit");
        if(SurvivorPopulationPolicy.mayRespawn(true,false,true,0,6,100,0))throw new AssertionError("retired respawn");
        System.out.println("Permanent retirement policy tests passed");
    }
}
