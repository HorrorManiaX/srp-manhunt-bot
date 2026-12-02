package com.x4yi.automata.manhunt;

import java.util.*;
import net.minecraft.block.*;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.*;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import com.x4yi.automata.navigation.*;
import static com.x4yi.automata.manhunt.SurvivorContinuousPhysics.*;

/** Immutable collision volumes from loaded server chunks. No world access from path workers. */
public final class SurvivorPhysicsSnapshot implements INavigationWorldView, SurvivorTickPhysics.Ground {
    private static final int CAP=3072;
    private record Geometry(Box[] closed,Box[] opened,boolean iron,int buttonFace,double slip,byte medium,int level){}
    private static final Geometry AIR=new Geometry(EMPTY,null,false,-1,.6,SurvivorTickPhysics.NORMAL,-1),SOLID=new Geometry(FULL,null,false,-1,.6,SurvivorTickPhysics.NORMAL,-1),WATER_CELL=new Geometry(EMPTY,null,false,-1,.6,SurvivorTickPhysics.WATER,0);
    private record Section(Geometry[] cells){}
    private static final Section AIR_SECTION=new Section(null);
    private static final Map<World,LinkedHashMap<Long,Section>> CACHE=new WeakHashMap<>();
    private final Map<Long,Section> sections;
    private final INavigationWorldView coarse;
    private final SurvivorTickPhysics.Profile profile;
    private long lastKey=Long.MIN_VALUE;
    private Section last;
    private SurvivorPhysicsSnapshot(INavigationWorldView coarse,Map<Long,Section> sections,SurvivorTickPhysics.Profile profile){this.coarse=coarse;this.sections=sections;this.profile=profile;}
    private static int index(int x,int y,int z){return ((y&15)<<8)|((z&15)<<4)|(x&15);}
    public static boolean cached(World world,long key){var m=CACHE.get(world);return m!=null&&m.containsKey(key);}
    public static void invalidate(World world,BlockPos p){
        var m=CACHE.get(world);if(m==null)return;
        m.remove(PackedPos.packSection(p.getX()>>4,p.getY()>>4,p.getZ()>>4));
        for(EnumFacing f:EnumFacing.values()){BlockPos q=p.offset(f);m.remove(PackedPos.packSection(q.getX()>>4,q.getY()>>4,q.getZ()>>4));}
    }
    public static void unload(World world){CACHE.remove(world);}
    public static void unloadChunk(World world,int x,int z){var m=CACHE.get(world);if(m!=null)m.keySet().removeIf(k->PackedPos.unpackX(k)==x&&PackedPos.unpackZ(k)==z);}
    public static INavigationWorldView wrap(World world,INavigationWorldView coarse,BlockPos start,BlockPos goal,SurvivorTickPhysics.Profile profile){
        var m=CACHE.get(world);
        Map<Long,Section> copy=new HashMap<>();
        if(m!=null){
            int minX=(Math.min(start.getX(),goal.getX())>>4)-2,maxX=(Math.max(start.getX(),goal.getX())>>4)+2;
            int minZ=(Math.min(start.getZ(),goal.getZ())>>4)-2,maxZ=(Math.max(start.getZ(),goal.getZ())>>4)+2;
            int minY=Math.max(0,(Math.min(start.getY(),goal.getY())>>4)-2),maxY=Math.min(15,(Math.max(start.getY(),goal.getY())>>4)+2);
            for(var e:m.entrySet()){long k=e.getKey();int x=PackedPos.unpackX(k),y=PackedPos.unpackY(k),z=PackedPos.unpackZ(k);
                if(x>=minX&&x<=maxX&&z>=minZ&&z<=maxZ&&y>=minY&&y<=maxY)copy.put(k,e.getValue());}
        }
        return new SurvivorPhysicsSnapshot(coarse,copy,profile==null?SurvivorTickPhysics.Profile.VANILLA:profile);
    }
    public static void capture(World world,Chunk chunk,int sy,ExtendedBlockStorage storage){
        long key=PackedPos.packSection(chunk.x,sy,chunk.z);
        Section section=AIR_SECTION;
        if(storage!=null&&!storage.isEmpty()){
            Geometry[] cells=new Geometry[4096];BlockPos.MutableBlockPos pos=new BlockPos.MutableBlockPos();
            for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                IBlockState state=storage.get(x,y,z);pos.setPos((chunk.x<<4)+x,(sy<<4)+y,(chunk.z<<4)+z);
                cells[index(x,y,z)]=captureCell(world,pos,state);
            }
            section=new Section(cells);
        }
        var m=CACHE.computeIfAbsent(world,w->new LinkedHashMap<>(128,.75f,true));m.put(key,section);
        while(m.size()>CAP)m.remove(m.keySet().iterator().next());
    }
    private static Geometry captureCell(World world,BlockPos p,IBlockState state){
        Material material=state.getMaterial();
        if(material==Material.AIR)return AIR;
        if(material==Material.WATER){int level=state.getBlock() instanceof BlockLiquid?state.getValue(BlockLiquid.LEVEL):0;return level==0?WATER_CELL:new Geometry(EMPTY,null,false,-1,.6,SurvivorTickPhysics.WATER,level);}
        if(SurvivorTerrain.hazardous(world,p))return SOLID;
        double slip=state.getBlock().slipperiness;
        Block kind=state.getBlock();
        byte medium=kind==net.minecraft.init.Blocks.SOUL_SAND?SurvivorTickPhysics.SOUL_SAND:
            kind==net.minecraft.init.Blocks.SLIME_BLOCK?SurvivorTickPhysics.SLIME:
            kind==net.minecraft.init.Blocks.BED?SurvivorTickPhysics.BED:
            kind instanceof BlockLadder||kind instanceof BlockVine?SurvivorTickPhysics.LADDER:SurvivorTickPhysics.NORMAL;
        if(state.isFullCube()&&state.isOpaqueCube())return Math.abs(slip-.6)<.0001&&medium==SurvivorTickPhysics.NORMAL?SOLID:new Geometry(FULL,null,false,-1,slip,medium,-1);
        try{
            // Connected collision shapes may inspect neighbours; never force an unloaded chunk.
            for(EnumFacing f:EnumFacing.HORIZONTALS)if(!world.isBlockLoaded(p.offset(f)))return SOLID;
            Block block=state.getBlock();IBlockState actual=state.getActualState(world,p);
            Box[] current=shape(world,p,actual);
            Box[] opened=null;boolean iron=false;int button=-1;
            if(block instanceof BlockDoor&&!actual.getValue(BlockDoor.OPEN)){
                opened=shape(world,p,actual.withProperty(BlockDoor.OPEN,true));iron=material==Material.IRON;
            }else if(block instanceof BlockTrapDoor&&!actual.getValue(BlockTrapDoor.OPEN)){
                opened=shape(world,p,actual.withProperty(BlockTrapDoor.OPEN,true));iron=material==Material.IRON;
            }else if(block instanceof BlockFenceGate&&!actual.getValue(BlockFenceGate.OPEN)){
                opened=shape(world,p,actual.withProperty(BlockFenceGate.OPEN,true));
            }
            if(block instanceof BlockButton)button=actual.getValue(BlockButton.FACING).getIndex();
            if(block instanceof BlockTrapDoor&&actual.getValue(BlockTrapDoor.OPEN)&&world.isBlockLoaded(p.down())){
                var below=world.getBlockState(p.down());
                if(below.getBlock() instanceof BlockLadder&&below.getValue(BlockLadder.FACING)==actual.getValue(BlockTrapDoor.FACING))medium=SurvivorTickPhysics.LADDER;
            }
            if(current.length==0&&opened==null&&button<0&&medium==SurvivorTickPhysics.NORMAL)return AIR;
            return new Geometry(current,opened,iron,button,slip,medium,-1);
        }catch(RuntimeException|LinkageError e){return SOLID;}
    }
    private static Box[] shape(World world,BlockPos p,IBlockState state){
        List<AxisAlignedBB> raw=new ArrayList<>(4);
        AxisAlignedBB query=new AxisAlignedBB(p.getX()-1,p.getY()-1,p.getZ()-1,p.getX()+2,p.getY()+3,p.getZ()+2);
        state.addCollisionBoxToList(world,p,query,raw,null,true);
        if(raw.isEmpty())return EMPTY;
        Box[] out=new Box[raw.size()];for(int i=0;i<out.length;i++){var b=raw.get(i);out[i]=new Box(b.minX-p.getX(),b.minY-p.getY(),b.minZ-p.getZ(),b.maxX-p.getX(),b.maxY-p.getY(),b.maxZ-p.getZ());}
        return out;
    }
    private Geometry geometry(int x,int y,int z){
        if(y<0||y>=256)return SOLID;
        long key=PackedPos.packSection(x>>4,y>>4,z>>4);
        if(key!=lastKey){lastKey=key;last=sections.get(key);}
        if(last==null)return SOLID;
        return last.cells==null?AIR:last.cells[index(x,y,z)];
    }
    @Override public byte getCellType(int x,int y,int z){return coarse.getCellType(x,y,z);}
    @Override public Box[] boxes(int x,int y,int z){return geometry(x,y,z).closed;}
    @Override public double slipperiness(int x,int y,int z){return geometry(x,y,z).slip;}
    @Override public byte material(int x,int y,int z){return geometry(x,y,z).medium;}
    @Override public SurvivorTickPhysics.Profile profile(){return profile;}
    @Override public int fluidLevel(int x,int y,int z){return geometry(x,y,z).level;}
    private boolean reachableButton(int x,int y,int z,Pose from){
        Pose eyes=new Pose(from.x(),from.y()+1.62,from.z());
        for(int by=y-2;by<=y+2;by++)for(int bx=x-2;bx<=x+2;bx++)for(int bz=z-2;bz<=z+2;bz++){
            Geometry b=geometry(bx,by,bz);if(b.buttonFace<0)continue;
            EnumFacing face=EnumFacing.values()[b.buttonFace];
            int sx=bx-face.getXOffset(),sy=by-face.getYOffset(),sz=bz-face.getZOffset();
            if(!poweredNear(x,y,z,bx,by,bz,sx,sy,sz))continue;
            double dx=bx+.5-eyes.x(),dy=by+.5-eyes.y(),dz=bz+.5-eyes.z();
            if(dx*dx+dy*dy+dz*dz>16)continue;
            Pose point=new Pose(bx+.5-face.getXOffset()*.38,by+.5-face.getYOffset()*.38,bz+.5-face.getZOffset()*.38);
            final int fx=bx,fy=by,fz=bz;
            Space sight=(xx,yy,zz)->xx==fx&&yy==fy&&zz==fz?EMPTY:boxes(xx,yy,zz);
            if(ray(sight,eyes,point))return true;
        }
        return false;
    }
    public static boolean poweredNear(int x,int y,int z,int bx,int by,int bz,int sx,int sy,int sz){
        for(int dy=-1;dy<=1;dy++)if(Math.abs(x-bx)+Math.abs(y+dy-by)+Math.abs(z-bz)<=1||Math.abs(x-sx)+Math.abs(y+dy-sy)+Math.abs(z-sz)<=1)return true;
        return false;
    }
    /** Simulate only doors that the agent can physically operate at this edge. */
    public Space passage(Pose from,int x,int y,int z,int nx,int ny,int nz){
        Set<Long> opened=null;
        for(int i=0;i<2;i++)for(int h=0;h<3;h++){
            int xx=i==0?x:nx,yy=(i==0?y:ny)+h-1,zz=i==0?z:nz;
            Geometry g=geometry(xx,yy,zz);if(g.opened==null)continue;
            // Do not open the trapdoor that is currently serving as the floor.
            if(y==ny&&yy<y||yy<Math.min(y,ny)&&i==0)continue;
            if(!g.iron||reachableButton(xx,yy,zz,from)){if(opened==null)opened=new HashSet<>();opened.add(PackedPos.pack(xx,yy,zz));}
        }
        if(opened==null)return this;
        final Set<Long> selected=opened;
        return new SurvivorTickPhysics.Ground(){
            public Box[] boxes(int xx,int yy,int zz){Geometry g=geometry(xx,yy,zz);return g.opened!=null&&selected.contains(PackedPos.pack(xx,yy,zz))?g.opened:g.closed;}
            public double slipperiness(int xx,int yy,int zz){return SurvivorPhysicsSnapshot.this.slipperiness(xx,yy,zz);}
            public byte material(int xx,int yy,int zz){return SurvivorPhysicsSnapshot.this.material(xx,yy,zz);}
            public SurvivorTickPhysics.Profile profile(){return SurvivorPhysicsSnapshot.this.profile;}
            public int fluidLevel(int x,int y,int z){return SurvivorPhysicsSnapshot.this.fluidLevel(x,y,z);}
        };
    }
    public boolean ladder(int x,int y,int z){return coarse.isLadder(x,y,z)||material(x,y,z)==SurvivorTickPhysics.LADDER;}
    public boolean known(int x,int y,int z){return y>=0&&y<256&&sections.containsKey(PackedPos.packSection(x>>4,y>>4,z>>4));}
    static Space liveSpace(World world){return liveSpace(world,SurvivorTickPhysics.Profile.VANILLA);}
    static SurvivorTickPhysics.Ground liveSpace(World world,SurvivorTickPhysics.Profile profile){
        Map<Long,Geometry> local=new HashMap<>();
        return new SurvivorTickPhysics.Ground(){
            private Geometry at(int x,int y,int z){return local.computeIfAbsent(PackedPos.pack(x,y,z),k->{
                BlockPos p=new BlockPos(x,y,z);
                if(y<0||y>=256||!world.isBlockLoaded(p)||!world.getWorldBorder().contains(p))return SOLID;
                return captureCell(world,p,world.getBlockState(p));
            });}
            public Box[] boxes(int x,int y,int z){return at(x,y,z).closed;}
            public double slipperiness(int x,int y,int z){return at(x,y,z).slip;}
            public byte material(int x,int y,int z){return at(x,y,z).medium;}
            public int fluidLevel(int x,int y,int z){return at(x,y,z).level;}
            public SurvivorTickPhysics.Profile profile(){return profile;}
        };
    }
}
