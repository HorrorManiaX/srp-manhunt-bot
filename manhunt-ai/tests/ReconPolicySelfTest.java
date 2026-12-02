package com.x4yi.automata.manhunt;
public final class ReconPolicySelfTest {
    private static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        String order="доложите обстановку где находиться игрок Sektos, ведите за ним наблюдение, в ближний бой не вступать, держать расстояние";
        check(SurvivorReconPolicy.requested(order));
        check(SurvivorReconPolicy.name(order).equals("Sektos"));
        check(SurvivorReconPolicy.requested("следите за Sektos"));
        check(!SurvivorReconPolicy.requested("доложите обстановку где игрок Sektos"));
        check(!SurvivorReconPolicy.requested("не следите за Sektos"));
        check(SurvivorReconPolicy.retreat(39)&&!SurvivorReconPolicy.retreat(40));
        System.out.println("Compound reconnaissance requests and standoff policy passed");
    }
}
