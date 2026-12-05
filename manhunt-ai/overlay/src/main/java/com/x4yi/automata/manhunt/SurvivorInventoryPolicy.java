package com.x4yi.automata.manhunt;

/** Pure retention policy, inspired by AltoClef EnsureFreeInventorySlotTask.
 * Unknown and modded objects, named items and current dependencies are never discarded.
 */
public final class SurvivorInventoryPolicy {
    private SurvivorInventoryPolicy(){}
    public static int discardScore(String id,int count,int total,boolean protectedStack,boolean tagged){
        if(protectedStack||tagged||count<=0)return -1;
        return switch(id){
            case "minecraft:poisonous_potato","minecraft:rotten_flesh" -> 100;
            case "minecraft:deadbush" -> 90;
            case "minecraft:cobblestone","minecraft:dirt","minecraft:netherrack","minecraft:gravel" -> total-count>=128?50:-1;
            case "minecraft:stick" -> total-count>=64?30:-1;
            default -> -1;
        };
    }
}