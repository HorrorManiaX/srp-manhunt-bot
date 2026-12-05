/*
 * Server adaptation of AltoClef PlaceObsidianBucketTask and
 * ConstructNetherPortalBucketTask (MIT, copyright Adris Jautakas).
 * Enclosed two-layer mould; all liquid changes occur through vanilla buckets.
 */
package com.x4yi.automata.manhunt;
import java.util.*;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import com.x4yi.automata.movement.CellClassifier;

final class SurvivorObsidianCast {
    private final SurvivorPlayer bot;
    private BlockPos target,pending;
    private final LinkedHashSet<BlockPos> owned=new LinkedHashSet<>();
    private final Item cobble=Item.getItemFromBlock(Blocks.COBBLESTONE);
    private String status="idle";
    private int next;
    private boolean failed,waterPlaced;
    SurvivorObsidianCast(SurvivorPlayer bot){this.bot=bot;}
    String status(){return status;}
    boolean active(){return target!=null;}
    boolean failed(){return failed;}
    void start(BlockPos p){target=p.toImmutable();owned.clear();pending=null;failed=false;waterPlaced=false;next=0;}
    private boolean loaded(BlockPos p){return bot.world.isBlockLoaded(p);}
    private boolean air(BlockPos p){return loaded(p)&&bot.world.isAirBlock(p);}
    private boolean solid(BlockPos p){return loaded(p)&&CellClassifier.isSolidSupport(bot.world,p)&&!SurvivorTerrain.hazardous(bot.world,p);}
    private boolean obsidian(){return loaded(target)&&bot.world.getBlockState(target).getBlock()==Blocks.OBSIDIAN;}
    private boolean liquid(BlockPos p,Material m){
        if(!loaded(p))return false;
        var s=bot.world.getBlockState(p);return s.getMaterial()==m&&s.getBlock() instanceof BlockLiquid&&s.getValue(BlockLiquid.LEVEL)==0;
    }
    private List<BlockPos> mould(){
        var r=new ArrayList<BlockPos>();r.add(target.down());
        for(int y=0;y<=1;y++)for(var side:EnumFacing.HORIZONTALS)r.add(target.up(y).offset(side));
        return r;
    }
    boolean protects(BlockPos p){return active()&&(p.equals(target)||p.equals(target.up())||mould().contains(p));}
    private int count(Item item){int n=0;for(int i=0;i<36;i++){var s=bot.inventory.getStackInSlot(i);if(!s.isEmpty()&&s.getItem()==item)n+=s.getCount();}return n;}
    private int slot(Item item){for(int i=0;i<36;i++)if(!bot.inventory.getStackInSlot(i).isEmpty()&&bot.inventory.getStackInSlot(i).getItem()==item)return i;return -1;}
    ItemStack need(){
        if(!active()||failed)return ItemStack.EMPTY;
        if(!loaded(target)||!loaded(target.up()))return ItemStack.EMPTY;
        if(obsidian())return waterPlaced&&liquid(target.up(),Material.WATER)&&count(Items.BUCKET)==0?new ItemStack(Items.BUCKET):ItemStack.EMPTY;
        if(count(Items.WATER_BUCKET)==0&&!liquid(target.up(),Material.WATER))return new ItemStack(Items.WATER_BUCKET);
        if(count(Items.LAVA_BUCKET)==0&&!liquid(target,Material.LAVA))return new ItemStack(Items.LAVA_BUCKET);
        int missing=0;for(BlockPos p:mould())if(!solid(p))missing++;
        if(count(cobble)<missing)return new ItemStack(cobble,missing-count(cobble));
        return ItemStack.EMPTY;
    }
    void placed(BlockPos p){
        if(active()&&p.equals(pending)&&loaded(p)&&bot.world.getBlockState(p).getBlock()==Blocks.COBBLESTONE){owned.add(p.toImmutable());pending=null;}
    }
    private BlockPos approach(BlockPos p,boolean high){
        BlockPos best=null;double score=Double.POSITIVE_INFINITY;
        for(int dx=-3;dx<=3;dx++)for(int dz=-3;dz<=3;dz++)for(int dy:new int[]{2,1,0,-1,-2,-3,3}){
            if(dx==0&&dz==0||Math.abs(dx)+Math.abs(dz)>5)continue;
            BlockPos q=p.add(dx,dy,dz);
            if(!SurvivorTerrain.stand(bot.world,q)||q.equals(target)||q.equals(target.up()))continue;
            if(high&&q.getY()<target.getY()+1)continue;
            if(q.down().equals(p))continue;
            Vec3d eye=new Vec3d(q).add(.5,bot.getEyeHeight(),.5);
            if(eye.squareDistanceTo(new Vec3d(p).add(.5,.5,.5))>20)continue;
            double d=bot.getDistanceSqToCenter(q);if(d<score){score=d;best=q;}
        }
        return best;
    }
    private boolean nearbyHuman(){
        for(var p:bot.getServer().getPlayerList().getPlayers())if(p.world==bot.world&&p.getDistanceSqToCenter(target)<12*12)return true;
        return false;
    }
    private boolean pour(BlockPos pos,Item item){
        int slot=slot(item);if(slot<0||!air(pos)||!SurvivorPermissions.allowed(bot,pos,true))return false;
        if(bot.getEntityBoundingBox().intersects(new net.minecraft.util.math.AxisAlignedBB(pos)))return false;
        for(EnumFacing side:EnumFacing.values()){
            BlockPos support=pos.offset(side.getOpposite());if(!solid(support))continue;
            Vec3d hit=new Vec3d(support).add(.5+side.getXOffset()*.499,.5+side.getYOffset()*.499,.5+side.getZOffset()*.499);
            var ray=bot.world.rayTraceBlocks(bot.getPositionEyes(1F),hit,false,false,false);
            if(ray==null||!support.equals(ray.getBlockPos())||ray.sideHit!=side||bot.getPositionEyes(1F).squareDistanceTo(ray.hitVec)>20.25)continue;
            bot.equipInventorySlot(slot);
            if(!SurvivorPermissions.interact(bot,support))continue;
            bot.castLook(ray.hitVec);bot.moveForward=0;bot.moveStrafing=0;
            bot.interactionManager.processRightClick(bot,bot.world,bot.getHeldItemMainhand(),EnumHand.MAIN_HAND);
            return liquid(pos,item==Items.WATER_BUCKET?Material.WATER:Material.LAVA)||obsidian();
        }
        return false;
    }
    private boolean recoverWater(){
        BlockPos p=target.up();int slot=slot(Items.BUCKET);if(slot<0||!SurvivorPermissions.allowed(bot,p,false))return false;
        Vec3d center=new Vec3d(p).add(.5,.5,.5);
        var ray=bot.world.rayTraceBlocks(bot.getPositionEyes(1F),center,true,false,false);
        if(ray==null||!p.equals(ray.getBlockPos())||bot.getPositionEyes(1F).squareDistanceTo(ray.hitVec)>20.25)return false;
        bot.equipInventorySlot(slot);if(!SurvivorPermissions.interact(bot,p))return false;
        bot.castLook(center);bot.moveForward=0;bot.moveStrafing=0;
        bot.interactionManager.processRightClick(bot,bot.world,bot.getHeldItemMainhand(),EnumHand.MAIN_HAND);
        return !liquid(p,Material.WATER);
    }
    BlockPos tick(int age){
        if(!active())return null;
        if(!loaded(target)||!loaded(target.up())){status="waiting for cast chunk";return approach(target,false);}
        if(nearbyHuman()){status="casting paused near human";return bot.getPosition();}
        if(failed){status="cast obstructed; preserved for manual inspection";return bot.getPosition();}
        if(age<next)return bot.getPosition();
        next=age+5;
        if(obsidian()){
            if(waterPlaced&&liquid(target.up(),Material.WATER)){
                if(recoverWater()){waterPlaced=false;return bot.getPosition();}
                status="recovering casting water";BlockPos q=approach(target.up(),true);return q==null?bot.getPosition():q;
            }
            // Only remove confirmed blocks actually placed by this bot, top-down.
            var cleanup=new ArrayList<BlockPos>(owned);cleanup.sort(java.util.Comparator.comparingInt(BlockPos::getY).reversed());
            for(BlockPos p:cleanup){
                if(!loaded(p))return bot.getPosition();
                if(bot.world.getBlockState(p).getBlock()!=Blocks.COBBLESTONE){owned.remove(p);continue;}
                if(bot.getEntityBoundingBox().intersects(new net.minecraft.util.math.AxisAlignedBB(p.up()))){BlockPos q=approach(p,false);return q==null?bot.getPosition():q;}
                if(bot.mineCastSupport(p)){status="removing temporary mould";return bot.getPosition();}
                BlockPos q=approach(p,false);return q==null?bot.getPosition():q;
            }
            target=null;pending=null;status="cast complete";return null;
        }
        if(!air(target)&&!liquid(target,Material.LAVA)||!air(target.up())&&!liquid(target.up(),Material.WATER)){failed=true;return bot.getPosition();}
        ItemStack need=need();if(!need.isEmpty()){status="need "+need.getItem().getRegistryName();return null;}
        for(BlockPos p:mould()){
            if(solid(p))continue;
            if(!air(p)||!SurvivorPermissions.allowed(bot,p,true)){failed=true;return bot.getPosition();}
            if(bot.getDistanceSqToCenter(p)>16){BlockPos q=approach(p,false);return q==null?bot.getPosition():q;}
            if(bot.requestSchematicBlock(p,new ItemStack(cobble))){pending=p;status="building contained mould";return null;}
            BlockPos q=approach(p,false);return q==null?bot.getPosition():q;
        }
        // Do not expose a lava source unless both containment layers and water supply exist.
        if(!liquid(target,Material.LAVA)){
            status="pouring lava into mould";
            if(pour(target,Items.LAVA_BUCKET))return bot.getPosition();
        }else{
            status="pouring water above lava";
            if(pour(target.up(),Items.WATER_BUCKET)){waterPlaced=true;return bot.getPosition();}
        }
        BlockPos q=approach(target,true);return q==null?bot.getPosition():q;
    }
    void save(NBTTagCompound n){
        if(!active())return;
        n.setLong("castTarget",target.toLong());n.setBoolean("castFailed",failed);n.setBoolean("castWater",waterPlaced);
        var list=new net.minecraft.nbt.NBTTagList();for(BlockPos p:owned)list.appendTag(new net.minecraft.nbt.NBTTagLong(p.toLong()));n.setTag("castOwned",list);
    }
    void load(NBTTagCompound n){
        if(!n.hasKey("castTarget"))return;
        start(BlockPos.fromLong(n.getLong("castTarget")));failed=n.getBoolean("castFailed");waterPlaced=n.getBoolean("castWater");
        var list=n.getTagList("castOwned",4);for(int i=0;i<Math.min(list.tagCount(),9);i++)if(list.get(i) instanceof net.minecraft.nbt.NBTTagLong value){BlockPos p=BlockPos.fromLong(value.getLong());if(mould().contains(p))owned.add(p);}
    }
}
