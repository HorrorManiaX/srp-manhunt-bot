package com.x4yi.automata.manhunt;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

/** Per-agent portal discovery and travel intent. Never creates chunks or portal blocks. */
final class SurvivorJourney {
    private final SurvivorPlayer bot;
    private final SurvivorPortalConstruction construction;
    private final SurvivorStrongholdSearch stronghold;
    private final SurvivorExitPortal exitBuilder;
    private boolean travelApproved;
    private boolean constructPortal;
    private int desired=Integer.MIN_VALUE, cursor,nextSearch,requested=Integer.MIN_VALUE,exitCursor,contactAge=-1;
    private BlockPos exitOrigin,overworldHome;
    private BlockPos origin,portal,netherWaypoint;
    private int nextNetherWaypoint,netherCursor;
    private int skulls(){int n=0;for(int i=0;i<36;i++){ItemStack s=bot.inventory.getStackInSlot(i);if(!s.isEmpty()&&s.getItem()==Items.SKULL&&s.getMetadata()==1)n+=s.getCount();}return n;}
    private int soulSand(){return count(net.minecraft.item.Item.getItemFromBlock(Blocks.SOUL_SAND));}
    private String status="idle";
    private int recoveryUntil,expeditionStart,expeditionProgressAt,expeditionProgressCursor;
    private BlockPos expeditionProgressPosition;
    private String expeditionProgressStatus="";
    private boolean prepared(){return bot.getHealth()>=bot.getMaxHealth()*.85f&&bot.getFoodStats().getFoodLevel()>=16&&bot.getTotalArmorValue()>=12&&bot.constructionStock()>=12&&bot.bestMelee()>=0;}
    void deferForRecovery(int ticks){if(bot.world.provider.getDimension()==0){recoveryUntil=Math.max(recoveryUntil,bot.ageTicks()+ticks);status="expedition deferred: survival recovery";}}
    void resumeAfterRecovery(){recoveryUntil=0;expeditionStart=0;expeditionProgressAt=0;expeditionProgressPosition=null;status="expedition resumed after physical recovery";}
    private boolean deferred(){return bot.world.provider.getDimension()==0&&bot.ageTicks()<recoveryUntil;}
    SurvivorJourney(SurvivorPlayer bot){this.bot=bot;construction=new SurvivorPortalConstruction(bot);stronghold=new SurvivorStrongholdSearch(bot);exitBuilder=new SurvivorExitPortal(bot);}
    ItemStack supplyNeed(){
        if(deferred())return ItemStack.EMPTY;
        if(constructPortal&&desired==-1)return construction.need();
        if(desired==1&&stronghold.needsEyes())return new ItemStack(Items.ENDER_EYE);
        if(bot.world.provider.getDimension()==1){ItemStack need=bot.bosses().endSupply();if(!need.isEmpty())return need;}
        return ItemStack.EMPTY;
    }
    String status(){return status+(constructPortal?" | "+construction.status():"")+(desired==1?" | "+stronghold.status():"");}
    boolean castProtects(BlockPos p){return construction.protects(p);}
    void castPlaced(BlockPos p){construction.placed(p);}
    int desired(){return desired;}
    boolean expeditionActive(){return !deferred()&&(desired!=Integer.MIN_VALUE||bot.world.provider.getDimension()!=0||bot.bosses().ritualActive());}
    void restore(int dim){desired=dim;}
    void save(net.minecraft.nbt.NBTTagCompound n){n.setInteger("journey",desired);n.setInteger("journeyDim",bot.world.provider.getDimension());n.setBoolean("constructPortal",constructPortal);if(portal!=null)n.setLong("journeyPortal",portal.toLong());if(overworldHome!=null)n.setLong("journeyHome",overworldHome.toLong());construction.save(n);stronghold.save(n);}
    void load(net.minecraft.nbt.NBTTagCompound n){if(n.hasKey("journey"))desired=n.getInteger("journey");if(n.hasKey("journeyHome"))overworldHome=BlockPos.fromLong(n.getLong("journeyHome"));if(n.getInteger("journeyDim")==bot.world.provider.getDimension()){constructPortal=n.getBoolean("constructPortal");if(n.hasKey("journeyPortal"))portal=BlockPos.fromLong(n.getLong("journeyPortal"));construction.load(n);stronghold.load(n);}}
    BlockPos arrivalHome(int dim,BlockPos exit){return dim==0&&overworldHome!=null&&overworldHome.distanceSq(exit)<128*128?overworldHome:exit;}
    boolean request(int dim){
        if(dim!=0&&dim!=-1&&dim!=1)return false;
        if(dim==bot.world.provider.getDimension())return false;
        if(bot.world.provider.getDimension()==0)overworldHome=bot.homePosition();
        desired=dim;cursor=0;origin=null;portal=null;constructPortal=false;requested=Integer.MIN_VALUE;contactAge=-1;exitOrigin=null;return true;
    }
    private boolean portalAt(BlockPos p){
        if(p==null||!bot.world.isBlockLoaded(p))return false;
        var b=bot.world.getBlockState(p).getBlock();
        return (desired==-1||bot.world.provider.getDimension()==-1)?b==Blocks.PORTAL:b==Blocks.END_PORTAL;
    }
    private int count(net.minecraft.item.Item item){
        int n=0;for(int i=0;i<36;i++){ItemStack s=bot.inventory.getStackInSlot(i);if(!s.isEmpty()&&s.getItem()==item)n+=s.getCount();}return n;
    }
    private boolean needBlaze(){return !bot.bosses().hasEgg()&&!bot.bosses().specimen()&&count(Items.BLAZE_ROD)*2+count(Items.BLAZE_POWDER)+count(Items.ENDER_EYE)<14;}
    private boolean needSkulls(){return bot.bosses().needsStar()&&skulls()<3;}
    private boolean needSand(){return bot.bosses().needsStar()&&soulSand()<4;}
    BlockPos plan(int age){
        if(deferred())return null;
        if(bot.world.provider.getDimension()==0&&desired!=Integer.MIN_VALUE){
            BlockPos here=bot.getPosition();
            String progressStatus=constructPortal?construction.status():desired==1?stronghold.status():status;
            if(expeditionStart==0||expeditionProgressPosition==null||expeditionProgressPosition.distanceSq(here)>=16||
                expeditionProgressCursor!=cursor||!expeditionProgressStatus.equals(progressStatus)){
                if(expeditionStart==0)expeditionStart=age;
                expeditionProgressAt=age;expeditionProgressPosition=here;expeditionProgressCursor=cursor;expeditionProgressStatus=progressStatus;
            }
            if(age-expeditionProgressAt>=3600){
                expeditionStart=0;expeditionProgressPosition=null;origin=null;portal=null;cursor=0;
                deferForRecovery(600);return null;
            }
        }else{expeditionStart=0;expeditionProgressPosition=null;}
        if(bot.getHealth()<bot.getMaxHealth()*.65f||bot.getFoodStats().getFoodLevel()<12)return null;
        if(desired==Integer.MIN_VALUE&&bot.world.provider.getDimension()==0&&(bot.bosses().ritualActive()||bot.bosses().readyWither()&&bot.bosses().equipped()))return bot.bosses().witherPlan(age);
        if(desired==Integer.MIN_VALUE&&bot.world.provider.getDimension()==1){if(bot.bosses().hasEgg()||bot.bosses().specimen())request(0);else return bot.bosses().endPlan(age);}
        if(desired==Integer.MIN_VALUE&&bot.industryEnabled()&&bot.autonomousEnabled()
            &&bot.world.provider.getDimension()==0&&(needBlaze()||needSkulls()||needSand())&&count(Items.IRON_PICKAXE)+count(Items.DIAMOND_PICKAXE)>0
            &&prepared()&&(SurvivorSrpPhase.state((WorldServer)bot.world).phase()<4||bot.hasLoadedGun()))request(-1);
        if(desired==Integer.MIN_VALUE&&bot.world.provider.getDimension()==-1){
            if(!needBlaze()&&!needSkulls()&&!needSand())request(0);
            else if(needSand()&&!needBlaze()&&!needSkulls()){status="collecting soul sand";return null;}
            else return netherExpedition(age);
        }
        if(desired==Integer.MIN_VALUE&&bot.world.provider.getDimension()==0&&bot.industryEnabled()&&bot.autonomousEnabled()&&!bot.bosses().hasEgg()&&!bot.bosses().specimen()&&!needBlaze()&&bot.getTotalArmorValue()>=12&&SurvivorEquipment.dragonReady(bot))request(1);
        if(desired==Integer.MIN_VALUE)return null;
        if(bot.world.provider.getDimension()==desired){desired=Integer.MIN_VALUE;return null;}
        if(portalAt(portal)){
            if(bot.getDistanceSqToCenter(portal)<2.5){status="entering portal";return portal;}
            status="portal found "+portal;return portal;
        }
        if(desired==1&&bot.world.provider.getDimension()==0){BlockPos p=stronghold.tick(age);if(portalAt(p))portal=p;status="stronghold expedition";return p;}
        if(constructPortal&&desired==-1&&bot.world.provider.getDimension()==0){BlockPos built=construction.tick(age);if(portalAt(built)){portal=built;constructPortal=false;}return built;}
        if(age<nextSearch)return null;
        nextSearch=age+10;
        if(origin==null||origin.distanceSq(bot.getPosition())>64){origin=bot.getPosition();cursor=0;}
        final int size=33*33*17;
        long until=System.nanoTime()+450_000L;
        for(int i=0;i<128&&System.nanoTime()<until;i++){
            int k=cursor++%size;
            BlockPos p=origin.add(k%33-16,(k/1089)%17-8,(k/33)%33-16);
            if(portalAt(p)&&SurvivorTerrain.stand(bot.world,p)&&bot.getDistanceSqToCenter(p)<40*40){portal=p;status="portal found";return p;}
        }
        if(cursor>=size&&desired==-1&&bot.world.provider.getDimension()==0){constructPortal=true;status="constructing Nether portal";return construction.tick(age);}
        status="seeking existing portal to "+desired+" ("+(cursor%size)+"/"+size+")";
        return null;
    }
    private BlockPos netherExpedition(int age){
        status="nether expedition: rods="+count(Items.BLAZE_ROD)+"/6 skulls="+skulls()+"/3 sand="+soulSand()+"/4";
        // Approach observed fortress mobs only. Normal combat still evaluates equipment and danger.
        var observed=bot.world.getEntitiesWithinAABB(net.minecraft.entity.EntityLivingBase.class,bot.getEntityBoundingBox().grow(28),e->
            e.isEntityAlive()&&(e instanceof net.minecraft.entity.monster.EntityBlaze&&needBlaze()||e instanceof net.minecraft.entity.monster.EntityWitherSkeleton&&needSkulls()));
        net.minecraft.entity.EntityLivingBase best=null;double distance=28*28;
        for(var e:observed){double d=bot.getDistanceSq(e);if(d<distance&&bot.canEntityBeSeen(e)&&SurvivorTerrain.stand(bot.world,e.getPosition())){best=e;distance=d;}}
        if(best!=null)return best.getPosition();
        if(netherWaypoint!=null&&age<nextNetherWaypoint&&bot.getDistanceSqToCenter(netherWaypoint)>4)return netherWaypoint;
        netherWaypoint=null;nextNetherWaypoint=age+120;
        BlockPos here=bot.getPosition();
        for(int i=0;i<12;i++){
            int[] o=SurvivorExplorationPolicy.waypoint(netherCursor++);
            BlockPos col=here.add(o[0],0,o[1]);
            for(int dy:new int[]{0,1,-1,3,-3,6,-6}){BlockPos p=col.up(dy);if(SurvivorTerrain.stand(bot.world,p)&&SurvivorTerrain.safeExits(bot.world,p)>0){netherWaypoint=p;return p;}}
        }
        return null;
    }
    boolean contact(int dim){
        int actual=bot.world.provider.getDimension()==1&&dim==1?0:dim;
        if(actual!=desired||!portalAt(bot.getPosition())&&!portalAt(bot.getPosition().up())&&!portalAt(bot.getPosition().down()))return false;
        if(requested!=actual){requested=actual;contactAge=-1;exitCursor=0;exitOrigin=null;exitBuilder.reset();travelApproved=false;}status="portal contact";return true;
    }
    int pendingDimension(){return requested;}
    boolean approveTravel(){if(travelApproved)return true;travelApproved=net.minecraftforge.common.ForgeHooks.onTravelToDimension(bot,requested);if(!travelApproved)failed();return travelApproved;}
    BlockPos findExit(WorldServer destination,int age){
        if(requested==Integer.MIN_VALUE)return null;
        if(contactAge<0)contactAge=age;
        if(age-contactAge>2400||!portalAt(bot.getPosition())&&!portalAt(bot.getPosition().up())&&!portalAt(bot.getPosition().down())){failed();return null;}
        if(destination==null){status="destination dimension not loaded";return null;}
        int source=bot.world.provider.getDimension();
        if(requested==1||source==1){
            BlockPos p=requested==1?destination.getSpawnCoordinate():destination.getSpawnPoint();
            if(p==null)return null;
            SurvivorChunkLoader.loadOne(destination,p.getX()>>4,p.getZ()>>4,SurvivorChunkLoader.portalGeneration());
            for(int dy:new int[]{0,1,2,-1,3,-2})for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
                BlockPos q=p.add(dx,dy,dz);if(SurvivorTerrain.stand(destination,q))return q;
            }
            status="end arrival platform unavailable";return requested==1?exitBuilder.endPlatform(destination,p):null;
        }
        if(exitOrigin==null){
            double factor=bot.world.provider.getMovementFactor()/destination.provider.getMovementFactor();
            exitOrigin=new BlockPos(bot.posX*factor,Math.max(1,Math.min(126,bot.posY)),bot.posZ*factor);
        }
        int size=33*33*33;
        long until=System.nanoTime()+450_000L;
        for(int i=0;i<160&&exitCursor<size&&System.nanoTime()<until;i++){
            int k=exitCursor++;
            int dx=k%33-16,dz=(k/33)%33-16,dy=(k/1089)-16;
            BlockPos p=exitOrigin.add(dx,dy,dz);
            if(!destination.isBlockLoaded(p)||destination.getBlockState(p).getBlock()!=Blocks.PORTAL||!SurvivorTerrain.stand(destination,p))continue;
            for(var f:net.minecraft.util.EnumFacing.HORIZONTALS){
                BlockPos q=p.offset(f);
                if(destination.isBlockLoaded(q)&&destination.getBlockState(q).getBlock()!=Blocks.PORTAL&&SurvivorTerrain.stand(destination,q))return q;
            }
        }
        if(exitCursor>=size){status="preparing linked portal";return exitBuilder.findOrCreate(destination,exitOrigin);}
        status="searching linked portal "+exitCursor+"/"+size;
        SurvivorChunkLoader.loadOne(destination,exitOrigin.getX()>>4,exitOrigin.getZ()>>4,SurvivorChunkLoader.portalGeneration());return null;
    }
    void arrived(){desired=Integer.MIN_VALUE;requested=Integer.MIN_VALUE;travelApproved=false;status="arrived";}
    void failed(){requested=Integer.MIN_VALUE;travelApproved=false;exitBuilder.reset();contactAge=-1;status="destination portal not loaded or unsafe";portal=null;origin=null;cursor=0;exitOrigin=null;}
}
