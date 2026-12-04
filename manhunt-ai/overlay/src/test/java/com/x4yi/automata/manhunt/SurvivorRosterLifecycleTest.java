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
