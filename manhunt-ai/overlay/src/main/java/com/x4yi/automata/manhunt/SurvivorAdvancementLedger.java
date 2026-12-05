package com.x4yi.automata.manhunt;

import java.util.UUID;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.WorldServer;
import net.minecraft.world.storage.WorldSavedData;

/** Public AI completions belong to the world and bot profile, not to an entity or server session. */
public final class SurvivorAdvancementLedger extends WorldSavedData {
    private static final String KEY="manhunt_ai_advancements_v1";
    private NBTTagCompound completions=new NBTTagCompound();

    public SurvivorAdvancementLedger(){super(KEY);}
    public SurvivorAdvancementLedger(String name){super(name);}

    static SurvivorAdvancementLedger get(WorldServer world){
        WorldServer overworld=world.getMinecraftServer().getWorld(0);
        var storage=(overworld==null?world:overworld).getPerWorldStorage();
        var ledger=(SurvivorAdvancementLedger)storage.getOrLoadData(SurvivorAdvancementLedger.class,KEY);
        if(ledger==null){
            ledger=new SurvivorAdvancementLedger();
            storage.setData(KEY,ledger);
        }
        return ledger;
    }

    boolean claim(UUID bot,String advancement,NBTTagCompound legacy){
        String key=bot.toString();
        var earned=completions.getCompoundTag(key);
        if(earned.getBoolean(advancement))return false;
        // The previous release tracked completions on the transient player entity.
        // Import all markers still available, including ones whose events never replay.
        for(String id:legacy.getKeySet())if(legacy.getBoolean(id))earned.setBoolean(id,true);
        boolean fresh=!earned.getBoolean(advancement);
        earned.setBoolean(advancement,true);
        completions.setTag(key,earned);
        markDirty();
        return fresh;
    }

    @Override public void readFromNBT(NBTTagCompound n){completions=n.getCompoundTag("completions");}
    @Override public NBTTagCompound writeToNBT(NBTTagCompound n){n.setTag("completions",completions);return n;}
}
