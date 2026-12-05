package com.x4yi.automata.manhunt;
public final class PopulationSelfTest {
    static void require(boolean value,String msg){if(!value)throw new AssertionError(msg);}
    public static void main(String[] args){
        int cases=0;
        for(int requested=-2;requested<=10;requested++)for(int active=0;active<=8;active++)for(boolean enabled:new boolean[]{false,true})for(boolean stress:new boolean[]{false,true})for(long now:new long[]{0,199,200,201}){
            int cap=Math.max(0,Math.min(6,requested));
            require(SurvivorPopulationPolicy.capacity(requested)==cap,"capacity");
            require(SurvivorPopulationPolicy.mayJoin(enabled,stress,active,requested,now,200)==(enabled&&!stress&&active<cap&&now>=200),"join");
            cases++;
        }
        for(int i=0;i<100;i++){
            int delay=SurvivorPopulationPolicy.retryDelay(i);
            require(delay>=200&&delay<=6000,"retry delay");
            require(SurvivorPopulationPolicy.deathDelay(i)>=6000&&SurvivorPopulationPolicy.deathDelay(i)<=24000,"death delay");
        }
        require(SurvivorDefense.overwhelmed(6,20,1,10,true,true),"critical injury");
        require(SurvivorDefense.overwhelmed(20,20,3,10,false,true),"crowd");
        require(!SurvivorDefense.overwhelmed(20,20,1,10,false,true),"normal fight");
        require(SurvivorDefense.overwhelmed(12,20,2,10,false,false),"outnumbered");
        require(SurvivorDefense.overwhelmed(15,20,1,100,false,true),"strong parasite");
        require(!SurvivorDefense.recovery(12,20,18,true,true,25),"don't eat close to threat");
        require(SurvivorDefense.recovery(12,20,18,true,true,225),"heal at distance");
        require(SurvivorDefense.neededBlocks(30,12)==18&&SurvivorDefense.neededBlocks(5,20)==0,"materials");
        require(SurvivorPopulationPolicy.respawnSeconds(0)==5&&SurvivorPopulationPolicy.respawnSeconds(15)==15&&SurvivorPopulationPolicy.respawnSeconds(999)==300,"respawn clamp");
        require(SurvivorPopulationPolicy.mayRespawn(true,false,false,0,6,15000,15000),"manual agent respawns independent of recruitment");
        require(!SurvivorPopulationPolicy.mayRespawn(true,true,false,0,6,15000,15000),"pause");
        require(!SurvivorPopulationPolicy.mayRespawn(true,false,true,0,6,15000,15000),"removed");
        require(!SurvivorPopulationPolicy.mayRespawn(true,false,false,6,6,15000,15000),"full");
        require(!SurvivorPopulationPolicy.mayRespawn(true,false,false,0,6,14999,15000),"delay");
        long due=SurvivorPopulationPolicy.nextFactionJoin(0,1000);
        require(due==3601000&&!SurvivorPopulationPolicy.factionReady(due-1,due)&&SurvivorPopulationPolicy.factionReady(due,due),"one hour admission floor");
        require(SurvivorPopulationPolicy.nextFactionJoin(due,2000)==3602000,"death extends cooldown");
        require(SurvivorPopulationPolicy.factionSlot(true,4,0,4)&&!SurvivorPopulationPolicy.factionSlot(true,4,1,4),"one vagrant");
        require(SurvivorPopulationPolicy.factionSlot(false,3,1,4)&&!SurvivorPopulationPolicy.factionSlot(false,4,1,4),"independent human quota");
        var rng=new java.util.Random(9001);
        for(int i=0;i<10000;i++){int delay=SurvivorPopulationPolicy.joinDelay(rng);require(delay>=1200&&delay<=12000,"join interval");}
        for(var need:SurvivorHelpPolicy.Need.values()){
            require(SurvivorHelpPolicy.decide(need,need.priority,true,true)==SurvivorHelpPolicy.Decision.BUSY,"equal priority");
            require(SurvivorHelpPolicy.decide(need,need.priority-1,true,true)==SurvivorHelpPolicy.Decision.ACCEPT,"lower priority");
            require(SurvivorHelpPolicy.decide(need,0,false,true)==SurvivorHelpPolicy.Decision.NO_SUPPLIES,"capability");
            require(SurvivorHelpPolicy.decide(need,0,true,false)==SurvivorHelpPolicy.Decision.UNSAFE,"safety");
        }
        var shelter=SurvivorBlueprint.shelter();
        require(shelter.size()==55&&new java.util.HashSet<>(shelter).size()==55,"roofed shelter");
        require(!shelter.contains(new SurvivorBlueprint.Offset(0,0,-2)),"entrance");
        require(SurvivorDefense.overwhelmed(20,20,1,100,false,true),"avoid oversized enemies at full health");
        System.out.println("10000 recruitment intervals, 16 help decisions and shelter checks passed");
        System.out.println(cases+" population scenarios, 100 backoff cases and 8 defense checks passed");
    }
}
