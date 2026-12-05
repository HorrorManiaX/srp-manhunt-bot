package com.x4yi.automata.manhunt;

import java.util.*;
import com.x4yi.automata.navigation.*;
import com.x4yi.automata.manhunt.SurvivorRouteSearch.*;
import it.unimi.dsi.fastutil.longs.Long2FloatMap;
import static com.x4yi.automata.manhunt.SurvivorContinuousPhysics.*;

/** Continuous motion edges on the A* search lattice. Each waypoint stores its real feet Y. */
final class SurvivorPhysicsGraph implements Graph {
    static final byte OPEN_PASSAGE=12;
    private static final int[][] DIR={{1,0},{-1,0},{0,1},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1}};
    private final SurvivorPhysicsSnapshot world;
    private final PathfindingSettings settings;
    private final Long2FloatMap penalties;
    private final Map<Cell,Pose> stances=new HashMap<>();
    private final Cell root;
    private final Pose initial;
    SurvivorPhysicsGraph(SurvivorPhysicsSnapshot world,PathfindingSettings settings,Long2FloatMap penalties,Cell root,Pose initial){
        this.world=world;this.settings=settings;this.penalties=penalties;this.root=root;this.initial=initial;
    }
    private boolean safe(Cell p){
        int x=p.x(),y=p.y(),z=p.z();
        return y>0&&y<254&&world.known(x,y-1,z)&&world.known(x,y+1,z)&&!world.isHazard(x,y,z)&&!world.isHazard(x,y+1,z)&&!world.isHazard(x,y-1,z);
    }
    private Pose center(Cell p){return new Pose(p.x()+.5,p.y(),p.z()+.5);}
    private Pose normal(Cell p){
        if(!stances.containsKey(p))stances.put(p,safe(p)?stance(world,p.x(),p.y(),p.z()):null);
        return stances.get(p);
    }
    private boolean ladder(Cell p){return world.ladder(p.x(),p.y(),p.z());}
    private boolean water(Cell p){return world.isWater(p.x(),p.y(),p.z());}
    private boolean shaft(Cell p){return ladder(p)||world.ladder(p.x(),p.y()-1,p.z());}
    private Space opened(Pose from,Cell a,Cell b){return world.passage(from,a.x(),a.y(),a.z(),b.x(),b.y(),b.z());}
    private Pose physical(Space s,Cell p){return safe(p)?stance(s,p.x(),p.y(),p.z()):null;}
    private Pose source(Cell p,Space s){
        Pose a=physical(s,p);
        if(a!=null)return a;
        if(!safe(p))return null;
        Pose c=center(p);
        if((shaft(p)||water(p)||settings.allowScaffolding()&&world.getCellType(p.x(),p.y()-1,p.z())==BlockCellType.AIR)&&free(s,c))return c;
        return null;
    }
    private void add(List<Edge> out,Cell to,Pose pose,byte action,double cost){
        if(pose==null)return;
        long key=PackedPos.pack(to.x(),to.y(),to.z());
        double penalty=penalties==null?0:Math.max(0,penalties.get(key));
        // One failure is a cost; three confirmed failures temporarily exclude the node.
        // The entity's penalty map decays, so changed terrain can be reconsidered later.
        if(penalty>=240)return;
        out.add(new Edge(to,action,cost+Math.min(60,penalty*.35),pose.y()));
    }
    private Space withBlock(Space s,int x,int y,int z,Box[] boxes){
        return new SurvivorTickPhysics.Ground(){
            public Box[] boxes(int xx,int yy,int zz){return xx==x&&yy==y&&zz==z?boxes:s.boxes(xx,yy,zz);}
            public double slipperiness(int xx,int yy,int zz){return xx==x&&yy==y&&zz==z?.6:s instanceof SurvivorTickPhysics.Ground g?g.slipperiness(xx,yy,zz):.6;}
            public byte material(int xx,int yy,int zz){return xx==x&&yy==y&&zz==z?SurvivorTickPhysics.NORMAL:s instanceof SurvivorTickPhysics.Ground g?g.material(xx,yy,zz):SurvivorTickPhysics.NORMAL;}
            public SurvivorTickPhysics.Profile profile(){return s instanceof SurvivorTickPhysics.Ground g?g.profile():SurvivorTickPhysics.Profile.VANILLA;}
            public int fluidLevel(int xx,int yy,int zz){return xx==x&&yy==y&&zz==z?-1:s instanceof SurvivorTickPhysics.Ground g?g.fluidLevel(xx,yy,zz):-1;}
        };
    }
    @Override public boolean allowsDetour(){return true;}
    @Override public double detourPenalty(Cell cell){return penalties==null?0:Math.max(0,penalties.get(PackedPos.pack(cell.x(),cell.y(),cell.z())));}
    @Override public List<Edge> edges(Cell p){
        List<Edge> out=new ArrayList<>(16);
        Pose hint=normal(p);if(hint==null)hint=center(p);
        boolean atRoot=p.equals(root)&&initial!=null;
        if(atRoot)hint=initial;
        Space src=world;
        Pose from=atRoot&&free(src,hint)?hint:source(p,src);
        if(from==null){src=opened(hint,p,p);from=atRoot&&free(src,hint)?hint:source(p,src);}
        if(from==null){
            // A previous mining edge may have cleared this cell. Replan on real edits.
            return out;
        }
        final int x=p.x(),y=p.y(),z=p.z();
        if(!atRoot&&settings.allowScaffolding()&&!shaft(p)&&!water(p)&&physical(src,p)==null&&world.getCellType(x,y-1,z)==BlockCellType.AIR)
            src=withBlock(src,x,y-1,z,FULL);
        for(int[] d:DIR){
            int nx=x+d[0],nz=z+d[1];boolean diagonal=d[0]!=0&&d[1]!=0;
            double distance=diagonal?Math.sqrt(2):1;
            for(int dy:new int[]{0,1,-1,-2,-3}){
                Cell q=new Cell(nx,y+dy,nz);
                if(!safe(q))continue;
                if(water(q)||water(p)){
                    if(!diagonal&&Math.abs(dy)<=1){Pose swim=water(q)?center(q):normal(q);if(swim!=null&&swept(src,from,swim)&&SurvivorTickPhysics.swims(src,from,swim))add(out,q,swim,PathNodeAction.SWIM,4);}
                    continue;
                }
                Pose to=normal(q);
                Space motion=src;boolean operate=false;
                if(to==null||src!=world){
                    Space door=opened(from,p,q);
                    if(door!=world){motion=door;operate=true;}
                    if(to==null)to=physical(motion,q);
                }
                if(to==null){
                    if(!diagonal&&dy>=-1&&dy<=1&&(water(q)||ladder(q))){
                        Pose c=center(q);
                        if(swept(motion,from,c))add(out,q,c,water(q)?PathNodeAction.SWIM:PathNodeAction.WALK,4);
                    }
                    continue;
                }
                double rise=to.y()-from.y();
                if(rise>1.26+Math.min(3,Math.max(0,world.profile().jumpBoost()))*.6||rise< -2.25)continue;
                boolean altered=world.profile().levitation()>0||Math.abs(world.profile().speed()-.1)>.015
                    ||Math.abs(world.slipperiness(x,y-1,z)-.6)>.02||Math.abs(world.slipperiness(nx,q.y()-1,nz)-.6)>.02;
                boolean walked=Math.abs(rise)<=STEP+.001&&(shaft(p)?swept(motion,from,to):
                    (!altered&&walk(motion,from,to))||SurvivorTickPhysics.reaches(motion,from,to,false,false,false));
                if(!walked&&Math.abs(rise)<=STEP+.001&&motion==world){
                    Space door=opened(from,p,q);
                    if(door!=world){
                        Pose openTarget=physical(door,q);
                        if(openTarget!=null&&walk(door,from,openTarget)){walked=true;operate=true;to=openTarget;motion=door;}
                    }
                }
                if(walked){add(out,q,to,operate?OPEN_PASSAGE:PathNodeAction.WALK,distance+(operate?2:.1*Math.abs(rise)));if(dy==0&&Math.abs(rise)<.04)break;continue;}
                if(!diagonal&&!operate&&rise>STEP&&SurvivorTickPhysics.reaches(motion,from,to,true,false,false)){add(out,q,to,PathNodeAction.JUMP,2.4);continue;}
                if(!diagonal&&!operate&&rise< -STEP&&SurvivorTickPhysics.reaches(motion,from,to,false,false,true)){add(out,q,to,PathNodeAction.FALL,2+Math.abs(rise));continue;}
            }
            if(diagonal)continue;
            // Ghast-style parkour candidates: elevation varies at the landing, and the
            // simulator, not a fixed gap table, decides feasibility.
            if(settings.allowSprintJump()&&!water(p)&&!shaft(p)&&normal(new Cell(nx,y,nz))==null&&normal(new Cell(nx,y+1,nz))==null&&normal(new Cell(nx,y-1,nz))==null)
                for(int n=2;n<=4;n++){
                    for(int delta:new int[]{0,1,-1,-2}){
                        if(n==4&&delta>=0)continue;
                        Cell q=new Cell(x+d[0]*n,y+delta,z+d[1]*n);
                        Pose to=normal(q);
                        if(to!=null&&SurvivorTickPhysics.reaches(src,from,to,true,true,false))
                            add(out,q,to,PathNodeAction.SPRINT_JUMP,n+2+Math.abs(delta)*.5);
                    }
                    if(normal(new Cell(x+d[0]*n,y,z+d[1]*n))!=null)break;
                }
            if(settings.allowScaffolding()&&settings.availableScaffoldBlocks()>0&&!water(p)&&world.getCellType(nx,y-1,nz)==BlockCellType.AIR&&world.isSolidSupport(x,y-1,z)){
                Cell q=new Cell(nx,y,nz);
                if(safe(q)){
                    Space bridge=withBlock(src,nx,y-1,nz,FULL);Pose to=physical(bridge,q);
                    if(to!=null&&walk(bridge,from,to))add(out,q,to,PathNodeAction.BRIDGE,12);
                }
            }
            if(settings.allowBreakThrough()&&!water(p)&&world.isSolidSupport(nx,y-1,nz)){
                byte f=world.getCellType(nx,y,nz),h=world.getCellType(nx,y+1,nz);
                if((f==BlockCellType.SOLID||f==BlockCellType.AIR)&&(h==BlockCellType.SOLID||h==BlockCellType.AIR)&&(f==BlockCellType.SOLID||h==BlockCellType.SOLID)){
                    Cell q=new Cell(nx,y,nz);
                    if(safe(q)){
                        Space cut=withBlock(withBlock(src,nx,y,nz,EMPTY),nx,y+1,nz,EMPTY);
                        Pose to=physical(cut,q);if(to!=null&&walk(cut,from,to))add(out,q,to,PathNodeAction.BREAK_THROUGH,18);
                    }
                }
            }
        }
        if(settings.allowBreakThrough()&&!water(p)&&y>5)for(int[] d:DIR){
            if(d[0]!=0&&d[1]!=0)continue;int nx=x+d[0],nz=z+d[1];
            if(!world.isSolidSupport(nx,y-2,nz))continue;
            boolean valid=true,cutNeeded=false;for(int yy=y-1;yy<=y+1;yy++){byte c=world.getCellType(nx,yy,nz);if(c!=BlockCellType.SOLID&&c!=BlockCellType.AIR){valid=false;break;}cutNeeded|=c==BlockCellType.SOLID;}
            Cell q=new Cell(nx,y-1,nz);if(!valid||!cutNeeded||!safe(q))continue;
            Space cut=withBlock(withBlock(withBlock(src,nx,y-1,nz,EMPTY),nx,y,nz,EMPTY),nx,y+1,nz,EMPTY);
            Pose to=physical(cut,q);if(to!=null&&drop(cut,from,to))add(out,q,to,PathNodeAction.DIG_DESCEND,24);
        }
        for(int dy:new int[]{1,-1}){
            Cell q=new Cell(x,y+dy,z);
            if(!safe(q))continue;
            Pose to=center(q);Space door=opened(from,p,q);
            if((ladder(p)||ladder(q))&&(ladder(q)||dy>0&&ladder(p))&&swept(door,from,to))add(out,q,to,PathNodeAction.CLIMB,1.8);
            else if(water(p)&&water(q)&&swept(src,from,to)&&SurvivorTickPhysics.swims(src,from,to))add(out,q,to,PathNodeAction.SWIM,3);
        }
        if(settings.allowScaffolding()&&settings.availableScaffoldBlocks()>0&&!water(p)&&!shaft(p)&&world.getCellType(x,y,z)==BlockCellType.AIR&&world.isSolidSupport(x,y-1,z)){
            Cell q=new Cell(x,y+1,z);Pose to=center(q);
            if(safe(q)&&swept(src,from,new Pose(from.x(),from.y()+1.25,from.z())))add(out,q,to,PathNodeAction.PILLAR_UP,10);
        }
        return out;
    }
}
