package com.x4yi.automata.manhunt;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import com.x4yi.automata.navigation.*;
import com.x4yi.automata.manhunt.SurvivorRouteSearch.*;
import it.unimi.dsi.fastutil.longs.Long2FloatMap;

/** Automatone-style per-entity navigation context, backed by the immutable server snapshot.
 * The adapted Baritone search cannot access the client or mutate a world from a worker.
 */
public final class SurvivorServerNavigation {
    private static final int[][] CARDINAL={{1,0},{-1,0},{0,1},{0,-1}};
    private SurvivorServerNavigation(){}
    private static boolean clear(byte c){return c==BlockCellType.AIR||c==BlockCellType.DOOR_CLOSED||c==BlockCellType.LADDER||SurvivorSpatialPolicy.panel(c);}
    private static boolean support(byte c){return c==BlockCellType.SOLID||c==BlockCellType.UNBREAKABLE||c==SurvivorSpatialPolicy.CEILING;}
    public static boolean stance(byte feet,byte head,byte below,byte above){
        return (clear(feet)||SurvivorSpatialPolicy.low(feet))&&clear(head)
            &&(feet!=SurvivorSpatialPolicy.STEP||clear(above))
            &&below!=BlockCellType.HAZARD&&(support(below)||SurvivorSpatialPolicy.low(feet));
    }
    private static boolean body(INavigationWorldView w,int x,int y,int z){
        if(y<1||y>253)return false;
        byte f=w.getCellType(x,y,z),h=w.getCellType(x,y+1,z);
        return (clear(f)||SurvivorSpatialPolicy.low(f))&&clear(h)
            &&(f!=SurvivorSpatialPolicy.STEP||clear(w.getCellType(x,y+2,z)))&&!w.isHazard(x,y-1,z);
    }
    private static boolean passage(INavigationWorldView w,int x,int y,int z,int nx,int ny,int nz){
        int dx=nx-x,dz=nz-z;
        for(int h=0;h<2;h++)if(!SurvivorSpatialPolicy.crosses(w.getCellType(x,y+h,z),w.getCellType(nx,ny+h,nz),dx,dz))return false;
        return true;
    }
    private static boolean water(INavigationWorldView w,int x,int y,int z){return y>0&&y<254&&w.isWater(x,y,z)&&w.isPassable(x,y+1,z)&&!w.isHazard(x,y+1,z)&&!w.isHazard(x,y-1,z);}
    private static boolean openAir(INavigationWorldView w,int x,int y,int z){return w.getCellType(x,y,z)==BlockCellType.AIR;}
    private static boolean stand(INavigationWorldView w,int x,int y,int z){
        return body(w,x,y,z)&&(support(w.getCellType(x,y-1,z))||SurvivorSpatialPolicy.low(w.getCellType(x,y,z)));
    }
    private static void add(List<Edge> out,Long2FloatMap penalties,int x,int y,int z,byte action,double cost){
        double penalty=penalties==null?0:Math.max(0,penalties.get(PackedPos.pack(x,y,z)));
        if(penalty>=240)return;
        out.add(new Edge(new Cell(x,y,z),action,cost+Math.min(60,penalty*.35)));
    }
    private static boolean breakable(INavigationWorldView w,int x,int y,int z){return w.isPassable(x,y,z)||w.getCellType(x,y,z)==BlockCellType.SOLID;}
    private static List<Edge> edges(INavigationWorldView w,Cell p,Long2FloatMap penalties,PathfindingSettings settings){
        List<Edge> out=new ArrayList<>(8);
        int x=p.x(),y=p.y(),z=p.z();
        for(int[] d:CARDINAL){
            int nx=x+d[0],nz=z+d[1];
            if(!passage(w,x,y,z,nx,y,nz))continue;
            if(water(w,nx,y,nz)&&!w.isWater(nx,y+1,nz)){
                add(out,penalties,nx,y,nz,PathNodeAction.SWIM,4);
            }else if(water(w,x,y,z)&&stand(w,nx,y+1,nz)){
                add(out,penalties,nx,y+1,nz,PathNodeAction.SWIM,5);
            }else if(stand(w,nx,y,nz)||w.isLadder(nx,y,nz)&&body(w,nx,y,nz)){
                add(out,penalties,nx,y,nz,PathNodeAction.WALK,1+(w.isClosedDoor(nx,y,nz)?1.5:0));
            }else if(w.isPassable(x,y+2,z)&&stand(w,nx,y+1,nz)&&!w.isClosedDoor(nx,y+1,nz)&&!w.isClosedDoor(nx,y+2,nz)){
                add(out,penalties,nx,y+1,nz,PathNodeAction.JUMP,1.5);
            }else if(body(w,nx,y,nz)&&stand(w,nx,y-1,nz)&&!w.isClosedDoor(nx,y-1,nz)&&!w.isClosedDoor(nx,y,nz)){
                add(out,penalties,nx,y-1,nz,PathNodeAction.FALL,1.5);
            }else if(settings.allowScaffolding()&&settings.availableScaffoldBlocks()>0&&body(w,nx,y,nz)&&w.getCellType(nx,y-1,nz)==BlockCellType.AIR){
                add(out,penalties,nx,y,nz,PathNodeAction.BRIDGE,12);
            }else if(settings.allowBreakThrough()&&w.isSolidSupport(nx,y-1,nz)&&breakable(w,nx,y,nz)&&breakable(w,nx,y+1,nz)
                &&!w.isWater(nx,y,nz)&&!w.isWater(nx,y+1,nz)&&!w.isHazard(nx,y-1,nz)){
                add(out,penalties,nx,y,nz,PathNodeAction.BREAK_THROUGH,18);
            }
            if(settings.allowBreakThrough()&&y>5&&w.isSolidSupport(nx,y-2,nz)
                &&breakable(w,nx,y-1,nz)&&breakable(w,nx,y,nz)&&breakable(w,nx,y+1,nz)
                &&!w.isWater(nx,y-1,nz)&&!w.isWater(nx,y,nz)&&!w.isWater(nx,y+1,nz)
                &&!w.isHazard(nx,y-1,nz)&&!w.isHazard(nx,y,nz)&&!w.isHazard(nx,y+1,nz)&&!w.isHazard(nx,y-2,nz))
                add(out,penalties,nx,y-1,nz,PathNodeAction.DIG_DESCEND,24);
        }
        // Collision-checked diagonals: both orthogonal corridors must be open.
        for(int dx:new int[]{-1,1})for(int dz:new int[]{-1,1}){
            if(stand(w,x+dx,y,z+dz)&&stand(w,x+dx,y,z)&&stand(w,x,y,z+dz)
                &&passage(w,x,y,z,x+dx,y,z)&&passage(w,x,y,z,x,y,z+dz)&&passage(w,x+dx,y,z,x+dx,y,z+dz)&&passage(w,x,y,z+dz,x+dx,y,z+dz)
                &&!w.isClosedDoor(x+dx,y,z)&&!w.isClosedDoor(x,y,z+dz)&&!w.isClosedDoor(x+dx,y,z+dz))
                add(out,penalties,x+dx,y,z+dz,PathNodeAction.WALK,Math.sqrt(2));
        }
        // Surface swimming and a submerged ascent, never a planned underwater tunnel.
        if(water(w,x,y,z)&&water(w,x,y+1,z))add(out,penalties,x,y+1,z,PathNodeAction.SWIM,3);
        if(settings.allowSprintJump()&&stand(w,x,y,z)&&openAir(w,x,y+2,z)){
            for(int[] d:CARDINAL){
                for(int length=1;length<=3;length++){
                    int nx=x+d[0]*length,nz=z+d[1]*length;
                    if(!openAir(w,nx,y,nz)||!openAir(w,nx,y+1,nz)||!openAir(w,nx,y+2,nz)||w.isHazard(nx,y-1,nz))break;
                    if(w.isSolidSupport(nx,y-1,nz)){
                        if(length>=2)add(out,penalties,nx,y,nz,PathNodeAction.SPRINT_JUMP,length+1.8);
                        break;
                    }
                }
            }
        }
        if(settings.allowScaffolding()&&settings.availableScaffoldBlocks()>0&&w.getCellType(x,y,z)==BlockCellType.AIR&&w.isSolidSupport(x,y-1,z)&&body(w,x,y+1,z)&&openAir(w,x,y+1,z)&&openAir(w,x,y+2,z))add(out,penalties,x,y+1,z,PathNodeAction.PILLAR_UP,10);
        if(w.isLadder(x,y,z)){
            if(body(w,x,y+1,z)&&w.isLadder(x,y+1,z))add(out,penalties,x,y+1,z,PathNodeAction.CLIMB,1.6);
            if(body(w,x,y-1,z)&&w.isLadder(x,y-1,z))add(out,penalties,x,y-1,z,PathNodeAction.CLIMB,1.4);
        }
        return out;
    }
    public static PathResult find(INavigationWorldView w,int sx,int sy,int sz,int gx,int gy,int gz,
                                  PathfindingSettings settings,AtomicBoolean cancelled,Long2FloatMap penalties){
        return find(w,sx,sy,sz,new SurvivorGoals.Block(new Cell(gx,gy,gz)),settings,cancelled,penalties);
    }
    public static PathResult find(INavigationWorldView w,int sx,int sy,int sz,SurvivorGoals.Goal goal,
                                  PathfindingSettings settings,AtomicBoolean cancelled,Long2FloatMap penalties){
        return find(w,sx,sy,sz,goal,settings,cancelled,penalties,null);
    }
    public static PathResult find(INavigationWorldView w,int sx,int sy,int sz,SurvivorGoals.Goal goal,PathfindingSettings settings,AtomicBoolean cancelled,Long2FloatMap penalties,SurvivorContinuousPhysics.Pose initial){
        long start=System.nanoTime();
        SurvivorPhysicsGraph physics=w instanceof SurvivorPhysicsSnapshot snapshot?new SurvivorPhysicsGraph(snapshot,settings,penalties,new Cell(sx,sy,sz),initial):null;
        Graph graph=physics==null?p->edges(w,p,penalties,settings):physics;
        Route route=SurvivorRouteSearch.find(graph,new Cell(sx,sy,sz),goal,
            Math.min(32768,settings.maxExpandedNodes()),Math.min(320_000_000L,settings.maxDurationNanos()),()->cancelled!=null&&cancelled.get(),settings.allowScaffolding()?settings.availableScaffoldBlocks():0);
        if(cancelled!=null&&cancelled.get())return PathResult.EMPTY;
        if(route.steps().isEmpty())return new PathResult(new long[0],new byte[0],route.complete(),route.expanded(),System.nanoTime()-start);
        long[] positions=new long[route.steps().size()];byte[] actions=new byte[positions.length];double[] heights=new double[positions.length];
        for(int i=0;i<positions.length;i++){
            Edge e=route.steps().get(i);Cell p=e.to();positions[i]=PackedPos.pack(p.x(),p.y(),p.z());actions[i]=e.action();heights[i]=e.feetY();
        }
        return new PathResult(positions,actions,route.complete(),route.expanded(),System.nanoTime()-start,heights);
    }
}
