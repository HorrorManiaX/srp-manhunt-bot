package com.x4yi.automata.manhunt;

/** Server-side adaptation of AltoClef TaskRunner (MIT, Adris Jautakas)
 * and Automatone PathingControlManager (LGPL-3.0-or-later).
 * Only one chain owns navigation and interaction in a tick. Interrupted
 * strategic tasks retain their own state and may resume on a later tick.
 */
public final class SurvivorTaskArbiter {
    public enum Chain { SURVIVAL, COMBAT, EAT, FOOD, PICKUP, SUPPORT, SEASON, ORDER, BUILD, SCHEMATIC, JOURNEY, FURNACE, INFRASTRUCTURE, RESOURCE, IDLE }
    public record Situation(boolean danger,boolean combat,boolean eat,boolean urgentFood,boolean pickup,
        boolean support,boolean season,boolean order,boolean build,boolean schematic,
        boolean journey,boolean furnace,boolean infrastructure,boolean resource){}
    public static Chain choose(Situation s){
        if(s.danger)return Chain.SURVIVAL;
        if(s.combat)return Chain.COMBAT;
        if(s.eat)return Chain.EAT;
        if(s.urgentFood)return Chain.FOOD;
        if(s.pickup)return Chain.PICKUP;
        if(s.support)return Chain.SUPPORT;
        if(s.season)return Chain.SEASON;
        if(s.build)return Chain.BUILD;
        if(s.order)return Chain.ORDER;
        if(s.schematic)return Chain.SCHEMATIC;
        if(s.journey)return Chain.JOURNEY;
        if(s.furnace)return Chain.FURNACE;
        if(s.infrastructure)return Chain.INFRASTRUCTURE;
        if(s.resource)return Chain.RESOURCE;
        return Chain.IDLE;
    }
    private Chain current=Chain.IDLE;
    private long generation;
    public boolean update(Chain next){
        if(next==current)return false;
        current=next;generation++;return true;
    }
    public Chain current(){return current;}
    public long generation(){return generation;}
}
