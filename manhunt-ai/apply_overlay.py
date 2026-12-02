#!/usr/bin/env python3
from pathlib import Path
import shutil
import sys

overlay=Path(__file__).resolve().parent / 'overlay'
target=Path(sys.argv[1]).resolve()
if not (target / 'build.gradle').is_file():
    raise SystemExit('Expected upstream Automata checkout')
shutil.copytree(overlay, target, dirs_exist_ok=True)
mod=target/'src/main/java/com/x4yi/automata/AutomataMod.java'
s=mod.read_text(encoding='utf-8')
changes=[
('event.registerServerCommand(new CommandAutomata());',
 'event.registerServerCommand(new CommandAutomata());\n        event.registerServerCommand(com.x4yi.automata.manhunt.SurvivorService.INSTANCE);\n        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(com.x4yi.automata.manhunt.SurvivorService.INSTANCE);'),
('PathfindingExecutor.shutdown();',
 'com.x4yi.automata.manhunt.SurvivorService.INSTANCE.shutdown(net.minecraftforge.fml.common.FMLCommonHandler.instance().getMinecraftServerInstance());\n        net.minecraftforge.common.MinecraftForge.EVENT_BUS.unregister(com.x4yi.automata.manhunt.SurvivorService.INSTANCE);\n        PathfindingExecutor.shutdown();')
]
for before, after in changes:
    if s.count(before)!=1:
        raise SystemExit('Unexpected upstream lifecycle: '+before)
    s=s.replace(before,after,1)
mod.write_text(s,encoding='utf-8')

# Keep the upstream default behavior intact; enable ladder edges only for Manhunt's explicit settings.
def patch(relative, changes):
    f=target/'src/main/java/com/x4yi/automata'/relative
    source=f.read_text(encoding='utf-8')
    for before,after in changes:
        if source.count(before)!=1:
            raise SystemExit('Unexpected upstream navigation anchor: '+relative+' '+before[:90])
        source=source.replace(before,after,1)
    f.write_text(source,encoding='utf-8')

patch('navigation/PathfindingSettings.java', [
    ('long maxDurationNanos) {','long maxDurationNanos, boolean allowClimbing) {'),
    ('    public static PathfindingSettings defaults(','''    public PathfindingSettings(boolean allowBreakThrough,boolean allowSprintJump,boolean allowScaffolding,int maxExpandedNodes,int maxFallDistance,int availableScaffoldBlocks,long maxDurationNanos) {
        this(allowBreakThrough,allowSprintJump,allowScaffolding,maxExpandedNodes,maxFallDistance,availableScaffoldBlocks,maxDurationNanos,false);
    }

    public static PathfindingSettings defaults(''')
])
patch('navigation/BlockCellType.java', [('    private BlockCellType()', '    public static final byte LADDER = 8;\n\n    private BlockCellType()')])
patch('navigation/PathNodeAction.java', [('    private PathNodeAction()', '    public static final byte CLIMB = 9;\n    public static final byte SWIM = 10;\n    public static final byte DIG_DESCEND = 11;\n\n    private PathNodeAction()')])
patch('movement/CellClassifier.java', [
    ('if (isDoorOrGate(state) && mat != Material.IRON) {', 'if (isDoorOrGate(state)) {\n            if (state.getBlock() instanceof BlockDoor) state = state.getActualState(world, pos);'),
    ('return BlockCellType.DOOR_CLOSED;', 'return mat == Material.IRON ? BlockCellType.UNBREAKABLE : BlockCellType.DOOR_CLOSED;'),
    ('    public static byte classify(World world, BlockPos pos, IBlockState state) {','    public static byte classify(World world, BlockPos pos, IBlockState state) {\n        if (state.getBlock() instanceof net.minecraft.block.BlockLadder) return BlockCellType.LADDER;'),
    ('return cell == BlockCellType.AIR || cell == BlockCellType.WATER;', 'return cell == BlockCellType.AIR || cell == BlockCellType.WATER || cell == BlockCellType.LADDER;')
])
patch('navigation/INavigationWorldView.java', [
    ('cell == BlockCellType.DOOR_CLOSED;', 'cell == BlockCellType.DOOR_CLOSED || cell == BlockCellType.LADDER;'),
    ('    default boolean isClosedDoor(', '    default boolean isLadder(int x,int y,int z) { return getCellType(x,y,z)==BlockCellType.LADDER; }\n\n    default boolean isClosedDoor(')
])
patch('navigation/AutomatonPathfinder.java',[
    ('        if (world.isWater(cx, cy, cz)) {','''        if(settings.allowClimbing() && world.isLadder(cx,cy,cz)){
            if(world.isLadder(cx,cy+1,cz) && hasBodyClearance(world,cx,cy+1,cz))
                offerNode(world,buf,parentKey,cx,cy+1,cz,currentG+1.6F,PathNodeAction.CLIMB,goalX,goalY,goalZ);
            if(world.isLadder(cx,cy-1,cz) && hasBodyClearance(world,cx,cy-1,cz))
                offerNode(world,buf,parentKey,cx,cy-1,cz,currentG+1.3F,PathNodeAction.CLIMB,goalX,goalY,goalZ);
        }
        if (world.isWater(cx, cy, cz)) {'''),
    ('if (canStandAt(world, nx, cy, nz)) {','if (canStandAt(world, nx, cy, nz) || settings.allowClimbing() && world.isLadder(nx,cy,nz) && hasBodyClearance(world,nx,cy,nz)) {'),
    ('private static final float COST_EDGE_HAZARD_PENALTY = 0.4F;', 'private static final float COST_EDGE_HAZARD_PENALTY = 2.5F;'),
    ('private static final float COST_WATER_PENALTY = 5.5F;', 'private static final float COST_WATER_PENALTY = 8.0F;'),
    ('        if (buf.activePenalties != null && buf.activePenalties.get(PackedPos.pack(x, y, z)) > 0.0F) {','        if (edgeHazardPenalty(world,x,y,z)>0.0F) return false;\n        if (buf.activePenalties != null && buf.activePenalties.get(PackedPos.pack(x, y, z)) > 0.0F) {')
])

