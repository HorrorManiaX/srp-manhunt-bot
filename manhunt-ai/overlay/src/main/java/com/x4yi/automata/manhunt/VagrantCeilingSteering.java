package com.x4yi.automata.manhunt;

import net.minecraft.block.material.Material;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;

/** Only plans/rechecks geometry. The player's ordinary travel applies the chosen movement input. */
final class VagrantCeilingSteering {
    private static final double EPS=1e-7;
    private VagrantCeilingSteering(){}
    interface Volume {
        boolean loaded(AxisAlignedBB box);
        boolean knownDry(AxisAlignedBB box);
        java.util.List<AxisAlignedBB> collisions(AxisAlignedBB box);
    }
    static VagrantCeilingEscape.Direction plan(World w,AxisAlignedBB body){
        return plan(volume(w),body);
    }
    static Volume volume(World w){
        return new Volume(){
            public boolean loaded(AxisAlignedBB box){return VagrantCeilingSteering.loaded(w,box);}
            public boolean knownDry(AxisAlignedBB box){return VagrantCeilingSteering.knownDry(w,box);}
            public java.util.List<AxisAlignedBB> collisions(AxisAlignedBB box){return w.getCollisionBoxes(null,box);}
        };
    }
    static VagrantCeilingEscape.Direction plan(Volume world,AxisAlignedBB body){
        if(!world.knownDry(body)||!world.collisions(body.contract(EPS,EPS,EPS)).isEmpty()||!touchesWall(world,body))return null;
        double up=.15;
        for(var block:world.collisions(body.expand(0,up,0)))up=block.calculateYOffset(body,up);
        if(up>.01)return null;
        return VagrantCeilingEscape.select((dx,dz)->{
            double length=Math.hypot(dx,dz),nx=dx/length,nz=dz/length;
            // Small continuation margin for airborne inertia after the input stops.
            double margin=.28;
            var near=body.offset(nx*.005,0,nz*.005);
            var far=body.offset(dx+nx*margin,0,dz+nz*margin);
            var swept=body.expand(dx+nx*margin,0,dz+nz*margin);
            if(!world.knownDry(swept)||!world.collisions(swept.contract(EPS,EPS,EPS)).isEmpty()
                ||touchesWall(world,near)||touchesWall(world,far))return false;
            return landing(world,near)&&landing(world,body.offset(dx,0,dz))&&landing(world,far);
        });
    }
    // Tiny, separate low-health escape option. A fixed short input pulse may detach
    // both sides of a corner before hitting the next head-height collision.
    static VagrantCeilingEscape.Direction shortDrop(Volume world,AxisAlignedBB body){
        if(!world.knownDry(body)||!world.collisions(body.contract(EPS,EPS,EPS)).isEmpty()
            ||!touchesWall(world,body))return null;
        double up=.15;
        for(var block:world.collisions(body.expand(0,up,0)))up=block.calculateYOffset(body,up);
        if(up>.01)return null;
        return VagrantCeilingEscape.select((dx,dz)->{
            double len=Math.hypot(dx,dz),nx=dx/len,nz=dz/len;
            var near=body.offset(nx*.009,0,nz*.009);
            var swept=body.expand(nx*.31,0,nz*.31);
            if(!world.knownDry(swept)||!world.collisions(swept.contract(EPS,EPS,EPS)).isEmpty()
                ||touchesWall(world,near))return false;
            for(int i=0;i<=6;i++){
                double d=.009+i*.05;
                if(!landing(world,body.offset(nx*d,0,nz*d),1.45))return false;
            }
            return true;
        });
    }
    static boolean corridor(World world,AxisAlignedBB body,double dx,double dz){
        var swept=body.expand(dx,0,dz);
        return knownDry(world,swept)&&world.getCollisionBoxes(null,swept.contract(EPS,EPS,EPS)).isEmpty();
    }
    private static boolean touchesWall(Volume world,AxisAlignedBB box){
        var sides=box.grow(.001,0,.001).contract(0,EPS,0);
        if(!world.loaded(sides))return false;
        var inside=box.contract(EPS,EPS,EPS);
        for(var block:world.collisions(sides))if(!block.intersects(inside))return true;
        return false;
    }
    private static boolean landing(Volume world,AxisAlignedBB body){
        return landing(world,body,VagrantCeilingEscape.MAX_DROP);
    }
    private static boolean landing(Volume world,AxisAlignedBB body,double maximumDrop){
        double down=-(maximumDrop+.02);
        var shaft=body.expand(0,down,0);
        if(!world.loaded(shaft))return false;
        var blocks=world.collisions(shaft);
        var inset=body.contract(EPS,0,EPS);
        for(var b:blocks)down=b.calculateYOffset(inset,down);
        if(-down>maximumDrop||!VagrantCeilingEscape.floor(-down,false)||!world.knownDry(body.expand(0,down-.001,0)))return false;
        double floor=body.minY+down;
        // Don't accept an isolated corner chip as a landing. The centre and four
        // inset foot points must meet collision surfaces on the actual landing plane.
        double x=(body.minX+body.maxX)*.5,z=(body.minZ+body.maxZ)*.5;
        for(double[] offset:new double[][]{{0,0},{.18,.18},{.18,-.18},{-.18,.18},{-.18,-.18}}){
            boolean supported=false;
            for(var b:blocks)if(Math.abs(b.maxY-floor)<.001&&b.minX<=x+offset[0]&&b.maxX>=x+offset[0]
                    &&b.minZ<=z+offset[1]&&b.maxZ>=z+offset[1]){supported=true;break;}
            if(!supported)return false;
        }
        return true;
    }
    private static boolean loaded(World w,AxisAlignedBB box){
        for(int x=MathHelper.floor(box.minX);x<=MathHelper.floor(box.maxX-EPS);x++)
            for(int z=MathHelper.floor(box.minZ);z<=MathHelper.floor(box.maxZ-EPS);z++){
                if(!w.isBlockLoaded(new BlockPos(x,MathHelper.floor(box.minY),z)))return false;
            }
        return true;
    }
    private static boolean knownDry(World w,AxisAlignedBB box){
        if(!loaded(w,box))return false;
        for(var p:BlockPos.getAllInBox(new BlockPos(box.minX,box.minY,box.minZ),new BlockPos(box.maxX-EPS,box.maxY-EPS,box.maxZ-EPS))){
            if(!w.getWorldBorder().contains(p)||SurvivorTerrain.hazardous(w,p))return false;
            if(w.getBlockState(p).getMaterial().isLiquid()||w.getBlockState(p).getMaterial()==Material.FIRE)return false;
        }
        return true;
    }
}
