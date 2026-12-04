package com.x4yi.automata.manhunt;
public final class SmeltPolicySelfTest {
    public static void main(String[] args){
        for(int i=0;i<16;i++)for(int j=0;j<16;j++)if(SurvivorSmeltPolicy.metadata(i,j)!=(i==j))throw new AssertionError("subtype");
        for(int i=0;i<16;i++)if(!SurvivorSmeltPolicy.metadata(32767,i))throw new AssertionError("wildcard");
        if(SurvivorSmeltPolicy.fuelAvailable(true,1)||!SurvivorSmeltPolicy.fuelAvailable(true,2)||!SurvivorSmeltPolicy.fuelAvailable(false,1)||SurvivorSmeltPolicy.fuelAvailable(false,0))throw new AssertionError("fuel reservation");
        System.out.println("SmeltPolicySelfTest passed");
    }
}
