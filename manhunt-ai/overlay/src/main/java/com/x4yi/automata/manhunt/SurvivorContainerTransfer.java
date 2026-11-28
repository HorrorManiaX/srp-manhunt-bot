package com.x4yi.automata.manhunt;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.inventory.IInventory;
import net.minecraft.world.World;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.items.*;
import java.util.function.Predicate;

/** Explicit container operations, capability-aware adaptation of Automata LogisticsService.
 * Only the clicked side of a machine is accessed. No arbitrary side fallback. */
final class SurvivorContainerTransfer {
    private SurvivorContainerTransfer(){}
    static IItemHandler handler(TileEntity tile,EnumFacing side){
        if(tile instanceof net.minecraft.tileentity.TileEntityChest chest){
            // Use the local half, not an adjacent chest with possibly different permissions.
            return new net.minecraftforge.items.wrapper.InvWrapper(chest);
        }
        if(tile.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY,side))return tile.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY,side);
        if(tile instanceof net.minecraft.inventory.ISidedInventory sided)return new net.minecraftforge.items.wrapper.SidedInvWrapper(sided,side);
        if(tile.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY,null))return tile.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY,null);
        if(tile instanceof IInventory inv)return new net.minecraftforge.items.wrapper.InvWrapper(inv);
        return null;
    }
    static boolean available(TileEntity tile){
        if(tile==null||tile.isInvalid())return false;
        if(tile instanceof net.minecraft.world.ILockableContainer locked&&locked.isLocked())return false;
        if(tile instanceof net.minecraft.tileentity.TileEntityLootContainer loot&&loot.writeToNBT(new net.minecraft.nbt.NBTTagCompound()).hasKey("LootTable",8))return false;
        return true;
    }
    static boolean usable(SurvivorPlayer bot,TileEntity tile){
        return available(tile)&&(!(tile instanceof IInventory inv)||inv.isUsableByPlayer(bot));
    }
    static int take(SurvivorPlayer bot,IItemHandler source,Predicate<ItemStack> match,int count){
        IItemHandler dest=new net.minecraftforge.items.wrapper.PlayerMainInvWrapper(bot.inventory);
        for(int i=0;i<Math.min(source.getSlots(),256);i++){
            ItemStack preview=source.extractItem(i,count,true);
            if(preview.isEmpty()||!match.test(preview))continue;
            int accepted=preview.getCount()-ItemHandlerHelper.insertItemStacked(dest,preview.copy(),true).getCount();
            if(accepted<=0)continue;
            ItemStack real=source.extractItem(i,accepted,false);
            if(real.isEmpty())continue;
            if(!match.test(real)){
                ItemStack rest=source.insertItem(i,real,false);
                if(!rest.isEmpty())bot.entityDropItem(rest,0);
                return 0;
            }
            ItemStack rest=ItemHandlerHelper.insertItemStacked(dest,real.copy(),false);
            int moved=real.getCount()-rest.getCount();
            if(!rest.isEmpty()){
                rest=source.insertItem(i,rest,false);
                if(!rest.isEmpty())bot.entityDropItem(rest,0);
            }
            return moved;
        }
        return 0;
    }
    static int store(SurvivorPlayer bot,IItemHandler dest,Predicate<ItemStack> match,int count){
        for(int i=0;i<36;i++){
            ItemStack src=bot.inventory.getStackInSlot(i);
            if(!match.test(src))continue;
            for(int j=0;j<Math.min(dest.getSlots(),256);j++){
                ItemStack offer=src.copy();offer.setCount(Math.min(count,src.getCount()));
                int accepted=offer.getCount()-dest.insertItem(j,offer.copy(),true).getCount();
                if(accepted<=0)continue;
                offer.setCount(accepted);
                ItemStack rest=dest.insertItem(j,offer.copy(),false);
                int moved=accepted-rest.getCount();
                if(moved>0){bot.inventory.decrStackSize(i,moved);return moved;}
            }
        }
        return 0;
    }
}