# Manhunt agents deliberately use only conservative one-block gaps, not diagonal long parkour.
patch('navigation/AutomatonPathfinder.java', [
    ('int maxGap = hasRunup ? 4 : 2;', 'int maxGap = settings.allowClimbing() ? 1 : hasRunup ? 4 : 2;'),
    ('if (settings.allowSprintJump() && world.isPassable(cx, cy + 2, cz)) {\n            tryDiagonalParkourJumps', 'if (settings.allowSprintJump() && !settings.allowClimbing() && world.isPassable(cx, cy + 2, cz)) {\n            tryDiagonalParkourJumps')
])

# Server-only deployment: retain AI and pathfinding, never register upstream content or X4UI channels.
mod.write_text('''package com.x4yi.automata;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppingEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.common.MinecraftForge;
import com.x4yi.automata.manhunt.SurvivorService;
import com.x4yi.automata.navigation.PathfindingExecutor;
@Mod(modid=AutomataMod.MOD_ID,name=AutomataMod.MOD_NAME,version=AutomataMod.VERSION,acceptableRemoteVersions="*",serverSideOnly=true)
public class AutomataMod {
    public static final String MOD_ID="@{MOD_ID}";
    public static final String MOD_NAME="@{MOD_NAME}";
    public static final String VERSION="@{MOD_VERSION}";
    public static final Logger LOGGER=LogManager.getLogger(MOD_NAME);
    @Mod.Instance(MOD_ID) public static AutomataMod instance;
    @Mod.EventHandler public void preInit(net.minecraftforge.fml.common.event.FMLPreInitializationEvent event){com.x4yi.automata.manhunt.SurvivorChunkLoader.register(this);com.x4yi.automata.ai.jobs.ModdedOreCatalog.init(event.getModConfigurationDirectory());}
    @Mod.EventHandler public void serverStarting(FMLServerStartingEvent event){
        event.registerServerCommand(SurvivorService.INSTANCE);
        MinecraftForge.EVENT_BUS.register(SurvivorService.INSTANCE);
        event.registerServerCommand(new com.x4yi.automata.manhunt.SurvivorParticipantsCommand());
        event.registerServerCommand(new com.x4yi.automata.manhunt.SurvivorReinforceCommand());
        LOGGER.info("Manhunt AI server-only: no custom registry entries or UI channels");
    }
    @Mod.EventHandler public void serverStopping(FMLServerStoppingEvent event){
        try{SurvivorService.INSTANCE.shutdown(FMLCommonHandler.instance().getMinecraftServerInstance());}
        finally{MinecraftForge.EVENT_BUS.unregister(SurvivorService.INSTANCE);PathfindingExecutor.shutdown();}
    }
}
''',encoding='utf-8')
# Keep only cache invalidation as an automatic event subscriber. Original UI, registry,
# compatibility and automaton event hooks must never load without their optional libraries.
import re
java_root=target/'src/main/java/com/x4yi/automata'
for f in java_root.rglob('*.java'):
    if f.name=='WorldCacheManager.java':
        continue
    old=f.read_text(encoding='utf-8')
    new=re.sub(r'(?m)^\s*@(?:Mod\.)?EventBusSubscriber\([^\n]*\)\s*\n','\n',old)
    new=re.sub(r'(?m)^\s*@WailaPlugin\s*\n','\n',new)
    new=re.sub(r'(?m)^\s*@JEIPlugin\s*\n','\n',new)
    new=re.sub(r'(?m)^\s*@Config\(modid = AutomataMod.MOD_ID, name = AutomataMod.MOD_ID\)\s*\n','\n',new)
    if old!=new:f.write_text(new,encoding='utf-8')
