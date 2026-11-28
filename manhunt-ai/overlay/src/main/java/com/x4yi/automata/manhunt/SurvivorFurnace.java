package com.x4yi.automata.manhunt;

import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumHand;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.FurnaceRecipes;
import net.minecraft.tileentity.TileEntityFurnace;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import com.x4yi.automata.movement.CellClassifier;

/** Vanilla furnace production using a station built and durably marked by this agent.
 *  Never accelerates furnace ticks or fabricates output. */
final class SurvivorFurnace {
    private final SurvivorPlayer bot;
    private BlockPos station, destination;
    private TileEntityFurnace owned;
    private Item goal;
    private ItemStack requestedInput=ItemStack.EMPTY, requestedOutput=ItemStack.EMPTY;
    private ItemStack expected=ItemStack.EMPTY;
    private boolean running,ownFuel;
    private ItemStack inserted=ItemStack.EMPTY;
    private static final String OWNER="ManhuntFurnaceOwner";
    private String owner(){return bot.getUniqueID().toString();}
    void save(NBTTagCompound n){
        if(station==null)return;
        n.setLong("furnacePos",station.toLong());n.setInteger("furnaceDim",bot.world.provider.getDimension());
        n.setBoolean("furnaceRunning",running);n.setBoolean("furnaceOwnFuel",ownFuel);
        if(goal!=null)n.setString("furnaceGoal",goal.getRegistryName().toString());
        if(!requestedInput.isEmpty())n.setTag("furnaceRequestedInput",requestedInput.writeToNBT(new NBTTagCompound()));
        if(!requestedOutput.isEmpty())n.setTag("furnaceRequestedOutput",requestedOutput.writeToNBT(new NBTTagCompound()));
        if(!expected.isEmpty())n.setTag("furnaceExpected",expected.writeToNBT(new NBTTagCompound()));
        if(!inserted.isEmpty())n.setTag("furnaceInput",inserted.writeToNBT(new NBTTagCompound()));
    }
    void load(NBTTagCompound n){
        if(!n.hasKey("furnacePos")||n.getInteger("furnaceDim")!=bot.world.provider.getDimension())return;
        station=BlockPos.fromLong(n.getLong("furnacePos"));owned=null;expires=0;nextCheck=0;
        if(n.hasKey("furnaceGoal",8))goal=ForgeRegistries.ITEMS.getValue(new ResourceLocation(n.getString("furnaceGoal")));
        if(goal==Items.AIR)goal=null;
        requestedInput=new ItemStack(n.getCompoundTag("furnaceRequestedInput"));requestedOutput=new ItemStack(n.getCompoundTag("furnaceRequestedOutput"));
        if(goal!=null&&requestedInput.isEmpty())requestedInput=new ItemStack(goal,1,32767);
        expected=new ItemStack(n.getCompoundTag("furnaceExpected"));inserted=new ItemStack(n.getCompoundTag("furnaceInput"));
        running=n.getBoolean("furnaceRunning")&&!expected.isEmpty()&&!inserted.isEmpty();ownFuel=n.getBoolean("furnaceOwnFuel");
        if(running||goal!=null)status="restored production";
    }
    private int expires;
    private int nextCheck;
    private String status="idle";
    SurvivorFurnace(SurvivorPlayer bot){this.bot=bot;}
    String status(){return status;}
    boolean active(){return goal!=null||running;}
    BlockPos destination(){return destination;}
    boolean request(ResourceLocation id){
        Item item=ForgeRegistries.ITEMS.getValue(id);
        if(item==null||item==Items.AIR)return false;
        return request(new ItemStack(item,1,32767),ItemStack.EMPTY);
    }
    private static boolean matches(ItemStack actual,ItemStack wanted){
        return !actual.isEmpty()&&!wanted.isEmpty()&&actual.getItem()==wanted.getItem()&&SurvivorSmeltPolicy.metadata(wanted.getMetadata(),actual.getMetadata());
    }
    static boolean suitable(ItemStack actual,ItemStack input,ItemStack output){
        if(!matches(actual,input))return false;
        ItemStack result=FurnaceRecipes.instance().getSmeltingResult(actual);
        return !result.isEmpty()&&(output.isEmpty()||matches(result,output));
    }
    boolean request(ItemStack input,ItemStack output){
        if(input.isEmpty()||active())return false;
        boolean valid=false;
        for(int i=0;i<36;i++){
            if(suitable(bot.inventory.getStackInSlot(i),input,output)){valid=true;break;}
        }
        if(!valid)return false;
        if(!validStation()){boolean carried=false;for(int i=0;i<36;i++)if(bot.inventory.getStackInSlot(i).getItem()==Item.getItemFromBlock(Blocks.FURNACE)){carried=true;break;}if(!carried)return false;}
        goal=input.getItem();requestedInput=input.copy();requestedInput.setCount(1);requestedOutput=output.copy();expires=0;status="queued";return true;
    }
    void placed(BlockPos pos){
        if(validStation())return;
        if(!bot.world.isBlockLoaded(pos))return;
        if(bot.world.getBlockState(pos).getBlock()==Blocks.FURNACE&&bot.world.getTileEntity(pos) instanceof TileEntityFurnace furnace){
            if(furnace.getTileData().hasKey(OWNER)&&!owner().equals(furnace.getTileData().getString(OWNER)))return;
            furnace.getTileData().setString(OWNER,owner());furnace.markDirty();
            station=pos.toImmutable();owned=furnace;ownFuel=false;
        }
    }
    boolean validStation(){
        if(station==null||station.distanceSq(bot.getPosition())>=40*40||!bot.world.isBlockLoaded(station)||!SurvivorPermissions.interact(bot,station))return false;
        if(!(bot.world.getTileEntity(station) instanceof TileEntityFurnace tile)||tile.isInvalid()||!owner().equals(tile.getTileData().getString(OWNER)))return false;
        owned=tile;return true;
    }
    static boolean usableFuel(ItemStack s){
        if(s.isEmpty())return false;
        Item item=s.getItem();
        return (item==Items.COAL||item==Item.getItemFromBlock(Blocks.LOG)||item==Item.getItemFromBlock(Blocks.LOG2)||item==Item.getItemFromBlock(Blocks.PLANKS))&&TileEntityFurnace.getItemBurnTime(s)>=200;
    }
    private boolean emptyStation(){ItemStack fuel=owned.getStackInSlot(1);return owned.getStackInSlot(0).isEmpty()&&owned.getStackInSlot(2).isEmpty()&&(fuel.isEmpty()||(ownFuel&&usableFuel(fuel)&&fuel.getCount()==1));}
    private void stop(String reason){goal=null;requestedInput=ItemStack.EMPTY;requestedOutput=ItemStack.EMPTY;running=false;expected=ItemStack.EMPTY;inserted=ItemStack.EMPTY;destination=null;status=reason;}
    private BlockPos adjacent(BlockPos p){
        BlockPos best=null;double d=Double.MAX_VALUE;
        for(EnumFacing face:EnumFacing.HORIZONTALS){
            BlockPos q=p.offset(face);
            if(!bot.world.isBlockLoaded(q)||!bot.world.isBlockLoaded(q.up())||!bot.world.isBlockLoaded(q.down())
                ||!CellClassifier.isPassable(bot.world,q)||!CellClassifier.isPassable(bot.world,q.up())||!CellClassifier.isSolidSupport(bot.world,q.down()))continue;
            double v=bot.getDistanceSqToCenter(q);if(v<d){d=v;best=q;}
        }
        return best;
    }
    boolean queueStation(){
        if(validStation())return true;
        Item item=Item.getItemFromBlock(Blocks.FURNACE);
        boolean found=false;
        for(int i=0;i<36;i++)if(bot.inventory.getStackInSlot(i).getItem()==item&&!bot.inventory.getStackInSlot(i).isEmpty()){found=true;break;}
        if(!found)return false;
        for(EnumFacing face:EnumFacing.HORIZONTALS){
            BlockPos pos=bot.getPosition().offset(face,2);
            if(!bot.world.isBlockLoaded(pos)||!bot.world.isBlockLoaded(pos.down())||!bot.world.isAirBlock(pos)||!CellClassifier.isSolidSupport(bot.world,pos.down()))continue;
            if(bot.requestFieldFurnace(pos))return true;
        }
        return false;
    }
    void tick(int age){
        if(!active()||age<nextCheck)return;
        nextCheck=age+20;
        if(expires==0)expires=age+1200;
        if(age>=expires){stop("production timeout; remaining contents left in world");return;}
        if(!validStation()){
            if(running&&station!=null&&!bot.world.isBlockLoaded(station)){status="waiting for saved furnace chunk";return;}
            if(running){stop("station unavailable; contents left in world");return;}
            status="requires own furnace";destination=null;queueStation();return;
        }
        destination=adjacent(station);
        if(destination==null){status="no access";return;}
        if(bot.getDistanceSqToCenter(station)>16)return;
        var hit=bot.world.rayTraceBlocks(bot.getPositionEyes(1F),new net.minecraft.util.math.Vec3d(station).add(.5,.5,.5),false,true,false);
        if(hit==null||!station.equals(hit.getBlockPos()))return;
        var event=net.minecraftforge.common.ForgeHooks.onRightClickBlock(bot,EnumHand.MAIN_HAND,station,hit.sideHit,hit.hitVec);
        if(event.isCanceled()||event.getUseBlock()==net.minecraftforge.fml.common.eventhandler.Event.Result.DENY){stop("furnace interaction denied");return;}
        if(running){
            ItemStack in=owned.getStackInSlot(0);
            if(!in.isEmpty()&&(!ItemStack.areItemsEqual(in,inserted)||!ItemStack.areItemStackTagsEqual(in,inserted)||in.getCount()!=1)){stop("input replaced; left untouched");return;}
            ItemStack out=owned.getStackInSlot(2);
            if(!out.isEmpty()){
                if(!owned.getStackInSlot(0).isEmpty()||!ItemStack.areItemsEqual(out,expected)||!ItemStack.areItemStackTagsEqual(out,expected)||out.getCount()!=expected.getCount()){stop("station contents changed; left untouched");return;}
                ItemStack transfer=out.copy();int before=transfer.getCount();
                bot.inventory.addItemStackToInventory(transfer);
                int moved=before-transfer.getCount();
                if(moved>0){owned.decrStackSize(2,moved);owned.markDirty();bot.inventory.markDirty();expected.shrink(moved);}
                if(expected.isEmpty()){stop("smelt complete");}
            }else if(owned.getStackInSlot(0).isEmpty()){stop("input missing");}
            return;
        }
        if(!emptyStation()){status="station not empty";return;}
        int input=-1,fuel=-1;
        for(int i=0;i<36;i++){
            if(suitable(bot.inventory.getStackInSlot(i),requestedInput,requestedOutput)){input=i;break;}
        }
        for(int i=0;i<36;i++){
            ItemStack s=bot.inventory.getStackInSlot(i);
            if(usableFuel(s)&&SurvivorSmeltPolicy.fuelAvailable(i==input,s.getCount())&&(fuel<0||s.getItem()==Items.COAL&&bot.inventory.getStackInSlot(fuel).getItem()!=Items.COAL))fuel=i;
        }
        boolean needFuel=owned.getField(0)<200&&owned.getStackInSlot(1).isEmpty();
        if(input<0||(needFuel&&fuel<0)){status="needs matching input and fuel";return;}
        ItemStack source=bot.inventory.getStackInSlot(input);
        expected=FurnaceRecipes.instance().getSmeltingResult(source).copy();
        inserted=source.copy();inserted.setCount(1);
        owned.setInventorySlotContents(0,source.splitStack(1));
        if(needFuel){owned.setInventorySlotContents(1,bot.inventory.getStackInSlot(fuel).splitStack(1));ownFuel=true;}
        owned.markDirty();bot.inventory.markDirty();running=true;status="smelting";
    }
}
