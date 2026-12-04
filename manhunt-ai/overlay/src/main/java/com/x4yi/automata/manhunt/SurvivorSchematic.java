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
    private BlockPos origin,lastApproach;
    private String file="",status="idle";
    private int cursor,placed,blocked,next,attemptCursor=-1,attempts;
    private boolean paused;
    private ItemStack need=ItemStack.EMPTY;
    SurvivorSchematic(SurvivorPlayer bot){this.bot=bot;}
    String status(){return status;}
    boolean active(){return origin!=null&&!paused;}
    BlockPos projectCell(){return active()&&cells.size()==1?origin:null;}
    void pause(boolean value){paused=value;}
    void clear(){origin=null;cells=List.of();file="";status="idle";need=ItemStack.EMPTY;}
    ItemStack need(){return active()?need.copy():ItemStack.EMPTY;}
    private static List<Cell> loadFile(String name)throws IOException{
        if(name.startsWith("@shape|"))return shape(name);
        if(!name.matches("[A-Za-z0-9_-]{1,64}\\.(schematic|schem)"))throw new IOException("Invalid schematic filename");
        File root=new File(net.minecraftforge.fml.common.Loader.instance().getConfigDir(),"manhunt-ai/schematics");
        File f=new File(root,name);
        if(!f.getCanonicalFile().getParentFile().equals(root.getCanonicalFile())||!f.isFile()||f.length()>1048576)throw new IOException("Schematic unavailable or too large");
        NBTTagCompound n;
        try(var in=new java.io.DataInputStream(new java.io.BufferedInputStream(new java.util.zip.GZIPInputStream(new java.io.FileInputStream(f))))){
            n=CompressedStreamTools.read(in,new net.minecraft.nbt.NBTSizeTracker(4L*1024*1024));
        }catch(RuntimeException e){throw new IOException("Invalid or oversized schematic NBT",e);}
        boolean sponge=name.endsWith(".schem");
        if(!sponge&&!"Alpha".equals(n.getString("Materials")))throw new IOException("Expected legacy MCEdit Alpha schematic");
        if(sponge&&n.getInteger("Version")!=1&&n.getInteger("Version")!=2)throw new IOException("Expected Sponge schematic version 1 or 2");
        int w=n.getInteger("Width"),h=n.getInteger("Height"),l=n.getInteger("Length");
        long size=(long)w*h*l;
        if(w<1||h<1||l<1||w>32||h>32||l>32||size>8192)throw new IOException("Schematic exceeds 32 blocks per axis or 8192 cells");
        if(sponge)return sponge(n,w,h,l,(int)size);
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
            result.add(cell(i,w,l,state));
        }
        if(result.isEmpty())throw new IOException("No supported blocks");
        return List.copyOf(result);
    }
    private static Cell cell(int i,int w,int l,IBlockState state)throws IOException{
        Block block=state.getBlock();Item item=Item.getItemFromBlock(block);
        boolean simple=state.isFullCube()||block instanceof net.minecraft.block.BlockStairs||block instanceof net.minecraft.block.BlockSlab
            ||block instanceof net.minecraft.block.BlockFence||block instanceof net.minecraft.block.BlockWall||block instanceof net.minecraft.block.BlockPane
            ||block instanceof net.minecraft.block.BlockTorch||block instanceof net.minecraft.block.BlockLadder||block instanceof net.minecraft.block.BlockCarpet
            ||block instanceof net.minecraft.block.BlockGlass;
        if(!simple||block.hasTileEntity(state)||!(item instanceof net.minecraft.item.ItemBlock itemBlock)||itemBlock.getBlock()!=block||block==Blocks.BEDROCK||block==Blocks.BARRIER)
            throw new IOException("Unsupported special or multi-block item "+block.getRegistryName());
        return new Cell(new BlockPos(i%w,i/(w*l),(i/w)%l),state,new ItemStack(item,1,block.damageDropped(state)));
    }
    private static List<Cell> sponge(NBTTagCompound n,int w,int h,int l,int size)throws IOException{
        var tag=n.getCompoundTag("Palette");var palette=new java.util.HashMap<Integer,IBlockState>();
        if(tag.getKeySet().isEmpty()||tag.getKeySet().size()>8192)throw new IOException("invalid palette");
        for(String key:tag.getKeySet()){
            int id=tag.getInteger(key);
            if(!tag.hasKey(key,3)||id<0||id>65535||palette.put(id,parseState(key))!=null)throw new IOException("invalid palette entry "+key);
        }
        int[] data=SurvivorSchematicPalette.decode(n.getByteArray("BlockData"),size);
        List<Cell> result=new ArrayList<>();
        for(int i=0;i<data.length;i++){
            IBlockState state=palette.get(data[i]);
            if(state==null)throw new IOException("unknown palette index "+data[i]);
            if(state.getBlock()!=Blocks.AIR)result.add(cell(i,w,l,state));
        }
        if(result.isEmpty())throw new IOException("No supported blocks");
        return List.copyOf(result);
    }
    private static IBlockState parseState(String serialized)throws IOException{
        if(serialized.length()>512)throw new IOException("oversized state");
        int bracket=serialized.indexOf('[');
        String id=bracket<0?serialized:serialized.substring(0,bracket);
        if(!id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")||bracket>=0&&!serialized.endsWith("]"))throw new IOException("invalid block state "+serialized);
        // Only unambiguous aliases for the pre-flattening registry. Never substitute
        // unknown modern blocks by arbitrary materials.
        String variant=null;
        if(id.startsWith("minecraft:")){
            String shortId=id.substring(10);
            for(String wood:new String[]{"oak","spruce","birch","jungle","acacia","dark_oak"})if(shortId.equals(wood+"_planks")){id="minecraft:planks";variant=wood;break;}
            if(shortId.equals("granite")||shortId.equals("diorite")||shortId.equals("andesite")||shortId.equals("polished_granite")||shortId.equals("polished_diorite")||shortId.equals("polished_andesite")){
                id="minecraft:stone";variant=shortId.startsWith("polished_")?shortId.substring(9)+"_smooth":shortId;
            }
            if(shortId.equals("bricks"))id="minecraft:brick_block";
            if(shortId.equals("stone_bricks"))id="minecraft:stonebrick";
        }
        Block block=net.minecraftforge.fml.common.registry.ForgeRegistries.BLOCKS.getValue(new net.minecraft.util.ResourceLocation(id));
        if(block==null||block==Blocks.AIR&&!id.equals("minecraft:air"))throw new IOException("unknown 1.12.2 block "+id);
        IBlockState state=block.getDefaultState();
        if(variant!=null)state=property(state,"variant",variant);
        if(bracket>=0){
            var names=new java.util.HashSet<String>();
            for(String pair:serialized.substring(bracket+1,serialized.length()-1).split(",")){
                String[] kv=pair.split("=",-1);
                if(kv.length!=2||!names.add(kv[0]))throw new IOException("invalid state property "+pair);
                state=property(state,kv[0],kv[1]);
            }
        }
        return state;
    }
    private static IBlockState property(IBlockState state,String key,String value)throws IOException{
        var prop=state.getBlock().getBlockState().getProperty(key);
        if(prop==null)throw new IOException("unknown 1.12.2 property "+key);
        return setProperty(state,prop,value);
    }
    private static <T extends Comparable<T>> IBlockState setProperty(IBlockState state,net.minecraft.block.properties.IProperty<T> prop,String value)throws IOException{
        var parsed=prop.parseValue(value);
        if(!parsed.isPresent())throw new IOException("unknown value "+value+" for "+prop.getName());
        return state.withProperty(prop,parsed.get());
    }
    private static List<Cell> shape(String encoded)throws IOException{
        String[] p=encoded.split("\\|",-1);
        if(p.length!=7)throw new IOException("Invalid generated schematic");
        try{
            var mode=SurvivorSchematicShape.Mode.valueOf(p[1]);
            Block block=net.minecraftforge.fml.common.registry.ForgeRegistries.BLOCKS.getValue(new net.minecraft.util.ResourceLocation(p[2]));
            if(block==null||block==Blocks.AIR)throw new IOException("Unknown shape block");
            int meta=Integer.parseInt(p[3]),w=Integer.parseInt(p[4]),h=Integer.parseInt(p[5]),l=Integer.parseInt(p[6]);
            if(meta<0||meta>15)throw new IOException("invalid metadata");
            IBlockState state=block.getStateFromMeta(meta);
            List<Cell> result=new ArrayList<>();
            for(var o:SurvivorSchematicShape.cells(mode,w,h,l))result.add(cell(o.x()+o.z()*w+o.y()*w*l,w,l,state));
            return List.copyOf(result);
        }catch(IllegalArgumentException e){throw new IOException("Invalid generated schematic",e);}
    }
    void startShape(String mode,String id,int meta,int w,int h,int l,BlockPos pos)throws IOException{
        start("@shape|"+mode.toUpperCase(java.util.Locale.ROOT)+"|"+id+"|"+meta+"|"+w+"|"+h+"|"+l,pos);
    }
    void start(String name,BlockPos pos)throws IOException{
        if(pos.distanceSq(bot.getPosition())>128*128||pos.getY()<1||pos.getY()>223||!bot.world.getWorldBorder().contains(pos))throw new IOException("Build origin out of range");
        List<Cell> loaded=loadFile(name);cells=loaded;file=name;origin=pos;lastApproach=null;cursor=placed=blocked=next=attempts=0;attemptCursor=-1;paused=false;need=ItemStack.EMPTY;status="queued "+cells.size();
    }
    private boolean carrying(ItemStack want){
        for(int i=0;i<36;i++){ItemStack stack=bot.inventory.getStackInSlot(i);if(!stack.isEmpty()&&stack.getItem()==want.getItem()&&stack.getMetadata()==want.getMetadata())return true;}
        return false;
    }
    BlockPos plan(int age){
        if(!active())return null;
        if(age<next)return lastApproach;
        lastApproach=null;
        next=age+10;need=ItemStack.EMPTY;
        if(bot.hasBuildRequest())return null;
        for(int checks=0;checks<32&&cursor<cells.size();checks++){
            Cell cell=cells.get(cursor);BlockPos p=origin.add(cell.offset());
            if(!bot.world.isBlockLoaded(p)){status="waiting for chunk "+p;return lastApproach=approach(p);}
            var actual=bot.world.getBlockState(p);
            if(actual.equals(cell.state())){placed++;cursor++;continue;}
            if(!bot.world.isAirBlock(p)||!SurvivorPermissions.allowed(bot,p,true)){blocked++;cursor++;continue;}
            if(!carrying(cell.supply())){lastApproach=null;need=cell.supply().copy();status="need "+need.getItem().getRegistryName()+" @"+need.getMetadata();return null;}
            if(bot.getDistanceSqToCenter(p)>16){status="approaching "+p;return lastApproach=approach(p);}
            boolean support=false;for(EnumFacing f:EnumFacing.values())if(bot.world.isBlockLoaded(p.offset(f))&&!bot.world.isAirBlock(p.offset(f))){support=true;break;}
            if(!support){blocked++;cursor++;continue;}
            if(attemptCursor!=cursor){attemptCursor=cursor;attempts=0;}
            if(attempts>=3){blocked++;cursor++;continue;}
            if(bot.requestSchematicBlock(p,cell.supply(),cell.state())){attempts++;status="placing "+(cursor+1)+"/"+cells.size();return null;}
            status="waiting for placement "+p;return lastApproach=approach(p);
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
