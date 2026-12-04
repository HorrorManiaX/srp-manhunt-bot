package com.x4yi.automata.manhunt;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemArmor;
/** Real workbench recipes only; prioritize protection and weapon readiness. */
final class SurvivorEquipment {
    private SurvivorEquipment(){}
    private static java.util.List<Item> gunRecipes;
    private static int cursor;
    private static boolean has(SurvivorPlayer bot,Item item){
        for(int i=0;i<36;i++)if(bot.inventory.getStackInSlot(i).getItem()==item&&!bot.inventory.getStackInSlot(i).isEmpty())return true;
        return false;
    }
    private static int count(SurvivorPlayer bot,Item item){
        int n=0;for(int i=0;i<36;i++){ItemStack stack=bot.inventory.getStackInSlot(i);if(!stack.isEmpty()&&stack.getItem()==item)n+=stack.getCount();}return n;
    }
    // Vanilla ranged fallback makes the season independent of rare firearm loot.
    static ItemStack rangedNeed(SurvivorPlayer bot){
        boolean dragonRequired=!bot.bosses().hasEgg()&&!bot.bosses().specimen();
        if(bot.getTotalArmorValue()<8||!dragonRequired&&SurvivorWeapons.loadedGun(bot)>=0)return ItemStack.EMPTY;
        if(!usableBow(bot)){
            if(count(bot,Items.STRING)<3)return new ItemStack(Items.STRING,3);
            if(count(bot,Items.STICK)<3)return new ItemStack(Items.STICK,3);
            return new ItemStack(Items.BOW);
        }
        if(count(bot,Items.ARROW)<(dragonRequired?48:16)){
            if(!has(bot,Items.FLINT))return new ItemStack(Items.FLINT);
            if(!has(bot,Items.FEATHER))return new ItemStack(Items.FEATHER);
            if(!has(bot,Items.STICK))return new ItemStack(Items.STICK);
            return new ItemStack(Items.ARROW);
        }
        return ItemStack.EMPTY;
    }
    static boolean usableBow(SurvivorPlayer bot){
        for(int i=0;i<36;i++){ItemStack stack=bot.inventory.getStackInSlot(i);if(!stack.isEmpty()&&stack.getItem()==Items.BOW&&stack.getMaxDamage()-stack.getItemDamage()>=12)return true;}
        return false;
    }
    static boolean dragonReady(SurvivorPlayer bot){return usableBow(bot)&&count(bot,Items.ARROW)>=48;}
    static boolean needsIron(SurvivorPlayer bot){
        for(var slot:new EntityEquipmentSlot[]{EntityEquipmentSlot.HEAD,EntityEquipmentSlot.CHEST,EntityEquipmentSlot.LEGS,EntityEquipmentSlot.FEET}){
            ItemStack worn=bot.getItemStackFromSlot(slot);
            if(worn.isEmpty()||worn.getItem() instanceof ItemArmor armor&&(armor.getArmorMaterial()==ItemArmor.ArmorMaterial.LEATHER||worn.getItemDamage()>worn.getMaxDamage()*.7))return true;
        }
        return bot.getHeldItemOffhand().isEmpty()||!has(bot,Items.IRON_SWORD)&&!has(bot,Items.DIAMOND_SWORD);
    }
    static boolean hasGun(SurvivorPlayer bot){for(int i=0;i<36;i++)if(SurvivorWeapons.isGun(bot.inventory.getStackInSlot(i)))return true;return false;}
    static ItemStack gunNeed(SurvivorPlayer bot,int rotation){
        if(hasGun(bot))return ItemStack.EMPTY;
        if(gunRecipes==null){
            gunRecipes=new java.util.ArrayList<>();
            for(var r:net.minecraftforge.fml.common.registry.ForgeRegistries.RECIPES.getValuesCollection()){
                ItemStack out=r.getRecipeOutput();if(SurvivorWeapons.isGun(out)&&!r.isDynamic()&&!gunRecipes.contains(out.getItem()))gunRecipes.add(out.getItem());
            }
            gunRecipes.sort(java.util.Comparator.comparing(i->i.getRegistryName().toString()));
        }
        return gunRecipes.isEmpty()?ItemStack.EMPTY:new ItemStack(gunRecipes.get(Math.floorMod(bot.getUniqueID().hashCode()+rotation,gunRecipes.size())),1,32767);
    }
    static boolean improve(SurvivorPlayer bot){
        if(!SurvivorCrafting.nearbyBench(bot))return false;
        if(bot.needsGate()&&!has(bot,Item.getItemFromBlock(net.minecraft.init.Blocks.OAK_FENCE_GATE))&&SurvivorCrafting.craftOutput(bot,Item.getItemFromBlock(net.minecraft.init.Blocks.OAK_FENCE_GATE),true))return true;
        if(bot.needsLadder()&&!has(bot,Item.getItemFromBlock(net.minecraft.init.Blocks.LADDER))&&SurvivorCrafting.craftOutput(bot,Item.getItemFromBlock(net.minecraft.init.Blocks.LADDER),true))return true;
        if(bot.getHeldItemOffhand().isEmpty()&&!has(bot,Items.SHIELD)&&SurvivorCrafting.craftOutput(bot,Items.SHIELD,true))return true;
        Item[] iron={Items.IRON_CHESTPLATE,Items.IRON_LEGGINGS,Items.IRON_HELMET,Items.IRON_BOOTS};
        Item[] leather={Items.LEATHER_CHESTPLATE,Items.LEATHER_LEGGINGS,Items.LEATHER_HELMET,Items.LEATHER_BOOTS};
        for(Item[] tier:new Item[][]{iron,leather})for(Item item:tier){
            ItemArmor armor=(ItemArmor)item;
            ItemStack worn=bot.getItemStackFromSlot(armor.armorType);
            if(has(bot,item)||(!worn.isEmpty()&&(!(worn.getItem() instanceof ItemArmor old)||old.damageReduceAmount>=armor.damageReduceAmount)&&worn.getItemDamage()<worn.getMaxDamage()*.85))continue;
            if(SurvivorCrafting.craftOutput(bot,item,true))return true;
        }
        if(!has(bot,Items.IRON_SWORD)&&!has(bot,Items.DIAMOND_SWORD)&&SurvivorCrafting.craftOutput(bot,Items.IRON_SWORD,true))return true;
        if(!has(bot,Items.BOW)&&SurvivorCrafting.craftOutput(bot,Items.BOW,true))return true;
        int arrows=0;for(int i=0;i<36;i++){ItemStack s=bot.inventory.getStackInSlot(i);if(s.getItem()==Items.ARROW)arrows+=s.getCount();}
        if(arrows<24&&SurvivorCrafting.craftOutput(bot,Items.ARROW,true))return true;
        if(SurvivorWeapons.craftAmmo(bot))return true;
        {
            if(gunRecipes==null){
                gunRecipes=new java.util.ArrayList<>();
                for(var r:net.minecraftforge.fml.common.registry.ForgeRegistries.RECIPES.getValuesCollection()){
                    ItemStack output=r.getRecipeOutput();
                    if(SurvivorWeapons.isGun(output)&&!r.isDynamic()&&!gunRecipes.contains(output.getItem()))gunRecipes.add(output.getItem());
                }
            }
            boolean hasGun=false;
            for(int i=0;i<36;i++)if(SurvivorWeapons.isGun(bot.inventory.getStackInSlot(i))){hasGun=true;break;}
            if(!hasGun&&!gunRecipes.isEmpty())for(int i=0;i<Math.min(3,gunRecipes.size());i++){
                Item item=gunRecipes.get(Math.floorMod(cursor++,gunRecipes.size()));
                int attempts=0;for(var id:SurvivorCrafting.recipesFor(item)){if(++attempts>8)break;if(SurvivorCrafting.craft(bot,id,true))return true;}
            }
        }
        return false;
    }
}
