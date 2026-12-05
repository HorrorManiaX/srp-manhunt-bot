package com.x4yi.automata.manhunt;
import net.minecraft.block.material.Material;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import com.x4yi.automata.movement.CellClassifier;
/** Live, loaded terrain safety checks. Never touches unloaded chunks. */
public final class SurvivorTerrain {
    private SurvivorTerrain(){}
    static boolean hazardous(World w,BlockPos p){
        if(!w.isBlockLoaded(p))return true;
        return hazardousState(w.getBlockState(p));
    }
    private static boolean hazardousState(net.minecraft.block.state.IBlockState s){
        var b=s.getBlock();var m=s.getMaterial();
        String name=b.getClass().getSimpleName();
        return m==Material.LAVA||m==Material.FIRE||b==Blocks.CACTUS||b==Blocks.MAGMA||b==Blocks.WEB||name.equals("BlockParasiteCactus")||name.equals("BlockParasiteMouth")||name.equals("BlockParasiteFog")||name.equals("BlockInfestedRemain")||name.equals("BlockResidue")||name.equals("BlockWebBase");
    }
    // The worker snapshot must use the same hazards and breakability as live execution.
    public static byte snapshotCell(World w,BlockPos p,net.minecraft.block.state.IBlockState s,byte base){
        if(hazardousState(s))return com.x4yi.automata.navigation.BlockCellType.HAZARD;
        if(s.getMaterial()==Material.LEAVES)return com.x4yi.automata.navigation.BlockCellType.TALL_OBSTACLE;
        var block=s.getBlock();
        if(block instanceof net.minecraft.block.BlockDoor||block instanceof net.minecraft.block.BlockTrapDoor
            ||block instanceof net.minecraft.block.BlockCarpet||block instanceof net.minecraft.block.BlockSlab
            ||base==com.x4yi.automata.navigation.BlockCellType.AIR&&s.getMaterial()!=Material.AIR){
            if(base==com.x4yi.automata.navigation.BlockCellType.DOOR_CLOSED)return base;
            if(block instanceof net.minecraft.block.BlockDoor)s=s.getActualState(w,p);
            var bb=s.getCollisionBoundingBox(w,p);
            if(bb!=null){
                byte shape=SurvivorSpatialPolicy.shape(bb.minX,bb.minY,bb.minZ,bb.maxX,bb.maxY,bb.maxZ);
                if(shape!=0)return shape;
                if(base==com.x4yi.automata.navigation.BlockCellType.AIR&&bb.maxY>.19)
                    return com.x4yi.automata.navigation.BlockCellType.UNBREAKABLE;
            }
        }
        if(base==com.x4yi.automata.navigation.BlockCellType.SOLID&&!routeBreakable(s))return com.x4yi.automata.navigation.BlockCellType.UNBREAKABLE;
        return base;
    }
    static boolean routeBreakable(net.minecraft.block.state.IBlockState s){
        var b=s.getBlock();
        return !b.hasTileEntity(s)&&java.util.Set.of(Blocks.STONE,Blocks.COBBLESTONE,Blocks.DIRT,Blocks.GRASS,Blocks.PLANKS,Blocks.LOG,Blocks.LOG2,Blocks.LEAVES,Blocks.LEAVES2,Blocks.BRICK_BLOCK,Blocks.STONEBRICK,Blocks.END_STONE,Blocks.NETHERRACK).contains(b);
    }
    // Use real collision boxes for a walking microstep rather than requiring a full
    // cubic support under every corner of the player's bounding box.
    static boolean routeWalk(net.minecraft.entity.Entity entity,double dx,double dz){
        return routeWalkFailure(entity,dx,dz)==null;
    }
    static String routeWalkFailure(net.minecraft.entity.Entity entity,double dx,double dz){
        World w=entity.world;
        // Use the SAME footprint for support discovery and obstruction tests.
        // A carpet touching the edge of the body must count as a step even
        // before the centre of the player reaches that carpet.
        // Validate the same continuous collision primitive used by the search.
        // Fall back to the live vanilla boxes for mod-specific entity shapes.
        var body=entity.getEntityBoundingBox().contract(.001,0,.001);
        var space=SurvivorPhysicsSnapshot.liveSpace(w);
        var from=new SurvivorContinuousPhysics.Pose(entity.posX,body.minY,entity.posZ);
        double tx=entity.posX+dx,tz=entity.posZ+dz;
        double floorY=SurvivorContinuousPhysics.floorAt(space,tx,tz,body.minY-.60,body.minY+Math.min(.6,entity.stepHeight));
        if(Double.isFinite(floorY)){
            var to=new SurvivorContinuousPhysics.Pose(tx,floorY,tz);
            boolean safe=true;
            for(BlockPos q:BlockPos.getAllInBox(new BlockPos(Math.min(entity.posX,tx)-.3,Math.min(body.minY,floorY)-.1,Math.min(entity.posZ,tz)-.3),new BlockPos(Math.max(entity.posX,tx)+.3,Math.max(body.minY,floorY)+1.79,Math.max(entity.posZ,tz)+.3))){
                if(hazardous(w,q)||!w.getWorldBorder().contains(q)||w.getBlockState(q).getMaterial()==Material.WATER){safe=false;break;}
            }
            if(safe&&SurvivorContinuousPhysics.walk(space,from,to))return null;
        }
        double height=Math.max(0,Math.min(.6,entity.stepHeight));
        double lastY=body.minY;
        for(double f:new double[]{.5,1}){
            var box=body.offset(dx*f,0,dz*f);
            for(BlockPos q:BlockPos.getAllInBox(new BlockPos(box.minX,box.minY-.65,box.minZ),new BlockPos(box.maxX-.00001,box.maxY-.01,box.maxZ-.00001)))
                if(hazardous(w,q)||w.getBlockState(q).getMaterial()==Material.WATER||!w.getWorldBorder().contains(q))return "hazard/water/border at "+q;
            var floor=new net.minecraft.util.math.AxisAlignedBB(box.minX,box.minY-.65,box.minZ,box.maxX,box.minY+height+.001,box.maxZ);
            double best=Double.NEGATIVE_INFINITY;
            for(var support:w.getCollisionBoxes(null,floor)){
                double top=support.maxY;
                if(top>=box.minY-.65&&top<=box.minY+height+.001)best=Math.max(best,top);
            }
            if(!Double.isFinite(best))return "no support at "+f+" stepHeight="+height;
            double feet=best;
            var atFloor=box.offset(0,feet-box.minY+.001,0);
            for(BlockPos q:BlockPos.getAllInBox(new BlockPos(atFloor.minX,atFloor.minY,atFloor.minZ),new BlockPos(atFloor.maxX-.00001,atFloor.maxY-.01,atFloor.maxZ-.00001)))
                if(hazardous(w,q)||w.getBlockState(q).getMaterial()==Material.WATER||!w.getWorldBorder().contains(q))return "hazard at raised body "+q;
            var collisions=w.getCollisionBoxes(null,atFloor);
            if(!collisions.isEmpty())return "body collision at "+f+" feet="+feet+" support="+best+" stepHeight="+height+" box="+collisions.get(0);
            if(feet>lastY+.001){
                var previous=body.offset(dx*(f-.5),feet-body.minY+.001,dz*(f-.5));
                var lift=w.getCollisionBoxes(null,previous);
                if(!lift.isEmpty())return "step lift blocked at "+f+" feet="+feet+" box="+lift.get(0);
            }
            lastY=feet;
        }
        return null;
    }
    static SurvivorContinuousPhysics.Pose findFlatCornerPocket(World w,SurvivorContinuousPhysics.Pose from,SurvivorContinuousPhysics.Pose goal){
        double dx=goal.x()-from.x(),dz=goal.z()-from.z(),d=Math.hypot(dx,dz);
        if(d<.40||d>2.25)return null;
        var space=SurvivorPhysicsSnapshot.liveSpace(w);
        long limit=System.nanoTime()+1_750_000L;
        for(double dist:new double[]{.80,.96})for(int heading=0;heading<8;heading++){
            if(System.nanoTime()>=limit)return null;
            double angle=heading*Math.PI/4,ux=Math.cos(angle),uz=Math.sin(angle);
            if(Math.abs((ux*dx+uz*dz)/d)>.56)continue;
            var pocket=new SurvivorContinuousPhysics.Pose(from.x()+ux*dist,from.y(),from.z()+uz*dist);
            if(Math.hypot(goal.x()-pocket.x(),goal.z()-pocket.z())>2.45)continue;
            if(flatCornerSegment(w,space,from,pocket)&&flatCornerSegment(w,space,pocket,goal))return pocket;
        }
        return null;
    }
    static boolean flatCornerSegment(World w,SurvivorContinuousPhysics.Space space,SurvivorContinuousPhysics.Pose from,SurvivorContinuousPhysics.Pose to){
        double y=from.y(),dx=to.x()-from.x(),dz=to.z()-from.z();
        if(y<1||y>253||Math.abs(to.y()-y)>.025)return false;
        int n=Math.max(1,(int)Math.ceil(Math.hypot(dx,dz)/.14));
        double r=SurvivorContinuousPhysics.HALF;
        for(int i=0;i<=n;i++){
            double x=from.x()+dx*i/n,z=from.z()+dz*i/n;
            var feet=new BlockPos(x,y-.025,z);
            for(BlockPos q:BlockPos.getAllInBox(new BlockPos(x-r,y-.025,z-r),new BlockPos(x+r,y+1.79,z+r)))
                if(hazardous(w,q)||!w.getWorldBorder().contains(q)||w.getBlockState(q).getMaterial().isLiquid())return false;
            // Flat support at the centre, not just a remote sliver beneath the edge.
            boolean stands=false;
            for(var b:space.boxes(feet.getX(),feet.getY(),feet.getZ()))
                if(Math.abs(feet.getY()+b.Y()-y)<=.025&&x>=feet.getX()+b.x()&&x<=feet.getX()+b.X()
                   &&z>=feet.getZ()+b.z()&&z<=feet.getZ()+b.Z()){stands=true;break;}
            if(!stands)return false;
        }
        return SurvivorContinuousPhysics.swept(space,from,to);
    }
    static byte liveCell(World w,BlockPos p){
        if(!w.isBlockLoaded(p))return com.x4yi.automata.navigation.BlockCellType.UNLOADED;
        var s=w.getBlockState(p);return snapshotCell(w,p,s,CellClassifier.classify(w,p,s));
    }
    static boolean stand(World w,BlockPos p){
        if(p.getY()<1||p.getY()>253||!w.getWorldBorder().contains(p)||hazardous(w,p)||hazardous(w,p.up())||hazardous(w,p.down()))return false;
        if(w.getBlockState(p).getMaterial()==Material.WATER||w.getBlockState(p.down()).getMaterial()==Material.LEAVES)return false;
        return SurvivorContinuousPhysics.stance(SurvivorPhysicsSnapshot.liveSpace(w),p.getX(),p.getY(),p.getZ())!=null;
    }
    static boolean safeStep(World w,double x,double y,double z,double dx,double dz){
        double length=Math.sqrt(dx*dx+dz*dz);
        if(length<.01)return true;
        double nx=-dz/length*.29,nz=dx/length*.29;
        for(double side:new double[]{0,1,-1})for(double t:new double[]{.5,1}){
            BlockPos p=new BlockPos(x+dx*t+nx*side,y,z+dz*t+nz*side);
            if(!stand(w,p))return false;
        }
        return true;
    }
    static int elevation(World w,BlockPos p){
        int total=0,valid=0;
        for(int[] offset:new int[][]{{8,0},{-8,0},{0,8},{0,-8},{8,8},{-8,8},{8,-8},{-8,-8}}){
            BlockPos q=p.add(offset[0],0,offset[1]);
            if(!w.isBlockLoaded(q))continue;
            // Count nearby drops without assuming all tall columns are accessible ground.
            int drop=0;for(int d=1;d<=12;d++){if(hazardous(w,q.down(d))||CellClassifier.isSolidSupport(w,q.down(d)))break;drop++;}
            total+=drop;valid++;
        }
        return valid>=4?total/valid:0;
    }
    static int safeExits(World w,BlockPos p){
        int n=0;
        for(var f:net.minecraft.util.EnumFacing.HORIZONTALS){
            boolean ok=true;for(int k=1;k<=3;k++)if(!stand(w,p.offset(f,k))){ok=false;break;}
            if(ok)n++;
        }
        return n;
    }
}
