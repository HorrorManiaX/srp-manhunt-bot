package com.x4yi.automata.manhunt;
import java.util.List;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemStack;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.text.TextComponentString;

/** Local, voluntary exchange between opted-in autonomous agents. No human inventory access. */
final class SurvivorSquad {
    private SurvivorSquad(){}
    static boolean sameTeam(SurvivorPlayer a,SurvivorPlayer b){
        return a!=b&&a.isEntityAlive()&&b.isEntityAlive()&&a.world==b.world
            &&a.homePosition().distanceSq(b.homePosition())<=64&&a.getDistanceSq(b)<=9
            &&a.autonomousEnabled()&&b.autonomousEnabled()&&a.calmForSupply()&&b.calmForSupply()
            &&a.canEntityBeSeen(b);
    }
    private static SurvivorSupplyPolicy.Resource category(ItemStack s){
        if(s.isEmpty())return null;
        Item item=s.getItem();
        if(item==Items.BREAD||item==Items.COOKED_BEEF||item==Items.COOKED_PORKCHOP||item==Items.COOKED_CHICKEN||item==Items.COOKED_MUTTON||item==Items.COOKED_RABBIT||item==Items.BAKED_POTATO)return SurvivorSupplyPolicy.Resource.FOOD;
        if(item==Item.getItemFromBlock(Blocks.PLANKS))return SurvivorSupplyPolicy.Resource.PLANKS;
        if(item==Item.getItemFromBlock(Blocks.COBBLESTONE))return SurvivorSupplyPolicy.Resource.COBBLESTONE;
        if(item==Items.COAL)return SurvivorSupplyPolicy.Resource.COAL;
        if(item==Items.IRON_INGOT)return SurvivorSupplyPolicy.Resource.IRON;
        return null;
    }
    private static int count(SurvivorPlayer p,SurvivorSupplyPolicy.Resource r){
        int n=0;
        for(int i=0;i<36;i++){ItemStack s=p.inventory.getStackInSlot(i);if(category(s)==r)n+=s.getCount();}
        return n;
    }
    static int available(SurvivorPlayer from,SurvivorPlayer to,SurvivorSupplyPolicy.Resource r){
        return SurvivorSupplyPolicy.transfer(r,from.role(),to.role(),count(from,r),count(to,r));
    }
    static int deliver(SurvivorPlayer from,SurvivorPlayer to,SurvivorSupplyPolicy.Resource r){
        if(from.world!=to.world||from.getDistanceSq(to)>9||!from.canEntityBeSeen(to)||!from.calmForSupply()||!to.isEntityAlive())return 0;
        int amount=available(from,to,r);
        for(int i=0;i<36&&amount>0;i++){
            if(i==from.inventory.currentItem)continue;
            ItemStack s=from.inventory.getStackInSlot(i);if(category(s)!=r)continue;
            int n=Math.min(amount,s.getCount());ItemStack copy=s.copy();copy.setCount(n);
            to.inventory.addItemStackToInventory(copy);int moved=n-copy.getCount();
            if(moved>0){s.shrink(moved);from.inventory.markDirty();to.inventory.markDirty();return moved;}
        }
        return 0;
    }
    private static double weaponScore(ItemStack s){
        if(s.isEmpty()||s.getItem().getRegistryName()==null)return -1;
        String ns=s.getItem().getRegistryName().getNamespace();
        if(!java.util.Set.of("minecraft","tetra","thermalfoundation").contains(ns))return -1;
        if(!(s.getItem() instanceof net.minecraft.item.ItemSword||s.getItem() instanceof net.minecraft.item.ItemAxe||s.getItem()==Items.BOW||"tetra".equals(ns)))return -1;
        return com.x4yi.automata.ai.SquadSupplyService.scoreWeapon(s);
    }
    private static int arrows(SurvivorPlayer p){int n=0;for(int i=0;i<36;i++){ItemStack s=p.inventory.getStackInSlot(i);if(s.getItem()==Items.ARROW)n+=s.getCount();}return n;}
    private static boolean hasBow(SurvivorPlayer p){for(int i=0;i<36;i++)if(p.inventory.getStackInSlot(i).getItem()==Items.BOW)return true;return false;}
    private static boolean transfer(SurvivorPlayer from,SurvivorPlayer to,int slot,int count){
        if(slot==from.inventory.currentItem||count<=0)return false;
        ItemStack s=from.inventory.getStackInSlot(slot);
        if(s.isEmpty()||from.orders().protectsCargo(s))return false;
        int n=Math.min(count,s.getCount());ItemStack copy=s.copy();copy.setCount(n);
        to.inventory.addItemStackToInventory(copy);int moved=n-copy.getCount();if(moved<=0)return false;
        String name=s.getDisplayName();s.shrink(moved);from.inventory.markDirty();to.inventory.markDirty();
        announce(from,SurvivorPersonality.share(from.personality(),moved,name,to.getName()));
        announce(to,SurvivorPersonality.acknowledge(to.personality(),from.getName()));return true;
    }
    private static boolean shareCombat(SurvivorPlayer from,SurvivorPlayer to){
        int give=Math.min(8,Math.min(Math.max(0,8-arrows(to)),com.x4yi.automata.ai.SquadSupplyService.computeAmmoShareAmount(arrows(from))));
        if(give>0&&hasBow(to))for(int i=0;i<36;i++)if(from.inventory.getStackInSlot(i).getItem()==Items.ARROW&&transfer(from,to,i,give))return true;
        int best=-1,spare=-1;double top=-1,second=-1,recipient=-1;
        for(int i=0;i<36;i++){
            double score=weaponScore(from.inventory.getStackInSlot(i));
            if(score>top){spare=best;second=top;best=i;top=score;}
            else if(score>second){spare=i;second=score;}
            recipient=Math.max(recipient,weaponScore(to.inventory.getStackInSlot(i)));
        }
        return spare>=0&&second>Math.max(0,recipient*1.25)&&transfer(from,to,spare,1);
    }
    static void coordinate(List<SurvivorPlayer> bots,int offset){
        if(bots.size()<2)return;
        long deadline=System.nanoTime()+1_000_000L;
        // Rotate the starting worker; at most one transfer per 100 server ticks.
        for(int j=0;j<bots.size();j++){
            SurvivorPlayer to=bots.get(Math.floorMod(offset+j,bots.size()));
            for(SurvivorPlayer from:bots){
                if(System.nanoTime()>=deadline)return;
                if(!sameTeam(from,to)||from.orders().active()||to.orders().active())continue;
                if(shareCombat(from,to))return;
                for(var r:SurvivorSupplyPolicy.Resource.values()){
                    int amount=SurvivorSupplyPolicy.transfer(r,from.role(),to.role(),count(from,r),count(to,r));
                    if(amount<=0)continue;
                    for(int i=0;i<36;i++){
                        if(i==from.inventory.currentItem)continue;
                        ItemStack s=from.inventory.getStackInSlot(i);
                        if(category(s)!=r)continue;
                        int n=Math.min(amount,s.getCount());
                        ItemStack copy=s.copy();copy.setCount(n);
                        to.inventory.addItemStackToInventory(copy);
                        int moved=n-copy.getCount();
                        if(moved<=0)continue;
                        String name=s.getDisplayName();
                        s.shrink(moved);from.inventory.markDirty();to.inventory.markDirty();
                        String msg=SurvivorPersonality.share(from.personality(),moved,name,to.getName());
                        announce(from,msg);
                        announce(to,SurvivorPersonality.acknowledge(to.personality(),from.getName()));
                        return;
                    }
                }
            }
        }
    }
    private static void announce(SurvivorPlayer bot,String text){
        SurvivorService.INSTANCE.localSpeech(bot,16,text);
    }
}
