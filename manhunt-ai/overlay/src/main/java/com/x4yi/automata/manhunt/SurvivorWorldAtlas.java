package com.x4yi.automata.manhunt;

import com.x4yi.automata.AutomataMod;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import net.minecraft.block.Block;
import net.minecraft.nbt.*;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.server.MinecraftServer;

/**
 * Shared world-save atlas. Index every existing Anvil region, including unloaded
 * chunks. Detailed block data is decoded on demand off the tick thread.
 * Saved terrain is a planning hint, never permission to walk through a live block.
 * Region files are the persistent backing store: no second copy of the world.
 */
final class SurvivorWorldAtlas {
    private static final Map<WorldServer,Atlas> WORLDS=new WeakHashMap<>();
    private static ExecutorService io;
    private static final int CACHE_CAP=384, MAX_EXPANDED=2048;
    private static final int[][] DIR={{1,0},{-1,0},{0,1},{0,-1}};
    private static synchronized ExecutorService executor(){
        if(io==null||io.isShutdown())io=new ThreadPoolExecutor(2,2,30,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(24),r->{Thread t=new Thread(r,"ManhuntAI-world-atlas");t.setDaemon(true);return t;},
            new ThreadPoolExecutor.AbortPolicy());
        return io;
    }
    private static long key(int x,int z){return ((long)x<<32)|(z&0xffffffffL);}
    private static int x(long k){return (int)(k>>32);}
    private static int z(long k){return (int)k;}
    private static long chunk(BlockPos p){return key(p.getX()>>4,p.getZ()>>4);}
    private record Region(Path file,BitSet chunks){}
    private record Index(Map<Long,Region> regions,int count){
        static final Index EMPTY=new Index(Map.of(),0);
        Region region(int cx,int cz){return regions.get(key(cx>>5,cz>>5));}
        boolean contains(int cx,int cz){Region r=region(cx,cz);return r!=null&&r.chunks.get((cx&31)+(cz&31)*32);}
    }
    /** Server-independent header indexing; no chunk loading, no world objects. */
    private static Index scan(Path dir)throws IOException{
        if(!Files.isDirectory(dir))return Index.EMPTY;
        Map<Long,Region> regions=new HashMap<>();int count=0;
        try(DirectoryStream<Path> files=Files.newDirectoryStream(dir,"r.*.*.mca")){
            for(Path file:files){
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                String[] parts=file.getFileName().toString().split("\\.");
                if(parts.length!=4)continue;
                int rx,rz;try{rx=Integer.parseInt(parts[1]);rz=Integer.parseInt(parts[2]);}catch(NumberFormatException e){continue;}
                BitSet bits=new BitSet(1024);
                try(RandomAccessFile f=new RandomAccessFile(file.toFile(),"r")){
                    if(f.length()<8192)continue;
                    long sectors=f.length()/4096;
                    for(int i=0;i<1024;i++){int loc=f.readInt(),offset=loc>>>8,size=loc&255;
                        if(offset>=2&&size>0&&(long)offset+size<=sectors)bits.set(i);}
                }catch(IOException e){continue;}
                if(!bits.isEmpty()){regions.put(key(rx,rz),new Region(file,bits));count+=bits.cardinality();}
            }
        }
        return new Index(Map.copyOf(regions),count);
    }
    // Runtime registry ids are captured on the server thread. Unknown blocks are
    // opaque in the disk planner; connected mod shapes are resolved by live A*.
    private static byte[] classify(){
        byte[] kinds=new byte[4096]; // 0 unknown/blocked; 1 passable; 2 support; 3 climbable
        kinds[0]=1;
        for(Block b:Block.REGISTRY){
            int id=Block.getIdFromBlock(b);if(id<=0||id>=kinds.length||b.getRegistryName()==null)continue;
            String name=b.getRegistryName().toString();
            try{
                if(name.equals("minecraft:ladder")||name.equals("minecraft:vine"))kinds[id]=3;
                else if(name.startsWith("minecraft:")&&(name.endsWith("_door")||name.equals("minecraft:wooden_door")||name.equals("minecraft:iron_door")||name.equals("minecraft:trapdoor")||name.equals("minecraft:iron_trapdoor")||name.endsWith("_fence_gate")||name.equals("minecraft:fence_gate")||name.equals("minecraft:torch")||name.equals("minecraft:redstone_torch")||name.equals("minecraft:unlit_redstone_torch")||name.equals("minecraft:tallgrass")||name.equals("minecraft:double_plant")||name.equals("minecraft:yellow_flower")||name.equals("minecraft:red_flower")||name.equals("minecraft:carpet")||name.equals("minecraft:snow_layer")))kinds[id]=1;
                else if(!name.contains("parasite")&&!name.contains("infested")&&!name.contains("magma")&&!name.contains("cactus")&&!name.contains("leaves")&&!name.contains("slime")&&!b.getDefaultState().getMaterial().isLiquid()&&(b.getDefaultState().isFullCube()||name.endsWith("_stairs")||name.contains("slab")))kinds[id]=2;
            }catch(RuntimeException|LinkageError ignored){}
        }
        return kinds;
    }
    private static int cell(int lx,int y,int lz){return (y<<8)|(lz<<4)|lx;}
    private static final class Terrain{
        final BitSet stand,climb;
        final SurvivorAtlasTopology topology;
        final long stamp;
        Terrain(BitSet stand,BitSet climb,long stamp){this.stand=stand;this.climb=climb;this.stamp=stamp;this.topology=new SurvivorAtlasTopology(stand,climb);}
        boolean usable(int lx,int y,int lz){return y>0&&y<254&&(stand.get(cell(lx,y,lz))||climb.get(cell(lx,y,lz)));}
    }
    /** Read actual saved block IDs, including Forge's extended ID nibble array. */
    private static Terrain decode(Region r,int cx,int cz,byte[] kinds,long stamp)throws IOException{
        byte[] bytes;int compression;
        try(RandomAccessFile f=new RandomAccessFile(r.file.toFile(),"r")){
            int slot=(cx&31)+(cz&31)*32;f.seek(slot*4L);int loc=f.readInt(),offset=loc>>>8,sectors=loc&255;
            if(offset<2||sectors==0)return null;
            long base=offset*4096L;if(base+5>f.length())return null;
            f.seek(base);int n=f.readInt();
            if(n<2||n>sectors*4096-4||base+4L+n>f.length())return null;
            compression=f.readUnsignedByte();bytes=new byte[n-1];f.readFully(bytes);
        }
        InputStream raw=new ByteArrayInputStream(bytes);
        InputStream inflated=compression==1?new GZIPInputStream(raw):compression==2?new InflaterInputStream(raw):null;
        if(inflated==null)return null;
        NBTTagCompound level;
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(inflated))){
            level=CompressedStreamTools.read(in).getCompoundTag("Level");
        }
        if(!level.hasKey("Sections",9)||level.getInteger("xPos")!=cx||level.getInteger("zPos")!=cz)return null;
        byte[] cells=new byte[65536];Arrays.fill(cells,(byte)1);
        NBTTagList sections=level.getTagList("Sections",10);
        for(int i=0;i<sections.tagCount();i++){
            NBTTagCompound sec=sections.getCompoundTagAt(i);int sy=sec.getByte("Y")&255;
            byte[] blocks=sec.getByteArray("Blocks"),add=sec.getByteArray("Add");
            if(sy>=16||blocks.length!=4096)continue;
            for(int j=0;j<4096;j++){
                int id=blocks[j]&255;
                if(add.length==2048)id|=((add[j>>1]>>>((j&1)*4))&15)<<8;
                cells[(sy<<12)|j]=kinds[id];
            }
        }
        BitSet stand=new BitSet(65536),climb=new BitSet(65536);
        for(int y=1;y<254;y++)for(int lz=0;lz<16;lz++)for(int lx=0;lx<16;lx++){
            int i=cell(lx,y,lz);byte f=cells[i],h=cells[i+256];
            if((f==1||f==3)&&(h==1||h==3)){
                if(cells[i-256]==2)stand.set(i);
                if(f==3||cells[i-256]==3)climb.set(i);
            }
        }
        return new Terrain(stand,climb,stamp);
    }
    private record Gate(int x,int y,int z,int entryY,int component){}
    private record Crossing(long from,long to,Gate gate){}
    private record Route(List<Crossing> crossings,boolean complete){}
    private record Node(long chunk,int height,int component,double cost,double score,Node parent,Crossing crossing){}
    private record State(long chunk,int component){}
    private static final class Atlas{
        final Path directory;
        final byte[] kinds;
        volatile Index index=Index.EMPTY;
        volatile boolean indexed;
        volatile int detailed;
        Future<?> indexing;
        long nextRefresh;
        // Two workers may read different regions. Do not hold the LRU lock during I/O.
        final LinkedHashMap<Long,Terrain> terrain=new LinkedHashMap<>(128,.75f,true);
        Atlas(Path directory,byte[] kinds){this.directory=directory;this.kinds=kinds;}
        void refresh(long now){
            if(indexing!=null&&!indexing.isDone()||now<nextRefresh)return;
            nextRefresh=now+1200;
            try{indexing=executor().submit(()->{
                try{Index next=scan(directory);index=next;indexed=true;}
                catch(IOException|RuntimeException ex){AutomataMod.LOGGER.warn("ManhuntAI atlas index unavailable: {}",directory,ex);}
            });}catch(RejectedExecutionException e){nextRefresh=now+100;}
        }
        Terrain get(Index view,int cx,int cz){
            Region region=view.region(cx,cz);if(region==null||!view.contains(cx,cz))return null;
            long k=key(cx,cz);
            try{
                long stamp=Files.getLastModifiedTime(region.file).toMillis();
                synchronized(terrain){Terrain cached=terrain.get(k);if(cached!=null&&cached.stamp==stamp)return cached;}
                Terrain t=decode(region,cx,cz,kinds,stamp);
                if(t!=null)synchronized(terrain){terrain.put(k,t);while(terrain.size()>CACHE_CAP)terrain.remove(terrain.keySet().iterator().next());detailed=terrain.size();}
                return t;
            }catch(IOException|RuntimeException ex){return null;}
        }
        Collection<Gate> gates(Terrain a,Terrain b,int cx,int cz,int dx,int dz,int prefer,int component){
            Map<Integer,Gate> best=new HashMap<>();Map<Integer,Integer> scores=new HashMap<>();
            for(int y=1;y<254;y++)for(int i=0;i<16;i++){
                int ax=dx==1?15:dx==-1?0:i,az=dz==1?15:dz==-1?0:i;
                int bx=dx==1?0:dx==-1?15:i,bz=dz==1?0:dz==-1?15:i;
                if(a.topology.component(ax,y,az)!=component)continue;
                for(int dy:new int[]{0,1,-1}){
                    int yy=y+dy,comp=b.topology.component(bx,yy,bz);if(comp==0)continue;
                    int s=Math.abs(y-prefer)*3+Math.abs(dy)*4+Math.abs(i-7);
                    if(s<scores.getOrDefault(comp,Integer.MAX_VALUE)){scores.put(comp,s);best.put(comp,new Gate((cx+dx)*16+bx,yy,(cz+dz)*16+bz,y,comp));}
                }
            }
            return best.values();
        }
        Route route(BlockPos start,BlockPos goal,Set<String> blocked){
            Index view=index;long from=chunk(start),to=chunk(goal);
            if(!view.contains(x(from),z(from))||!view.contains(x(to),z(to)))return new Route(List.of(),false);
            PriorityQueue<Node> open=new PriorityQueue<>(Comparator.comparingDouble(Node::score));
            Map<State,Double> best=new HashMap<>();
            Terrain startTerrain=get(view,x(from),z(from)),goalTerrain=get(view,x(to),z(to));
            if(startTerrain==null||goalTerrain==null)return new Route(List.of(),false);
            int startComponent=startTerrain.topology.nearest(start.getX()&15,start.getY(),start.getZ()&15);
            int goalComponent=goalTerrain.topology.nearest(goal.getX()&15,goal.getY(),goal.getZ()&15);
            if(startComponent==0||goalComponent==0)return new Route(List.of(),false);
            Node root=new Node(from,start.getY(),startComponent,0,heuristic(from,to),null,null);open.add(root);
            best.put(new State(from,startComponent),0d);
            Node closest=root;int expanded=0;long until=System.nanoTime()+3_000_000_000L;
            while(!open.isEmpty()&&expanded<MAX_EXPANDED&&System.nanoTime()<until&&!Thread.currentThread().isInterrupted()){
                Node n=open.poll();if(n.cost!=best.getOrDefault(new State(n.chunk,n.component),Double.POSITIVE_INFINITY))continue;
                if(n.chunk==to&&n.component==goalComponent)return path(n,true);
                expanded++;if(heuristic(n.chunk,to)<heuristic(closest.chunk,to))closest=n;
                int cx=x(n.chunk),cz=z(n.chunk);Terrain a=get(view,cx,cz);if(a==null)continue;
                for(int[] d:DIR){
                    int nx=cx+d[0],nz=cz+d[1];long q=key(nx,nz);
                    if(!view.contains(nx,nz)||blocked.contains(edge(n.chunk,q)))continue;
                    Terrain b=get(view,nx,nz);if(b==null)continue;
                    for(Gate g:gates(a,b,cx,cz,d[0],d[1],n.height,n.component)){
                        double cost=n.cost+1+Math.abs(g.entryY-n.height)*.06+Math.abs(g.y-g.entryY)*.08;
                        State state=new State(q,g.component);if(cost>=best.getOrDefault(state,Double.POSITIVE_INFINITY))continue;
                        best.put(state,cost);Crossing crossing=new Crossing(n.chunk,q,g);
                        open.add(new Node(q,g.y,g.component,cost,cost+heuristic(q,to),n,crossing));
                    }
                }
            }
            return closest==root?new Route(List.of(),false):path(closest,false);
        }
    }
    private static double heuristic(long a,long b){return Math.abs((long)x(a)-x(b))+Math.abs((long)z(a)-z(b));}
    private static String edge(long a,long b){return a+":"+b;}
    private static Route path(Node n,boolean complete){
        ArrayList<Crossing> out=new ArrayList<>();for(;n.crossing!=null;n=n.parent)out.add(n.crossing);
        Collections.reverse(out);return new Route(List.copyOf(out),complete);
    }
    private static Atlas atlas(WorldServer world){
        Atlas a=WORLDS.get(world);if(a!=null)return a;
        File root=world.getSaveHandler().getWorldDirectory();
        String folder=world.provider.getSaveFolder();
        Path directory=(folder==null||folder.isEmpty()?root.toPath():root.toPath().resolve(folder)).resolve("region");
        a=new Atlas(directory,classify());WORLDS.put(world,a);return a;
    }
    static void tick(MinecraftServer server){
        for(WorldServer w:server.worlds)if(w!=null)atlas(w).refresh(w.getTotalWorldTime());
    }
    static String status(MinecraftServer server){
        StringJoiner out=new StringJoiner("; ","World atlas: ","");
        for(WorldServer w:server.worlds)if(w!=null){Atlas a=WORLDS.get(w);
            out.add("dim "+w.provider.getDimension()+" "+(a==null||!a.indexed?"indexing":a.index.count+" saved chunks / "+a.index.regions.size()+" regions / "+a.detailed+" decoded chunks"));}
        return out.toString();
    }
    static void clear(){WORLDS.clear();synchronized(SurvivorWorldAtlas.class){if(io!=null){io.shutdownNow();io=null;}}}
    /** Per-agent route cursor, all disk geometry and indexes shared per dimension. */
    static final class Navigator{
        private WorldServer world;
        private BlockPos target,issued;
        private Future<Route> pending;
        private Route route;
        private int cursor,next,failures;
        private Crossing current;
        private final LinkedHashMap<String,Integer> blocked=new LinkedHashMap<>();
        void clear(){
            if(pending!=null)pending.cancel(true);pending=null;route=null;cursor=0;target=null;issued=null;current=null;next=0;failures=0;blocked.clear();world=null;
        }
        boolean owns(BlockPos p){return current!=null&&issued!=null&&issued.equals(p);}
        boolean failed(BlockPos p,int age){
            if(!owns(p))return false;
            if(++failures<3)return true;
            blocked.put(edge(current.from,current.to),age+1200);
            while(blocked.size()>128)blocked.remove(blocked.keySet().iterator().next());
            route=null;issued=null;current=null;cursor=0;failures=0;next=age+10;return true;
        }
        BlockPos next(SurvivorPlayer bot,BlockPos goal){
            if(!(bot.world instanceof WorldServer w))return null;
            int age=bot.ageTicks();BlockPos here=bot.getPosition();
            if(world!=w||target==null||target.distanceSq(goal)>64){clear();world=w;target=goal.toImmutable();}
            Atlas a=atlas(w);a.refresh(w.getTotalWorldTime());
            if(!a.indexed||!a.index.contains(goal.getX()>>4,goal.getZ()>>4))return null;
            blocked.entrySet().removeIf(e->e.getValue()<=age);
            if(pending!=null){
                if(!pending.isDone())return here;
                try{route=pending.get();}catch(InterruptedException e){Thread.currentThread().interrupt();route=null;}catch(ExecutionException|CancellationException e){route=null;}
                pending=null;cursor=0;current=null;issued=null;failures=0;
            }
            if(route!=null){
                long hereChunk=chunk(here);
                while(cursor<route.crossings.size()&&hereChunk==route.crossings.get(cursor).to){cursor++;current=null;issued=null;failures=0;}
                if(cursor<route.crossings.size()){
                    Crossing crossing=route.crossings.get(cursor);
                    if(hereChunk!=crossing.from){route=null;current=null;issued=null;}
                    else{
                        current=crossing;Gate g=crossing.gate;
                        BlockPos aim=new BlockPos(g.x,g.y,g.z);
                        if(!w.isBlockLoaded(aim)){
                            SurvivorChunkLoader.loadOne(w,x(crossing.to),z(crossing.to),false);
                            if(!w.isBlockLoaded(aim))return here;
                        }
                        if(issued!=null&&w.isBlockLoaded(issued)&&SurvivorTerrain.stand(w,issued))return issued;
                        // Verify real geometry before issuing a crossing; try nearby alternatives
                        // if a player changed the saved doorway or the block was a custom shape.
                        BlockPos best=null;double score=Double.POSITIVE_INFINITY;
                        for(int dy:new int[]{0,1,-1,2,-2,3,-3})for(int shift:new int[]{0,1,-1,2,-2,3,-3,4,-4}){
                            BlockPos q=x(crossing.from)!=x(crossing.to)?aim.add(0,dy,shift):aim.add(shift,dy,0);
                            if(chunk(q)!=crossing.to||!w.getWorldBorder().contains(q)||!SurvivorTerrain.stand(w,q))continue;
                            double cost=q.distanceSq(aim);if(cost<score){score=cost;best=q;}
                        }
                        if(best!=null){issued=best;return best;}
                        issued=aim;failed(aim,age);return here;
                    }
                }else{boolean complete=route.complete;route=null;issued=null;current=null;cursor=0;if(complete)return null;}
            }
            if(age<next)return null;
            if(!a.index.contains(here.getX()>>4,here.getZ()>>4))return null;
            next=age+40;Set<String> exclusions=Set.copyOf(blocked.keySet());BlockPos start=here.toImmutable(),end=goal.toImmutable();
            try{pending=executor().submit(()->a.route(start,end,exclusions));return here;}
            catch(RejectedExecutionException e){return null;}
        }
    }
}
