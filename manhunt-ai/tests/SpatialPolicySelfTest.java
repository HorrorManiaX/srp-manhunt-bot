package com.x4yi.automata.manhunt;
public final class SpatialPolicySelfTest {
    private static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args){
        check(SurvivorSpatialPolicy.shape(0,0,0,1,.0625,1)==SurvivorSpatialPolicy.LOW);
        check(SurvivorSpatialPolicy.shape(0,0,0,1,.5,1)==SurvivorSpatialPolicy.STEP);
        check(SurvivorSpatialPolicy.shape(0,.8125,0,1,1,1)==SurvivorSpatialPolicy.CEILING);
        check(SurvivorSpatialPolicy.shape(0,0,0,.1875,1,1)==SurvivorSpatialPolicy.WEST);
        check(SurvivorSpatialPolicy.shape(.8125,0,0,1,1,1)==SurvivorSpatialPolicy.EAST);
        check(SurvivorSpatialPolicy.shape(0,0,0,1,1,.1875)==SurvivorSpatialPolicy.NORTH);
        check(SurvivorSpatialPolicy.shape(0,0,.8125,1,1,1)==SurvivorSpatialPolicy.SOUTH);
        check(!SurvivorSpatialPolicy.crosses(SurvivorSpatialPolicy.WEST,(byte)0,-1,0));
        check(!SurvivorSpatialPolicy.crosses((byte)0,SurvivorSpatialPolicy.WEST,1,0));
        check(SurvivorSpatialPolicy.crosses((byte)0,SurvivorSpatialPolicy.WEST,0,1));
        check(SurvivorSpatialPolicy.nodeBudget(true,9)==4096);
        check(SurvivorSpatialPolicy.nodeBudget(false,9)==32768);
        check(SurvivorSpatialPolicy.timeBudget(false,9)==320_000_000L);
        check(SurvivorSpatialPolicy.timeBudget(true,9)==35_000_000L);
    }
}
