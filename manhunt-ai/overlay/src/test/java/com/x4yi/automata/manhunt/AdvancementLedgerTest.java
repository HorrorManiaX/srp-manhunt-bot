package com.x4yi.automata.manhunt;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import net.minecraft.nbt.NBTTagCompound;

final class AdvancementLedgerTest {
    private static void check(boolean value,String why){
        if(!value)throw new AssertionError(why);
    }

    @Test void remembersAwardsAcrossReconnectAndRestart(){
        var a=UUID.fromString("66eee93a-6b3f-4ca3-8edb-bcc80b45553a");
        var b=UUID.fromString("93e1b195-a283-4d88-b9d0-26ad747815de");
        var noLegacy=new NBTTagCompound();
        var legacy=new NBTTagCompound();
        legacy.setBoolean("srpcotesia:legacy",true);
        var live=new SurvivorAdvancementLedger();
        check(!live.claim(a,"srpcotesia:legacy",legacy),"already announced before upgrade");
        check(live.claim(a,"srpcotesia:decision_fatigue",noLegacy),"first award is announced");
        check(!live.claim(a,"srpcotesia:decision_fatigue",noLegacy),"reconnect cannot repeat");
        var reloaded=new SurvivorAdvancementLedger();
        reloaded.readFromNBT(live.writeToNBT(new NBTTagCompound()).copy());
        check(!reloaded.claim(a,"srpcotesia:decision_fatigue",noLegacy),"restart cannot repeat");
        check(!reloaded.claim(a,"srpcotesia:legacy",noLegacy),"migrated legacy survives restart");
        check(reloaded.claim(b,"srpcotesia:decision_fatigue",noLegacy),"each bot earns independently");
        check(reloaded.claim(a,"differentmod:similar_title",noLegacy),"registry IDs are not collapsed by title");
        check(new SurvivorAdvancementLedger().claim(a,"srpcotesia:decision_fatigue",noLegacy),"new world is independent");
    }
}
