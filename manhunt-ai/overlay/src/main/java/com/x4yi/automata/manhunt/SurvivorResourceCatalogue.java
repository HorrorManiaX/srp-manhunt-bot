package com.x4yi.automata.manhunt;

import java.util.*;
import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

/** Resource catalogue adapted from AltoClef TaskCatalogue (MIT).
 * Vanilla 1.12.2 sources and registry-backed crafting/smelting; modern-only resources are excluded.
 * Sources describe physical blocks, never invented loot.
 */
final class SurvivorResourceCatalogue {
    record Source(Block block,int meta,int tier,int dimension){}
    static final int ANY=Integer.MIN_VALUE;
    private static final Map<Item,List<Source>> SOURCES=new HashMap<>();
    static {
        register(Items.COAL,Blocks.COAL_ORE,-1,1,0);
        register(Items.DIAMOND,Blocks.DIAMOND_ORE,-1,3,0);
        register(Items.EMERALD,Blocks.EMERALD_ORE,-1,3,0);
        register(Items.REDSTONE,Blocks.REDSTONE_ORE,-1,3,0);
        register(Items.DYE,Blocks.LAPIS_ORE,-1,2,0);
        register(Items.FLINT,Blocks.GRAVEL,-1,0,ANY);
        register(Items.CLAY_BALL,Blocks.CLAY,-1,0,0);
        register(Items.GLOWSTONE_DUST,Blocks.GLOWSTONE,-1,0,-1);
        register(Items.QUARTZ,Blocks.QUARTZ_ORE,-1,1,-1);
        block(Blocks.DIRT,Blocks.DIRT,0,ANY);
        block(Blocks.DIRT,Blocks.GRASS,0,0);
        block(Blocks.COBBLESTONE,Blocks.STONE,1,0);
        block(Blocks.COBBLESTONE,Blocks.COBBLESTONE,1,ANY);
        block(Blocks.SAND,Blocks.SAND,0,0);
        block(Blocks.GRAVEL,Blocks.GRAVEL,0,ANY);
        block(Blocks.IRON_ORE,Blocks.IRON_ORE,2,0);
        block(Blocks.GOLD_ORE,Blocks.GOLD_ORE,3,0);
        block(Blocks.OBSIDIAN,Blocks.OBSIDIAN,4,ANY);
        block(Blocks.NETHERRACK,Blocks.NETHERRACK,1,-1);
        block(Blocks.SOUL_SAND,Blocks.SOUL_SAND,0,-1);
        block(Blocks.END_STONE,Blocks.END_STONE,1,1);
        block(Blocks.HAY_BLOCK,Blocks.HAY_BLOCK,0,0);
        block(Blocks.CACTUS,Blocks.CACTUS,0,0);
        block(Blocks.SANDSTONE,Blocks.SANDSTONE,1,0);
        block(Blocks.RED_SANDSTONE,Blocks.RED_SANDSTONE,1,0);
        block(Blocks.HARDENED_CLAY,Blocks.HARDENED_CLAY,1,0);
        block(Blocks.STAINED_HARDENED_CLAY,Blocks.STAINED_HARDENED_CLAY,1,0);
        block(Blocks.NETHER_BRICK,Blocks.NETHER_BRICK,1,-1);
        block(Blocks.MAGMA,Blocks.MAGMA,1,-1);
        block(Blocks.PUMPKIN,Blocks.PUMPKIN,0,0);
        register(Items.MELON,Blocks.MELON_BLOCK,-1,0,0);
        block(Blocks.BROWN_MUSHROOM,Blocks.BROWN_MUSHROOM,0,ANY);
        block(Blocks.RED_MUSHROOM,Blocks.RED_MUSHROOM,0,ANY);
        block(Blocks.LOG,Blocks.LOG,0,0);
        block(Blocks.LOG2,Blocks.LOG2,0,0);
        block(Blocks.PLANKS,Blocks.PLANKS,0,0);
    }
    private static void block(Block item,Block source,int tier,int dim){register(Item.getItemFromBlock(item),source,-1,tier,dim);}
    private static void register(Item item,Block b,int meta,int tier,int dim){SOURCES.computeIfAbsent(item,k->new ArrayList<>()).add(new Source(b,meta,tier,dim));}
    static boolean modOre(ItemStack stack){
        if(stack.isEmpty()||!(stack.getItem() instanceof net.minecraft.item.ItemBlock item))return false;
        Block block=item.getBlock();
        if(block.getRegistryName()==null||"minecraft".equals(block.getRegistryName().getNamespace()))return false;
        if(stack.getMetadata()!=32767)return com.x4yi.automata.ai.jobs.ModdedOreCatalog.isKnownModdedOreId(block.getRegistryName().toString(),stack.getMetadata());
        for(int m=0;m<16;m++)if(com.x4yi.automata.ai.jobs.ModdedOreCatalog.isKnownModdedOreId(block.getRegistryName().toString(),m))return true;
        return false;
    }
    static List<Source> sources(ItemStack need,int dim){
        if(need.isEmpty())return List.of();
        if(need.getItem()==Items.DYE&&need.getMetadata()!=4&&need.getMetadata()!=32767)return List.of();
        if(need.getItem()==Item.getItemFromBlock(Blocks.STONE)&&need.getMetadata()>=1&&need.getMetadata()<=6)return dim==0?List.of(new Source(Blocks.STONE,need.getMetadata(),1,0)):List.of();
        if(modOre(need)){
            Block block=((net.minecraft.item.ItemBlock)need.getItem()).getBlock();
            List<Source> list=new ArrayList<>();
            for(int m=0;m<16;m++){
                if(!com.x4yi.automata.ai.jobs.ModdedOreCatalog.isKnownModdedOreId(block.getRegistryName().toString(),m))continue;
                try{
                    var state=block.getStateFromMeta(m);int dropped=block.damageDropped(state);
                    if(state.getBlock().hasTileEntity(state)||need.getMetadata()!=32767&&dropped!=need.getMetadata())continue;
                    Source source=new Source(block,dropped,Math.max(1,Math.min(4,block.getHarvestLevel(state)+1)),ANY);
                    if(!list.contains(source))list.add(source);
                }catch(RuntimeException ignored){}
            }
            return List.copyOf(list);
        }
        return SOURCES.getOrDefault(need.getItem(),List.of()).stream().filter(s->s.dimension()==ANY||s.dimension()==dim).map(s->{
            if(need.getMetadata()==32767||s.meta()>=0)return s;
            // For blocks that drop themselves, preserve subtype instead of mining arbitrary variants.
            if(Item.getItemFromBlock(s.block())==need.getItem())return new Source(s.block(),need.getMetadata(),s.tier(),s.dimension());
            return s;
        }).toList();
    }
}
