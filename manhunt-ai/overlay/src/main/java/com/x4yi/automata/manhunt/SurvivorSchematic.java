package com.x4yi.automata.manhunt;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Server adaptation of Automatone MCEditSchematic and BuilderProcess.
 * LGPL-3.0-or-later. Original authors Baritone contributors.
 * Additive building only; air, existing structures and block entities are never overwritten.
 */
final class SurvivorSchematic {
    private record Cell(BlockPos offset,IBlockState state,ItemStack supply){}
    private final SurvivorPlayer bot;
    private List<Cell> cells=List.of();
    private BlockPos origin;
    private String file="",status="idle";
    private int cursor,placed,blocked,next;
    private boolean paused;
    private ItemStack need=ItemStack.EMPTY;
    SurvivorSchematic(SurvivorPlayer bot){this.bot=bot;}
    String status(){return status;}
    boolean active(){return origin!=null&&!paused;}
    void pause(boolean value){paused=value;}
    void clear(){origin=null;cells=List.of();file="";status="idle";need=ItemStack.EMPTY;}
    ItemStack need(){return active()?need.copy():ItemStack.EMPTY;}
    private static List<Cell> loadFile(String name)throws IOException{
        if(!name.matches("[A-Za-z0-9_-]{1,64}\\.schematic"))throw new IOException("Invalid schematic filename");
        File root=new File(net.minecraftforge.fml.common.Loader.instance().getConfigDir(),"manhunt-ai/schematics");
        File f=new File(root,name);
        if(!f.getCanonicalFile().getParentFile().equals(root.getCanonicalFile())||!f.isFile()||f.length()>1048576)throw new IOException("Schematic unavailable or too large");
        NBTTagCompound n=CompressedStreamTools.readCompressed(new java.io.FileInputStream(f));
        if(!"Alpha".equals(n.getString("Materials")))throw new IOException("Expected legacy MCEdit Alpha schematic");
        int w=n.getShort("Width"),h=n.getShort("Height"),l=n.getShort("Length");
        long size=(long)w*h*l;
        if(w<1||h<1||l<1||w>32||h>32||l>32||size>8192)throw new IOException("Schematic exceeds 32 blocks per axis or 8192 cells");
        byte[] ids=n.getByteArray("Blocks"),data=n.getByteArray("Data"),extra=n.getByteArray("AddBlocks");
        if(ids.length!=size||data.length!=size||(extra.length!=0&&extra.length!=(size+1)/2))throw new IOException("Malformed schematic arrays");
        List<Cell> result=new ArrayList<>();
        for(int i=0;i<size;i++){
            int id=ids[i]&255;
            if(extra.length>0)id|=((extra[i/2]>>(i%2*4))&15)<<8;
            if(id==0)continue;
            Block block=Block.getBlockById(id);
            if(block==null||block==Blocks.AIR)throw new IOException("Unknown block ID "+id);
            int meta=data[i]&15;IBlockState state=block.getStateFromMeta(meta);
            Item item=Item.getItemFromBlock(block);
            if(!state.isFullCube()||block.hasTileEntity(state)||!(item instanceof net.minecraft.item.ItemBlock)||block==Blocks.BEDROCK||block==Blocks.BARRIER)
                throw new IOException("Unsupported non-solid or special block "+block.getRegistryName());
            result.add(new Cell(new BlockPos(i%w,i/(w*l),(i/w)%l),state,new ItemStack(item,1,block.damageDropped(state))));
        }
        if(result.isEmpty())throw new IOException("No supported blocks");
        return List.copyOf(result);
    }
    void start(String name,BlockPos pos)throws IOException{
        if(pos.distanceSq(bot.getPosition())>128*128||pos.getY()<1||pos.getY()>223||!bot.world.getWorldBorder().contains(pos))throw new IOException("Build origin out of range");
        List<Cell> loaded=loadFile(name);cells=loaded;file=name;origin=pos;cursor=placed=blocked=next=0;paused=false;need=ItemStack.EMPTY;status="queued "+cells.size();
    }
    private boolean carrying(ItemStack want){
        for(int i=0;i<36;i++){ItemStack stack=bot.inventory.getStackInSlot(i);if(!stack.isEmpty()&&stack.getItem()==want.getItem()&&stack.getMetadata()==want.getMetadata())return true;}
        return false;
    }
    BlockPos plan(int age){
        if(!active()||age<next)return null;
        next=age+10;need=ItemStack.EMPTY;
        if(bot.hasBuildRequest())return null;
        for(int checks=0;checks<32&&cursor<cells.size();checks++){
            Cell cell=cells.get(cursor);BlockPos p=origin.add(cell.offset());
            if(!bot.world.isBlockLoaded(p)){status="waiting for chunk "+p;return approach(p);}
            var actual=bot.world.getBlockState(p);
            if(actual.equals(cell.state())){placed++;cursor++;continue;}
            if(!bot.world.isAirBlock(p)||!SurvivorPermissions.allowed(bot,p,true)){blocked++;cursor++;continue;}
            if(!carrying(cell.supply())){need=cell.supply().copy();status="need "+need.getItem().getRegistryName()+" @"+need.getMetadata();return null;}
            if(bot.getDistanceSqToCenter(p)>16){status="approaching "+p;return approach(p);}
            boolean support=false;for(EnumFacing f:EnumFacing.values())if(bot.world.isBlockLoaded(p.offset(f))&&!bot.world.isAirBlock(p.offset(f))){support=true;break;}
            if(!support){blocked++;cursor++;continue;}
            if(bot.requestSchematicBlock(p,cell.supply())){status="placing "+(cursor+1)+"/"+cells.size();return null;}
            status="waiting for placement "+p;return approach(p);
        }
        if(cursor>=cells.size()){status="finished correct="+placed+" blocked="+blocked;origin=null;need=ItemStack.EMPTY;}
        return null;
    }
    private BlockPos approach(BlockPos p){
        BlockPos best=null;double score=Double.POSITIVE_INFINITY;
        for(EnumFacing f:EnumFacing.HORIZONTALS)for(int r=1;r<=3;r++)for(int dy=-3;dy<=1;dy++){
            BlockPos q=p.offset(f,r).up(dy);if(!SurvivorTerrain.stand(bot.world,q))continue;
            double d=bot.getDistanceSqToCenter(q);if(d<score){best=q;score=d;}
        }
        return best;
    }
    void save(NBTTagCompound n){
        if(origin==null)return;
        n.setString("schematicFile",file);n.setLong("schematicOrigin",origin.toLong());n.setInteger("schematicDim",bot.world.provider.getDimension());n.setInteger("schematicCursor",cursor);n.setInteger("schematicPlaced",placed);n.setInteger("schematicBlocked",blocked);n.setBoolean("schematicPaused",paused);
    }
    void load(NBTTagCompound n){
        if(!n.hasKey("schematicFile")||n.getInteger("schematicDim")!=bot.world.provider.getDimension())return;
        try{file=n.getString("schematicFile");cells=loadFile(file);origin=BlockPos.fromLong(n.getLong("schematicOrigin"));cursor=Math.min(cells.size(),Math.max(0,n.getInteger("schematicCursor")));placed=n.getInteger("schematicPlaced");blocked=n.getInteger("schematicBlocked");paused=n.getBoolean("schematicPaused");status="restored";}
        catch(IOException|RuntimeException e){clear();status="restore failed: "+e.getMessage();}
    }
}
