package com.x4yi.automata.manhunt;
import net.minecraft.init.Blocks;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import com.x4yi.automata.movement.CellClassifier;
import java.util.LinkedHashMap;
import java.util.Map;

/** Vanilla-style paired portal generation, limited to loaded permitted empty sites.
 * This is world portal generation, not free source-frame crafting or a command teleport.
 * Never clears existing blocks or overwrites a protected structure.
 */
final class SurvivorExitPortal {
    private final SurvivorPlayer bot;
    private int cursor;
    SurvivorExitPortal(SurvivorPlayer bot){this.bot=bot;}
    void reset(){cursor=0;}
    private boolean allowed(WorldServer w,BlockPos p){return SurvivorPermissions.allowedIn(bot,w,p,true);}
    private boolean air(WorldServer w,BlockPos p){return w.isBlockLoaded(p)&&w.isAirBlock(p);}
    private boolean permittedEmpty(WorldServer w,BlockPos p){return air(w,p)&&allowed(w,p);}
    private boolean apply(WorldServer world,Map<BlockPos,IBlockState> plan,BlockPos ignite){
        Map<BlockPos,IBlockState> old=new LinkedHashMap<>();
        for(var e:plan.entrySet()){if(!permittedEmpty(world,e.getKey()))return false;old.put(e.getKey(),world.getBlockState(e.getKey()));}
        try{
            for(var e:plan.entrySet())if(!world.setBlockState(e.getKey(),e.getValue(),2))throw new IllegalStateException("portal placement rejected");
            if(ignite!=null){for(var o:SurvivorPortalPolicy.interior()){BlockPos q=ignite.add(o.x(),o.y(),o.z());if(!permittedEmpty(world,q))throw new IllegalStateException("portal interior obstructed");old.put(q,world.getBlockState(q));}
                if(!Blocks.PORTAL.trySpawnPortal(world,ignite))throw new IllegalStateException("portal frame rejected");}
            return true;
        }catch(RuntimeException|LinkageError ex){
            for(var e:old.entrySet())world.setBlockState(e.getKey(),e.getValue(),2);
            return false;
        }
    }
    BlockPos endPlatform(WorldServer w,BlockPos center){
        if(center==null)return null;
        // Minecraft's fixed End entrance: build only an empty, permitted platform.
        BlockPos p=center;
        if(!SurvivorChunkLoader.loadOne(w,p.getX()>>4,p.getZ()>>4,SurvivorChunkLoader.portalGeneration()))return null;
        Map<BlockPos,IBlockState> plan=new LinkedHashMap<>();
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
            BlockPos floor=p.add(x,-1,z);
            if(!w.isBlockLoaded(floor)){SurvivorChunkLoader.loadOne(w,floor.getX()>>4,floor.getZ()>>4,SurvivorChunkLoader.portalGeneration());return null;}
            for(int y=0;y<3;y++)if(!air(w,p.add(x,y,z)))return null;
            if(w.getBlockState(floor).getBlock()==Blocks.OBSIDIAN)continue;
            if(!permittedEmpty(w,floor))return null;
            plan.put(floor,Blocks.OBSIDIAN.getDefaultState());
        }
        if(!plan.isEmpty()&&(!SurvivorChunkLoader.portalGeneration()||!apply(w,plan,null)))return null;
        return SurvivorTerrain.stand(w,p)?p:null;
    }
    BlockPos findOrCreate(WorldServer w,BlockPos center){
        if(center==null)return null;
        int maxY=Math.min(250,w.getActualHeight()-5),baseY=Math.max(5,Math.min(maxY,center.getY()));
        final int columns=17*17,levels=81,total=columns*levels;
        long stop=System.nanoTime()+600_000L;
        for(int i=0;i<100&&System.nanoTime()<stop;i++){
            int k=Math.floorMod(cursor++,total),col=k%columns,vertical=k/columns;
            int dy=vertical==0?0:(vertical+1)/2*(vertical%2==1?1:-1);
            BlockPos p=new BlockPos(center.getX()+col%17-8,Math.max(4,Math.min(maxY,baseY+dy)),center.getZ()+col/17-8);
            if(!w.isBlockLoaded(p)){
                SurvivorChunkLoader.loadOne(w,p.getX()>>4,p.getZ()>>4,SurvivorChunkLoader.portalGeneration());
                continue;
            }
            if(w.getBlockState(p).getBlock()==Blocks.PORTAL){
                for(EnumFacing f:EnumFacing.HORIZONTALS){BlockPos q=p.offset(f);if(SurvivorTerrain.stand(w,q)&&w.getBlockState(q).getBlock()!=Blocks.PORTAL)return q;}
            }
            if(!SurvivorChunkLoader.portalGeneration()||!air(w,p)||!CellClassifier.isSolidSupport(w,p.down()))continue;
            // The floor row must rest on solid terrain, with two open approach positions.
            BlockPos origin=p.up();BlockPos exit=p.east();
            if(!SurvivorTerrain.stand(w,exit)||!SurvivorTerrain.stand(w,exit.south()))continue;
            Map<BlockPos,IBlockState> plan=new LinkedHashMap<>();boolean ok=true;
            for(var o:SurvivorPortalPolicy.frame()){
                BlockPos q=origin.add(o.x(),o.y(),o.z());
                if(!permittedEmpty(w,q)||o.y()==-1&&!CellClassifier.isSolidSupport(w,q.down())){ok=false;break;}
                plan.put(q,Blocks.OBSIDIAN.getDefaultState());
            }
            if(!ok)continue;
            for(var o:SurvivorPortalPolicy.interior()){
                BlockPos q=origin.add(o.x(),o.y(),o.z());if(!permittedEmpty(w,q)){ok=false;break;}
                // Snapshot the portal cells too so a failed ignition can be rolled back.
            }
            if(ok&&apply(w,plan,origin)&&SurvivorTerrain.stand(w,exit))return exit;
        }
        return null;
    }
}
