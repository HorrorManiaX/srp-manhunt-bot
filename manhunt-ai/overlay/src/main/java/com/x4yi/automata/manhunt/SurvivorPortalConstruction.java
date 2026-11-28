package com.x4yi.automata.manhunt;

import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/** Server adaptation of AltoClef's obsidian portal construction task.
 * All edits use the same interaction manager and permissions as a real player.
 */
final class SurvivorPortalConstruction {
    private final SurvivorPlayer bot;
    private final SurvivorObsidianCast cast;
    private boolean casting;
    private BlockPos origin;
    private int next,siteCursor,failed;
    private String status="idle";
    private static final Item OBSIDIAN=Item.getItemFromBlock(Blocks.OBSIDIAN);
    SurvivorPortalConstruction(SurvivorPlayer bot){this.bot=bot;cast=new SurvivorObsidianCast(bot);}
    String status(){return status+(casting?" | "+cast.status():"");}
    boolean protects(BlockPos p){return cast.protects(p);}
    void placed(BlockPos p){cast.placed(p);}
    void save(net.minecraft.nbt.NBTTagCompound n){if(origin!=null)n.setLong("netherFrame",origin.toLong());n.setBoolean("portalCasting",casting);cast.save(n);}
    void load(net.minecraft.nbt.NBTTagCompound n){if(n.hasKey("netherFrame"))origin=BlockPos.fromLong(n.getLong("netherFrame"));casting=n.getBoolean("portalCasting");cast.load(n);}
    private int count(Item item){int n=0;for(int i=0;i<36;i++){ItemStack s=bot.inventory.getStackInSlot(i);if(!s.isEmpty()&&s.getItem()==item)n+=s.getCount();}return n;}
    private BlockPos at(BlockPos origin,SurvivorPortalPolicy.Offset d){return origin.add(d.x(),d.y(),d.z());}
    private int remaining(){
        if(origin==null)return SurvivorPortalPolicy.frame().size();
        int n=0;for(var d:SurvivorPortalPolicy.frame()){BlockPos p=at(origin,d);if(!bot.world.isBlockLoaded(p)||bot.world.getBlockState(p).getBlock()!=Blocks.OBSIDIAN)n++;}return n;
    }
    ItemStack need(){
        if(cast.active())return cast.need();
        if(origin==null&&count(OBSIDIAN)<remaining()&&count(Items.DIAMOND_PICKAXE)==0)casting=true;
        if(!casting&&count(OBSIDIAN)<remaining())return new ItemStack(OBSIDIAN,remaining()-count(OBSIDIAN));
        if(casting&&remaining()>count(OBSIDIAN)){
            if(count(Items.WATER_BUCKET)==0)return new ItemStack(Items.WATER_BUCKET);
            if(count(Items.LAVA_BUCKET)==0)return new ItemStack(Items.LAVA_BUCKET);
            if(count(Item.getItemFromBlock(Blocks.COBBLESTONE))<9)return new ItemStack(Item.getItemFromBlock(Blocks.COBBLESTONE),9);
        }
        if(count(Items.FLINT_AND_STEEL)==0){
            if(count(Items.FLINT)==0)return new ItemStack(Items.FLINT);
            if(count(Items.IRON_INGOT)==0)return new ItemStack(Items.IRON_INGOT);
            return new ItemStack(Items.FLINT_AND_STEEL);
        }
        return ItemStack.EMPTY;
    }
    private boolean valid(BlockPos p,boolean initial){
        if(p.distanceSq(bot.homePosition())>100*100)return false;
        for(var d:SurvivorPortalPolicy.frame()){
            BlockPos q=at(p,d);
            if(!bot.world.isBlockLoaded(q)||!SurvivorPermissions.allowed(bot,q,true))return false;
            if(!bot.world.isAirBlock(q)&&bot.world.getBlockState(q).getBlock()!=Blocks.OBSIDIAN)return false;
            if(d.y()==-1&&!com.x4yi.automata.movement.CellClassifier.isSolidSupport(bot.world,q.down()))return false;
        }
        for(var d:SurvivorPortalPolicy.interior()){
            BlockPos q=at(p,d);
            if(!bot.world.isBlockLoaded(q)||!SurvivorPermissions.allowed(bot,q,true))return false;
            if(!bot.world.isAirBlock(q)&&bot.world.getBlockState(q).getBlock()!=Blocks.PORTAL)return false;
        }
        return SurvivorTerrain.stand(bot.world,p.add(1,-1,0))&&SurvivorTerrain.stand(bot.world,p.add(1,-1,1));
    }
    BlockPos tick(int age){
        if(cast.active())return cast.tick(age);
        if(origin!=null&&bot.world.isBlockLoaded(origin)&&bot.world.getBlockState(origin).getBlock()==Blocks.PORTAL){status="portal ready";return origin;}
        if(age<next)return null;next=age+20;
        if(!need().isEmpty()){status="need "+need().getItem().getRegistryName()+" x"+need().getCount();return null;}
        if(origin==null){
            BlockPos here=bot.getPosition();
            for(int i=0;i<8;i++){
                int k=Math.floorMod(siteCursor++,81);
                BlockPos p=here.add(k%9-4,1,k/9-4);
                if(p.distanceSq(here)>25||p.distanceSq(here)<4)continue;
                if(valid(p,true)){origin=p;failed=0;break;}
            }
            if(origin==null){status="no safe portal building site";return null;}
        }
        if(!valid(origin,false)){origin=null;status="site obstructed";return null;}
        for(var d:SurvivorPortalPolicy.frame()){
            BlockPos p=at(origin,d);
            if(bot.world.getBlockState(p).getBlock()==Blocks.OBSIDIAN)continue;
            if(casting&&count(OBSIDIAN)==0){cast.start(p);status="casting frame "+(14-remaining())+"/14";return cast.tick(age);}
            if(bot.requestJourneyBlock(p,new ResourceLocation("minecraft:obsidian"))){status="placing frame "+(14-remaining())+"/14";failed=0;return null;}
            if(++failed>=8){origin=null;failed=0;}
            status="frame placement waiting";return null;
        }
        BlockPos base=origin.down();
        if(bot.getDistanceSqToCenter(base)>16)return origin.add(1,-1,0);
        if(!SurvivorPermissions.interact(bot,base)||!SurvivorPermissions.allowed(bot,origin,true))return null;
        int slot=-1;for(int i=0;i<36;i++)if(bot.inventory.getStackInSlot(i).getItem()==Items.FLINT_AND_STEEL&&!bot.inventory.getStackInSlot(i).isEmpty()){slot=i;break;}
        if(slot<0)return null;
        Vec3d hit=new Vec3d(base).add(.5,1,.5);
        var trace=bot.world.rayTraceBlocks(bot.getPositionEyes(1F),hit.add(0,-.01,0),false,true,false);
        if(trace==null||!base.equals(trace.getBlockPos())||trace.sideHit!=EnumFacing.UP)return origin.add(1,-1,0);
        bot.equipInventorySlot(slot);bot.faceBlock(base);
        EnumActionResult result=bot.interactionManager.processRightClickBlock(bot,bot.world,bot.getHeldItemMainhand(),EnumHand.MAIN_HAND,base,EnumFacing.UP,.5f,1,.5f);
        if(result==EnumActionResult.SUCCESS){bot.swingArm(EnumHand.MAIN_HAND);status="ignited frame";}
        else status="ignition rejected";
        return null;
    }
}