# Forge automatically discovers JSON recipes even without the original registry handlers.
# These upstream recipes refer to unregistered Automata items and must not enter the server registry.
recipes=target/'src/main/resources/assets/automata/recipes'
if recipes.exists():
    shutil.rmtree(recipes)
# X4UI is used only to compile dormant upstream classes; it is not a runtime mod dependency.
gradle=target/'build.gradle'
s=gradle.read_text(encoding='utf-8')
# Upstream GUI unit tests still require X4UI on their compile/runtime classpath.
# implementation is a Gradle build dependency, not a bundled or mandatory Forge mod dependency.
# Keep it unchanged for the upstream test suite.
s += """
// Bundle private standalone extractor libraries; do not expose them to the mod classloader.
configurations { manhuntExtract }
dependencies {
    manhuntExtract 'io.airlift:aircompressor:0.27'
    manhuntExtract 'org.apache.commons:commons-compress:1.28.0'
    compileOnly 'io.airlift:aircompressor:0.27'
    compileOnly 'org.apache.commons:commons-compress:1.28.0'
}
tasks.named('jar') {
    from(configurations.manhuntExtract) { into 'META-INF/manhunt-extract' }
}
tasks.register('manhuntExtractClasspath') {
    doLast { println configurations.manhuntExtract.asPath }
}
"""
gradle.write_text(s,encoding='utf-8')

patch('navigation/WorldCacheManager.java', [('byte base = com.x4yi.automata.movement.CellClassifier.classify(world, pos, state);','byte base = com.x4yi.automata.manhunt.SurvivorTerrain.snapshotCell(world, pos, state, com.x4yi.automata.movement.CellClassifier.classify(world, pos, state));')])

# Per-survivor server path engine: no client Baritone bootstrap or Fabric mixins.
# Use the ported search first on immutable snapshots, with legacy parkour fallback.
patch('navigation/PathfindingExecutor.java', [
    ('PathResult result = AutomatonPathfinder.findPath(', '''PathResult result = settings.allowClimbing()
                        ? com.x4yi.automata.manhunt.SurvivorServerNavigation.find(snapshot,
                            start.getX(), start.getY(), start.getZ(), goal.getX(), goal.getY(), goal.getZ(),
                            settings, cancelled, nodePenalties)
                        : PathResult.EMPTY;
                if (result.isEmpty() && !cancelled.get()) result = AutomatonPathfinder.findPath(''')
])

# Goal-aware live server submissions share the existing bounded queue, cancellation
# and immutable snapshots. The anchor only controls snapshot coverage, not success.
patch('navigation/PathfindingExecutor.java', [
    ('''        if (world.isRemote) {
            return CompletableFuture.completedFuture(PathResult.EMPTY);
        }
        long benchCacheStart''','''        return submitServerGoal(world,start,goal,cacheChunkRadius,settings,cancelled,nodePenalties,null);
    }

    public static CompletableFuture<PathResult> submitServerGoal(
            World world, BlockPos start, BlockPos goal, int cacheChunkRadius,
            PathfindingSettings settings, AtomicBoolean cancelled,
            it.unimi.dsi.fastutil.longs.Long2FloatMap nodePenalties,
            com.x4yi.automata.manhunt.SurvivorGoals.Goal searchGoal) {
        if (world.isRemote) {
            return CompletableFuture.completedFuture(PathResult.EMPTY);
        }
        long benchCacheStart'''),
    ('new PathTask(snapshot, start, goal, settings, cancelled, future, nodePenalties)',
     'new PathTask(snapshot, start, goal, settings, cancelled, future, nodePenalties, searchGoal)'),
    ('private final BlockPos goal;',
     'private final BlockPos goal;\n        private final com.x4yi.automata.manhunt.SurvivorGoals.Goal searchGoal;'),
    ('''                it.unimi.dsi.fastutil.longs.Long2FloatMap nodePenalties) {
            this.snapshot''',
     '''                it.unimi.dsi.fastutil.longs.Long2FloatMap nodePenalties,
                com.x4yi.automata.manhunt.SurvivorGoals.Goal searchGoal) {
            this.searchGoal = searchGoal;
            this.snapshot'''),
    ('''PathResult result = settings.allowClimbing()''',
     '''PathResult result = searchGoal != null
                        ? com.x4yi.automata.manhunt.SurvivorServerNavigation.find(snapshot,
                            start.getX(), start.getY(), start.getZ(), searchGoal,
                            settings, cancelled, nodePenalties)
                        : settings.allowClimbing()'''),
    ('if (result.isEmpty() && !cancelled.get()) result = AutomatonPathfinder.findPath(',
     'if (!settings.allowClimbing() && searchGoal == null && result.isEmpty() && !cancelled.get()) result = AutomatonPathfinder.findPath(')
])

