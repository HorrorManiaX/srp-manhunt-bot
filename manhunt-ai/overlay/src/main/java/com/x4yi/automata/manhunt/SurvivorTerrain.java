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
    public static byte snapshotCell(net.minecraft.block.state.IBlockState s,byte base){
        if(hazardousState(s))return com.x4yi.automata.navigation.BlockCellType.HAZARD;
        if(s.getMaterial()==Material.LEAVES)return com.x4yi.automata.navigation.BlockCellType.TALL_OBSTACLE;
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
        World w=entity.world;
        var body=entity.getEntityBoundingBox().contract(.02,0,.02);
        double height=Math.max(0,Math.min(.6,entity.stepHeight));
        for(double f:new double[]{.5,1}){
            var box=body.offset(dx*f,0,dz*f);
            for(BlockPos q:BlockPos.getAllInBox(new BlockPos(box.minX,box.minY-.65,box.minZ),new BlockPos(box.maxX,box.maxY+height-.01,box.maxZ)))
                if(hazardous(w,q)||w.getBlockState(q).getMaterial()==Material.WATER||!w.getWorldBorder().contains(q))return false;
            // Carpets and lower slabs are valid steps if their real collision surface
            // is within vanilla step height. Never mistake a wall for a floor.
            var floor=new net.minecraft.util.math.AxisAlignedBB(box.minX+.08,box.minY-.65,box.minZ+.08,box.maxX-.08,box.minY+height+.001,box.maxZ-.08);
            double best=Double.NEGATIVE_INFINITY;
            for(var support:w.getCollisionBoxes(null,floor)){
                double top=support.maxY;
                if(top>=box.minY-.65&&top<=box.minY+height+.001)best=Math.max(best,top);
            }
            if(!Double.isFinite(best))return false;
            var atFloor=box.offset(0,Math.max(0,best-box.minY)+.001,0);
            if(!w.getCollisionBoxes(entity,atFloor).isEmpty())return false;
            if(best>box.minY+.001&&!w.getCollisionBoxes(entity,body.offset(0,best-box.minY+.001,0)).isEmpty())return false;
        }
        return true;
    }
    static boolean stand(World w,BlockPos p){
        return p.getY()>0&&p.getY()<255&&w.getWorldBorder().contains(p)&&!hazardous(w,p)&&!hazardous(w,p.up())&&!hazardous(w,p.down())
            &&w.getBlockState(p).getMaterial()!=Material.WATER&&w.getBlockState(p.down()).getMaterial()!=Material.LEAVES
            &&CellClassifier.isPassable(w,p)&&CellClassifier.isPassable(w,p.up())&&CellClassifier.isSolidSupport(w,p.down());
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
