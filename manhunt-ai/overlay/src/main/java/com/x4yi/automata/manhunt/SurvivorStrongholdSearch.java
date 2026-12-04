package com.x4yi.automata.manhunt;

import net.minecraft.block.BlockEndPortalFrame;
import net.minecraft.entity.item.EntityEnderEye;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import java.util.HashSet;

/** Adapted from AltoClef LocateStrongholdCoordinatesTask / GoToStrongholdPortalTask.
 * Only actual eye trajectories and observed, loaded portal frames are used.
 */
final class SurvivorStrongholdSearch {
    private final SurvivorPlayer bot;
    private SurvivorPortalPolicy.Ray first,second;
    private SurvivorPortalPolicy.Estimate estimate;
    private EntityEnderEye eye;
    private double throwX,throwZ;
    private int thrownAt,nextThrow,scanCursor,nextScan,nextHunt,descentCursor;
    private BlockPos descent;
    private BlockPos scanOrigin,frame,waypoint;
    private String status="not started";
    SurvivorStrongholdSearch(SurvivorPlayer bot){this.bot=bot;}
    String status(){return status;}
    void save(net.minecraft.nbt.NBTTagCompound n){
        if(frame!=null)n.setLong("endFrame",frame.toLong());
        if(first!=null){n.setBoolean("eyeRay",true);n.setDouble("eyeX",first.x());n.setDouble("eyeZ",first.z());n.setDouble("eyeDX",first.dx());n.setDouble("eyeDZ",first.dz());}
        if(estimate!=null){n.setBoolean("strongholdEstimate",true);n.setDouble("strongholdX",estimate.x());n.setDouble("strongholdZ",estimate.z());}
    }
    void load(net.minecraft.nbt.NBTTagCompound n){
        if(n.hasKey("endFrame"))frame=BlockPos.fromLong(n.getLong("endFrame"));
        if(n.getBoolean("eyeRay"))first=new SurvivorPortalPolicy.Ray(n.getDouble("eyeX"),n.getDouble("eyeZ"),n.getDouble("eyeDX"),n.getDouble("eyeDZ"));
        if(n.getBoolean("strongholdEstimate"))estimate=new SurvivorPortalPolicy.Estimate(n.getDouble("strongholdX"),n.getDouble("strongholdZ"));
    }
    private int count(net.minecraft.item.Item item){int n=0;for(int i=0;i<36;i++){var s=bot.inventory.getStackInSlot(i);if(!s.isEmpty()&&s.getItem()==item)n+=s.getCount();}return n;}
    private int eyeSlot(){for(int i=0;i<36;i++)if(!bot.inventory.getStackInSlot(i).isEmpty()&&bot.inventory.getStackInSlot(i).getItem()==Items.ENDER_EYE)return i;return -1;}
    boolean needsEyes(){return count(Items.ENDER_EYE)<(frame!=null?1:first==null?14:13);}
    private boolean validFrame(BlockPos p){return p!=null&&bot.world.isBlockLoaded(p)&&bot.world.getBlockState(p).getBlock()==Blocks.END_PORTAL_FRAME;}
    private BlockPos approach(BlockPos p){
        BlockPos best=null;double score=Double.MAX_VALUE;
        for(EnumFacing f:EnumFacing.HORIZONTALS)for(int r=1;r<=3;r++)for(int dy:new int[]{0,1,-1,2,-2}){
            BlockPos q=p.offset(f,r).up(dy);if(!SurvivorTerrain.stand(bot.world,q))continue;
            double d=bot.getDistanceSqToCenter(q);
            if(d<score){best=q;score=d;}
        }
        return best;
    }
    private BlockPos actFrame(){
        for(int dx=-5;dx<=5;dx++)for(int dz=-5;dz<=5;dz++){
            BlockPos p=frame.add(dx,0,dz);
            if(!bot.world.isBlockLoaded(p))continue;
            if(bot.world.getBlockState(p).getBlock()==Blocks.END_PORTAL){status="portal activated";return p;}
        }
        BlockPos missing=null;double best=Double.MAX_VALUE;
        for(int dx=-5;dx<=5;dx++)for(int dz=-5;dz<=5;dz++){
            BlockPos p=frame.add(dx,0,dz);
            if(!validFrame(p)||bot.world.getBlockState(p).getValue(BlockEndPortalFrame.EYE)||!SurvivorPermissions.interact(bot,p))continue;
            double d=bot.getDistanceSqToCenter(p);if(d<best){best=d;missing=p;}
        }
        if(missing==null){status="no accessible empty portal frames";return approach(frame);}
        if(eyeSlot()<0){status="need more eyes";return null;}
        var hit=bot.world.rayTraceBlocks(bot.getPositionEyes(1F),new Vec3d(missing).add(.5,.65,.5),false,true,false);
        if(best<=16&&hit!=null&&missing.equals(hit.getBlockPos())){
            bot.equipInventorySlot(eyeSlot());bot.faceBlock(missing);
            bot.interactionManager.processRightClickBlock(bot,bot.world,bot.getHeldItemMainhand(),EnumHand.MAIN_HAND,missing,hit.sideHit,.5f,.8f,.5f);
            bot.swingArm(EnumHand.MAIN_HAND);status="filling real portal frames";
            return bot.getPosition();
        }
        status="approaching frame "+missing;return approach(missing);
    }
    private BlockPos walkToward(double x,double z){
        BlockPos here=bot.getPosition();double angle=Math.atan2(z-bot.posZ,x-bot.posX);
        double best=Double.POSITIVE_INFINITY;BlockPos result=null;
        for(double delta:new double[]{0,.35,-.35,.7,-.7,1.2,-1.2})for(int dist:new int[]{24,16,8,4}){
            BlockPos col=here.add(Math.round(Math.cos(angle+delta)*dist),0,Math.round(Math.sin(angle+delta)*dist));
            for(int dy:new int[]{0,1,-1,3,-3,6,-6,10,-10}){
                BlockPos p=col.up(dy);if(!SurvivorTerrain.stand(bot.world,p))continue;
                double d=(p.getX()-x)*(p.getX()-x)+(p.getZ()-z)*(p.getZ()-z)+Math.abs(dy)*2;
                if(d<best){best=d;result=p;}
            }
        }
        return result;
    }
    private boolean throwEye(int age){
        int slot=eyeSlot();if(slot<0||!bot.world.canSeeSky(bot.getPosition().up()))return false;
        var box=bot.getEntityBoundingBox().grow(5);
        HashSet<Integer> before=new HashSet<>();for(var e:bot.world.getEntitiesWithinAABB(EntityEnderEye.class,box))before.add(e.getEntityId());
        bot.equipInventorySlot(slot);bot.rotationPitch=-40;
        bot.interactionManager.processRightClick(bot,bot.world,bot.getHeldItemMainhand(),EnumHand.MAIN_HAND);bot.resetActiveHand();
        for(var e:bot.world.getEntitiesWithinAABB(EntityEnderEye.class,box))if(!before.contains(e.getEntityId())){
            eye=e;throwX=bot.posX;throwZ=bot.posZ;thrownAt=age;nextThrow=age+160;return true;
        }
        nextThrow=age+160;return false;
    }
    BlockPos tick(int age){
        if(validFrame(frame)){
            if(age<nextScan)return bot.getPosition();
            nextScan=age+10;return actFrame();
        }
        frame=null;
        if(age>=nextScan){
            nextScan=age+5;
            if(scanOrigin==null||scanOrigin.distanceSq(bot.getPosition())>64){scanOrigin=bot.getPosition();scanCursor=0;}
            int size=25*25*49;long stop=System.nanoTime()+450_000L;
            for(int i=0;i<160&&System.nanoTime()<stop;i++){
                int k=scanCursor++%size;BlockPos p=scanOrigin.add(k%25-12,(k/625)%49-40,(k/25)%25-12);
                if(validFrame(p)){frame=p;return actFrame();}
            }
        }
        if(eye!=null){
            double dx=eye.posX-throwX,dz=eye.posZ-throwZ;
            if(Math.hypot(dx,dz)>.8){
                var observed=new SurvivorPortalPolicy.Ray(throwX,throwZ,dx,dz);
                if(first==null)first=observed;else{second=observed;estimate=SurvivorPortalPolicy.intersect(first,second);if(estimate==null)first=second;}
                eye=null;
            }else if(eye.isDead||age-thrownAt>75)eye=null;
            if(eye!=null){status="observing thrown eye";return bot.getPosition();}
        }
        if(estimate!=null){
            double d=Math.hypot(bot.posX-estimate.x(),bot.posZ-estimate.z());
            status="stronghold estimate "+Math.round(estimate.x())+","+Math.round(estimate.z());
            if(d>12){if(waypoint==null||age>=nextHunt||bot.getDistanceSqToCenter(waypoint)<4){waypoint=walkToward(estimate.x(),estimate.z());nextHunt=age+100;}return waypoint;}
            if(descent!=null&&age<nextHunt&&bot.getDistanceSqToCenter(descent)>2)return descent;
            if(bot.getPosition().getY()>18&&bot.hasMiningToolForExpedition()){
                BlockPos here=bot.getPosition();descent=null;
                // Search bounded, loaded stairs targets; the route executor must mine each step normally.
                for(int i=0;i<8;i++){
                    EnumFacing f=EnumFacing.HORIZONTALS[Math.floorMod(descentCursor++,4)];
                    BlockPos p=here.offset(f,3).down(3);
                    if(!bot.world.isBlockLoaded(p)||!bot.world.isBlockLoaded(p.down())||!com.x4yi.automata.movement.CellClassifier.isSolidSupport(bot.world,p.down())||!SurvivorPermissions.allowed(bot,p,false))continue;
                    if(SurvivorTerrain.hazardous(bot.world,p)||SurvivorTerrain.hazardous(bot.world,p.up())||SurvivorTerrain.hazardous(bot.world,p.down()))continue;
                    descent=p;nextHunt=age+300;status="descending toward stronghold";return p;
                }
            }
            status="surveying loaded depths around estimated stronghold";return bot.getPosition();
        }
        if(needsEyes()){
            status="collecting eyes "+count(Items.ENDER_EYE)+"/14";
            return null;
        }
        if(first!=null&&Math.hypot(bot.posX-first.x(),bot.posZ-first.z())<30){
            double norm=Math.hypot(first.dx(),first.dz());
            if(norm>.01){
                if(waypoint==null||age>=nextHunt||bot.getDistanceSqToCenter(waypoint)<4){waypoint=walkToward(first.x()-first.dz()/norm*36,first.z()+first.dx()/norm*36);nextHunt=age+100;}
                status="moving to second observation point";return waypoint;
            }
        }
        if(age>=nextThrow&&throwEye(age)){status="eye thrown";return bot.getPosition();}
        status="waiting for safe eye observation";return null;
    }
}
