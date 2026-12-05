package com.x4yi.automata.manhunt;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.DamageSource;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;

/** Use the same native death component as EntityPlayerMP.onDeath for humans and AI. */
final class SurvivorDeathMessages {
    private SurvivorDeathMessages(){}

    static String format(EntityLivingBase victim,DamageSource source){
        // CombatTracker preserves kill attribution, fall context and named weapons.
        ITextComponent message=null;
        try{
            message=victim.getCombatTracker().getDeathMessage();
            // The late tick fallback may run after vanilla cleared the combat history.
            if(source!=null && (message==null || (message instanceof TextComponentTranslation
                && "death.attack.generic".equals(((TextComponentTranslation)message).getKey())))){
                ITextComponent direct=source.getDeathMessage(victim);
                if(direct!=null)message=direct;
            }
        }catch(RuntimeException ignored){
            // A modded damage source must not prevent death processing.
            if(source!=null){
                try{message=source.getDeathMessage(victim);}catch(RuntimeException ignoredSource){}
            }
        }
        if(message!=null){
            try{
                String text=message.getUnformattedText();
                if(text!=null&&!text.trim().isEmpty()&&!text.startsWith("death.attack.")&&!text.startsWith("death.fell."))return text;
            }catch(RuntimeException ignored){}
        }
        // Only used when a mod cannot supply a valid native message.
        return new TextComponentTranslation("death.attack.generic",victim.getDisplayName()).getUnformattedText();
    }
}
