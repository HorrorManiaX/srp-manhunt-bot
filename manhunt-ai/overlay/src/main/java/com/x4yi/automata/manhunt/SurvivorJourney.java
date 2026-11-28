package com.x4yi.automata.manhunt;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

/** Per-agent portal discovery and travel intent. Never creates chunks or portal blocks. */
final class SurvivorJourney {
    private final SurvivorPlayer bot;
    private int desired=Integer.MIN_VALUE, cursor,nextSearch,requested=Integer.MIN_VALUE;
    private BlockPos origin,portal;
    private String status="idle";
    SurvivorJourney(SurvivorPlayer bot){this.bot=bot;}
    String status(){return status;}
    int desired(){return desired;}
    void restore(int dim){desired=dim;}
    boolean request(int dim){
        if(dim!=0&&dim!=-1&&dim!=1)return false;
        if(dim==bot.world.provider.getDimension())return false;
        desired=dim;cursor=0;origin=null;portal=null;requested=Integer.MIN_VALUE;return true;
    }
    private boolean portalAt(BlockPos p){
        if(p==null||!bot.world.isBlockLoaded(p))return false;
        var b=bot.world.getBlockState(p).getBlock();
        return (desired==-1||bot.world.provider.getDimension()==-1)?b==Blocks.PORTAL:b==Blocks.END_PORTAL;
    }
    private int count(net.minecraft.item.Item item){
        int n=0;for(int i=0;i<36;i++){ItemStack s=bot.inventory.getStackInSlot(i);if(!s.isEmpty()&&s.getItem()==item)n+=s.getCount();}return n;
    }
    BlockPos plan(int age){
        if(desired==Integer.MIN_VALUE&&bot.industryEnabled()&&bot.autonomousEnabled()
            &&bot.world.provider.getDimension()==0&&count(Items.BLAZE_ROD)<6&&count(Items.IRON_PICKAXE)+count(Items.DIAMOND_PICKAXE)>0
            &&bot.getTotalArmorValue()>=8&&bot.getFoodStats().getFoodLevel()>=16&&bot.bestMelee()>=0)request(-1);
        if(desired==Integer.MIN_VALUE&&bot.world.provider.getDimension()==-1&&count(Items.BLAZE_ROD)>=6)request(0);
        if(desired==Integer.MIN_VALUE)return null;
        if(bot.world.provider.getDimension()==desired){desired=Integer.MIN_VALUE;return null;}
        if(portalAt(portal)){
            if(bot.getDistanceSqToCenter(portal)<2.5){status="entering portal";return portal;}
            status="portal found "+portal;return portal;
        }
        if(age<nextSearch)return null;
        nextSearch=age+10;
        if(origin==null||origin.distanceSq(bot.getPosition())>64){origin=bot.getPosition();cursor=0;}
        final int size=33*33*17;
        long until=System.nanoTime()+450_000L;
        for(int i=0;i<128&&System.nanoTime()<until;i++){
            int k=cursor++%size;
            BlockPos p=origin.add(k%33-16,(k/1089)%17-8,(k/33)%33-16);
            if(portalAt(p)&&bot.getDistanceSqToCenter(p)<40*40){portal=p;status="portal found";return p;}
        }
        status="seeking existing portal to "+desired+" ("+(cursor%size)+"/"+size+")";
        return null;
    }
    boolean contact(int dim){
        int actual=bot.world.provider.getDimension()==1&&dim==1?0:dim;
        if(actual!=desired||!portalAt(bot.getPosition())&&!portalAt(bot.getPosition().up())&&!portalAt(bot.getPosition().down()))return false;
        requested=actual;status="portal contact";return true;
    }
    int takeRequest(){int r=requested;requested=Integer.MIN_VALUE;return r;}
    void failed(){status="destination portal not loaded or unsafe";portal=null;origin=null;cursor=0;}
}
