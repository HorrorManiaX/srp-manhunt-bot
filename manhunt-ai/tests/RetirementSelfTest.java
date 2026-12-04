package com.x4yi.automata.manhunt;
public final class RetirementSelfTest {
    public static void main(String[] args){
        if(SurvivorPopulationPolicy.retire(11,7))throw new AssertionError("premature retirement");
        if(!SurvivorPopulationPolicy.retire(12,0))throw new AssertionError("season death limit");
        for(int i=1;i<12;i++)
            if(SurvivorPopulationPolicy.retire(i,i))throw new AssertionError("early retirement at "+i);
        if(!SurvivorPopulationPolicy.legacyRapidRetirement(8,8,false,true)
            ||SurvivorPopulationPolicy.legacyRapidRetirement(0,0,false,false)
            ||SurvivorPopulationPolicy.legacyRapidRetirement(12,12,false,true)
            ||SurvivorPopulationPolicy.legacyRapidRetirement(8,8,true,true))throw new AssertionError("legacy migration");
        long dead=1_000_000L;
        long sameAgent=SurvivorPopulationPolicy.respawnAt(dead,15,1);
        long sameArea=SurvivorPopulationPolicy.respawnAt(dead,15,5);
        long newAgent=SurvivorPopulationPolicy.nextFactionJoin(0,dead);
        if(sameAgent!=dead+15_000L||sameArea!=dead+60_000L||newAgent!=dead+3_600_000L)
            throw new AssertionError("respawn and replacement timers must be separate");
        if(SurvivorPopulationPolicy.mayRespawn(true,false,false,1,6,sameAgent-1,sameAgent)
            ||!SurvivorPopulationPolicy.mayRespawn(true,false,false,1,6,sameAgent,sameAgent)
            ||SurvivorPopulationPolicy.factionReady(sameAgent,newAgent))
            throw new AssertionError("eligibility boundary");
        if(SurvivorPopulationPolicy.mayRespawn(true,false,true,0,6,100,0))throw new AssertionError("retired respawn");
        var names=new java.util.HashSet<String>();
        for(int i=0;i<65536;i++){
            String name=SurvivorPopulationPolicy.reinforcementName(i);
            if(SurvivorPopulationPolicy.creatorDonor(name)==null)throw new AssertionError("missing skin donor: "+name);
            if(!name.matches("[A-Za-z0-9_]{1,13}")||!names.add(name.toLowerCase(java.util.Locale.ROOT)))throw new AssertionError("invalid or duplicate recruit name");
        }
        for(int active=0;active<=6;active++)for(int pending=0;pending<=6-active;pending++){
            int next=SurvivorPopulationPolicy.queueReinforcement(active,pending);
            if(next!=(active+pending<6?pending+1:pending))throw new AssertionError("queue capacity");
            if(next>0&&SurvivorPopulationPolicy.completeReinforcement(next)!=next-1)throw new AssertionError("one arrival per request");
        }
        System.out.println("Permanent retirement and reinforcement policy tests passed");
    }
}
