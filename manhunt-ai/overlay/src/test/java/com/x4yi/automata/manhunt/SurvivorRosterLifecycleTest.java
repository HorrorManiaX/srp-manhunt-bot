package com.x4yi.automata.manhunt;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class SurvivorRosterLifecycleTest {
    private static NBTTagCompound record(int count,int recent,boolean pending,boolean retired,boolean vagrant,boolean history,long deathAt){
        var d=new NBTTagCompound();
        d.setInteger("count",count);d.setInteger("recentCount",recent);d.setBoolean("pending",pending);
        d.setBoolean("retired",retired);d.setBoolean("vagrant",vagrant);d.setLong("until",deathAt+3_600_000);
        if(history){
            d.setString("uuid","117e70e7-191f-46a2-a3c1-3cc3b2948a40");
            d.setLong("pos",324534);
            var events=new NBTTagList();
            var event=new NBTTagCompound();event.setLong("time",deathAt);events.appendTag(event);
            d.setTag("recentDeaths",events);
        }
        return d;
    }
    @Test void compotKeepsHisSeatAcrossRestartWhilePh1LzAIsOnlyAHistoricalReturn(){
        long deathAt=1_000_000;
        var facts=new NBTTagCompound();
        var compot=record(2,1,true,false,false,true,deathAt);
        compot.setInteger("deathPolicy",2);
        var death=compot.getTagList("recentDeaths",10).getCompoundTagAt(0);
        death.setLong("pos",324534);death.setString("cause","mob");
        var ph1lza=record(1,1,true,false,false,true,deathAt-100_000);
        ph1lza.setInteger("deathPolicy",2); // Pending under old code but no positioned event.
        facts.setTag("ai_compot",compot);facts.setTag("ai_ph1lza",ph1lza);
        var old=new NBTTagCompound();old.setTag("fatalities",facts);
        var first=new SurvivorRoster();first.readFromNBT(old);
        assertTrue(first.ownsReturnSeat("ai_compot"));
        assertTrue(first.pendingDeaths().contains("ai_ph1lza"));
        assertFalse(first.ownsReturnSeat("ai_ph1lza"));
        var r=new SurvivorRoster();r.readFromNBT(first.writeToNBT(new NBTTagCompound()).copy());
        assertTrue(r.ownsReturnSeat("ai_compot"));
        assertEquals(2,r.death("ai_compot").getInteger("count"));
        assertFalse(SurvivorPopulationPolicy.unreservedSlot(false,3,1,4,1,0));
        assertTrue(SurvivorPopulationPolicy.factionSlot(false,3,1,4));
        r.acknowledgeRespawn("ai_compot");
        var reload=new SurvivorRoster();reload.readFromNBT(r.writeToNBT(new NBTTagCompound()).copy());
        assertFalse(reload.ownsReturnSeat("ai_compot"));
        assertFalse(reload.pendingDeaths().contains("ai_compot"));
        assertTrue(reload.pendingDeaths().contains("ai_ph1lza"));
    }
    @Test void ifBothAreAlreadyClaimantsTheNextVacancyBelongsToCompot(){
        long deathAt=1_000_000;
        var facts=new NBTTagCompound();
        var compot=record(2,1,true,false,false,true,deathAt);
        compot.setBoolean("returnSeat",true);
        var ph1lza=record(2,1,true,false,false,true,deathAt+161_000);
        ph1lza.setBoolean("returnSeat",true);
        facts.setTag("ai_ph1lza",ph1lza);facts.setTag("ai_compot",compot);
        var saved=new NBTTagCompound();saved.setTag("fatalities",facts);
        var r=new SurvivorRoster();r.readFromNBT(saved);
        assertTrue(r.ownsReturnSeat("ai_ph1lza"));
        assertTrue(r.ownsReturnSeat("ai_compot"));
        var order=new java.util.ArrayList<>(r.pendingDeaths());
        java.util.Collections.reverse(order);
        order.sort(java.util.Comparator.comparingLong(r::returnSeatTime).thenComparing(java.util.Comparator.naturalOrder()));
        assertEquals(java.util.List.of("ai_compot","ai_ph1lza"),order);
        assertEquals(0,SurvivorPopulationPolicy.availableReturnSeats(false,4,1,4));
        assertEquals(1,SurvivorPopulationPolicy.availableReturnSeats(false,3,1,4));
    }
    @Test void migrateOnlyLoggedPrematureRetirementsAndKeepFactionClocksIndependent(){
        long past=600_000;
        var facts=new NBTTagCompound();
        facts.setTag("premature",record(8,8,false,true,false,true,past));
        facts.setTag("canceled",record(7,7,false,false,false,true,past));
        facts.setTag("unknown",record(1,1,false,true,false,false,past));
        facts.setTag("limit",record(12,2,false,true,true,true,past));
        var old=new NBTTagCompound();old.setTag("fatalities",facts);
        var r=new SurvivorRoster();
        r.readFromNBT(old);
        assertTrue(r.pendingDeaths().contains("premature"));
        assertFalse(r.pendingDeaths().contains("canceled"));
        assertTrue(r.retired("unknown"));
        assertTrue(r.retired("limit"));
        r.migrateRespawn("premature",15);
        var death=r.death("premature");
        assertEquals(8,death.getInteger("count"));
        assertEquals(past+15_000,death.getLong("until"));
        assertEquals(0,r.nextAdmission(false));
        assertEquals(past+3_600_000,r.nextAdmission(true));
        var restored=new SurvivorRoster();restored.readFromNBT(r.writeToNBT(new NBTTagCompound()).copy());
        assertEquals(death,restored.death("premature"));
        assertEquals(r.pendingDeaths(),restored.pendingDeaths());
    }
}
