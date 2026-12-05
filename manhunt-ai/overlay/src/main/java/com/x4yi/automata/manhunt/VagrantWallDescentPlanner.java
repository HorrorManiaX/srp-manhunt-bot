package com.x4yi.automata.manhunt;

import net.minecraft.util.math.AxisAlignedBB;

/** A cautious geometric gate for natural Cotesia wall-drop and recontact. Prototype, not connected to the live bot. */
final class VagrantWallDescentPlanner {
    static final double MAX_DROP=9.0;
    private static final double EPS=1e-6, SIDE_MARGIN=.10, TANGENT_MARGIN=.09;
    private static final double[] OFFSETS={0,.40,-.40,.80,-.80,1.20,-1.20,1.55,-1.55,1.70,-1.70,2.0,-2.0};
    private VagrantWallDescentPlanner(){}
    record Normal(int x,int z) {
        double tangentX(){return z;}
        double tangentZ(){return -x;}
    }
    record Plan(Normal toward,double tangentOffset,double landingFeet){}
    static Plan plan(VagrantCeilingSteering.Volume world,AxisAlignedBB body){
        if(!world.knownDry(body)||!world.collisions(interior(body)).isEmpty())return null;
        double up=.15;
        for(var block:world.collisions(body.expand(0,up,0)))up=block.calculateYOffset(body,up);
        if(up>.01)return null;
        for(var toward:new Normal[]{new Normal(0,1),new Normal(1,0),new Normal(0,-1),new Normal(-1,0)}){
            if(!wall(world,body,toward))continue;
            for(double offset:OFFSETS){
                var end=tangent(body,toward,offset);
                var away=end.expand(-toward.x*SIDE_MARGIN,0,-toward.z*SIDE_MARGIN);
                var passed=body.expand(toward.tangentX()*offset,0,toward.tangentZ()*offset);
                if(!empty(world,passed))continue;
                double drop=landing(world,end);
                if(!Double.isFinite(drop)||landing(world,away)!=drop||!continuous(world,end,toward,drop))continue;
                boolean linked=true;
                for(int i=1,n=Math.max(1,(int)Math.ceil(Math.abs(offset)*10));i<=n;i++){
                    if(!wall(world,tangent(body,toward,offset*i/n),toward)){linked=false;break;}
                }
                if(linked)return new Plan(toward,offset,end.minY-drop);
            }
        }
        return null;
    }
    private static boolean continuous(VagrantCeilingSteering.Volume world,AxisAlignedBB end,Normal toward,double drop){
        for(double margin:new double[]{0,-TANGENT_MARGIN,TANGENT_MARGIN}){
            var box=tangent(end,toward,margin);
            double estimated=landing(world,box);
            if(!Double.isFinite(estimated)||Math.abs(estimated-drop)>.001)return false;
            var shaft=box.expand(-toward.x*SIDE_MARGIN,-drop,-toward.z*SIDE_MARGIN);
            if(!empty(world,shaft))return false;
            // Each sampled player's body overlaps enough of the adjacent vertical wall
            // to reacquire the genuine Cotesia contact without relying on block ids.
            for(int i=0,n=Math.max(1,(int)Math.ceil(drop*5));i<=n;i++){
                if(!wall(world,box.offset(0,-drop*i/n,0),toward))return false;
            }
        }
        return true;
    }
    private static AxisAlignedBB tangent(AxisAlignedBB body,Normal toward,double d){
        return body.offset(toward.tangentX()*d,0,toward.tangentZ()*d);
    }
    private static AxisAlignedBB interior(AxisAlignedBB b){return b.grow(-EPS,-EPS,-EPS);}
    private static boolean empty(VagrantCeilingSteering.Volume world,AxisAlignedBB b){
        return world.knownDry(b)&&world.collisions(interior(b)).isEmpty();
    }
    static boolean wall(VagrantCeilingSteering.Volume world,AxisAlignedBB b,Normal toward){
        var side=interior(b).expand(toward.x*.001,0,toward.z*.001);
        if(!world.loaded(side))return false;
        for(var block:world.collisions(side))if(!block.intersects(interior(b)))return true;
        return false;
    }
    static boolean safeNextArc(VagrantCeilingSteering.Volume volume,AxisAlignedBB b,Normal wall,double floor){
        double depth=Math.min(.48,Math.max(0,b.minY-floor));
        var swept=b.expand(-wall.x*.09,-depth,-wall.z*.09);
        return empty(volume,swept)&&wall(volume,b.offset(0,-depth,0),wall);
    }
    private static double landing(VagrantCeilingSteering.Volume world,AxisAlignedBB body){
        double down=-(MAX_DROP+.02);
        var shaft=body.expand(0,down,0);
        if(!world.loaded(shaft))return Double.NaN;
        var blocks=world.collisions(shaft);
        var inset=body.grow(-EPS,0,-EPS);
        for(var block:blocks)down=block.calculateYOffset(inset,down);
        if(-down<.8||-down>MAX_DROP||!world.knownDry(body.expand(0,down,0)))return Double.NaN;
        double floor=body.minY+down;
        double x=(body.minX+body.maxX)*.5,z=(body.minZ+body.maxZ)*.5;
        double wx=(body.maxX-body.minX)*.28,wz=(body.maxZ-body.minZ)*.28;
        for(double[] d:new double[][]{{0,0},{wx,wz},{wx,-wz},{-wx,wz},{-wx,-wz}}){
            boolean supported=false;
            for(var block:blocks)if(Math.abs(block.maxY-floor)<.001&&block.minX<=x+d[0]&&block.maxX>=x+d[0]
                    &&block.minZ<=z+d[1]&&block.maxZ>=z+d[1]){supported=true;break;}
            if(!supported)return Double.NaN;
        }
        return -down;
    }
}
