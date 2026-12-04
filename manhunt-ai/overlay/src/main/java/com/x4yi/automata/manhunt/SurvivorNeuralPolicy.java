package com.x4yi.automata.manhunt;

import java.util.EnumSet;
import java.util.Set;

/** Model suggestions are never commands: only a currently legal resource objective is accepted. */
public final class SurvivorNeuralPolicy {
    public enum Goal { DEFAULT, WOOD, STONE, COAL, IRON, ARROWS, FORTIFY, TECH_RESOURCE, ARMOR, AMMO, RELOCATE }
    private SurvivorNeuralPolicy(){}
    public static EnumSet<Goal> available(SurvivorProgression.Stock stock,boolean industry,
                                         int coal,int iron,int arrows,boolean bow,boolean tech,boolean overworld){
        EnumSet<Goal> goals=EnumSet.of(Goal.DEFAULT);
        // Keep food, crafting prerequisites and basic self-defense under the deterministic policy.
        if(stock.food()<2||!stock.bench()||!stock.stonePickaxe()||!stock.sword()||stock.sticks()<2)return goals;
        if(overworld&&stock.logs()<8&&stock.planks()<24)goals.add(Goal.WOOD);
        if(overworld&&stock.stone()<32)goals.add(Goal.STONE);
        if(overworld&&coal<16)goals.add(Goal.COAL);
        if(overworld&&industry&&iron<12)goals.add(Goal.IRON);
        if(bow&&arrows<24)goals.add(Goal.ARROWS);
        if(overworld&&!stock.sheltered()&&stock.blocks()>=15)goals.add(Goal.FORTIFY);
        if(industry&&tech)goals.add(Goal.TECH_RESOURCE);
        return goals;
    }
    public static EnumSet<Goal> early(SurvivorProgression.Stock s,boolean overworld){
        EnumSet<Goal> goals=EnumSet.of(Goal.DEFAULT);
        if(overworld&&s.logs()==0&&s.planks()<4)goals.add(Goal.WOOD);
        if(overworld&&s.pickaxe()&&!s.stonePickaxe()&&s.stone()<3)goals.add(Goal.STONE);
        // Even when only DEFAULT is valid, an early diagnostic request is useful.
        return goals;
    }
    public static boolean completed(Goal goal,SurvivorProgression.Stock stock,int coal,int iron,int arrows,boolean techDone){
        return switch(goal){
            case WOOD -> stock.logs()>=8||stock.planks()>=24;
            case STONE -> stock.stone()>=32;
            case COAL -> coal>=16;
            case IRON -> iron>=12;
            case ARROWS -> arrows>=24;
            case FORTIFY -> stock.sheltered();
            case TECH_RESOURCE -> techDone;
            default -> false;
        };
    }
    public static Goal validate(String raw,Set<Goal> allowed){
        if(raw==null||raw.length()>32)return Goal.DEFAULT;
        try{Goal g=Goal.valueOf(raw);return allowed.contains(g)?g:Goal.DEFAULT;}
        catch(IllegalArgumentException ex){return Goal.DEFAULT;}
    }
}