# Capture exact multi-box geometry alongside the bounded upstream section cache.
patch('navigation/WorldCacheManager.java', [
    ('MAX_SECTIONS_CACHED_PER_CALL = 4','MAX_SECTIONS_CACHED_PER_CALL = 8'),
    ('MAX_SECTIONS_PER_SERVER_TICK = 6','MAX_SECTIONS_PER_SERVER_TICK = 8')
])
# The pinned upstream has two identical vertical-bound expressions (capture and copy).
# Change both together so a geometry section is not known in one snapshot and absent in the other.
cachefile=target/'src/main/java/com/x4yi/automata/navigation/WorldCacheManager.java'
cachetext=cachefile.read_text(encoding='utf-8')
for before,after in [
    ('(Math.min(start.getY(), goal.getY()) - 16) >> 4','(Math.min(start.getY(), goal.getY()) - 32) >> 4'),
    ('(Math.max(start.getY(), goal.getY()) + 16) >> 4','(Math.max(start.getY(), goal.getY()) + 32) >> 4')]:
    if cachetext.count(before)!=2:
        raise SystemExit('Unexpected upstream corridor vertical bounds: '+before)
    cachetext=cachetext.replace(before,after)
cachefile.write_text(cachetext,encoding='utf-8')
patch('navigation/WorldCacheManager.java', [
    ('if (cache.needsRefresh(key, nowTick, refreshInterval)) {','if (cache.needsRefresh(key, nowTick, refreshInterval) || !com.x4yi.automata.manhunt.SurvivorPhysicsSnapshot.cached(world,key)) {'),
    ('ExtendedBlockStorage storage = storageArray[sectionY];','ExtendedBlockStorage storage = storageArray[sectionY];\n        com.x4yi.automata.manhunt.SurvivorPhysicsSnapshot.capture(world,chunk,sectionY,storage);'),
    ('public static void invalidateBlock(World world, BlockPos pos) {','public static void invalidateBlock(World world, BlockPos pos) {\n        if(!world.isRemote)com.x4yi.automata.manhunt.SurvivorPhysicsSnapshot.invalidate(world,pos);'),
    ('Chunk chunk = event.getChunk();','Chunk chunk = event.getChunk();\n        com.x4yi.automata.manhunt.SurvivorPhysicsSnapshot.unloadChunk(world,chunk.x,chunk.z);'),
    ('DIMENSION_CACHES.remove(world.provider.getDimension());','DIMENSION_CACHES.remove(world.provider.getDimension());\n            com.x4yi.automata.manhunt.SurvivorPhysicsSnapshot.unload(world);'),
    ('budget -= refreshStartChunk(world, cache, start.getX() >> 4, start.getZ() >> 4, minSy, maxSy, nowTick, budget);','budget -= refreshStartChunk(world, cache, start.getX() >> 4, start.getZ() >> 4, Math.max(minSy,(start.getY()>>4)-1), Math.min(maxSy,(start.getY()>>4)+1), nowTick, budget);')
])
patch('navigation/PathfindingExecutor.java', [
    ('INavigationWorldView snapshot = WorldCacheManager.createCorridorSnapshotView(world, start, goal, cacheChunkRadius);','INavigationWorldView snapshot = WorldCacheManager.createCorridorSnapshotView(world, start, goal, cacheChunkRadius);\n        if(settings.allowClimbing())snapshot=com.x4yi.automata.manhunt.SurvivorPhysicsSnapshot.wrap(world,snapshot,start,goal,physicsProfile);')
])
patch('navigation/PathResult.java', [
    ('private final long elapsedNanos;','private final long elapsedNanos;\n    private double[] feetHeights;'),
    ('    public boolean isEmpty() {','    public PathResult(long[] steps,byte[] actions,boolean complete,int expanded,long elapsed,double[] heights){\n        this(steps,actions,complete,expanded,elapsed);this.feetHeights=heights.clone();\n    }\n    public double getFeetY(int index){return feetHeights==null?Double.NaN:feetHeights[index];}\n\n    public boolean isEmpty() {')
])

