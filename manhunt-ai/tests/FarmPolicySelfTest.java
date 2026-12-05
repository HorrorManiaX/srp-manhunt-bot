package com.x4yi.automata.manhunt;
public final class FarmPolicySelfTest {
    public static void main(String[] args){
        for(int r=1;r<=24;r++){
            java.util.Set<String> seen=new java.util.HashSet<>();
            for(int i=0;i<SurvivorFarmPolicy.size(r);i++){
                int[] p=SurvivorFarmPolicy.offset(i,r);
                if(Math.abs(p[0])>r||Math.abs(p[2])>r||Math.abs(p[1])>3||!seen.add(java.util.Arrays.toString(p)))throw new AssertionError("scan");
            }
            if(!SurvivorFarmPolicy.inArea(r,3,0,r)||SurvivorFarmPolicy.inArea(r,0,r,r)||SurvivorFarmPolicy.inArea(0,4,0,r))throw new AssertionError("area");
        }
        System.out.println("FarmPolicySelfTest passed");
    }
}
