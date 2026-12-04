package com.x4yi.automata.manhunt;
import net.minecraft.world.World;
import net.minecraft.util.math.BlockPos;
import net.minecraft.init.Blocks;
/** Terrain hints from VanillaVistas_SRPManhunt OTG CityGrid: roads are concrete,
 * parks use grass and dirt; live geometry and protections remain authoritative.
 * No baked coordinates, no chunk generation, no assumptions about intact buildings. */
final class SurvivorCityTerrain {
    private static final boolean PRESET=java.nio.file.Files.isDirectory(java.nio.file.Paths.get("mods","OpenTerrainGenerator","worlds","VanillaVistas_SRPManhunt"));
    static boolean active(World world){
        return world.provider.getDimension()==0&&(PRESET||world.getWorldInfo().getWorldName().toLowerCase(java.util.Locale.ROOT).contains("vanillavistas_srpmanhunt"));
    }
    static double preference(World world,BlockPos p){
        if(!active(world)||!world.isBlockLoaded(p)||!world.isBlockLoaded(p.down()))return 0;
        var floor=world.getBlockState(p.down()).getBlock();
        boolean park=floor==Blocks.GRASS||floor==Blocks.DIRT;
        boolean road=floor==Blocks.CONCRETE;
        // Only a soft hint: a covered subway can still be a valid route.
        double score=park?-12:road?-6:0;
        if(world.canSeeSky(p))score-=8;
        return score;
    }
}