# Carry the real initial pose, not just its rounded block, to the physics worker.
patch('navigation/PathfindingExecutor.java', [
    ('''            com.x4yi.automata.manhunt.SurvivorGoals.Goal searchGoal) {
        if (world.isRemote) {''','''            com.x4yi.automata.manhunt.SurvivorGoals.Goal searchGoal) {
        return submitServerGoal(world,start,goal,cacheChunkRadius,settings,cancelled,nodePenalties,searchGoal,null,null);
    }

    public static CompletableFuture<PathResult> submitServerGoal(
            World world, BlockPos start, BlockPos goal, int cacheChunkRadius,
            PathfindingSettings settings, AtomicBoolean cancelled,
            it.unimi.dsi.fastutil.longs.Long2FloatMap nodePenalties,
            com.x4yi.automata.manhunt.SurvivorGoals.Goal searchGoal,
            com.x4yi.automata.manhunt.SurvivorContinuousPhysics.Pose initial,
            com.x4yi.automata.manhunt.SurvivorTickPhysics.Profile physicsProfile) {
        if (world.isRemote) {'''),
    ('new PathTask(snapshot, start, goal, settings, cancelled, future, nodePenalties, searchGoal)','new PathTask(snapshot, start, goal, settings, cancelled, future, nodePenalties, searchGoal, initial)'),
    ('private final com.x4yi.automata.manhunt.SurvivorGoals.Goal searchGoal;','private final com.x4yi.automata.manhunt.SurvivorGoals.Goal searchGoal;\n        private final com.x4yi.automata.manhunt.SurvivorContinuousPhysics.Pose initial;'),
    ('''                com.x4yi.automata.manhunt.SurvivorGoals.Goal searchGoal) {
            this.searchGoal = searchGoal;''','''                com.x4yi.automata.manhunt.SurvivorGoals.Goal searchGoal,
                com.x4yi.automata.manhunt.SurvivorContinuousPhysics.Pose initial) {
            this.searchGoal = searchGoal;
            this.initial = initial;'''),
    ('''                            start.getX(), start.getY(), start.getZ(), searchGoal,
                            settings, cancelled, nodePenalties)''','''                            start.getX(), start.getY(), start.getZ(), searchGoal,
                            settings, cancelled, nodePenalties,initial)'''),
    ('''                            start.getX(), start.getY(), start.getZ(), goal.getX(), goal.getY(), goal.getZ(),
                            settings, cancelled, nodePenalties)
                        : PathResult.EMPTY;''','''                            start.getX(), start.getY(), start.getZ(),
                            new com.x4yi.automata.manhunt.SurvivorGoals.Block(new com.x4yi.automata.manhunt.SurvivorRouteSearch.Cell(goal.getX(),goal.getY(),goal.getZ())),
                            settings, cancelled, nodePenalties,initial)
                        : PathResult.EMPTY;''')
])

# Doors, hatches and redstone can change collision geometry without a block place/break event.
patch('navigation/WorldCacheManager.java', [
    ('    @SubscribeEvent\n    public static void onBlockBreak(','''    @SubscribeEvent
    public static void onDynamicGeometry(BlockEvent.NeighborNotifyEvent event) {
        World world=event.getWorld();
        if(world.isRemote)return;
        BlockPos p=event.getPos();
        for(net.minecraft.util.EnumFacing f:net.minecraft.util.EnumFacing.values()){
            BlockPos q=p.offset(f);
            if(!world.isBlockLoaded(q))continue;
            net.minecraft.block.Block b=world.getBlockState(q).getBlock();
            if(b instanceof net.minecraft.block.BlockDoor||b instanceof net.minecraft.block.BlockTrapDoor||b instanceof net.minecraft.block.BlockFenceGate)
                com.x4yi.automata.manhunt.SurvivorPhysicsSnapshot.invalidate(world,q);
        }
    }

    @SubscribeEvent
    public static void onBlockBreak(''')
])
