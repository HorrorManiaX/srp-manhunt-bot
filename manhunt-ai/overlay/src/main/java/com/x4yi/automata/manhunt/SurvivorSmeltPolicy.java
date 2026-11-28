package com.x4yi.automata.manhunt;
/** Pure furnace planning rules: wildcard recipes, exact outputs and shared fuel stacks. */
final class SurvivorSmeltPolicy {
    private SurvivorSmeltPolicy(){}
    static boolean metadata(int requested,int actual){return requested==32767||requested==actual;}
    static boolean fuelAvailable(boolean sameSlot,int count){return count>(sameSlot?1:0);}
}
