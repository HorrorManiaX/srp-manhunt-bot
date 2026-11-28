package com.x4yi.automata.manhunt;
public final class InventoryPolicySelfTest{
    public static void main(String[] args){
        var p="minecraft:cobblestone";
        if(SurvivorInventoryPolicy.discardScore(p,64,192,false,false)<0)throw new AssertionError("surplus");
        if(SurvivorInventoryPolicy.discardScore(p,64,128,false,false)>=0)throw new AssertionError("reserve");
        if(SurvivorInventoryPolicy.discardScore(p,64,192,true,false)>=0)throw new AssertionError("dependency");
        if(SurvivorInventoryPolicy.discardScore(p,64,192,false,true)>=0)throw new AssertionError("NBT");
        if(SurvivorInventoryPolicy.discardScore("srparasites:drop",64,192,false,false)>=0)throw new AssertionError("modded loot");
        System.out.println("Inventory retention and surplus tests passed");
    }
}