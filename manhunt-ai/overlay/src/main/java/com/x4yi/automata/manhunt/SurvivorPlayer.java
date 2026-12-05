package com.x4yi.automata.manhunt;
import com.mojang.authlib.GameProfile;
import com.x4yi.automata.AutomataMod;
import com.x4yi.automata.compat.ManhuntCompat;
import com.x4yi.automata.movement.CellClassifier;
import com.x4yi.automata.navigation.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemBlock;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.EnumActionResult;
import com.x4yi.automata.ai.jobs.SrpTacticalClassifier;
import com.x4yi.automata.ai.jobs.AdaptiveThreatAnalyzer;
import com.x4yi.automata.ai.jobs.ThreatFieldEvaluator;
import net.minecraft.network.EnumPacketDirection;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
/** Experimental server-side player body; no remote account or real-player login. */
public final class SurvivorPlayer extends EntityPlayerMP {
    private final BlockPos home;
    private final it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap routeFailures=new it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap();
    private final SurvivorWork work;
    private final SurvivorTaskArbiter taskArbiter=new SurvivorTaskArbiter();
    private final SurvivorFurnace furnace;
    private final SurvivorSeason season;
    private final SurvivorTurret autoTurret;
    private final SurvivorVehicles vehicles;
    private final SurvivorArena arena;
    private final SurvivorLavaTrap lavaTrap;
    private final SurvivorDefenseStation defenseStation;
    private final SurvivorFood foodRecovery;
    private final SurvivorJourney journey;
    private final SurvivorBossQuest bosses;
    private final SurvivorSchematic schematic;
    private final SurvivorOrders orders;
    private final SurvivorFlight flight;
    private final SurvivorPearlRescue pearlRescue;
    private final SurvivorSquadCombat squadCombat;
    private final SurvivorRevival revival;
    private int buildMeta=-1;
    private net.minecraft.block.state.IBlockState buildState;
    private boolean backfillEnabled;
    private final java.util.LinkedHashMap<BlockPos,ItemStack> backfill=new java.util.LinkedHashMap<>();
    private int nextBackfill;
    void backfill(boolean enabled){backfillEnabled=enabled;if(!enabled)backfill.clear();}
    boolean backfillEnabled(){return backfillEnabled;}
    private void rememberBackfill(BlockPos p,net.minecraft.block.state.IBlockState state){
        if(!backfillEnabled||!state.isFullCube())return;
        ItemStack stack=new ItemStack(net.minecraft.item.Item.getItemFromBlock(state.getBlock()),1,state.getBlock().damageDropped(state));
        if(stack.isEmpty()||!(stack.getItem() instanceof ItemBlock b)||!safeBuildingBlock(b))return;
        backfill.put(p.toImmutable(),stack);while(backfill.size()>24)backfill.remove(backfill.keySet().iterator().next());
    }
    private void planBackfill(){
        if(!backfillEnabled||backfill.isEmpty()||age<nextBackfill||stressed||target!=null||buildGoal!=null||orders.active()||schematic.active()||dangerousHere()||constructionStock()<=8||SurvivorTerrain.safeExits(world,getPosition())<2||step<path.length())return;
        nextBackfill=age+40;
        var it=backfill.entrySet().iterator();
        while(it.hasNext()){
            var entry=it.next();BlockPos p=entry.getKey();double distance=getDistanceSqToCenter(p);
            if(!world.isBlockLoaded(p)||!world.isAirBlock(p)||distance>64){it.remove();continue;}
            if(distance<6.25||distance>16||!SurvivorPermissions.allowed(this,p,true))continue;
            if(!world.getEntitiesWithinAABB(net.minecraft.entity.player.EntityPlayer.class,new net.minecraft.util.math.AxisAlignedBB(p).grow(4)).stream().allMatch(e->e==this))continue;
            ItemStack want=entry.getValue();boolean available=false;
            for(int i=0;i<36;i++){ItemStack stack=inventory.getStackInSlot(i);if(!stack.isEmpty()&&ItemStack.areItemsEqual(stack,want)){available=true;break;}}
            if(available&&requestSchematicBlock(p,want)){it.remove();return;}
        }
    }
    private boolean fieldBuild;
    private int reloadUntil, nextReload;
    private AtomicBoolean cancelled = new AtomicBoolean();
    private CompletableFuture<PathResult> pending;
    private int emptyRoutes,routeResets,submittedAt,routeTimeouts,stationarySince;
    private BlockPos watchGoal;
    private double watchX,watchY,watchZ;
    private BlockPos submittedGoal,submittedFrom;
    private final SurvivorWorldAtlas.Navigator autonomousAtlas=new SurvivorWorldAtlas.Navigator();
    private BlockPos atlasWaypoint;
    private boolean atlasFailed(BlockPos p){return autonomousAtlas.failed(p,age);}
    private String navigation="idle";
    private PathResult path = PathResult.EMPTY;
    private int step, age, nextPlan, nextAttack;
    private int nextScan, nextLootScan, nextInventoryScan, alertUntil, nextEvade;
    private boolean stressed;
    private BlockPos lastThreat, plannedGoal, escapeGoal;
    private int lastThreatTick, stuckTicks, explosionUntil, nextHazardScan;
    private int withdrawalHoldUntil, navigationEditDeniedUntil;
    private BlockPos withdrawalThreat;
    private boolean routeEditsAllowed(BlockPos goal){
        return age>=navigationEditDeniedUntil&&!getServer().isBlockProtected((WorldServer)world,getPosition(),this)
            &&!getServer().isBlockProtected((WorldServer)world,goal,this);
    }
    private double targetRangeSq(EntityLivingBase e){
        return e instanceof net.minecraft.entity.player.EntityPlayer?110*110:
            !SurvivorParasiteTactics.path(e).isEmpty()?48*48:24*24;
    }
    private int nextStrafe,strafeSide=1,lastDamageTick=-1000;
    private final SurvivorMovementWatch movementWatch=new SurvivorMovementWatch();
    private int routeStuck,routeIdle,routeStepRejected,searchDifficulty;
    private BlockPos lastVisitedRegion;
    private final java.util.LinkedHashMap<BlockPos,Integer> failedEscapeGoals=new java.util.LinkedHashMap<>();
    private boolean bridgeSneak;
    private void abandonEscape(BlockPos p){
        if(p!=null){failedEscapeGoals.put(p.toImmutable(),age+400);while(failedEscapeGoals.size()>32)failedEscapeGoals.remove(failedEscapeGoals.keySet().iterator().next());}
        escapeGoal=null;nextEvade=age;
    }
    private boolean failedEscape(BlockPos p){return failedEscapeGoals.getOrDefault(p,0)>age;}
    String navigationEvidence(){return "nav="+navigation+" step="+step+"/"+path.length()+" empty="+emptyRoutes+" rejected="+routeStepRejected+" stuck="+routeStuck+" last="+lastRouteFailure+" activity="+activity;}
    private int nextTraceSnapshot;
    private String traceChain="",traceTask="";
    private String lastRouteFailure="none";
    private boolean attemptedMovement;
    private net.minecraft.entity.item.EntityItem loot;
    private SurvivorBrain.Action previousAction = SurvivorBrain.Action.PATROL;
    private int gunSlot = -1, bowSlot = -1, foodSlot = -1;
    private BlockPos buildGoal,buildApproach;
    private final java.util.LinkedHashMap<BlockPos,Integer> failedBuildApproaches=new java.util.LinkedHashMap<>();
    private int nextBuildApproach,placedBlocks,skippedBlocks,nextDefenseScan,closeEnemies;
    private net.minecraft.util.ResourceLocation buildItem;
    private int nextBuild, buildDeadline;
    private final java.util.ArrayDeque<BlockPos> fortification = new java.util.ArrayDeque<>();
    private int nextChat,victories,nextVictoryChat;
    private EntityLivingBase target, squadTarget;
    private int squadUntil,nextCombatAssessment,withdrawUntil,nextOrderReport;
    private float lastEnemyHealth=20,lastEnemyArmor;
    private SurvivorCombatPolicy.Order combatOrder=SurvivorCombatPolicy.Order.WITHDRAW;
    EntityLivingBase visibleEnemy(){return target!=null&&target.isEntityAlive()&&target.world==world&&ManhuntCompat.isHostile(target)&&canEntityBeSeen(target)?target:null;}
    double combatStrength(){
        if(!isEntityAlive()||dangerousHere()||getHealth()<getMaxHealth()*.5f||getFoodStats().getFoodLevel()<6)return 0;
        return SurvivorCombatPolicy.strength(getHealth(),getTotalArmorValue(),hasLoadedGun(),bestMelee()>=0);
    }
    boolean fightingSame(EntityLivingBase e){return target==e&&canEntityBeSeen(e)&&combatOrder!=SurvivorCombatPolicy.Order.WITHDRAW;}
    void squadContact(EntityLivingBase enemy,BlockPos observed){
        if(!isEntityAlive()||enemy==null||enemy.world!=world||!enemy.isEntityAlive()||!ManhuntCompat.isHostile(enemy)||getDistanceSqToCenter(observed)>(enemy instanceof net.minecraft.entity.player.EntityPlayer?100*100:32*32))return;
        if(canEntityBeSeen(enemy)){
            squadTarget=enemy;squadUntil=age+100;nextCombatAssessment=0;
            if(target==null){alert(enemy,observed);}
        }else{alert(null,observed);}
    }
    String combatOrderName(){return combatOrder.name();}
    private void assessCombat(boolean visible){
        if(target==null){combatOrder=SurvivorCombatPolicy.Order.WITHDRAW;nextCombatAssessment=0;return;}
        if(age<nextCombatAssessment)return;
        nextCombatAssessment=age+(stressed?12:4);
        double own=combatStrength(),allied=SurvivorService.INSTANCE.supportStrength(this,target);
        if(visible){lastEnemyHealth=target.getHealth();lastEnemyArmor=target.getTotalArmorValue();}
        double enemy=Math.max(1,lastEnemyHealth)*(1+Math.min(20,lastEnemyArmor)*.035)*SurvivorParasiteTactics.risk(target);
        boolean vagrant=target instanceof net.minecraft.entity.player.EntityPlayer;
        if(vagrant)enemy*=1.15;
        var next=vagrant?SurvivorCombatPolicy.againstVagrant(getHealth(),getMaxHealth(),own,allied,enemy,Math.max(1,closeEnemies),hasLoadedGun()||findMelee()>=0,dangerousHere(),personality()):SurvivorCombatPolicy.decide(getHealth(),getMaxHealth(),own,allied,enemy,Math.max(1,closeEnemies),hasLoadedGun(),dangerousHere(),false);
        // An isolated ordinary zombie or spider is a viable early-game target for an armed healthy survivor.
        if(!dangerousHere()&&visible&&closeEnemies<=1&&getHealth()>=getMaxHealth()*.8f&&findMelee()>=0
            &&(target.getClass()==net.minecraft.entity.monster.EntityZombie.class||target.getClass()==net.minecraft.entity.monster.EntitySpider.class)
            &&target.getHealth()<=getMaxHealth()&&getFoodStats().getFoodLevel()>=8)next=SurvivorCombatPolicy.Order.ENGAGE;
        if(visible&&!dangerousHere()&&work.huntTarget(target)&&closeEnemies<=1&&getHealth()>=getMaxHealth()*.85f&&getFoodStats().getFoodLevel()>=12&&(hasLoadedGun()||findMelee()>=0&&target.getHealth()<=getMaxHealth()&&getTotalArmorValue()>=8))next=SurvivorCombatPolicy.Order.ENGAGE;
        if(visible&&!dangerousHere()&&target instanceof net.minecraft.entity.monster.EntityEnderman&&world.provider.getDimension()==0&&journey.desired()==1&&getHealth()>=getMaxHealth()*.85f&&getTotalArmorValue()>=12&&findMelee()>=0)next=SurvivorCombatPolicy.Order.ENGAGE;
        if(visible&&!dangerousHere()&&getHealth()>=getMaxHealth()*.75f&&getFoodStats().getFoodLevel()>=12&&getTotalArmorValue()>=12&&hasLoadedGun()&&(target instanceof net.minecraft.entity.boss.EntityWither||target instanceof net.minecraft.entity.boss.EntityDragon||world.provider.getDimension()==-1&&(target instanceof net.minecraft.entity.monster.EntityBlaze||target instanceof net.minecraft.entity.monster.EntityWitherSkeleton)))next=SurvivorCombatPolicy.Order.ENGAGE;
        if(next==SurvivorCombatPolicy.Order.WITHDRAW&&combatOrder!=next)withdrawUntil=age+40;
        if(age<withdrawUntil&&next==SurvivorCombatPolicy.Order.ENGAGE)next=vagrant?SurvivorCombatPolicy.Order.WITHDRAW:hasLoadedGun()?SurvivorCombatPolicy.Order.COVER:SurvivorCombatPolicy.Order.WITHDRAW;
        if(next!=combatOrder&&visible&&age>=nextOrderReport){nextOrderReport=age+160;SurvivorService.INSTANCE.reportOrder(this,next);}
        combatOrder=next;
    }
    private SurvivorPlayer helpCaller;
    private net.minecraft.entity.player.EntityPlayerMP humanCaller;
    private int humanHelpUntil;
    private boolean helpCombat;
    boolean hasMiningToolForExpedition(){for(int i=0;i<36;i++){ItemStack s=inventory.getStackInSlot(i);if(!s.isEmpty()&&s.getItem() instanceof net.minecraft.item.ItemPickaxe&&s.getMaxDamage()-s.getItemDamage()>12)return true;}return false;}
    boolean hasLoadedGun(){return gunSlot>=0||bowSlot>=0;}
    int helpPriority(){
        if(dangerousHere()||getHealth()<getMaxHealth()*.4f)return 100;
        if(target!=null)return 85;
        if(getFoodStats().getFoodLevel()<8||findFood()<0)return 65;
        if(buildGoal!=null)return 35;
        return 10;
    }
    SurvivorHelpPolicy.Need helpNeed(){
        if(target!=null&&(getHealth()<getMaxHealth()*.45f||closeEnemies>=3))return SurvivorHelpPolicy.Need.EMERGENCY;
        if(target!=null&&(closeEnemies>=2||target.getHealth()>getMaxHealth()*2||combatOrder!=SurvivorCombatPolicy.Order.ENGAGE))return SurvivorHelpPolicy.Need.COMBAT;
        if(findFood()<0||getFoodStats().getFoodLevel()<8)return SurvivorHelpPolicy.Need.FOOD;
        if(constructionStock()<4&&missingWallBlocks()>0)return SurvivorHelpPolicy.Need.MATERIALS;
        return null;
    }
    int continuationPriority(SurvivorPlayer caller,boolean combat){
        if(combat&&caller==helpCaller&&target!=null&&target==caller.target&&getHealth()>=getMaxHealth()*.65f&&!dangerousHere()&&combatOrder!=SurvivorCombatPolicy.Order.WITHDRAW)return 10;
        return helpPriority();
    }
    boolean canHelpSafely(boolean combat){return !stressed&&!dangerousHere()&&getHealth()>=getMaxHealth()*.65f&&getFoodStats().getFoodLevel()>=8&&(combat||target==null);}
    void assist(SurvivorPlayer caller,boolean combat){
        if(helpCaller!=caller||helpCombat!=combat){helpCaller=caller;helpCombat=combat;invalidateRoute();}
        if(combat&&caller.target!=null&&caller.target.isEntityAlive()&&caller.target.world==world&&canEntityBeSeen(caller.target))alert(caller.target,caller.target.getPosition());
    }
    void clearHelp(){if(helpCaller!=null){helpCaller=null;invalidateRoute();}}
    boolean acceptHumanHelp(net.minecraft.entity.player.EntityPlayerMP player){
        if(!autonomousEnabled()||!SurvivorContacts.friendly(player)||player.world!=world||getDistanceSq(player)>32*32||!canEntityBeSeen(player)||!canHelpSafely(true)||helpPriority()>=75)return false;
        humanCaller=player;humanHelpUntil=age+300;invalidateRoute();return true;
    }
    private BlockPos humanHelpDestination(){
        if(humanCaller==null)return null;
        if(age>=humanHelpUntil||!humanCaller.isEntityAlive()||humanCaller.world!=world||!SurvivorContacts.friendly(humanCaller)||getDistanceSq(humanCaller)>48*48){humanCaller=null;return null;}
        if(getDistanceSq(humanCaller)<9)return getPosition();
        BlockPos p=humanCaller.getPosition();return standable(p)?p:null;
    }
    private BlockPos helpDestination(){
        if(helpCaller==null||!helpCaller.isEntityAlive()||helpCaller.world!=world||getDistanceSq(helpCaller)>48*48)return null;
        if(getDistanceSq(helpCaller)<=6.25)return getPosition();
        BlockPos p=helpCaller.getPosition();
        return standable(p)?p:null;
    }
    private BlockPos rescueGoal;
    private String activity = "patrol";
    public SurvivorPlayer(MinecraftServer server, WorldServer world, GameProfile profile, BlockPos pos) {
        super(server, world, profile, new PlayerInteractionManager(world));
        this.home = pos;
        this.work=new SurvivorWork(this,pos);
        this.furnace=new SurvivorFurnace(this);
        season=new SurvivorSeason(this);autoTurret=new SurvivorTurret(this);vehicles=new SurvivorVehicles(this);arena=new SurvivorArena(this);
        this.lavaTrap=new SurvivorLavaTrap(this);this.defenseStation=new SurvivorDefenseStation(this);
        this.foodRecovery=new SurvivorFood(this);this.journey=new SurvivorJourney(this);this.bosses=new SurvivorBossQuest(this);this.schematic=new SurvivorSchematic(this);this.orders=new SurvivorOrders(this);this.flight=new SurvivorFlight(this);this.pearlRescue=new SurvivorPearlRescue(this);this.squadCombat=new SurvivorSquadCombat(this);this.revival=new SurvivorRevival(this);
        // Forge mod packets bypass NetHandlerPlayServer.sendPacket and inspect channel().
        // An isolated channel without a Forge dispatcher makes those sends no-ops.
        this.connection = new NetHandlerPlayServer(server, new NetworkManager(EnumPacketDirection.SERVERBOUND) {
            private final io.netty.channel.Channel sink = new io.netty.channel.embedded.EmbeddedChannel();
            @Override public io.netty.channel.Channel channel() { return sink; }
            @Override public void sendPacket(Packet<?> packet) { /* No remote client; never queue. */ }
        }, this) {
            @Override public void sendPacket(Packet<?> packet) { /* No remote client. */ }
            // This handler belongs exclusively to the agent; never invoke PlayerList.playerLoggedOut.
            @Override public void disconnect(net.minecraft.util.text.ITextComponent reason) { /* No authenticated connection. */ }
            @Override public void onDisconnect(net.minecraft.util.text.ITextComponent reason) { /* No authenticated session. */ }
        };
        getEntityData().setBoolean("ManhuntAIPlayer", true);
        setGameType(GameType.SURVIVAL);
        setPositionAndRotation(pos.getX() + .5, pos.getY(), pos.getZ() + .5, 0, 0);
        nextScan=1+Math.floorMod(profile.getId().hashCode(),10); nextLootScan=1+Math.floorMod(profile.getId().hashCode(),40);
        inventory.setInventorySlotContents(0, new ItemStack(Items.IRON_SWORD));
        inventory.setInventorySlotContents(1, new ItemStack(Items.BREAD, 8));
    }
    void equipSiegeStarter(){
        inventory.clear();
        ItemStack sword=new ItemStack(Items.DIAMOND_SWORD);
        sword.addEnchantment(net.minecraft.init.Enchantments.SHARPNESS,3);
        sword.addEnchantment(net.minecraft.init.Enchantments.FIRE_ASPECT,2);
        inventory.setInventorySlotContents(0,sword);
        inventory.setInventorySlotContents(1,new ItemStack(Items.BREAD,32));
        inventory.setInventorySlotContents(2,new ItemStack(Items.DIAMOND_PICKAXE));
        inventory.setInventorySlotContents(3,new ItemStack(net.minecraft.init.Blocks.COBBLESTONE,64));
        inventory.setInventorySlotContents(4,new ItemStack(Items.IRON_AXE));
        inventory.setInventorySlotContents(5,new ItemStack(net.minecraft.init.Blocks.TORCH,16));
        inventory.setInventorySlotContents(6,new ItemStack(net.minecraft.init.Blocks.PLANKS,24));
        ItemStack bow=new ItemStack(Items.BOW);
        bow.addEnchantment(net.minecraft.init.Enchantments.POWER,4);
        bow.addEnchantment(net.minecraft.init.Enchantments.FLAME,1);
        bow.addEnchantment(net.minecraft.init.Enchantments.UNBREAKING,2);
        inventory.setInventorySlotContents(7,bow);
        inventory.setInventorySlotContents(8,new ItemStack(Items.ARROW,64));
        inventory.setInventorySlotContents(9,new ItemStack(Items.ARROW,64));
        inventory.setInventorySlotContents(10,new ItemStack(net.minecraft.init.Blocks.COBBLESTONE,64));
        inventory.setInventorySlotContents(11,new ItemStack(net.minecraft.init.Blocks.OBSIDIAN,24));
        inventory.setInventorySlotContents(12,new ItemStack(Items.GOLDEN_APPLE,4));
        inventory.setInventorySlotContents(13,new ItemStack(Items.LAVA_BUCKET));
        inventory.setInventorySlotContents(14,new ItemStack(Items.LAVA_BUCKET));
        inventory.setInventorySlotContents(15,new ItemStack(net.minecraft.init.Blocks.LADDER,12));
        inventory.setInventorySlotContents(16,new ItemStack(net.minecraft.init.Blocks.CRAFTING_TABLE));
        inventory.setInventorySlotContents(17,new ItemStack(net.minecraft.init.Blocks.FURNACE));
        for(var item:new net.minecraft.item.Item[]{Items.DIAMOND_HELMET,Items.DIAMOND_CHESTPLATE,Items.DIAMOND_LEGGINGS,Items.DIAMOND_BOOTS}){
            ItemStack armor=new ItemStack(item);
            armor.addEnchantment(net.minecraft.init.Enchantments.PROTECTION,3);
            armor.addEnchantment(net.minecraft.init.Enchantments.UNBREAKING,2);
            if(item==Items.DIAMOND_BOOTS)armor.addEnchantment(net.minecraft.init.Enchantments.FEATHER_FALLING,4);
            setItemStackToSlot(((net.minecraft.item.ItemArmor)item).armorType,armor);
        }
        setHeldItem(EnumHand.OFF_HAND,new ItemStack(Items.SHIELD));inventory.markDirty();
    }
    @Override public net.minecraft.util.text.ITextComponent getTabListDisplayName(){
        return new net.minecraft.util.text.TextComponentString(getName());
    }
    BlockPos homePosition(){return home;}
    BlockPos defenseHome(){BlockPos p=SurvivorKupolBase.center(this);return p==null?home:p;}
    void resetKupolTasks(){
        orders.clear();schematic.clear();fortification.clear();buildGoal=null;buildApproach=null;buildState=null;
        lavaTrap.cancel();autoTurret.cancelProject();clearCollect();clearTechGoal();cancelPlanning();
    }
    boolean projectLavaBusy(){return lavaTrap.destination()!=null;}
    BlockPos projectLavaTarget(){return lavaTrap.target();}
    BlockPos projectTurretSite(){return autoTurret.projectSite();}
    boolean projectTurretOwns(BlockPos p){return autoTurret.owns(p);}
    boolean projectTurretReady(BlockPos p){return autoTurret.operational(p);}
    void projectTurret(BlockPos p){autoTurret.planAt(age,p);}
    String projectTurretStatus(){return autoTurret.status();}
    ItemStack projectTurretNeed(){return autoTurret.missingResource();}
    boolean requestProjectBuild(BlockPos p,ResourceLocation id){return requestBuild(p,id,true);}
    SurvivorJourney journey(){return journey;}
    SurvivorBossQuest bosses(){return bosses;}
    SurvivorSchematic schematic(){return schematic;}
    SurvivorOrders orders(){return orders;}
    SurvivorRevival revival(){return revival;}
    boolean canEntityBeSeenChest(BlockPos p){var hit=world.rayTraceBlocks(getPositionEyes(1F),new net.minecraft.util.math.Vec3d(p).add(.5,.5,.5),false,true,false);return hit!=null&&p.equals(hit.getBlockPos());}
    boolean hasBuildRequest(){return buildGoal!=null;}
    boolean requestSchematicBlock(BlockPos p,ItemStack stack){return requestSchematicBlock(p,stack,null);}
    boolean requestSchematicBlock(BlockPos p,ItemStack stack,net.minecraft.block.state.IBlockState expected){
        if(stack.isEmpty()||!(stack.getItem() instanceof ItemBlock))return false;
        if(!requestBuild(p,stack.getItem().getRegistryName(),true))return false;
        buildMeta=stack.getMetadata();buildState=expected;return true;
    }
    @Override protected void updateFallState(double y,boolean ground,net.minecraft.block.state.IBlockState state,BlockPos pos){handleFalling(y,ground);}
    boolean hasBowForBoss(){return findBow()>=0;}
    boolean mineEggSupport(BlockPos p){return routeMine(p);}
    private boolean castCleanup;
    boolean mineCastSupport(BlockPos p){castCleanup=true;try{return routeMine(p);}finally{castCleanup=false;}}
    void castLook(net.minecraft.util.math.Vec3d hit){
        double dx=hit.x-posX,dz=hit.z-posZ,dy=hit.y-posY-getEyeHeight();
        rotationYaw=(float)Math.toDegrees(Math.atan2(dz,dx))-90F;rotationPitch=(float)-Math.toDegrees(Math.atan2(dy,Math.hypot(dx,dz)));rotationYawHead=rotationYaw;
    }
    void bossMelee(net.minecraft.entity.Entity part){
        int slot=findMelee();if(slot<0||getDistanceSq(part)>8||!canEntityBeSeen(part))return;
        cancelActiveUse();equipInventorySlot(slot);lookAt(part.posX,part.posY+part.height*.5,part.posZ);
        moveForward=0;moveStrafing=0;
        if(age>=nextAttack&&getCooledAttackStrength(0)>=.9f){attackTargetEntityWithCurrentItem(part);swingArm(EnumHand.MAIN_HAND);nextAttack=age+8;}
    }
    boolean bossBow(net.minecraft.entity.Entity enemy){
        int slot=findBow();if(slot<0||enemy.isDead||!canEntityBeSeen(enemy)){cancelActiveUse();return false;}
        double distance=Math.sqrt(getDistanceSq(enemy));if(distance<3||distance>48){cancelActiveUse();return false;}
        var from=getPositionEyes(1F);var to=new net.minecraft.util.math.Vec3d(enemy.posX,enemy.posY+enemy.height*.5,enemy.posZ);
        for(EntityLivingBase ally:world.getEntitiesWithinAABB(EntityLivingBase.class,new net.minecraft.util.math.AxisAlignedBB(from.x,from.y,from.z,to.x,to.y,to.z).grow(1))){
            if(ally==this||ManhuntCompat.isHostile(ally))continue;if(ally.getEntityBoundingBox().grow(.35).calculateIntercept(from,to)!=null){cancelActiveUse();return false;}
        }
        bowSlot=equipInventorySlot(slot);moveForward=0;moveStrafing=0;
        double lead=Math.min(15,distance/3);lookAt(enemy.posX+enemy.motionX*lead,enemy.posY+enemy.height*.5+.0028*distance*distance,enemy.posZ+enemy.motionZ*lead);
        if(!isHandActive()&&age>=nextAttack)setActiveHand(EnumHand.MAIN_HAND);
        if(isHandActive()&&getActiveItemStack().getItem()==Items.BOW&&getItemInUseMaxCount()>=20){stopActiveHand();nextAttack=age+15;}
        return true;
    }
    int ageTicks(){return age;}
    @Override public net.minecraft.entity.Entity changeDimension(int dim,net.minecraftforge.common.util.ITeleporter teleporter){
        if(teleporter.isVanilla()&&journey!=null&&journey.contact(dim))return this;
        return this; // No authenticated player transfer or client respawn handshake.
    }
    boolean seasonNeedsIron(){return season.needsIron();}
    ItemStack seasonMissingResource(){return season.missingResource();}
    boolean seasonWork(int age){return season.plan(age)||arena.plan(age);}
    boolean arenaSpecimen(){return arena.hasSpecimen();}
    int arenaIronNeeded(){return arena.remainingFoundation();}
    void saveCampaign(net.minecraft.nbt.NBTTagCompound n){work.saveCampaign(n);}
    void loadCampaign(net.minecraft.nbt.NBTTagCompound n){work.loadCampaign(n);}
    boolean arenaBeacon(){return arena.hasBeacon();}
    SurvivorArena arena(){return arena;}
    boolean prepareArena(BlockPos p){return arena.request(p);}
    boolean turretWork(int age){return autoTurret.plan(age);}
    boolean vehicleWork(int age){return vehicles.plan(age);}
    boolean vehicleGoal(net.minecraft.util.ResourceLocation id){return vehicles.request(id);}
    void facePoint(net.minecraft.util.math.Vec3d p){lookAt(p.x,p.y,p.z);}
    boolean requestLava(BlockPos p){return lavaTrap.request(p,age);}
    boolean registerDefense(BlockPos p,net.minecraft.util.ResourceLocation ammo,EnumFacing side){return defenseStation.register(p,ammo,side,age);}
    void clearDefense(){defenseStation.clear();invalidateRoute();}
    String infrastructureStatus(){return "lava="+lavaTrap.status()+"; turret="+defenseStation.status();}
    boolean autonomousEnabled(){return work.isEnabled();}
    SurvivorProgression.Role role(){return work.role();}
    SurvivorPersonality.Style personality(){return SurvivorPersonality.forName(getName(),getUniqueID().hashCode()>>>8);}
    boolean calmForSupply(){return !revival.downed()&&!stressed&&target==null&&age>=alertUntil&&!dangerousHere()&&!isHandActive()&&age>=reloadUntil;}
    SurvivorChatPolicy.State chatState(){
        return new SurvivorChatPolicy.State(activity,Math.round(getHealth()),Math.round(getMaxHealth()),getFoodStats().getFoodLevel(),findFood()>=0,SurvivorWeapons.loadedGun(this)>=0,target!=null&&target.isEntityAlive()&&canEntityBeSeen(target),canHelpSafely(true));
    }
    private final SurvivorSelfDiagnosis diagnosis=new SurvivorSelfDiagnosis();
    void diagnosticTick(){
        if(age%200!=0||!isEntityAlive())return;
        var world=(WorldServer)this.world;
        var mem=SurvivorMemory.get(world);long now=getServer().getWorld(0).getTotalWorldTime();
        var finding=diagnosis.observe(work.diagnosticSample(now,mem.counters(getUniqueID()),emptyRoutes,routeResets,routeTimeouts,taskArbiter.current().name(),stressed));
        if(finding==null)return;
        var saved=SurvivorMemory.missions(this);
        if(!saved.diagnosticDue(getUniqueID(),finding.code(),now))return;
        String evidence=finding.evidence()+" "+finding.suggestion();
        if(finding.code().equals("ROUTE"))evidence=SurvivorSelfDiagnosis.routeChat(evidence,routeStuck,routeIdle,routeStepRejected,lastRouteFailure);
        saved.diagnostic(getUniqueID(),finding.code(),evidence,now);
        SurvivorTrace.event(this,"diagnosis",finding.code()+" "+evidence);
        com.x4yi.automata.AutomataMod.LOGGER.info("ManhuntAI diagnostic {} {}: {}",getName(),finding.code(),evidence);
    }
    String developerReport(){
        var finding=diagnosis.latest();
        if(finding!=null){
            String answer=SurvivorSelfDiagnosis.chat(finding,1);
            if(finding.code().equals("ROUTE"))answer=SurvivorSelfDiagnosis.routeChat(answer,routeStuck,routeIdle,routeStepRejected,lastRouteFailure);
            return answer+" "+SurvivorSelfDiagnosis.request(finding,1);
        }
        String previous=SurvivorMemory.missions(this).diagnostic(getUniqueID());
        return previous.isEmpty()?"Я ещё толком не успел понять, что мешает. "+spokenStatus():"Вот что было в прошлый раз: "+previous;
    }
    String factualQuestion(String raw){
        String q=SurvivorChatPolicy.normalize(raw);
        if(orders.observing()&&q.matches(".*(?:прогресс|доложи|обстановк|задач|наблюден|контакт).*"))return orders.reconReport()+" "+spokenStatus();
        if(SurvivorFastChat.elapsedQuestion(raw))return work.elapsedReport();
        if(SurvivorFastChat.diagnosticQuestion(raw))return developerReport();
        if(q.matches(".*(?:что (?:нужно|надо) (?:в тебе |в коде )?(?:улучшить|исправить)|как тебя улучшить|промт|промпт|самодиагностик|в чем трудност|какие трудност|что мешает|на что жалуешься|есть ли проблемы|что не так|что сломалось|почему застрял|что не получается|какие проблемы).*"))return developerReport();
        if(q.matches(".*(?:дерево|древесину|бревна|бревно).*(?:нашел|добыл|есть|достал).*")||q.matches(".*(?:нашел|добыл|есть|достал).*(?:дерево|древесину|бревна|бревно).*"))return work.factualWood();
        if(q.matches(".*(?:сколько времени|когда).*(?:финал|цели|пройдешь|закончишь).*"))return "Не могу надёжно оценить срок: это зависит от добычи, крафта и выживания. "+work.factualPlan();
        if(SurvivorFastChat.buildingQuestion(raw))return SurvivorFastChat.buildReport(placedBlocks,skippedBlocks,fortification.size()+(buildGoal==null?0:1),navigationBlocked());
        if(q.matches(".*(?:прогресс|отчет|доложи|отчитайся|что успел|что уже сделал|что (?:ты )?(?:щас |сейчас )?доделал).*")){
            var c=SurvivorMemory.get((WorldServer)world).counters(getUniqueID());
            return "добыл "+c.mined()+", скрафтил "+c.crafted()+", поставил "+c.placed()+" блоков. "+SurvivorFastChat.casual(spokenStatus());
        }
        if(q.matches(".*(?:план|что будешь делать дальше|что дальше|какие планы|следующ|какие (?:у тебя )?задачи|какая (?:у тебя )?задача).*"))return work.factualPlan();
        return null;
    }
    String abilityReport(){
        var c=SurvivorMemory.get((WorldServer)world).counters(getUniqueID());
        return (navigationBlocked()?"с маршрутами пока хреново":"по одному IQ тут ничего не скажешь")+". добыл "+c.mined()+", скрафтил "+c.crafted()+", поставил "+c.placed()+" блоков. IQ тут не измеряется";
    }
    boolean navigationBlocked(){return navigationFailures>=3||recoveringNavigation;}
    String spokenStatus(){
        if(revival.downed())return "Я сейчас ранен и не могу нормально двигаться.";
        if("retreat".equals(activity)||"srp emergency evasion".equals(activity))return "Отхожу от опасности.";
        if("combat".equals(activity)||"boss combat".equals(activity))return "Сейчас в бою.";
        if(navigationBlocked())return "Застрял, ищу другой проход.";
        if(taskArbiter.current()==SurvivorTaskArbiter.Chain.BUILD||taskArbiter.current()==SurvivorTaskArbiter.Chain.SCHEMATIC)return SurvivorFastChat.buildReport(placedBlocks,skippedBlocks,fortification.size()+(buildGoal==null?0:1),false);
        return switch(taskArbiter.current()){
            case SURVIVAL -> "Выбираюсь из опасного места.";
            case COMBAT -> "Сейчас занят боем или отступаю.";
            case EAT -> "Восстанавливаю силы.";
            case FOOD -> "Ищу еду.";
            case PICKUP -> "Подбираю найденные припасы.";
            case SUPPORT -> "Помогаю союзнику.";
            case SEASON -> "Двигаюсь к цели финальной битвы.";
            case BUILD,SCHEMATIC -> "Занят строительством.";
            case ORDER -> orders.observing()?orders.status():"Выполняю игровое поручение.";
            case JOURNEY -> "В пути, ищу нужные материалы.";
            case FURNACE -> "Занят переплавкой материалов.";
            case INFRASTRUCTURE -> "Работаю над оборудованием и обороной.";
            case RESOURCE -> work.spokenStatus();
            case IDLE -> "Пока осматриваюсь.";
        };
    }
    String kupolReport(SurvivorChatPolicy.SquadReport type,boolean trusted,String commander){
        String call=SurvivorChatPolicy.radioCallsign(getName())+": ";
        if(!trusted)return call+"только командованию.";
        if(revival.downed())return call+"ранен, нужна помощь.";
        var enemy=visibleEnemy();
        String hp="; "+Math.round(getHealth())+"/"+Math.round(getMaxHealth())+" ХП.";
        if(type==SurvivorChatPolicy.SquadReport.SITUATION){
            if(enemy!=null)return call+enemy.getName()+", "+Math.round(getDistance(enemy))+" м"+hp;
            return call+(dangerousHere()?"опасная позиция":"контактов нет")+", "+(world.canSeeSky(getPosition())?"снаружи":"в здании")+hp;
        }
        if(orders.observing())return call+"веду наблюдение"+hp;
        if(navigationBlocked()||recoveringNavigation)return call+"ищу обход"+hp;
        String task=SurvivorFastChat.casual(spokenStatus()).replaceAll("[\\r\\n]+"," ").trim();
        if(task.length()>65){int cut=task.lastIndexOf(' ',65);task=task.substring(0,cut>20?cut:65)+"…";}
        return call+task.replaceAll("[.!]+$","")+hp;
    }
    String dialogueContext(){return "характер: "+SurvivorPersonality.description(personality())+"; хп "+Math.round(getHealth())+"/"+Math.round(getMaxHealth())+"; "+spokenStatus()+"; стройка: "+SurvivorFastChat.buildReport(placedBlocks,skippedBlocks,fortification.size()+(buildGoal==null?0:1),navigationBlocked());}
    String technologyGoalId(){return work.goalId();}
    String progressReport(){
        StringBuilder items=new StringBuilder();
        for(int i=0;i<inventory.getSizeInventory();i++){
            ItemStack s=inventory.getStackInSlot(i);if(s.isEmpty())continue;
            if(items.length()>0)items.append(", ");
            items.append(i).append(":").append(s.getItem().getRegistryName()).append("@").append(s.getMetadata()).append(" x").append(s.getCount());
        }
        if(ManhuntCompat.isParasite(this)){
            var mission=SurvivorMemory.missions(this).mission(getUniqueID());
            return getName()+" | track=VAGRANT | HP="+getHealth()+"/"+getMaxHealth()
                +" | position="+getPosition()+" home="+home+" dimension="+world.provider.getDimension()+"\n"
                +activity+" | mission="+mission.kind()+" | navigation="+navigation+" failures="+vagrantRouteFailures
                +" pending="+(pending!=null)+" step="+step+"/"+path.length()+" ground="+onGround+"\n"
                +"Historical tracked counters: "+SurvivorMemory.get((WorldServer)world).progress(getUniqueID())
                +"\nInventory: "+(items.length()==0?"empty":items.toString());
        }
        return getName()+" | HP="+getHealth()+"/"+getMaxHealth()+" hunger="+getFoodStats().getFoodLevel()+" | position="+getPosition()+" home="+home+" dimension="+world.provider.getDimension()+"\n"
            +activity()+" | auto="+autonomousEnabled()+" | industry="+industryEnabled()+" | chain="+taskArbiter.current()+" | orderTask="+orders.status()+" | schematic="+schematic.status()+" | boss="+bosses.status()+" | journey="+journey.status()+" | search="+work.searchStatus()+" | navigation="+navigation+" empty="+emptyRoutes+" resets="+routeResets+" (movement="+routeStuck+", idle="+routeIdle+", rejectedStep="+routeStepRejected+", last="+lastRouteFailure+") timeouts="+routeTimeouts+" bridges="+routeBuilt+" pendingTicks="+(pending==null?0:age-submittedAt)+" step="+step+"/"+path.length()+" goal="+plannedGoal+" | "+infrastructureStatus()+"\n"
            +"Historical tracked counters: "+SurvivorMemory.get((WorldServer)world).progress(getUniqueID())+"\nInventory: "+(items.length()==0?"empty":items.toString());
    }
    void recordVictory(){
        victories++;
        SurvivorMemory.get((WorldServer)world).count(getUniqueID(),"kills");
        if(age<nextVictoryChat)return;
        nextVictoryChat=age+400;
        SurvivorService.INSTANCE.reportVictory(this);
    }
    public String activity() { return "order="+combatOrder+"/kills="+victories+"/"+activity+"/"+work.status()+"/furnace="+furnace.status()+"/build="+buildStatus()+"/season="+season.status()+"/OMT="+autoTurret.status()+"/MCH="+vehicles.status()+"/arena="+arena.status(); }
    SurvivorFurnace furnace(){return furnace;}
    boolean hasFurnaceStation(){return furnace.validStation();}
    boolean furnaceBusy(){return furnace.active();}
    void industry(boolean enabled){work.industry(enabled);invalidateRoute();}
    boolean industryEnabled(){return work.industryEnabled();}
    boolean smelt(net.minecraft.util.ResourceLocation id){return furnace.request(id);}
    boolean smelt(ItemStack input,ItemStack output){return furnace.request(input,output);}
    boolean furnaceStation(){return buildGoal==null&&furnace.queueStation();}
    void autonomous(boolean enable){work.enabled(enable);invalidateRoute();}
    boolean techGoal(net.minecraft.util.ResourceLocation id){return work.goal(id);}
    boolean collect(net.minecraft.util.ResourceLocation id,int meta,int count){return work.collect(id,meta,count);}
    void clearCollect(){work.clearCollect();}
    ItemStack collectGoal(){return work.collectGoal();}
    void restoreCollect(ItemStack stack){work.restoreCollect(stack);}
    void clearTechGoal(){work.clearGoal();}
    void faceBlock(BlockPos p){lookAt(p.getX()+.5,p.getY()+.5,p.getZ()+.5);}
    int equipInventorySlot(int i){if(i<0||i>=36)return -1;if(i>=9){int h=inventory.currentItem;ItemStack old=inventory.getStackInSlot(h);inventory.setInventorySlotContents(h,inventory.getStackInSlot(i));inventory.setInventorySlotContents(i,old);i=h;inventory.markDirty();}inventory.currentItem=i;return i;}
    public void cancelPlanning() { squadCombat.clear();SurvivorWeapons.cancelReload(this);foodRecovery.interrupt();work.clear();invalidateRoute(); }
    private SurvivorGoals.Goal submittedSearchGoal;
    private void invalidateRoute() {
        submittedSearchGoal=null;
        clearCornerRejoin();
        resetRouteDig();
        cancelled.set(true);
        cancelled = new AtomicBoolean();
        pending = null; path = PathResult.EMPTY; step = 0; checkedJump=Long.MIN_VALUE;checkedJumpStep=-1; plannedGoal = null; nextPlan = 0;localStep=null;localRetry=0;movementWatch.reset();attemptedMovement=false;
    }
    void setStressed(boolean stressed) { this.stressed=stressed; }
    void tookDamage(){lastDamageTick=age;nextHazardScan=age;nextScan=age;}
    void alert(EntityLivingBase source, BlockPos location) {
        if (source != null && (source == this || !ManhuntCompat.isHostile(source))) return;
        if (location == null || getDistanceSqToCenter(location) > (source instanceof net.minecraft.entity.player.EntityPlayer?100*100:24*24)) return;
        lastThreat=location; lastThreatTick=age;
        if(source!=null && age>=alertUntil){var memory=SurvivorMemory.get((WorldServer)world);memory.note(getUniqueID(),"danger",location,world.getTotalWorldTime());memory.count(getUniqueID(),"encounters");}
        alertUntil=age+100; nextScan=age;
        if (source != null && source.world==world && source.isEntityAlive() && canEntityBeSeen(source)){
            if(target!=source){lastEnemyHealth=source.getHealth();lastEnemyArmor=source.getTotalArmorValue();}
            target=source;nextCombatAssessment=0;
        }
    }
    void explosionAlert(BlockPos pos) {
        alert(null,pos); explosionUntil=age+30; nextEvade=age; escapeGoal=null;
    }
    private boolean standable(BlockPos p) { return SurvivorTerrain.stand(world,p); }
    private boolean dangerousHere() {
        BlockPos p=getPosition();
        return age<explosionUntil || isBurning() || isInLava() || (world.isBlockLoaded(p) && world.getBlockState(p).getBlock()==net.minecraft.init.Blocks.FIRE);
    }
    private ThreatFieldEvaluator.ThreatAssessment threatField=new ThreatFieldEvaluator.ThreatAssessment(0,0,0,0,false);
    private final SurvivorSrpEvasion srpEvasion=new SurvivorSrpEvasion(this);
    private int srpRetreatUntil,nextSrpMemory;
    private BlockPos rememberedFatalSite;
    private final java.util.Map<String,Double> srpDamageCache=new java.util.HashMap<>();
    double observedSrpDamage(String id){
        if(id.isEmpty())return 0;
        return srpDamageCache.computeIfAbsent(id,k->{var m=SurvivorMemory.get((WorldServer)world);return Math.max(m.srpObservedDamage(getUniqueID(),k),m.sharedSrpDamage(k));});
    }
    private boolean lethalSrp(EntityLivingBase e){
        String id=SurvivorParasiteTactics.path(e);if(id.isEmpty())return false;
        return SurvivorParasiteTactics.overwhelming(e,getHealth())||observedSrpDamage(id)>=getHealth()*.5;
    }
    private BlockPos srpDanger;
    private double[] directedDodge;
    private int dodgeUntil;
    private BlockPos chooseEscape() {
        BlockPos here=getPosition(), threat=age<explosionUntil ? lastThreat : target!=null && canEntityBeSeen(target) ? target.getPosition() : withdrawalThreat!=null&&age<withdrawalHoldUntil?withdrawalThreat:lastThreat;
        BlockPos best=null; double bestScore=-Double.MAX_VALUE;
        boolean longEscape=hardRetreat()||age<withdrawalHoldUntil;if(age<srpRetreatUntil&&srpDanger!=null&&(target==null||!canEntityBeSeen(target)))threat=srpDanger;
        if(fleeingVagrant()&&vagrantDanger!=null&&(target==null||!canEntityBeSeen(target)))threat=vagrantDanger;var traits=SurvivorPersonality.tactics(personality());
        for(int i=0;i<(longEscape?48:24);i++) {
            double a=2*Math.PI*(i%8)/8;
            int radius=longEscape?new int[]{6,12,18,24,traits.retreatRange(),40}[i/8]:i<8?4:i<16?8:12;
            BlockPos base=here.add(Math.round(Math.cos(a)*radius),0,Math.round(Math.sin(a)*radius));
            for(int dy=-1;dy<=1;dy++) {
                BlockPos p=base.up(dy);
                if(!standable(p)||failedEscape(p)) continue;
                double score=(threat==null?0:p.distanceSq(threat))-(longEscape?0:.35*p.distanceSq(home));
                if(longEscape&&threat!=null&&p.distanceSq(threat)<here.distanceSq(threat))continue;
                if(threatField.hasEscapeVector())score+=12*((p.getX()-here.getX())*threatField.escapeX()+(p.getZ()-here.getZ())*threatField.escapeZ());
                if(threat!=null){
                    var hit=world.rayTraceBlocks(new net.minecraft.util.math.Vec3d(threat).add(.5,1.4,.5),new net.minecraft.util.math.Vec3d(p).add(.5,1.4,.5),false,true,false);
                    if(hit!=null)score+=28*traits.coverPreference()*(target!=null&&SurvivorSrpKnowledge.profile(SurvivorParasiteTactics.path(target)).coverUseful()?2:1);
                }
                if(world.isBlockLoaded(p.up(2))&&world.getBlockState(p.up(2)).isFullCube())score+=12;
                if(longEscape){int exits=SurvivorTerrain.safeExits(world,p);if(exits==0)continue;score+=exits*14;
                    if(rememberedFatalSite!=null&&p.distanceSq(rememberedFatalSite)<24*24)score-=500;}
                if(!world.getWorldBorder().contains(p))continue;
                if(score>bestScore) {best=p;bestScore=score;}
            }
        }
        return best;
    }
    private int nextVagrantScan,vagrantEvadeUntil;
    private BlockPos vagrantDanger;
    private boolean fleeingVagrant(){return vagrantThreat()||age<vagrantEvadeUntil;}
    private boolean hardRetreat(){return fleeingVagrant()||age<srpRetreatUntil||lethalSrp(target);}
    private boolean visibleVagrant(net.minecraft.entity.player.EntityPlayer p){
        if(p.isInvisible()&&getDistanceSq(p)>16)return false;
        var from=getPositionEyes(1);var to=p.getPositionEyes(1);
        int segments=Math.max(1,(int)Math.ceil(from.distanceTo(to)/8));
        for(int i=0;i<=segments;i++){double f=(double)i/segments;if(!world.isBlockLoaded(new BlockPos(from.x+(to.x-from.x)*f,from.y+(to.y-from.y)*f,from.z+(to.z-from.z)*f)))return false;}
        return canEntityBeSeen(p);
    }
    private EntityLivingBase distantVagrant;
    private void scanVagrants(){
        if(age<nextVagrantScan)return;
        nextVagrantScan=age+(stressed?12:SurvivorPersonality.tactics(personality()).reactionTicks());
        EntityLivingBase nearest=null;double distance=100*100;
        // Only real online players; avoid an AABB query over every mob in a 100-block radius.
        for(var p:getServer().getPlayerList().getPlayers()){
            if(p.world!=world||!p.isEntityAlive()||p.isSpectator()||p.isCreative())continue;
            double d=getDistanceSq(p);if(d>distance||!ManhuntCompat.isParasite(p)||!visibleVagrant(p))continue;
            nearest=p;distance=d;
        }
        distantVagrant=nearest;
        if(nearest!=null){
            boolean changed=target!=nearest;target=nearest;lastThreat=nearest.getPosition();lastThreatTick=age;alertUntil=age+200;
            if(changed){lastEnemyHealth=nearest.getHealth();lastEnemyArmor=nearest.getTotalArmorValue();nextCombatAssessment=0;invalidateRoute();escapeGoal=null;SurvivorService.INSTANCE.observedThreat(this,nearest);}
        }
    }
    private boolean vagrantThreat(){return target instanceof net.minecraft.entity.player.EntityPlayer&&ManhuntCompat.isHostile(target);}
    private double gunRange(){return gunSlot<0?0:SurvivorWeapons.effectiveRange(inventory.getStackInSlot(gunSlot));}
    private void scanThreats() {
        closeEnemies=0;
        java.util.List<EntityLivingBase> candidates=world.getEntitiesWithinAABB(EntityLivingBase.class,getEntityBoundingBox().grow(stressed?26:40,16,stressed?26:40),
            e -> e!=this && e.isEntityAlive() && ManhuntCompat.isHostile(e)&&!(world.provider.getDimension()==1&&e instanceof net.minecraft.entity.monster.EntityEnderman enderman&&enderman.getAttackTarget()!=this)&&!(world.provider.getDimension()==1&&autonomousEnabled()&&e instanceof net.minecraft.entity.boss.EntityDragon));
        candidates.sort(java.util.Comparator.comparingDouble(e -> getDistanceSq(e)));
        java.util.List<double[]> observedEnemies=new java.util.ArrayList<>(),observedAllies=new java.util.ArrayList<>();
        EntityLivingBase best=null; double score=Double.MAX_VALUE;
        for(int i=0;i<Math.min(stressed?12:24,candidates.size());i++) {
            EntityLivingBase e=candidates.get(i);
            if(getDistanceSq(e)>targetRangeSq(e)||!canEntityBeSeen(e)||e.isInvisible()&&getDistanceSq(e)>16) continue;
            if(getDistanceSq(e)<=100)closeEnemies++;
            if(lethalSrp(e)&&getDistanceSq(e)<SurvivorParasiteTactics.minRange(e)*SurvivorParasiteTactics.minRange(e)){srpDanger=e.getPosition();srpRetreatUntil=age+240;}
            var threat=AdaptiveThreatAnalyzer.analyzeThreat(null,e);
            observedEnemies.add(new double[]{e.posX,e.posZ,Math.max(1,threat.riskScore()/3)});
            double value=getDistanceSq(e)*SrpTacticalClassifier.classify(e).threatWeightMultiplier()*threat.priorityMultiplier()*squadCombat.priority(e);
            if(threat.priorityMultiplier()<.6)squadCombat.observe(e,threat.priorityMultiplier());
            if(e==target) value*=.75;
            if(work.huntTarget(e)&&!SurvivorParasiteTactics.noMelee(e))value*=.65;
            if(lethalSrp(e))value*=.18;
            if(e instanceof net.minecraft.entity.player.EntityPlayer)value*=.6;
            if(e==squadTarget&&age<squadUntil)value*=.45;
            if(value<score) {best=e;score=value;}
        }
        for(SurvivorPlayer ally:world.getEntitiesWithinAABB(SurvivorPlayer.class,getEntityBoundingBox().grow(12)))if(ally!=this&&ally.isEntityAlive()&&!ManhuntCompat.isParasite(ally)&&canEntityBeSeen(ally))observedAllies.add(new double[]{ally.posX,ally.posZ});
        threatField=ThreatFieldEvaluator.computeThreatAssessment(posX,posZ,observedEnemies,observedAllies);
        if(distantVagrant!=null&&distantVagrant.isEntityAlive()&&distantVagrant.world==world&&ManhuntCompat.isHostile(distantVagrant)&&getDistanceSq(distantVagrant)<=10000&&canEntityBeSeen(distantVagrant))best=distantVagrant;
        if(best!=null) {boolean changed=target!=best;target=best;if(age>=explosionUntil){lastThreat=best.getPosition();lastThreatTick=age;}alertUntil=age+100;if(changed){lastEnemyHealth=best.getHealth();lastEnemyArmor=best.getTotalArmorValue();nextCombatAssessment=0;SurvivorService.INSTANCE.observedThreat(this,best);}}
    }
    private void scanHazards() {
        int checked=0;
        for(net.minecraft.entity.Entity e:world.getEntitiesWithinAABBExcludingEntity(this,getEntityBoundingBox().grow(12))) {
            if(++checked>64) break;
            if(e.isDead) continue;
            double[] dodge=SurvivorAutomataCombat.dodge(this,e);
            if(dodge!=null){directedDodge=dodge;dodgeUntil=age+8;explosionAlert(e.getPosition());return;}
            var id=net.minecraft.entity.EntityList.getKey(e);
            if(com.x4yi.automata.ai.ExplosiveHazardDetector.isExplosiveHazard(e)||com.x4yi.automata.ai.ExplosiveHazardDetector.isStaticAreaHazard(e)||SrpTacticalClassifier.isSrpAreaHazardId(id) || SrpTacticalClassifier.isSrpExplosiveId(id)) {
                if(getDistanceSq(e)<36 && canEntityBeSeen(e)) {if(age>=explosionUntil||lastThreat==null||lastThreat.distanceSq(e.getPosition())>9)explosionAlert(e.getPosition());return;}
            } else if(SurvivorAutomataCombat.projectile(e,this)) {
                double dx=posX-e.posX,dy=posY+.8-e.posY,dz=posZ-e.posZ;
                double speed=e.motionX*e.motionX+e.motionY*e.motionY+e.motionZ*e.motionZ;
                if(speed<.01) continue;
                double t=(dx*e.motionX+dy*e.motionY+dz*e.motionZ)/speed;
                if(t<0 || t>8) continue;
                double x=dx-e.motionX*t,y=dy-e.motionY*t,z=dz-e.motionZ*t;
                if(x*x+y*y+z*z<2.25 && canEntityBeSeen(e)) {if(age>=explosionUntil||lastThreat==null||lastThreat.distanceSq(e.getPosition())>9)explosionAlert(e.getPosition());return;}
            }
        }
    }
    boolean wantsLoot(ItemStack stack){
        if(stack.isEmpty())return false;
        ItemStack held=stack;
        var item=held.getItem();
        if(SurvivorWeapons.isGun(held)||SurvivorWeapons.isAmmo(held)||work.wantsIngredient(held)||SurvivorTreeCare.sapling(held)||orders.wantsFarmLoot(held)||SurvivorSeason.useful(held)||item==Items.COAL||item==Items.IRON_INGOT||item==Items.WHEAT||item==Items.WHEAT_SEEDS||item==Items.BEETROOT_SEEDS||item==Items.STICK||item==Items.FLINT||item==Items.FEATHER||item==Items.STRING||item==Items.EGG||item==Items.SHEARS)return true;
        if(item instanceof ItemFood)return safeFood(held);
        if(humanRanged(held)||com.x4yi.automata.compat.SpartanWeaponryCompat.isBoltItem(held)||item==Items.ENDER_PEARL||item==Items.TOTEM_OF_UNDYING||item==Items.ELYTRA||item==Items.MILK_BUCKET||com.x4yi.automata.ai.EquipmentSelector.isHealingOrCureConsumable(held,true,true))return true;
        if(item instanceof net.minecraft.item.ItemSword||item instanceof net.minecraft.item.ItemTool||item instanceof net.minecraft.item.ItemArmor||item==Items.BOW||item==Items.ARROW||item==Items.BUCKET||item==Items.WATER_BUCKET)return true;
        if(item instanceof ItemBlock block){
            var b=block.getBlock();
            if(b==net.minecraft.init.Blocks.PLANKS||b==net.minecraft.init.Blocks.LOG||b==net.minecraft.init.Blocks.LOG2||b==net.minecraft.init.Blocks.IRON_ORE||b==net.minecraft.init.Blocks.GOLD_ORE||b==net.minecraft.init.Blocks.HAY_BLOCK||b==net.minecraft.init.Blocks.CRAFTING_TABLE||b==net.minecraft.init.Blocks.FURNACE||b==net.minecraft.init.Blocks.TORCH)return true;
            return safeBuildingBlock(block)&&constructionStock()<128;
        }
        return false;
    }
    private int lastClutch=-100;
    private boolean waterClutch(){
        if(onGround||motionY>-.45||fallDistance<3||world.provider.doesWaterVaporize()||age-lastClutch<10)return false;
        int slot=-1;for(int i=0;i<36;i++)if(inventory.getStackInSlot(i).getItem()==Items.WATER_BUCKET){slot=i;break;}
        if(slot<0)return false;
        var eyes=getPositionEyes(1F);
        var hit=world.rayTraceBlocks(eyes,eyes.add(0,-5,0),false,true,false);
        if(hit==null||hit.sideHit!=EnumFacing.UP||!world.isBlockLoaded(hit.getBlockPos())||!world.isAirBlock(hit.getBlockPos().up()))return false;
        BlockPos floor=hit.getBlockPos();
        if(!SurvivorPermissions.allowed(this,floor.up(),true)||!SurvivorPermissions.interact(this,floor)||getDistanceSqToCenter(floor)>20)return false;
        if(Math.abs(motionX)>.45||Math.abs(motionZ)>.45)return false;
        cancelActiveUse();equipInventorySlot(slot);rotationPitch=90;lastClutch=age;
        interactionManager.processRightClick(this,world,getHeldItemMainhand(),EnumHand.MAIN_HAND);
        navigation="water bucket fall recovery";moveForward=0;moveStrafing=0;return true;
    }
    private boolean canAcceptLoot(ItemStack stack){
        if(stack.isEmpty())return false;
        for(int i=0;i<36;i++){
            ItemStack held=inventory.getStackInSlot(i);
            if(held.isEmpty()||ItemStack.areItemsEqual(held,stack)&&ItemStack.areItemStackTagsEqual(held,stack)&&held.getCount()<Math.min(held.getMaxStackSize(),inventory.getInventoryStackLimit()))return true;
        }
        return false;
    }
    private final java.util.LinkedHashMap<Integer,Integer> failedLoot=new java.util.LinkedHashMap<>();
    private int nextInventoryCleanup;
    private boolean freeInventorySlot(){
        if(age<nextInventoryCleanup||target!=null||stressed||dangerousHere()||isHandActive())return false;
        nextInventoryCleanup=age+100;
        for(int i=0;i<36;i++)if(inventory.getStackInSlot(i).isEmpty())return true;
        int chosen=-1,score=-1;
        for(int i=0;i<36;i++){
            ItemStack stack=inventory.getStackInSlot(i);
            if(stack.isEmpty()||stack.getItem().getRegistryName()==null)continue;
            int total=0;
            for(int j=0;j<36;j++){ItemStack other=inventory.getStackInSlot(j);if(!other.isEmpty()&&ItemStack.areItemsEqual(stack,other))total+=other.getCount();}
            boolean protectedStack=work.wantsIngredient(stack)||orders.protectsCargo(stack)||SurvivorSeason.useful(stack)||SurvivorWeapons.isGun(stack)||SurvivorWeapons.isAmmo(stack)
                ||buildItem!=null&&buildItem.equals(stack.getItem().getRegistryName());
            int value=SurvivorInventoryPolicy.discardScore(stack.getItem().getRegistryName().toString(),stack.getCount(),total,protectedStack,stack.hasTagCompound());
            if(value>score){score=value;chosen=i;}
        }
        if(chosen<0)return false;
        int previous=inventory.currentItem,slot=equipInventorySlot(chosen);
        var dropped=dropItem(true); // ordinary Forge toss event, not direct inventory deletion
        if(chosen>=9){
            ItemStack replacement=inventory.getStackInSlot(slot);
            inventory.setInventorySlotContents(slot,inventory.getStackInSlot(chosen));
            inventory.setInventorySlotContents(chosen,replacement);
        }
        inventory.currentItem=previous;inventory.markDirty();
        gunSlot=SurvivorWeapons.loadedGun(this);bowSlot=findBow();foodSlot=findFood();
        if(dropped!=null){
            dropped.setPickupDelay(200);failedLoot.put(dropped.getEntityId(),age+1200);
            while(failedLoot.size()>32)failedLoot.remove(failedLoot.keySet().iterator().next());
            return true;
        }
        return false;
    }
    private BlockPos lootApproach(net.minecraft.entity.item.EntityItem item){
        if(item==null||item.isDead)return null;
        BlockPos at=new BlockPos(item.posX,item.posY,item.posZ);
        BlockPos best=null;double score=Double.POSITIVE_INFINITY;
        for(int dy:new int[]{0,1,-1})for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            BlockPos q=at.add(dx,dy,dz);
            if(!standable(q))continue;
            double ix=q.getX()+.5-item.posX,iy=q.getY()-item.posY,iz=q.getZ()+.5-item.posZ;
            double d=ix*ix+iy*iy+iz*iz;
            if(d>=1.44)continue;
            var eye=new net.minecraft.util.math.Vec3d(q).add(.5,Math.min(1,getEyeHeight()),.5);
            var hit=world.rayTraceBlocks(eye,new net.minecraft.util.math.Vec3d(item.posX,item.posY+.15,item.posZ),false,true,false);
            if(hit!=null&&hit.typeOfHit==net.minecraft.util.math.RayTraceResult.Type.BLOCK)continue;
            double cost=d*4+getDistanceSqToCenter(q)*.05;
            if(cost<score){score=cost;best=q;}
        }
        return best;
    }
    void resourceHarvested(BlockPos pos){nextLootScan=Math.min(nextLootScan,age+5);if(!recoveringNavigation)navigationFailures=0;}
    // ItemPhysic Full replaces the vanilla collision pickup with a sneaking
    // check when customPickup is enabled. Use its normal player actions;
    // never transfer stacks directly or skip Forge pickup/ownership checks.
    private String tryLootPickup(net.minecraft.entity.item.EntityItem item){
        if(item==null||item.isDead||item.world!=world||item.cannotPickup()||item.getOwner()!=null||getDistanceSq(item)>=1.44||!canEntityBeSeen(item)||!canAcceptLoot(item.getItem()))return "ineligible";
        boolean previous=isSneaking();
        int before=item.getItem().getCount();
        try{
            setSneaking(true);
            item.onCollideWithPlayer(this);
        }finally{setSneaking(previous);}
        if(item.isDead||item.getItem().getCount()<before)return "sneak_collision";
        // ItemPhysic's transformed processInitialInteract is also used by its
        // pickup-key packet. EntityPlayer.interactOn preserves Forge interaction
        // hooks; keep the same close-range/LOS/pickup-delay restrictions.
        if(net.minecraftforge.fml.common.Loader.isModLoaded("itemphysic")&&!item.isDead&&!item.cannotPickup()&&item.getOwner()==null&&getDistanceSq(item)<1.44&&canEntityBeSeen(item)){
            interactOn(item,EnumHand.MAIN_HAND);
            if(item.isDead||item.getItem().getCount()<before){swingArm(EnumHand.MAIN_HAND);return "itemphysic_interact";}
            return "sneak_and_interact_rejected";
        }
        return "sneak_collision_rejected";
    }
    private void scanLoot() {
        var oldLoot=loot;loot=null; double distance=144; int checked=0;
        for(net.minecraft.entity.item.EntityItem item:world.getEntitiesWithinAABB(net.minecraft.entity.item.EntityItem.class,getEntityBoundingBox().grow(12))) {
            if(++checked>48) break;
            if(item.isDead || item.getItem().isEmpty() || item.cannotPickup() || item.getOwner()!=null) continue;
            ItemStack stack=item.getItem();
            if(!wantsLoot(stack)||failedLoot.getOrDefault(item.getEntityId(),0)>age)continue;
            if(!canAcceptLoot(stack)&&(!freeInventorySlot()||!canAcceptLoot(stack)))continue;
            double d=getDistanceSq(item);
            if(d<distance && canEntityBeSeen(item)&& (d<1.44||lootApproach(item)!=null)) {loot=item;distance=d;}
        }
        if(loot!=null&&loot!=oldLoot)SurvivorTrace.event(this,"loot_target","item="+loot.getItem().getItem().getRegistryName()+" count="+loot.getItem().getCount()+" entity="+loot.getEntityId()+" at="+loot.getPosition()+" approach="+lootApproach(loot));
    }
    public boolean requestBuild(BlockPos pos) { return requestBuild(pos, null); }
    public boolean requestBuild(BlockPos pos, net.minecraft.util.ResourceLocation item) {
        return requestBuild(pos,item,false);
    }
    boolean requestFieldBench(BlockPos pos){
        return requestBuild(pos,new net.minecraft.util.ResourceLocation("minecraft:crafting_table"),true);
    }
    private int nextWaterFieldBench;
    /** A carried table can replace a shallow flow through normal survival interaction. */
    boolean tryWaterFieldBench(BlockPos here){
        if(age<nextWaterFieldBench||!autonomousEnabled()||stressed||target!=null||dangerousHere()||recoveringNavigation
            ||buildGoal!=null||!onGround||!isInWater()||getAir()<290
            ||isSpectator()||capabilities.isCreativeMode||!fieldBenchFlow(here))return false;
        int slot=-1;
        for(int i=0;i<36;i++)if(!inventory.getStackInSlot(i).isEmpty()
            &&inventory.getStackInSlot(i).getItem()==net.minecraft.item.Item.getItemFromBlock(net.minecraft.init.Blocks.CRAFTING_TABLE)){
            slot=i;break;
        }
        if(slot<0)return false;
        for(EnumFacing side:EnumFacing.HORIZONTALS){
            BlockPos p=here.offset(side),base=p.down();
            // Never activate a container or another interactive tile as placement support.
            if(!fieldBenchFlow(p)||!world.getWorldBorder().contains(p)
                ||world.getBlockState(base).getBlock().hasTileEntity(world.getBlockState(base))
                ||getEntityBoundingBox().intersects(new net.minecraft.util.math.AxisAlignedBB(p))
                ||!SurvivorPermissions.allowed(this,p,true)||!SurvivorPermissions.allowed(this,base,true))continue;
            var top=new net.minecraft.util.math.Vec3d(p.getX()+.5,p.getY(),p.getZ()+.5);
            var eyes=getPositionEyes(1F);
            if(eyes.squareDistanceTo(top)>9)continue;
            var hit=world.rayTraceBlocks(eyes,top.add(0,-.01,0),false,false,false);
            if(hit==null||!base.equals(hit.getBlockPos())||hit.sideHit!=EnumFacing.UP)continue;
            nextWaterFieldBench=age+120;
            lookAt(top.x,top.y,top.z);equipInventorySlot(slot);
            if(!SurvivorPermissions.interact(this,base))return false;
            int before=getHeldItemMainhand().getCount();
            var result=interactionManager.processRightClickBlock(this,world,getHeldItemMainhand(),EnumHand.MAIN_HAND,base,EnumFacing.UP,.5f,1f,.5f);
            if(result!=EnumActionResult.SUCCESS||world.getBlockState(p).getBlock()!=net.minecraft.init.Blocks.CRAFTING_TABLE
                ||getHeldItemMainhand().getCount()>=before)return false;
            swingArm(EnumHand.MAIN_HAND);placedBlocks++;
            var mem=SurvivorMemory.get((WorldServer)world);
            mem.count(getUniqueID(),"placed");mem.protectStructure(world.provider.getDimension(),p,world.getTotalWorldTime());
            work.confirmPlacedBench(p);
            SurvivorTrace.event(this,"water_field_bench","placed carried workstation via native interaction");
            return true;
        }
        return false;
    }
    private boolean fieldBenchFlow(BlockPos p){
        if(!world.isBlockLoaded(p)||!world.isBlockLoaded(p.up())||!world.isBlockLoaded(p.down())
            ||!world.isAirBlock(p.up())||!CellClassifier.isSolidSupport(world,p.down()))return false;
        var state=world.getBlockState(p);
        if(state.getBlock()!=net.minecraft.init.Blocks.WATER&&state.getBlock()!=net.minecraft.init.Blocks.FLOWING_WATER)return false;
        int level=state.getValue(net.minecraft.block.BlockLiquid.LEVEL);
        return level>=1&&level<=7&&!SurvivorTerrain.hazardous(world,p.down());
    }
    boolean requestFieldFurnace(BlockPos pos){
        return requestBuild(pos,new net.minecraft.util.ResourceLocation("minecraft:furnace"),true);
    }
    boolean requestJourneyBlock(BlockPos pos,net.minecraft.util.ResourceLocation item){
        if(!java.util.Set.of("minecraft:obsidian","minecraft:soul_sand","minecraft:torch").contains(item.toString()))return false;
        return requestBuild(pos,item,true);
    }
    boolean requestArenaBlock(BlockPos pos,net.minecraft.util.ResourceLocation item){
        if(!java.util.Set.of("minecraft:iron_block","overlast:final_specimen","minecraft:beacon").contains(item.toString()))return false;
        return requestBuild(pos,item,true);
    }
    private boolean requestBuild(BlockPos pos, net.minecraft.util.ResourceLocation item,boolean fieldBench) {
        if(age<buildRetry||recoveringNavigation)return false;
        if (!world.isBlockLoaded(pos) || (fieldBench?(pos.distanceSq(getPosition())>36):pos.distanceSq(home)>12*12) || !world.isAirBlock(pos) || !SurvivorPermissions.allowed(this,pos,true)) return false;
        if(buildGoal!=null)return buildGoal.equals(pos)&&java.util.Objects.equals(buildItem,item);
        buildGoal = pos; buildRouteFailures=0; buildItem = item; buildMeta=-1;buildState=null;fieldBuild=fieldBench;buildDeadline = age + 400; buildApproach=null;nextBuildApproach=0;invalidateRoute();return true;
    }
    public void fortify() { queueShelter(home,0,1,1); }
    void queueShelter(BlockPos center,int worker,int workers,int levels){
        if(age<buildRetry||recoveringNavigation||work.relocating()||buildGoal!=null||!fortification.isEmpty())return;
        fortification.clear();buildGoal=null;buildApproach=null;placedBlocks=0;skippedBlocks=0;invalidateRoute();
        for(var offset:SurvivorBlueprint.perimeter(worker,workers,levels))fortification.add(center.add(offset.x(),offset.y(),offset.z()));
    }
    boolean neuralBuildPending(){return buildGoal!=null||!fortification.isEmpty();}
    int neuralBlocksPlaced(){return placedBlocks;}
    String buildStatus(){return "placed="+placedBlocks+", skipped="+skippedBlocks+", queued="+(fortification.size()+(buildGoal==null?0:1));}
    private BlockPos findBuildApproach(){
        if(buildGoal==null)return null;
        if(age<nextBuildApproach&&buildApproach!=null&&failedBuildApproaches.getOrDefault(buildApproach,0)<=age&&standable(buildApproach))return buildApproach;
        nextBuildApproach=age+20;buildApproach=null;double best=Double.MAX_VALUE;
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)for(int dy=-4;dy<=0;dy++){
            if(x==0&&z==0)continue;
            BlockPos p=buildGoal.add(x,dy,z);
            if(failedBuildApproaches.getOrDefault(p,0)>age||!standable(p)||!fieldBuild&&p.distanceSq(home)>(buildItem!=null&&(buildItem.toString().equals("minecraft:crafting_table")||buildItem.toString().equals("minecraft:furnace")||buildItem.toString().equals("minecraft:iron_block")||buildItem.toString().equals("overlast:final_specimen")||buildItem.toString().equals("minecraft:beacon")||buildItem.toString().equals("minecraft:obsidian")||buildItem.toString().equals("minecraft:soul_sand")||buildItem.toString().equals("minecraft:torch"))?128*128:144))continue;
            double d=getDistanceSqToCenter(p)+.25*p.distanceSq(buildGoal);
            if(d<best){best=d;buildApproach=p;}
        }
        return buildApproach;
    }
    int constructionStock(){
        int total=0;
        for(int i=0;i<36;i++){
            ItemStack s=inventory.getStackInSlot(i);
            if(!s.isEmpty()&&s.getItem() instanceof ItemBlock b&&safeBuildingBlock(b))total+=s.getCount();
        }
        return total;
    }
    private static boolean safeBuildingBlock(ItemBlock b){
        var block=b.getBlock();
        return block==net.minecraft.init.Blocks.OBSIDIAN||block==net.minecraft.init.Blocks.COBBLESTONE||block==net.minecraft.init.Blocks.STONE||block==net.minecraft.init.Blocks.PLANKS||block==net.minecraft.init.Blocks.BRICK_BLOCK||block==net.minecraft.init.Blocks.STONEBRICK||block==net.minecraft.init.Blocks.END_STONE||block==net.minecraft.init.Blocks.NETHERRACK;
    }
    int missingWallBlocks(){
        int missing=0;
        for(var offset:SurvivorStrongholdPlan.structure()){
            BlockPos p=home.add(offset.x(),offset.y(),offset.z());
            if(world.isBlockLoaded(p)&&world.isAirBlock(p))missing++;
        }
        return missing;
    }
    private boolean carriedBlock(net.minecraft.block.Block block){
        for(int i=0;i<36;i++){ItemStack stack=inventory.getStackInSlot(i);if(!stack.isEmpty()&&stack.getItem()==net.minecraft.item.Item.getItemFromBlock(block))return true;}
        return false;
    }
    boolean needsGate(){BlockPos p=home.add(0,0,-2);return world.isBlockLoaded(p)&&world.isAirBlock(p);}
    boolean needsLadder(){
        for(int y=0;y<=3;y++){BlockPos p=home.add(1,y,1);if(world.isBlockLoaded(p)&&world.isAirBlock(p))return true;}
        return false;
    }
    private boolean queueLadder(){
        if(!carriedBlock(net.minecraft.init.Blocks.LADDER))return false;
        BlockPos hatch=home.add(1,2,1);
        if(!world.isBlockLoaded(hatch)||(!world.isAirBlock(hatch)&&world.getBlockState(hatch).getBlock()!=net.minecraft.init.Blocks.LADDER))return false;
        for(int y=0;y<=3;y++){
            BlockPos p=home.add(1,y,1),support=p.east();
            if(world.isBlockLoaded(p)&&world.isAirBlock(p)&&world.isBlockLoaded(support)&&world.getBlockState(support).isFullCube()&&requestBuild(p,new net.minecraft.util.ResourceLocation("minecraft:ladder")))return true;
        }
        return false;
    }
    private void planDefenseRepair(){
        if(SurvivorKupolBase.active(this)||!autonomousEnabled()||stressed||target!=null||age<alertUntil||age<nextDefenseScan||buildGoal!=null||!fortification.isEmpty())return;
        nextDefenseScan=age+100;
        if(queueLadder())return;
        if(missingWallBlocks()<8&&lavaTrap.autoPlan(age))return;
        if(carriedBlock(net.minecraft.init.Blocks.OAK_FENCE_GATE)){
            BlockPos gate=home.add(0,0,-2);
            if(world.isBlockLoaded(gate)&&world.isAirBlock(gate)&&world.isBlockLoaded(gate.down())&&CellClassifier.isSolidSupport(world,gate.down())&&requestBuild(gate,new net.minecraft.util.ResourceLocation("minecraft:fence_gate")))return;
        }
        if(carriedBlock(net.minecraft.init.Blocks.TORCH)){
            BlockPos p=home.add(-1,0,1);
            if(world.isBlockLoaded(p)&&world.isAirBlock(p)&&world.isBlockLoaded(p.down())&&CellClassifier.isSolidSupport(world,p.down())&&requestBuild(p,new net.minecraft.util.ResourceLocation("minecraft:torch")))return;
        }
        int available=constructionStock();
        if(available<4)return;
        // Keep basic crafting stock available while repairing the perimeter.
        available=Math.max(0,available-4);if(available==0)return;
        for(var offset:SurvivorStrongholdPlan.structure()){
            if(available<=0)break;
            if(offset.kind()==SurvivorStrongholdPlan.Kind.BAFFLE&&SurvivorTerrain.safeExits(world,home)<2)continue;
            BlockPos p=home.add(offset.x(),offset.y(),offset.z());
            if(!world.isBlockLoaded(p)||!world.isBlockLoaded(p.down())||!world.isAirBlock(p)||!SurvivorPermissions.allowed(this,p,true))continue;
            if(!hasBuildSupport(p)&&!fortification.contains(p.down())&&!queuedNeighbor(p))continue;
            fortification.add(p);available--;
        }
    }
    private boolean hasBuildSupport(BlockPos p){
        for(EnumFacing f:EnumFacing.values()){
            BlockPos q=p.offset(f);
            if(world.isBlockLoaded(q)&&world.getBlockState(q).isFullCube()&&SurvivorPermissions.allowed(this,q,true))return true;
        }
        return false;
    }
    private boolean queuedNeighbor(BlockPos p){
        for(EnumFacing f:EnumFacing.HORIZONTALS)if(fortification.contains(p.offset(f)))return true;
        return false;
    }
    private void planFortification() {
        if(buildGoal!=null && age>=buildDeadline){BlockPos failed=buildApproach;if(failed!=null)failedBuildApproaches.put(failed.toImmutable(),age+2400);buildGoal=null;buildApproach=null;skippedBlocks++;buildRetry=age+600;invalidateRoute();}
        if(age<buildRetry||recoveringNavigation||work.relocating())return;
        if(!SurvivorKupolBase.active(this)&&buildGoal==null && !fortification.isEmpty() && age%20==1&&!journey.expeditionActive()&&!orders.active()&&!schematic.active()&&!furnace.active()&&getFoodStats().getFoodLevel()>=12) {
            BlockPos p=fortification.removeFirst();
            if(!hasBuildSupport(p)||!requestBuild(p))skippedBlocks++;
        }
    }
    public String reply(String message) {
        if (age < nextChat) return null;
        nextChat = age + 200;
        String msg = message.toLowerCase(java.util.Locale.ROOT);
        String contact=SurvivorContacts.reply(msg);if(contact!=null)return contact;
        if (msg.contains("привет") || msg.contains("здравств")) return "Привет! Я ИИ-выживший, сейчас " + russianActivity() + ".";
        if (msg.contains("здоров") || msg.contains("хп")) return "Здоровье: " + Math.round(getHealth()) + "/" + Math.round(getMaxHealth()) + ".";
        if (msg.contains("работ") || msg.contains("план") || msg.contains("роль")) return "Моя задача: " + work.status() + ".";
        if (msg.contains("патрон") || msg.contains("оруж")) return gunSlot >= 0 ? "Есть заряженное оружие." : "Заряженного оружия сейчас нет.";
        if (msg.contains("паразит") || msg.contains("вагрант")) return target == null ? "Видимых противников сейчас нет." : "Вижу противника: " + target.getName() + ".";
        return "Сейчас " + russianActivity() + ". Я ИИ, пока понимаю вопросы о здоровье, оружии и противниках.";
    }
    private String russianActivity() {
        return switch (activity) { case "combat" -> "в бою"; case "retreat" -> "отступаю"; case "build" -> "укрепляю позицию"; case "scavenge" -> "собираю ресурсы"; case "eat" -> "восстанавливаю силы"; default -> "патрулирую"; };
    }
    // Manhunt's exact Modular Warfare build implements ISpecialArmor on ItemMWArmor.
    // Only approved human equipment, never parasite armor.
    private double humanArmorScore(ItemStack stack){
        if(stack.isEmpty()||!(stack.getItem() instanceof net.minecraft.item.ItemArmor armor))return -1;
        var id=armor.getRegistryName();
        if(id==null||!java.util.Set.of("minecraft","modularwarfare","thermalfoundation").contains(id.getNamespace()))return -1;
        double protection=armor.damageReduceAmount;
        if(armor instanceof net.minecraftforge.common.ISpecialArmor special){
            try{protection=Math.max(0,special.getArmorDisplay(this,stack,armor.armorType.getIndex()));}
            catch(RuntimeException|LinkageError e){return -1;}
        }
        int ench=net.minecraft.enchantment.EnchantmentHelper.getEnchantmentLevel(net.minecraft.init.Enchantments.PROTECTION,stack);
        double durability=stack.isItemStackDamageable()?Math.max(0.0,1.0-(double)stack.getItemDamage()/Math.max(1,stack.getMaxDamage())):1.0;
        return (protection+ench*.75)*(durability<.15?.55:1.0)+durability*.2;
    }
    private void equipEmergencyTotem(){
        if(getHeldItemOffhand().getItem()==Items.TOTEM_OF_UNDYING)return;
        for(int i=0;i<36;i++)if(inventory.getStackInSlot(i).getItem()==Items.TOTEM_OF_UNDYING&&!orders.protectsCargo(inventory.getStackInSlot(i))){
            if(isHandActive()&&getActiveHand()==EnumHand.OFF_HAND)resetActiveHand();
            ItemStack previous=getHeldItemOffhand(),totem=inventory.getStackInSlot(i);
            inventory.setInventorySlotContents(i,previous);setHeldItem(EnumHand.OFF_HAND,totem);inventory.markDirty();return;
        }
    }
    private void equipHumanArmor(){
        for(int i=0;i<36;i++){
            ItemStack s=inventory.getStackInSlot(i);
            if(s.isEmpty()||!(s.getItem() instanceof net.minecraft.item.ItemArmor armor))continue;
            double score=humanArmorScore(s);if(score<0)continue;
            var slot=armor.armorType;
            ItemStack old=getItemStackFromSlot(slot);
            if(!old.isEmpty()&&(!(old.getItem() instanceof net.minecraft.item.ItemArmor)||humanArmorScore(old)>=score))continue;
            inventory.setInventorySlotContents(i,old);
            setItemStackToSlot(slot,s);inventory.markDirty();
        }
        if(getHealth()<getMaxHealth()*.4f&&getHeldItemOffhand().getItem()!=Items.TOTEM_OF_UNDYING){
            for(int i=0;i<36;i++)if(inventory.getStackInSlot(i).getItem()==Items.TOTEM_OF_UNDYING){
                ItemStack previous=getHeldItemOffhand(),totem=inventory.getStackInSlot(i);
                inventory.setInventorySlotContents(i,previous);setHeldItem(EnumHand.OFF_HAND,totem);inventory.markDirty();return;
            }
        }
        if(getHeldItemOffhand().isEmpty()||getHeldItemOffhand().getItem()==Items.SHIELD&&getHeldItemOffhand().getItemDamage()>getHeldItemOffhand().getMaxDamage()*.85)for(int i=0;i<36;i++){
            ItemStack shield=inventory.getStackInSlot(i);
            if(shield.getItem()!=Items.SHIELD||shield.isEmpty())continue;
            if(!getHeldItemOffhand().isEmpty()&&shield.getItemDamage()>=getHeldItemOffhand().getItemDamage())continue;
            inventory.setInventorySlotContents(i,getHeldItemOffhand());
            setHeldItem(EnumHand.OFF_HAND,shield);inventory.markDirty();break;
        }
    }
    boolean safeFood(ItemStack s){
        if(s.isEmpty()||!(s.getItem() instanceof ItemFood))return false;
        var item=s.getItem();
        return item!=Items.SPIDER_EYE&&item!=Items.POISONOUS_POTATO&&item!=Items.ROTTEN_FLESH&&!(item==Items.FISH&&s.getMetadata()==3);
    }
    int bestMelee(){return findMelee();}
    void faceEntityForFood(EntityLivingBase e){lookAt(e.posX,e.posY+e.getEyeHeight(),e.posZ);}
    private int findFood() {
        int best=-1;float score=-1;
        for(int i=0;i<36;i++){
            ItemStack s=inventory.getStackInSlot(i);
            if(!safeFood(s)||!(s.getItem() instanceof ItemFood food))continue;
            float v=food.getHealAmount(s)+2*food.getSaturationModifier(s);
            if(v>score){score=v;best=i;}
        }
        return best;
    }
    private int lowDamageStreak,secondaryUntil,sTapUntil,trackedHit=-1;
    private int findMelee() {
        int best=-1;float score=-1;
        for(int i=0;i<36;i++){
            ItemStack s=inventory.getStackInSlot(i);
            if(s.isEmpty()||s.getItem().getRegistryName()==null)continue;
            String namespace=s.getItem().getRegistryName().getNamespace();
            if(!(s.getItem() instanceof net.minecraft.item.ItemSword)&&!(s.getItem() instanceof net.minecraft.item.ItemAxe)&&!"tetra".equals(namespace))continue;
            if(!java.util.Set.of("minecraft","tetra","thermalfoundation").contains(namespace))continue;
            double damage=1;
            for(var modifier:s.getAttributeModifiers(net.minecraft.inventory.EntityEquipmentSlot.MAINHAND).get(net.minecraft.entity.SharedMonsterAttributes.ATTACK_DAMAGE.getName()))
                if(modifier.getOperation()==0)damage+=modifier.getAmount();
            if(damage<=1||!Double.isFinite(damage))continue;
            if(!com.x4yi.automata.ai.EquipmentSelector.hasSafeDurability(s))continue;
            float v=(float)com.x4yi.automata.ai.EquipmentSelector.scoreMeleeWeapon(s)+net.minecraft.enchantment.EnchantmentHelper.getEnchantmentLevel(net.minecraft.init.Enchantments.SHARPNESS,s)*.5f;
            if(age<secondaryUntil&&s.getItem()==getHeldItemMainhand().getItem())v*=.25f;
            var style=com.x4yi.automata.ai.jobs.WeaponCombatProfile.resolve(s);
            if(style.getRole()!=com.x4yi.automata.ai.jobs.WeaponCombatProfile.CombatRole.MELEE)continue;
            if(target!=null&&style.prefersCrits()&&target.getTotalArmorValue()>=8)v*=1.12f;
            if(target!=null&&style.getStyle()==com.x4yi.automata.ai.jobs.WeaponCombatProfile.WeaponCombatStyle.RAPID_BRAWLER&&target.getMaxHealth()<20)v*=1.08f;
            if(v>score){best=i;score=v;}
        }
        return best;
    }
    private void placeRequestedBlock() {
        if (buildGoal == null || age < nextBuild || getDistanceSqToCenter(buildGoal) > 16) return;
        if(getEntityBoundingBox().intersects(new net.minecraft.util.math.AxisAlignedBB(buildGoal)))return;
        nextBuild = age + 20;
        if (!world.isBlockLoaded(buildGoal) || !world.isAirBlock(buildGoal) || !SurvivorPermissions.allowed(this,buildGoal,true)) { buildGoal = null; return; }
        int slot = -1;
        for (int i=0; i<36; i++) if (inventory.getStackInSlot(i).getItem() instanceof ItemBlock block && !inventory.getStackInSlot(i).isEmpty() && (buildItem != null ? buildItem.equals(block.getRegistryName())&&(buildMeta<0||inventory.getStackInSlot(i).getMetadata()==buildMeta) : safeBuildingBlock(block))) { slot=i; break; }
        if (slot < 0) { skippedBlocks+=1+fortification.size();buildGoal=null;buildApproach=null;fortification.clear();invalidateRoute();return; }
        for (EnumFacing side : EnumFacing.values()) {
            if(buildState==null&&buildItem!=null&&buildItem.toString().equals("minecraft:ladder")&&side!=EnumFacing.WEST)continue;
            if(buildState==null&&buildItem!=null&&(buildItem.toString().equals("minecraft:fence_gate")||buildItem.toString().equals("minecraft:torch"))&&side!=EnumFacing.UP)continue;
            BlockPos support = buildGoal.offset(side.getOpposite());
            if (!world.isBlockLoaded(support) || world.isAirBlock(support) || !SurvivorPermissions.allowed(this,support,true)) continue;
            double[] heights=buildState!=null&&side.getAxis()!=EnumFacing.Axis.Y?new double[]{.25,.75,.5}:new double[]{.5+side.getYOffset()*.5};
            for(double height:heights){
                var hit=new net.minecraft.util.math.Vec3d(support).add(.5+side.getXOffset()*.5,height,.5+side.getZOffset()*.5);
                var trace=world.rayTraceBlocks(getPositionEyes(1F),hit.add(-side.getXOffset()*.01,-side.getYOffset()*.01,-side.getZOffset()*.01),false,false,false);
                if(trace==null||!support.equals(trace.getBlockPos())||trace.sideHit!=side||getPositionEyes(1F).squareDistanceTo(trace.hitVec)>20.25)continue;
                float hx=(float)(trace.hitVec.x-support.getX()),hy=(float)(trace.hitVec.y-support.getY()),hz=(float)(trace.hitVec.z-support.getZ());
                if(buildState!=null){
                    ItemStack held=inventory.getStackInSlot(slot);
                    if(!(held.getItem() instanceof ItemBlock block))continue;
                    float oldYaw=rotationYaw,oldPitch=rotationPitch,oldHead=rotationYawHead;
                    double dx=trace.hitVec.x-posX,dz=trace.hitVec.z-posZ,dy=trace.hitVec.y-posY-getEyeHeight();
                    rotationYaw=(float)Math.toDegrees(Math.atan2(dz,dx))-90F;
                    rotationPitch=(float)-Math.toDegrees(Math.atan2(dy,Math.hypot(dx,dz)));rotationYawHead=rotationYaw;
                    var expected=block.getBlock().getStateForPlacement(world,buildGoal,side,hx,hy,hz,block.getMetadata(held.getMetadata()),this,EnumHand.MAIN_HAND);
                    if(!buildState.equals(expected)){
                        rotationYaw=oldYaw;rotationPitch=oldPitch;rotationYawHead=oldHead;continue;
                    }
                }else lookAt(hit.x,hit.y,hit.z);
                equipInventorySlot(slot);moveForward=0;moveStrafing=0;
                boolean wasSneaking=isSneaking();
                EnumActionResult result;
                try{
                    if(buildState!=null)setSneaking(true);
                    result=interactionManager.processRightClickBlock(this,world,getHeldItemMainhand(),EnumHand.MAIN_HAND,support,side,hx,hy,hz);
                }finally{setSneaking(wasSneaking);}
                if(result==EnumActionResult.SUCCESS&&!world.isAirBlock(buildGoal)){
                    swingArm(EnumHand.MAIN_HAND);furnace.placed(buildGoal);autoTurret.placed(buildGoal);vehicles.placed(buildGoal);journey.castPlaced(buildGoal);placedBlocks++;
                    SurvivorMemory.get((WorldServer)world).protectStructure(world.provider.getDimension(),buildGoal,world.getTotalWorldTime());SurvivorMemory.get((WorldServer)world).count(getUniqueID(),"placed");buildGoal=null;buildApproach=null;buildState=null;invalidateRoute();
                }
                return;
            }
        }
    }
    @Override public boolean isServerWorld(){return !world.isRemote;}
    private net.minecraft.util.DamageSource recentDamageCause;
    private int damageCauseAge=-10000;
    void rememberDamageCause(net.minecraft.util.DamageSource source){recentDamageCause=source;damageCauseAge=age;}
    net.minecraft.util.DamageSource recentDamageCause(){return age-damageCauseAge<=100?recentDamageCause:null;}
    private EntityLivingBase vagrantTarget;
    private BlockPos vagrantWander;
    private int nextVagrantTargetScan,nextVagrantWander,vagrantRouteFailures;
    private BlockPos vagrantNavGoal;
    private int vagrantNavSince;
    private BlockPos vagrantRecentCorner;
    private int vagrantCornerUntil, nextVagrantShortProbe;
    private static double cornerDistanceSq(BlockPos corner,double x,double z){
        double dx=x-corner.getX()-.5,dz=z-corner.getZ()-.5;
        return dx*dx+dz*dz;
    }
    private boolean recentCorner(BlockPos p){
        return vagrantRecentCorner!=null&&age<vagrantCornerUntil
            &&Math.abs(p.getY()-vagrantRecentCorner.getY())<=2
            &&cornerDistanceSq(vagrantRecentCorner,p.getX()+.5,p.getZ()+.5)<4;
    }
    private boolean wouldReenterCorner(BlockPos step){
        return recentCorner(step)&&cornerDistanceSq(vagrantRecentCorner,step.getX()+.5,step.getZ()+.5)+.1
            <cornerDistanceSq(vagrantRecentCorner,posX,posZ);
    }
    private it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap vagrantPathPenalties(BlockPos goal){
        var out=pathPenalties(goal);
        if(vagrantRecentCorner!=null&&age<vagrantCornerUntil){
            BlockPos c=vagrantRecentCorner;
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)for(int y=-2;y<=2;y++){
                long key=PackedPos.pack(c.getX()+x,c.getY()+y,c.getZ()+z);
                out.put(key,Math.max(80,out.get(key)));
            }
        }
        return out;
    }
    private void navigateVagrant(BlockPos goal){
        if(goal==null)return;
        if(vagrantNavGoal==null||vagrantNavGoal.distanceSq(goal)>16){
            invalidateRoute();vagrantNavGoal=goal.toImmutable();vagrantNavSince=age;vagrantRouteFailures=0;
        }
        if(atNavigationGoal(vagrantNavGoal)||getDistanceSqToCenter(vagrantNavGoal)<1.25){if(pending!=null||step<path.length())invalidateRoute();vagrantNavGoal=null;vagrantWander=null;return;}
        if(pending!=null&&!pending.isDone()&&age-submittedAt>=80){invalidateRoute();nextPlan=age+10;vagrantRouteFailures++;}
        if(pending!=null&&pending.isDone()){
            try{path=pending.getNow(PathResult.EMPTY);}catch(RuntimeException ex){path=PathResult.EMPTY;}
            pending=null;step=0;
            if(submittedFrom!=null&&getPosition().distanceSq(submittedFrom)>4){path=PathResult.EMPTY;nextPlan=age+5;}
            else if(path.length()==0){vagrantRouteFailures++;nextPlan=age+20;}
            SurvivorTrace.event(this,"vagrant_path_result","steps="+path.length()+" complete="+path.isComplete());
        }
        if(vagrantRouteFailures>=3||age-vagrantNavSince>=600){
            if(vagrantTarget==null){vagrantWander=null;nextVagrantWander=age;}
            invalidateRoute();vagrantNavGoal=null;nextPlan=age+20;return;
        }
        if(step<path.length()){followPath();if(moveForward>0&&getFoodStats().getFoodLevel()>6)setSprinting(true);return;}
        if(pending==null&&age>=nextPlan&&(onGround||isInWater()||isOnLadder())&&world.isBlockLoaded(vagrantNavGoal)){
            nextPlan=age+15;submittedAt=age;submittedFrom=getPosition();submittedGoal=vagrantNavGoal;plannedGoal=vagrantNavGoal;cancelled=new AtomicBoolean();
            pending=PathfindingExecutor.submitServerGoal(world,getPosition(),vagrantNavGoal,2,
                new PathfindingSettings(false,true,false,SurvivorSpatialPolicy.nodeBudget(stressed,searchDifficulty),2,0,SurvivorSpatialPolicy.timeBudget(stressed,searchDifficulty),true),cancelled,vagrantPathPenalties(vagrantNavGoal),null,new SurvivorContinuousPhysics.Pose(posX,posY,posZ),navigationPhysicsProfile());
            navigation="vagrant path planning";
            SurvivorTrace.event(this,"vagrant_path_request","goal="+vagrantNavGoal);
        }else if(pending==null)walkLocal(vagrantNavGoal);
    }
    private boolean vagrantMode;
    private BlockPos vagrantContact;
    private final VagrantPatrolPolicy.Recovery vagrantRecovery=new VagrantPatrolPolicy.Recovery();
    private int vagrantContactUntil;
    private final java.util.LinkedHashMap<BlockPos,Integer> vagrantVisited=new java.util.LinkedHashMap<>();
    void resetVagrantOrder(){invalidateRoute();vagrantWander=null;vagrantNavGoal=null;vagrantTarget=null;vagrantContact=null;vagrantRecovery.reset();physicalGoal=null;nextVagrantTargetScan=age;nextVagrantWander=age;}
    private boolean huntingOrder(){
        return "VAGRANT_HUNT".equals(SurvivorMemory.missions(this).mission(getUniqueID()).kind());
    }
    private BlockPos chooseVagrantWander(boolean hunt){
        BlockPos here=getPosition(),best=null;double bestScore=-Double.MAX_VALUE;
        SurvivorMemory memory=SurvivorMemory.get((WorldServer)world);
        int dim=world.provider.getDimension();long now=world.getTotalWorldTime();
        vagrantVisited.entrySet().removeIf(e->e.getValue()<=age);
        for(int i=0;i<VagrantPatrolPolicy.samples(stressed);i++){
            int radius=hunt?12+getRNG().nextInt(25):5+getRNG().nextInt(15);
            double a=getRNG().nextDouble()*Math.PI*2;
            BlockPos col=here.add(Math.round(Math.cos(a)*radius),0,Math.round(Math.sin(a)*radius));
            for(int dy:new int[]{0,1,-1,3,-3,6,-6}){
                BlockPos p=col.up(dy);
                if(recentCorner(p)||!standable(p))continue;
                double score=radius-Math.abs(dy)*2-memory.areaPenalty(getUniqueID(),dim,p,now);
                for(BlockPos old:vagrantVisited.keySet())if(old.distanceSq(p)<64)score-=50;
                if(vagrantContact!=null&&age<vagrantContactUntil)score-=Math.sqrt(p.distanceSq(vagrantContact))*.5;
                if(score>bestScore){bestScore=score;best=p;}
                break;
            }
        }
        if(best!=null)return best;
        // Hunt samples often lie outside a cave or loaded chunk. Use a short
        // loaded step as a staging point before retrying a distant patrol.
        int rotation=Math.floorMod(getUniqueID().hashCode()+age/40,8);
        BlockPos fallback=null;int fallbackRisk=Integer.MAX_VALUE;
        for(int radius:new int[]{2,4,6})for(int i=0;i<8;i++){
            double angle=(i+rotation)*Math.PI/4;
            BlockPos col=here.add(Math.round(Math.cos(angle)*radius),0,Math.round(Math.sin(angle)*radius));
            for(int dy:new int[]{0,1,-1,2,-2}){
                BlockPos p=col.up(dy);
                if(!standable(p)||!world.getWorldBorder().contains(p)||vagrantVisited.containsKey(p)||recentCorner(p))continue;
                if(SurvivorTerrain.safeExits(world,p)>0){
                    int risk=memory.areaPenalty(getUniqueID(),dim,p,now);
                    if(risk==0)return p;
                    if(risk<fallbackRisk){fallback=p;fallbackRisk=risk;}
                }
            }
        }
        return fallback;
    }
    // Do not run human equipment, food, factories or anti-parasite tactics on a vagrant.
    // Reuse ordinary movement and Cotesia's own melee capability.
    private final VagrantTickProbe physicalProbe=new VagrantTickProbe();
    private boolean samplingPhysicalTick;
    private String latestPhysicalTick="pending";
    @Override public void onUpdateEntity(){
        if(!vagrantMode||age%200!=1){super.onUpdateEntity();return;}
        physicalProbe.begin(posX,posY,posZ,motionY);
        samplingPhysicalTick=true;
        try{super.onUpdateEntity();}
        finally{
            samplingPhysicalTick=false;
            latestPhysicalTick=physicalProbe.finish(posX,posY,posZ,motionY);
        }
    }
    @Override public void onLivingUpdate(){
        if(samplingPhysicalTick)physicalProbe.living=true;
        super.onLivingUpdate();
    }
    @Override public void travel(float strafe,float vertical,float forward){
        if(samplingPhysicalTick)physicalProbe.travel=true;
        super.travel(strafe,vertical,forward);
    }
    @Override public void move(net.minecraft.entity.MoverType type,double x,double y,double z){
        if(!samplingPhysicalTick){super.move(type,x,y,z);return;}
        physicalProbe.move=true;
        double beforeX=posX,beforeY=posY,beforeZ=posZ;
        super.move(type,x,y,z);
        physicalProbe.moved|=VagrantTickProbe.shifted(beforeX,beforeY,beforeZ,posX,posY,posZ);
    }
    private String vagrantPhysicalState(){
        var feet=getEntityBoundingBox().contract(.01,0,.01);
        var here=getPosition();
        boolean loaded=world.isBlockLoaded(here)&&world.isBlockLoaded(here.down());
        var below=new net.minecraft.util.math.AxisAlignedBB(feet.minX,feet.minY-.16,feet.minZ,feet.maxX,feet.minY,feet.maxZ);
        boolean support=loaded&&!world.getCollisionBoxes(null,below).isEmpty();
        boolean intersects=loaded&&!world.getCollisionBoxes(null,feet).isEmpty();
        return "ground="+onGround+" support="+support+" embedded="+intersects+" loaded="+loaded
            +" water="+isInWater()+" ladder="+isOnLadder()+" gravity="+!hasNoGravity()
            +" flying="+capabilities.isFlying+" riding="+isRiding()+" sneaking="+isSneaking()
            +" levitation="+isPotionActive(net.minecraft.init.MobEffects.LEVITATION)
            +" motion="+motionX+","+motionY+","+motionZ+" tickStage="+latestPhysicalTick;
    }
    private VagrantCeilingEscape.Direction ceilingEscapeTarget;
    private int ceilingEscapeUntil,ceilingEscapeRetry;
    private double ceilingEscapeStartY;
    private boolean steerFromClimbCeiling(boolean movingIntent,boolean stalled){
        if(!movingIntent||onGround||!isEntityAlive()||isSneaking()||isInWater()||isInLava()
            ||isOnLadder()||isRiding()||isElytraFlying()||capabilities.isFlying||hasNoGravity()
            ||isPotionActive(net.minecraft.init.MobEffects.LEVITATION)||getHealth()<12){
            ceilingEscapeTarget=null;return false;
        }
        if(ceilingEscapeTarget==null){
            if(!stalled||stressed||age<ceilingEscapeRetry||fallDistance>1
                ||!VagrantCeilingEscape.nativeLift(motionY,motionX,motionZ))return false;
            ceilingEscapeRetry=age+200;
            var direction=VagrantCeilingSteering.plan(world,getEntityBoundingBox());
            if(direction==null)return false;
            ceilingEscapeTarget=new VagrantCeilingEscape.Direction(posX+direction.x(),posZ+direction.z());
            ceilingEscapeStartY=posY;
            ceilingEscapeUntil=age+16;
            SurvivorTrace.event(this,"vagrant_ceiling_escape","collision-checked lateral movement");
        }
        if(age>=ceilingEscapeUntil||Math.abs(posY-ceilingEscapeStartY)>.065||motionY<-.02){
            ceilingEscapeTarget=null;return false;
        }
        double dx=ceilingEscapeTarget.x()-posX,dz=ceilingEscapeTarget.z()-posZ,dist=Math.hypot(dx,dz);
        if(dist<.08||!VagrantCeilingSteering.corridor(world,getEntityBoundingBox(),dx/dist*.12,dz/dist*.12)){
            ceilingEscapeTarget=null;return false;
        }
        var input=VagrantCeilingEscape.input(new VagrantCeilingEscape.Direction(dx,dz),rotationYaw);
        moveStrafing=(float)input.x();moveForward=(float)input.z();
        navigation="vagrant recovery: steer away from blocked climb";return true;
    }
    private VagrantWallDescent vagrantWallDescent;
    private VagrantCeilingEscape.Direction vagrantShortDrop;
    private int vagrantShortDropUntil;
    private double shortDropX,shortDropY,shortDropZ;
    private int nextVagrantWallProbe;
    private boolean holdShortDrop(boolean movingIntent){
        if(vagrantShortDrop==null)return false;
        var d=vagrantShortDrop;
        double n=Math.hypot(d.x(),d.z());
        if(!movingIntent||onGround||!isEntityAlive()||age>=vagrantShortDropUntil
            ||Math.hypot(posX-shortDropX,posZ-shortDropZ)>.20||posY>shortDropY+.02
            ||posY<shortDropY-1.45||isInWater()||isInLava()||isOnLadder()||isRiding()
            ||isSneaking()||hasNoGravity()||capabilities.isFlying||isElytraFlying()
            ||!VagrantCeilingSteering.corridor(world,getEntityBoundingBox(),d.x()/n*.06,d.z()/n*.06)){
            SurvivorTrace.event(this,"vagrant_short_drop_end",onGround?"landed":"released");
            if(onGround&&posY<shortDropY-.5){
                vagrantRecentCorner=new BlockPos(shortDropX,shortDropY,shortDropZ);
                vagrantCornerUntil=age+2400;
                vagrantWander=null;vagrantNavGoal=null;invalidateRoute();
                localStep=null;nextVagrantWander=age;
                vagrantRecovery.reset();
            }
            vagrantShortDrop=null;
            return false;
        }
        var input=VagrantCeilingEscape.input(d,rotationYaw);
        moveStrafing=(float)input.x();moveForward=(float)input.z();
        setSprinting(false);
        navigation="vagrant recovery: short dry corner descent";
        return true;
    }
    private boolean recoverVagrantMovement(boolean movingIntent){
        if(holdShortDrop(movingIntent))return true;
        if(vagrantWallDescent!=null){
            if(vagrantWallDescent.tick(this,age,movingIntent)){
                navigation="vagrant recovery: controlled wall descent";
                return true;
            }
            SurvivorTrace.event(this,"vagrant_wall_descent_end",onGround?"landed":"released");
            vagrantWallDescent=null;
            vagrantRecovery.reset();
            vagrantNavGoal=null;vagrantWander=null;nextVagrantWander=age;
        }
        boolean wasEscalated=vagrantRecovery.escalated();
        boolean stalled=vagrantRecovery.observe(age,movingIntent,posX,posY,posZ);
        if(stalled){
            BlockPos failed=vagrantNavGoal;
            if(vagrantWander!=null)vagrantVisited.put(vagrantWander.toImmutable(),age+2400);
            while(vagrantVisited.size()>32)vagrantVisited.remove(vagrantVisited.keySet().iterator().next());
            vagrantWander=null;vagrantNavGoal=null;invalidateRoute();nextVagrantWander=age;
            physicalGoal=null;navigation="vagrant recovery: new direction";
            if(!wasEscalated&&vagrantRecovery.escalated()){
                String evidence="VAGRANT_NAV: stalled after recovery; goal="+failed+" "+vagrantPhysicalState();
                SurvivorTrace.event(this,"diagnosis",evidence);
                AutomataMod.LOGGER.warn("ManhuntAI diagnostic {} {}",getName(),evidence);
            }
        }
        if(steerFromClimbCeiling(movingIntent,stalled))return true;
        if(stalled&&movingIntent&&!stressed&&getHealth()<12
            &&(age>=nextVagrantWallProbe||age>=nextVagrantShortProbe)
            &&!isInWater()&&!isInLava()&&!isOnLadder()&&!isRiding()&&!isElytraFlying()
            &&!capabilities.isFlying&&!hasNoGravity()&&fallDistance<1
            &&!isPotionActive(net.minecraft.init.MobEffects.LEVITATION)
            &&VagrantCeilingEscape.nativeLift(motionY,motionX,motionZ)){
            boolean longProbe=age>=nextVagrantWallProbe;
            long workMicros=0;
            if(longProbe){
                nextVagrantWallProbe=age+2400;
                long wallProbeStart=System.nanoTime();
                vagrantWallDescent=VagrantWallDescent.plan(this,age);
                workMicros=(System.nanoTime()-wallProbeStart)/1000;
            }
            if(vagrantWallDescent!=null){
                SurvivorTrace.event(this,"vagrant_wall_descent_begin","checked collision geometry, planner_us="+workMicros);
                if(vagrantWallDescent.tick(this,age,true)){
                    navigation="vagrant recovery: controlled wall descent";
                    return true;
                }
                vagrantWallDescent=null;
            }else{
                if(longProbe)SurvivorTrace.event(this,"vagrant_wall_descent_refused","no checked wall descent; planner_us="+workMicros);
                // Retry a bounded short check independently of the expensive wall search.
                if(age>=nextVagrantShortProbe&&getHealth()>=2&&fallDistance<.2f&&!isSneaking()){
                    nextVagrantShortProbe=age+200;
                    var shortPlan=VagrantCeilingSteering.shortDrop(VagrantCeilingSteering.volume(world),getEntityBoundingBox());
                    if(shortPlan!=null){
                        vagrantShortDrop=shortPlan;
                        shortDropX=posX;shortDropY=posY;shortDropZ=posZ;
                        vagrantShortDropUntil=age+8;
                        SurvivorTrace.event(this,"vagrant_short_drop_begin","checked dry short floor and corner clearance");
                        if(holdShortDrop(true))return true;
                    }
                }
            }
        }
        if(!vagrantRecovery.inWindow(age)){physicalGoal=null;return false;}
        if(!vagrantRecovery.mayTry(age)&&physicalGoal==null)return false;
        vagrantRecovery.attempted(age,stressed);
        return physicalRecovery(false);
    }
    private net.minecraft.entity.passive.EntityAnimal vagrantRecoveryPrey;
    private int nextVagrantPreyScan, vagrantPreyUntil;

    private boolean eligibleRecoveryPrey(net.minecraft.entity.passive.EntityAnimal prey){
        // No hunt, new path, range extension or use of player/faction stats.
        if(prey==null||!prey.isEntityAlive()||prey.world!=world
            ||prey.getClass()!=net.minecraft.entity.passive.EntitySheep.class
                &&prey.getClass()!=net.minecraft.entity.passive.EntityRabbit.class
            ||prey.isChild()||prey.isInLove()||prey.getLeashed()||prey.hasCustomName()||prey.isNoDespawnRequired()
            ||prey.isInWater()||prey.isBurning()||prey.isInLava()
            ||getDistanceSq(prey)>2.35*2.35||Math.abs(posY-prey.posY)>.65||!canEntityBeSeen(prey))return false;
        // Don't take hostile Killer Bunnies for a recovery interaction.
        if(prey instanceof net.minecraft.entity.passive.EntityRabbit r&&r.getRabbitType()==99)return false;
        BlockPos at=prey.getPosition();
        if(!world.isBlockLoaded(at.down())||!world.canSeeSky(at)
            ||world.getBlockState(at.down()).getBlock()!=net.minecraft.init.Blocks.GRASS
            ||SurvivorService.INSTANCE.nearCamp(this,at)||!SurvivorPermissions.interact(this,at)
            ||!SurvivorPermissions.allowed(this,at,false)||!SurvivorPermissions.interact(this,getPosition()))return false;
        // Avoid also unclaimed pens. This local conservative bound does not load chunks.
        for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)for(int y=0;y<=1;y++){
            BlockPos p=at.add(x,y,z);
            if(!world.isBlockLoaded(p))return false;
            var block=world.getBlockState(p).getBlock();
            if(block instanceof net.minecraft.block.BlockFence||block instanceof net.minecraft.block.BlockFenceGate
                ||block instanceof net.minecraft.block.BlockWall)return false;
        }
        return true;
    }

    private boolean tryVagrantRecoveryPrey(){
        if(age<alertUntil||!onGround||isRiding()||isInWater()||dangerousHere()
            ||!getHeldItemOffhand().isEmpty()
            ||getHealth()>=getMaxHealth()*.4f||getMaxHealth()-getHealth()<6){
            vagrantRecoveryPrey=null;return false;
        }
        if(vagrantRecoveryPrey==null&&age<nextVagrantPreyScan)return false;
        if(!world.getEntitiesWithinAABB(net.minecraft.entity.player.EntityPlayer.class,getEntityBoundingBox().grow(8),
                e->e!=this&&e.isEntityAlive()&&!e.isSpectator()).isEmpty()){
            vagrantRecoveryPrey=null;nextVagrantPreyScan=age+60;return false;
        }
        if(vagrantRecoveryPrey==null){
            nextVagrantPreyScan=age+20;
            double near=2.35*2.35;
            for(var e:world.getEntitiesWithinAABB(net.minecraft.entity.passive.EntityAnimal.class,getEntityBoundingBox().grow(2.35))){
                double d=getDistanceSq(e);
                if(d<near&&eligibleRecoveryPrey(e)){near=d;vagrantRecoveryPrey=e;}
            }
            if(vagrantRecoveryPrey==null)return false;
            vagrantPreyUntil=age+140;
        }
        var e=vagrantRecoveryPrey;
        if(age>=vagrantPreyUntil||!eligibleRecoveryPrey(e)){
            vagrantRecoveryPrey=null;nextVagrantPreyScan=age+80;return false;
        }
        // Exactly the same input as a player. Forge and Cotesia independently enforce hit/damage/reward.
        if(!getHeldItemMainhand().isEmpty()){
            int empty=-1;
            for(int i=0;i<9;i++)if(inventory.getStackInSlot(i).isEmpty()){empty=i;break;}
            if(empty<0){vagrantRecoveryPrey=null;nextVagrantPreyScan=age+120;return false;}
            inventory.currentItem=empty;
            // Equip nothing using a normal hotbar change; let native attack cooldown catch up.
            return true;
        }
        if(age>=nextAttack&&getCooledAttackStrength(0)>=.99f){
            lookAt(e.posX,e.posY+e.getEyeHeight(),e.posZ);
            float before=e.getHealth();
            attackTargetEntityWithCurrentItem(e);
            swingArm(EnumHand.MAIN_HAND);
            nextAttack=age+10;
            if(!e.isEntityAlive()||e.getHealth()>=before){
                vagrantRecoveryPrey=null;nextVagrantPreyScan=age+400;
            }
        }
        activity="vagrant recovering";
        return true;
    }

    private void driveVagrant(){
        if(!vagrantMode){vagrantMode=true;invalidateRoute();vagrantNavGoal=null;vagrantRouteFailures=0;vagrantRecovery.reset();target=null;loot=null;SurvivorWeapons.cancelReload(this);cancelActiveUse();}
        if(age%1200==0){var it=routeFailures.long2FloatEntrySet().iterator();while(it.hasNext()){var e=it.next();float v=e.getFloatValue()-40;if(v<=0)it.remove();else e.setValue(v);}}
        if(age>=nextTraceSnapshot){nextTraceSnapshot=age+200;SurvivorTrace.event(this,"snapshot",progressReport()+"\n"+vagrantPhysicalState()+"\nterrain="+traceTerrain(getPosition()));}
        moveForward=0;moveStrafing=0;setSprinting(false);
        var mission=SurvivorMemory.missions(this).mission(getUniqueID());
        if("VAGRANT_HOLD".equals(mission.kind())){
            recoverVagrantMovement(false);activity="vagrant awaiting orders";onUpdateEntity();return;
        }
        if("VAGRANT_GOTO".equals(mission.kind())){
            String[] xyz=mission.item().split(",");
            if(xyz.length==3)try{
                BlockPos goal=new BlockPos(Integer.parseInt(xyz[0]),Integer.parseInt(xyz[1]),Integer.parseInt(xyz[2]));
                if(getDistanceSqToCenter(goal)<4){
                    recoverVagrantMovement(false);activity="vagrant at ordered position";onUpdateEntity();return;
                }
                if(recoverVagrantMovement(true)){onUpdateEntity();return;}
                vagrantVisited.entrySet().removeIf(e->e.getValue()<=age);
                // Follow loaded, safe intermediate waypoints for long trips; never teleport.
                if(vagrantWander==null||getDistanceSqToCenter(vagrantWander)<4||age>=nextVagrantWander){
                    nextVagrantWander=age+120;
                    if(world.isBlockLoaded(goal)&&getDistanceSqToCenter(goal)<48*48&&standable(goal)&&!vagrantVisited.containsKey(goal))vagrantWander=goal;
                    else{
                        double dx=goal.getX()-posX,dz=goal.getZ()-posZ,angle=Math.atan2(dz,dx);
                        BlockPos best=null;double cost=Double.MAX_VALUE;
                        for(int radius:new int[]{24,12,6})for(double offset:new double[]{0,.6,-.6,1.2,-1.2}){
                            BlockPos col=getPosition().add(Math.round(Math.cos(angle+offset)*radius),0,Math.round(Math.sin(angle+offset)*radius));
                            for(int dy:new int[]{0,1,-1,3,-3,6,-6}){
                                BlockPos p=col.up(dy);
                                if(!standable(p)||vagrantVisited.containsKey(p))continue;
                                double score=p.distanceSq(goal);
                                if(score<cost){best=p;cost=score;}
                            }
                        }
                        vagrantWander=best;
                    }
                }
                if(vagrantWander!=null)navigateVagrant(vagrantWander);
                activity="vagrant moving on order";onUpdateEntity();return;
            }catch(NumberFormatException ignored){}
        }
        boolean hunt=huntingOrder();
        if(age>=nextVagrantTargetScan){
            nextVagrantTargetScan=age+(stressed?30:10);
            int scanRadius=hunt?80:48;
            EntityLivingBase best=null;double range=scanRadius*scanRadius;
            for(var entity:world.getEntitiesWithinAABB(EntityLivingBase.class,getEntityBoundingBox().grow(scanRadius),e->e instanceof net.minecraft.entity.player.EntityPlayer p&&e!=this&&e.isEntityAlive()&&ManhuntCompat.confirmedHuman(p))){
                double d=getDistanceSq(entity);if(d<range&&canEntityBeSeen(entity)){best=entity;range=d;}
            }
            vagrantTarget=best;
            if(best!=null){vagrantContact=best.getPosition().toImmutable();vagrantContactUntil=age+300;}
        }
        boolean visibleTarget=vagrantTarget!=null&&vagrantTarget.isEntityAlive()&&vagrantTarget.world==world&&canEntityBeSeen(vagrantTarget);
        boolean inMelee=visibleTarget&&getDistanceSq(vagrantTarget)<=9;
        if(recoverVagrantMovement(!inMelee)){onUpdateEntity();return;}
        if(visibleTarget){
            activity="vagrant hunt";
            if(inMelee){
                if(pending!=null||step<path.length())invalidateRoute();vagrantNavGoal=null;
                lookAt(vagrantTarget.posX,vagrantTarget.posY+vagrantTarget.getEyeHeight(),vagrantTarget.posZ);
                if(age>=nextAttack){SurvivorFaction.nativeAttack(this,vagrantTarget);swingArm(EnumHand.MAIN_HAND);nextAttack=age+10;}
            }else navigateVagrant(vagrantTarget.getPosition());
        }else{
            activity=hunt?"vagrant hunting patrol":"vagrant patrol";
            if(vagrantContact!=null&&age<vagrantContactUntil&&getDistanceSqToCenter(vagrantContact)>4){
                activity="vagrant tracking last contact";navigateVagrant(vagrantContact);
            }else{
                vagrantContact=null;
                if(!hunt&&tryVagrantRecoveryPrey()){onUpdateEntity();return;}
                boolean patrolIdle=pending==null&&step>=path.length();
                if(VagrantPatrolPolicy.scan(age,nextVagrantWander,vagrantWander!=null,
                    vagrantWander!=null&&getDistanceSqToCenter(vagrantWander)<4,patrolIdle)){
                    if(vagrantWander!=null)vagrantVisited.put(vagrantWander.toImmutable(),age+2400);
                    vagrantWander=chooseVagrantWander(hunt);
                    nextVagrantWander=age+VagrantPatrolPolicy.delay(vagrantWander!=null,stressed);
                    if(vagrantWander==null)navigation="vagrant patrol deferred: no safe loaded waypoint";
                }
                if(vagrantWander!=null)navigateVagrant(vagrantWander);
                if(pending==null&&step>=path.length()&&moveForward==0&&vagrantWander!=null)walkLocal(vagrantWander);
            }
        }
        onUpdateEntity();
    }
    public void drive() {
        if (!isEntityAlive()) return;
        age++;
        if(age%20==1){
            try{net.minecraft.advancements.CriteriaTriggers.INVENTORY_CHANGED.trigger(this,inventory);}
            catch(RuntimeException|LinkageError ex){if(age==1)AutomataMod.LOGGER.debug("AI inventory advancement unavailable",ex);}
        }
        if(age==1||age%600==0)SurvivorMemory.get((WorldServer)world).routePenalties(getUniqueID(),world.provider.getDimension(),world.getTotalWorldTime(),routeFailures);
        if(age%20==0)SurvivorMemory.get((WorldServer)world).count(getUniqueID(),"active_seconds");
        if(ManhuntCompat.isParasite(this)){driveVagrant();return;}
        if(vagrantMode){vagrantMode=false;vagrantTarget=null;vagrantWander=null;ceilingEscapeTarget=null;
            if(vagrantWallDescent!=null){vagrantWallDescent=null;setSneaking(false);}
            invalidateRoute();
        }
        if(bridgeSneak){setSneaking(false);bridgeSneak=false;}
        if(age>=nextTraceSnapshot){nextTraceSnapshot=age+200;SurvivorTrace.event(this,"snapshot",progressReport()+"\nterrain="+traceTerrain(getPosition())+" ground="+onGround+" motion="+motionX+","+motionY+","+motionZ+" strategy="+SurvivorNeuralPlanner.connectionStatus());}
        // The campaign owns development; Ollama is no longer allowed to change actions.
        scanVagrants();
        if(age>=nextSrpMemory){nextSrpMemory=age+100;srpDamageCache.clear();rememberedFatalSite=SurvivorMemory.get((WorldServer)world).srpFatalSite(getUniqueID(),world.getTotalWorldTime());}
        if(revival.tick()){activity="downed";onUpdateEntity();return;}
        if(waterClutch()){onUpdateEntity();return;}
        srpEvasion.scan(age,stressed);
        double[] immediate=srpEvasion.direction(age);
        if(immediate!=null&&onGround){directedDodge=immediate;dodgeUntil=age+3;if(directedEvasion()){activity="srp emergency evasion";onUpdateEntity();return;}}
        if(pearlRescue.tryRescue(age,target)){invalidateRoute();SurvivorWeapons.cancelReload(this);navigation="ender pearl rescue";onUpdateEntity();return;}
        if(SurvivorWeapons.advanceReload(this,age)){
            if(target!=null&&(getDistanceSq(target)<36||hardRetreat())){SurvivorWeapons.cancelReload(this);}
            else if(!hardRetreat()){moveForward=0;moveStrafing=0;onUpdateEntity();return;}
        }
        if(age%100==1){BlockPos here=getPosition();if(lastVisitedRegion==null||lastVisitedRegion.distanceSq(here)>=64){lastVisitedRegion=here;SurvivorMemory.get((WorldServer)world).visitRegion(getUniqueID(),world.provider.getDimension(),here,world.getTotalWorldTime(),false);}}
        if(age%1200==0){var it=routeFailures.long2FloatEntrySet().iterator();while(it.hasNext()){var e=it.next();float v=e.getFloatValue()-40;if(v<=0)it.remove();else e.setValue(v);}failedEscapeGoals.entrySet().removeIf(e->e.getValue()<=age);}
        planFortification();
        if(age%10==0&&!dangerousHere())closePassedGate();
        if(gunSlot>=0&&!SurvivorWeapons.isLoaded(inventory.getStackInSlot(gunSlot)))gunSlot=-1;
        if(bowSlot>=0&&!humanRanged(inventory.getStackInSlot(bowSlot)))bowSlot=-1;
        if(age%10==0&&!stressed)recoverThrownWeapons();
        if(age>=nextInventoryScan) {
            nextInventoryScan=age+(target!=null?4:10);
            if(target==null&&!stressed&&age%100<10)equipHumanArmor();
            gunSlot=SurvivorWeapons.loadedGun(this);bowSlot=findBow();foodSlot=findFood();
        }
        if(age>=nextScan) {
            scanThreats();
            nextScan=age+SurvivorBrain.scanInterval(target!=null || age<alertUntil,stressed);
        }
        if(age>=nextHazardScan) {nextHazardScan=age+(stressed?12:target!=null?3:8);scanHazards();}
        if(age<dodgeUntil&&directedDodge!=null&&onGround&&directedEvasion()){onUpdateEntity();return;}
        if(age%5==0&&(hardRetreat()||getHealth()<getMaxHealth()*.4f))equipEmergencyTotem();
        if(emergencyConsumable()){onUpdateEntity();return;}
        if(isInWater()&&getAir()<80){cancelActiveUse();invalidateRoute();handleJumpWater();moveForward=0;moveStrafing=0;navigation="surface for air";onUpdateEntity();return;}
        if(target==null&&!stressed&&age%100==0&&autonomousEnabled())freeInventorySlot();
        if(target==null && !stressed && age>=nextLootScan) {nextLootScan=age+40;scanLoot();}
        if(loot!=null && (loot.isDead || loot.cannotPickup() || !canAcceptLoot(loot.getItem()) || getDistanceSq(loot)>144)) loot=null;
        if(target==null)closeEnemies=0;
        if (target != null && (target.world != world || !target.isEntityAlive() || !ManhuntCompat.isHostile(target) || getDistanceSq(target) > targetRangeSq(target))) target = null;
        var reconMission=SurvivorMemory.missions(this).mission(getUniqueID());
        if("RECON".equals(reconMission.kind())&&!orders.observing()&&!orders.active()&&reconMission.item().matches("[A-Za-z0-9_]{1,16}"))orders.observe(reconMission.item(),reconMission.count());
        if(orders.observing()){
            // Keep emergency withdrawal for a watched hostile at close range. At a
            // safe range it is a reconnaissance contact, not a combat target.
            if(target!=null&&orders.watched(target)&&getDistanceSq(target)>=40*40){target=null;distantVagrant=null;}
            if(target==null&&vagrantDanger!=null&&age<vagrantEvadeUntil&&getDistanceSqToCenter(vagrantDanger)>=40*40){vagrantEvadeUntil=0;vagrantDanger=null;}
        }
        boolean visible=target!=null && canEntityBeSeen(target);
        if(visible && age>=explosionUntil) {lastThreat=target.getPosition();lastThreatTick=age;}
        if(target!=null&&world.provider.getDimension()==1&&autonomousEnabled()&&target instanceof net.minecraft.entity.boss.EntityDragon){target=null;closeEnemies=0;}
        if(target!=null&&world.provider.getDimension()==1&&target instanceof net.minecraft.entity.monster.EntityEnderman enderman&&enderman.getAttackTarget()!=this){target=null;closeEnemies=0;}
        if(target!=null && !visible && age-lastThreatTick>(hardRetreat()?200:60)){target=null;closeEnemies=0;}
        visible=target!=null&&visible;
        if(target==null)squadCombat.clear();
        var profile=SrpTacticalClassifier.classify(target);
        var action=SurvivorBrain.choose(new SurvivorBrain.Situation(getHealth(),getMaxHealth(),getFoodStats().needFood(),foodSlot>=0,
            target!=null,visible,hasLoadedGun(),findMelee()>=0,target==null?Double.MAX_VALUE:getDistanceSq(target),
            profile.preferredMinRangeSq(),profile.fleeWhenSwelling(),dangerousHere(),buildGoal!=null,loot!=null));
        if(target==null&&action==SurvivorBrain.Action.PATROL&&!journey.expeditionActive()&&!orders.active()&&!schematic.active()&&work.campaignInfrastructure()){planBackfill();planDefenseRepair();}
        assessCombat(visible);
        if(target!=null&&action!=SurvivorBrain.Action.EVADE){
            if(!journey.expeditionActive()&&!work.huntTarget(target)&&getPosition().distanceSq(home)>32*32&&!visible)action=SurvivorBrain.Action.RETREAT;
            if(combatOrder==SurvivorCombatPolicy.Order.WITHDRAW||combatOrder==SurvivorCombatPolicy.Order.COVER&&(!visible||getDistanceSq(target)<100||getDistanceSq(target)>576))action=SurvivorBrain.Action.RETREAT;
            else if(threatField.cornered()&&getHealth()<getMaxHealth()*.8F&&combatOrder!=SurvivorCombatPolicy.Order.ENGAGE)action=SurvivorBrain.Action.RETREAT;
            else if(SurvivorDefense.overwhelmed(getHealth(),getMaxHealth(),closeEnemies,target.getHealth(),hasLoadedGun(),getHeldItemOffhand().getItem()==Items.SHIELD)&&combatOrder!=SurvivorCombatPolicy.Order.ENGAGE) action=SurvivorBrain.Action.RETREAT;
            else if(SurvivorDefense.recovery(getHealth(),getMaxHealth(),getFoodStats().getFoodLevel(),foodSlot>=0,visible,getDistanceSq(target))) action=SurvivorBrain.Action.EAT;
        }
        if(target!=null&&lethalSrp(target)){
            combatOrder=SurvivorCombatPolicy.Order.WITHDRAW;
            if(visible){srpDanger=target.getPosition();srpRetreatUntil=age+240;}
            if(action!=SurvivorBrain.Action.EVADE)action=SurvivorBrain.Action.RETREAT;
        }
        if(target!=null&&visible&&action!=SurvivorBrain.Action.EVADE&&SurvivorParasiteTactics.noMelee(target)){
            double minimum=SurvivorParasiteTactics.minRange(target);
            if(!hasLoadedGun()||getDistanceSq(target)<minimum*minimum)action=SurvivorBrain.Action.RETREAT;
        }
        if(action!=SurvivorBrain.Action.EVADE&&!hardRetreat()&&getHealth()<getMaxHealth()*.7f&&!isPotionActive(net.minecraft.init.MobEffects.ABSORPTION)&&!isPotionActive(net.minecraft.init.MobEffects.REGENERATION)&&(target==null||!visible||getDistanceSq(target)>196)){
            for(int i=0;i<36;i++){ItemStack apple=inventory.getStackInSlot(i);if(!apple.isEmpty()&&apple.getItem()==Items.GOLDEN_APPLE){foodSlot=i;action=SurvivorBrain.Action.EAT;break;}}
        }
        if(action==SurvivorBrain.Action.APPROACH&&target!=null&&!vagrantThreat()&&!journey.expeditionActive()&&!work.huntTarget(target)&&getPosition().distanceSq(home)>32*32&&!(target instanceof net.minecraft.entity.boss.EntityWither)&&!(target instanceof net.minecraft.entity.boss.EntityDragon)&&world.provider.getDimension()!=-1)action=SurvivorBrain.Action.RETREAT;
        if(action!=SurvivorBrain.Action.EAT&&action!=SurvivorBrain.Action.EVADE&&!dangerousHere()&&autonomousEnabled()&&!stressed&&(target==null||target instanceof net.minecraft.entity.boss.EntityDragon)&&bosses.dragonCombat(age)){activity="boss combat";invalidateRoute();onUpdateEntity();return;}
        if(vagrantThreat()&&action!=SurvivorBrain.Action.EVADE){
            double d=getDistanceSq(target),range=gunRange();
            if(combatOrder!=SurvivorCombatPolicy.Order.ENGAGE){action=SurvivorBrain.Action.RETREAT;if(visible){vagrantDanger=target.getPosition();vagrantEvadeUntil=age+200;}}
            else if(visible&&gunSlot>=0&&range>0&&d<=range*range)action=SurvivorBrain.Action.RANGED;
            else if(visible&&bowSlot>=0&&d>=9&&d<=576)action=SurvivorBrain.Action.RANGED;
            else if(visible&&d<=8&&findMelee()>=0)action=SurvivorBrain.Action.MELEE;
            else action=SurvivorBrain.Action.APPROACH;
        }
        if(orders.observing()&&target!=null&&orders.watched(target)&&action!=SurvivorBrain.Action.EVADE)action=SurvivorBrain.Action.RETREAT;
        if(orders.observing()&&action==SurvivorBrain.Action.MELEE)action=SurvivorBrain.Action.RETREAT;
        if(action==SurvivorBrain.Action.RANGED&&gunSlot<0&&target!=null&&getDistanceSq(target)<9)action=!orders.observing()&&findMelee()>=0&&target.getHealth()<=getMaxHealth()*2?SurvivorBrain.Action.MELEE:SurvivorBrain.Action.RETREAT;
        if(target==null&&age<vagrantEvadeUntil&&vagrantDanger!=null&&getDistanceSqToCenter(vagrantDanger)<(orders.observing()?40*40:100*100)&&action!=SurvivorBrain.Action.EVADE)action=SurvivorBrain.Action.RETREAT;
        if(age<srpRetreatUntil&&srpDanger!=null&&getDistanceSqToCenter(srpDanger)<64*64&&action!=SurvivorBrain.Action.EVADE)action=SurvivorBrain.Action.RETREAT;
        // A momentary loss of contact must not immediately reverse a withdrawal
        // and send the agent back into the same threat on the following scan.
        if(action==SurvivorBrain.Action.RETREAT&&target!=null){
            withdrawalHoldUntil=age+120;
            if(visible||withdrawalThreat==null)withdrawalThreat=target.getPosition().toImmutable();
        }
        if(target==null&&age<withdrawalHoldUntil&&action!=SurvivorBrain.Action.EVADE
            &&action!=SurvivorBrain.Action.EAT&&withdrawalThreat!=null){
            action=SurvivorBrain.Action.RETREAT;
        }else if(age>=withdrawalHoldUntil)withdrawalThreat=null;
        boolean retreat=action==SurvivorBrain.Action.RETREAT || action==SurvivorBrain.Action.EVADE;
        activity=retreat?"retreat":action==SurvivorBrain.Action.EAT?"eat":target!=null?"combat":action==SurvivorBrain.Action.BUILD?"build":action==SurvivorBrain.Action.SCAVENGE?"scavenge":action==SurvivorBrain.Action.EAT?"eat":"patrol";
        // Compare only final arbitrated actions, not the preliminary brain suggestion.
        if(helpCaller!=null&&(!helpCaller.isEntityAlive()||helpCaller.world!=world))clearHelp();
        // Chain arbitration: emergency food can interrupt a strategic expedition.
        // A suspended chain's state stays in its owner, but its path never leaks to another chain.
        boolean calm=target==null&&(action==SurvivorBrain.Action.PATROL||action==SurvivorBrain.Action.BUILD||action==SurvivorBrain.Action.SCAVENGE)&&autonomousEnabled();
        BlockPos assistance=null, infrastructure=null, jobGoal=null;
        BlockPos support=null, seasonGoal=null;
        boolean urgentFood=calm&&foodSlot<0&&getFoodStats().getFoodLevel()<=12;
        if(calm){
            if(urgentFood)foodRecovery.plan(age,stressed);
            if(!urgentFood||foodRecovery.destination()==null){
                if(age%10==0)rescueGoal=revival.rescueDestination();
                support=rescueGoal;if(support==null)support=helpDestination();if(support==null)support=humanHelpDestination();
                if(support==null&&!SurvivorKupolBase.active(this)&&!orders.observing())seasonGoal=SurvivorFinalBattle.rendezvous(this);
            }
        }
        boolean foodReady=urgentFood&&foodRecovery.destination()!=null;
        var chain=SurvivorTaskArbiter.choose(new SurvivorTaskArbiter.Situation(
            action==SurvivorBrain.Action.EVADE, target!=null||action==SurvivorBrain.Action.RETREAT,
            action==SurvivorBrain.Action.EAT,foodReady,action==SurvivorBrain.Action.SCAVENGE,
            support!=null,seasonGoal!=null,calm&&orders.active(),buildGoal!=null,
            calm&&schematic.active(),calm&&journey.expeditionActive(),calm&&furnace.active(),
            calm&&work.campaignInfrastructure()&&(lavaTrap.destination()!=null||defenseStation.destination()!=null||vehicles.destination()!=null||autoTurret.destination()!=null),
            calm));
        updateNavigationRecovery(calm);
        if(calm&&recoveringNavigation&&!foodReady&&support==null&&work.recoveryHarvest()){
            invalidateRoute();moveForward=0;moveStrafing=0;work.act();activity="recovery resource harvest";onUpdateEntity();return;
        }
        if(calm&&recoveringNavigation&&!foodReady&&support==null&&(pending==null&&step>=path.length()||isOnLadder())&&physicalRecovery(true)){
            activity="physical navigation recovery";onUpdateEntity();return;
        }
        if(calm&&recoveringNavigation&&!foodReady&&support==null){chain=SurvivorTaskArbiter.Chain.RESOURCE;action=SurvivorBrain.Action.PATROL;jobGoal=recoveryNavigationGoal();}
        else switch(chain){
            case FOOD -> {jobGoal=foodRecovery.destination();action=SurvivorBrain.Action.PATROL;}
            case SUPPORT -> {assistance=support;jobGoal=support;action=SurvivorBrain.Action.PATROL;}
            case SEASON -> {assistance=seasonGoal;jobGoal=seasonGoal;action=SurvivorBrain.Action.PATROL;}
            case BUILD -> action=SurvivorBrain.Action.BUILD;
            case ORDER -> {assistance=orders.plan(age);jobGoal=assistance==null?getPosition():assistance;action=SurvivorBrain.Action.PATROL;}
            case SCHEMATIC, JOURNEY, FURNACE, INFRASTRUCTURE, RESOURCE -> {
                action=SurvivorBrain.Action.PATROL;
                if(chain==SurvivorTaskArbiter.Chain.SCHEMATIC)assistance=schematic.plan(age);
                else if(chain==SurvivorTaskArbiter.Chain.JOURNEY||chain==SurvivorTaskArbiter.Chain.RESOURCE&&!orders.active()&&!schematic.active()&&work.campaignReadyToTravel())assistance=journey.plan(age);
                if(assistance!=null)jobGoal=assistance;
                else if(buildGoal!=null){chain=SurvivorTaskArbiter.Chain.BUILD;action=SurvivorBrain.Action.BUILD;}
                else {
                    boolean field=journey.expeditionActive()||schematic.active();
                    // Furnace work and food are valid prerequisites for an expedition or schematic.
                    if(furnace.active())furnace.tick(age);
                    if(furnace.active()&&furnace.destination()!=null){
                        chain=SurvivorTaskArbiter.Chain.FURNACE;jobGoal=furnace.destination();
                    }else{
                        foodRecovery.plan(age,stressed);
                        if(foodRecovery.destination()!=null){chain=SurvivorTaskArbiter.Chain.FOOD;jobGoal=foodRecovery.destination();}
                        else if(SurvivorKupolBase.active(this)&&(lavaTrap.destination()!=null||autoTurret.destination()!=null)){
                            infrastructure=lavaTrap.destination()!=null?lavaTrap.destination():autoTurret.destination();
                            chain=SurvivorTaskArbiter.Chain.INFRASTRUCTURE;jobGoal=infrastructure;
                        }
                        else if(!field&&!work.hasAdminMission()&&work.campaignInfrastructure()){
                            boolean handled=vehicleWork(age);
                            if(!handled&&vehicles.destination()==null&&buildGoal==null&&(role()==SurvivorProgression.Role.ENGINEER||role()==SurvivorProgression.Role.GUARD))turretWork(age);
                            if(buildGoal==null)defenseStation.tick(age);
                            infrastructure=lavaTrap.destination()!=null?lavaTrap.destination():defenseStation.destination()!=null?defenseStation.destination():vehicles.destination()!=null?vehicles.destination():autoTurret.destination();
                            if(infrastructure!=null){chain=SurvivorTaskArbiter.Chain.INFRASTRUCTURE;jobGoal=infrastructure;}
                        }
                        if(jobGoal==null&&buildGoal==null){
                            chain=SurvivorTaskArbiter.Chain.RESOURCE;work.plan(stressed);jobGoal=work.destination();
                        }
                        if(buildGoal!=null){chain=SurvivorTaskArbiter.Chain.BUILD;action=SurvivorBrain.Action.BUILD;jobGoal=null;}
                    }
                }
            }
            default -> {}
        }
        atlasWaypoint=null;
        if(action==SurvivorBrain.Action.PATROL&&jobGoal!=null&&!recoveringNavigation&&
            (chain==SurvivorTaskArbiter.Chain.RESOURCE||chain==SurvivorTaskArbiter.Chain.JOURNEY||chain==SurvivorTaskArbiter.Chain.INFRASTRUCTURE||chain==SurvivorTaskArbiter.Chain.SEASON)&&
            (getDistanceSqToCenter(jobGoal)>40*40||!world.isBlockLoaded(jobGoal))){
            BlockPos mapped=autonomousAtlas.next(this,jobGoal);
            if(mapped!=null){atlasWaypoint=mapped;jobGoal=mapped;}
        }else autonomousAtlas.clear();
        if(action!=previousAction){invalidateRoute();escapeGoal=null;previousAction=action;work.interrupt();}
        if(chain!=SurvivorTaskArbiter.Chain.RESOURCE||recoveringNavigation)work.interrupt();
        if(chain!=SurvivorTaskArbiter.Chain.FOOD)foodRecovery.interrupt();
        if(taskArbiter.update(chain)){SurvivorTrace.event(this,"chain",traceChain+" -> "+chain+" goal="+jobGoal+" work="+work.searchStatus());traceChain=chain.name();invalidateRoute();escapeGoal=null;}
        if(assistance!=null&&action==SurvivorBrain.Action.PATROL)activity="assist";
        if(chain==SurvivorTaskArbiter.Chain.FOOD)activity="food";
        if(action==SurvivorBrain.Action.PATROL && jobGoal!=null && plannedGoal!=null && (jobGoal.distanceSq(plannedGoal)>4||orders.exactNavigation(jobGoal)&&!jobGoal.equals(plannedGoal)) && pending==null){invalidateRoute();nextPlan=0;}
        if((action==SurvivorBrain.Action.PATROL||action==SurvivorBrain.Action.RETREAT&&target!=null&&getDistanceSq(target)>144)&&gunSlot<0&&age>=nextReload&&!stressed&&!isHandActive()){
            nextReload=age+40;
            int reload=SurvivorWeapons.reload(this,age);
            if(reload>0)reloadUntil=age+reload;
        }
        // A successful escape path owns steering until consumed or invalidated by a real failure.
        if(retreat && pending==null && step>=path.length() && (escapeGoal==null || age>=nextEvade || getDistanceSqToCenter(escapeGoal)<4)) {
            BlockPos candidate=chooseEscape();nextEvade=age+60;
            escapeGoal=candidate;
        }
        if(movementWatch.sample(attemptedMovement&&pending==null&&routeDig==null&&!isInWater(),posX,posY,posZ)){
            if(step<path.length())markRouteFailure(path.getStep(step));
            BlockPos failed=plannedGoal;routeResets++;routeStuck++;lastRouteFailure="movement blocked";navigation="stuck";SurvivorTrace.event(this,"movement_stuck","goal="+failed+" step="+step+"/"+path.length()+" terrain="+traceTerrain(getPosition()));
            if(action==SurvivorBrain.Action.PATROL){if(!atlasFailed(failed)){work.routeFailed(failed);orders.routeFailed(failed,age);}}
            noteNavigationFailure(failed);
            if(retreat)abandonEscape(failed);
            invalidateRoute();nextPlan=age+5;
        }
        attemptedMovement=false;
        if(action==SurvivorBrain.Action.PATROL&&jobGoal!=null&&getDistanceSqToCenter(jobGoal)>4){
            double moved=(posX-watchX)*(posX-watchX)+(posY-watchY)*(posY-watchY)+(posZ-watchZ)*(posZ-watchZ);
            if(watchGoal==null||!watchGoal.equals(jobGoal)||moved>=1){
                watchGoal=jobGoal;watchX=posX;watchY=posY;watchZ=posZ;stationarySince=age;
            }else if(SurvivorMovementWatch.stationary(pending!=null,routeDig!=null,step<path.length(),localStep!=null,chain==SurvivorTaskArbiter.Chain.RESOURCE&&work.interacting(),age-stationarySince)){
                routeResets++;routeIdle++;noteNavigationFailure(jobGoal);lastRouteFailure="no movement route";SurvivorTrace.event(this,"idle_watchdog","goal="+jobGoal+" task="+work.searchStatus());if(!atlasFailed(jobGoal)){work.routeFailed(jobGoal);orders.routeFailed(jobGoal,age);}invalidateRoute();navigation="stationary watchdog";
                stationarySince=age;nextPlan=age+5;
            }
        }else{watchGoal=null;stationarySince=age;}
        if(pending!=null&&!pending.isDone()&&age-submittedAt>=80){
            BlockPos failed=submittedGoal;noteNavigationFailure(failed);routeTimeouts++;SurvivorTrace.event(this,"path_timeout","goal="+failed+" waited="+(age-submittedAt));invalidateRoute();navigation="path timeout";
            if(action==SurvivorBrain.Action.PATROL){if(!atlasFailed(failed)){work.routeFailed(failed);orders.routeFailed(failed,age);}}
            if(retreat)abandonEscape(failed);
            nextPlan=age+10;
        }
        if (pending != null && pending.isDone()) {
            try { path = pending.getNow(PathResult.EMPTY); } catch (RuntimeException e) { path = PathResult.EMPTY; }
            pending = null; step = 0;
            boolean outdatedStart=submittedFrom!=null&&getPosition().distanceSq(submittedFrom)>4;
            if(outdatedStart){path=PathResult.EMPTY;plannedGoal=null;nextPlan=age+5;navigation="discarded route from outdated start";}
            SurvivorTrace.event(this,"path_result","goal="+submittedGoal+" steps="+path.length()+" complete="+path.isComplete()+" nodes="+path.getExpandedNodes()+" ticks="+(age-submittedAt));
            if(submittedSearchGoal!=null&&path.isComplete()&&path.length()>0&&taskArbiter.current()==SurvivorTaskArbiter.Chain.RESOURCE){
                long end=path.getStep(path.length()-1);
                BlockPos reached=new BlockPos(PackedPos.unpackX(end),PackedPos.unpackY(end),PackedPos.unpackZ(end));
                if(jobGoal!=null&&jobGoal.equals(submittedGoal)&&work.adoptNavigationGoal(submittedGoal,reached)){
                    jobGoal=reached;plannedGoal=reached;submittedGoal=reached;
                }
            }
            if(outdatedStart){submittedGoal=null;submittedSearchGoal=null;}
            else if(jobGoal!=null&&submittedGoal!=null&&(jobGoal.distanceSq(submittedGoal)>4||orders.exactNavigation(jobGoal)&&!jobGoal.equals(submittedGoal))&&action==SurvivorBrain.Action.PATROL){path=PathResult.EMPTY;plannedGoal=null;nextPlan=age;navigation="stale route discarded";}
            else if(path.length()==0&&submittedGoal!=null&&!atNavigationGoal(submittedGoal)){emptyRoutes++;searchDifficulty=Math.min(4,searchDifficulty+1);navigation="no route";noteNavigationFailure(submittedGoal);if(action==SurvivorBrain.Action.PATROL&&!recoveringNavigation){if(!atlasFailed(submittedGoal)){work.routeFailed(submittedGoal);orders.routeFailed(submittedGoal,age);}}if(retreat)abandonEscape(submittedGoal);nextPlan=age+Math.min(100,20+navigationFailures*5);}
            else {if(path.isComplete()&&path.length()>0)searchDifficulty=Math.max(0,searchDifficulty-1);else if(!path.isComplete())searchDifficulty=Math.min(4,searchDifficulty+1);navigation="server path steps="+path.length()+" complete="+path.isComplete()+" nodes="+path.getExpandedNodes();}
        }
        boolean harvesting=chain==SurvivorTaskArbiter.Chain.RESOURCE&&!recoveringNavigation&&work.interacting();
        if(harvesting&&(pending!=null||step<path.length()))invalidateRoute();
        if (!harvesting&&SurvivorMovementWatch.shouldRequest(pending!=null,step<path.length(),age,nextPlan) && (onGround||isInWater()||isOnLadder()) && action!=SurvivorBrain.Action.RANGED && action!=SurvivorBrain.Action.MELEE && action!=SurvivorBrain.Action.EAT) {
            nextPlan=age+(stressed?20:retreat?5:8)+rand.nextInt(4);
            BlockPos goal=retreat?escapeGoal:target!=null?(visible?target.getPosition():lastThreat):action==SurvivorBrain.Action.BUILD?findBuildApproach():action==SurvivorBrain.Action.SCAVENGE?lootApproach(loot):jobGoal!=null?jobGoal:recoveringNavigation?null:orders.active()?getPosition():patrolGoal();
            if(action==SurvivorBrain.Action.APPROACH&&vagrantThreat()&&goal!=null&&getDistanceSqToCenter(goal)>=47*47){
                double dx=goal.getX()+.5-posX,dz=goal.getZ()+.5-posZ,len=Math.hypot(dx,dz);BlockPos intermediate=null;
                if(len>1)for(int radius:new int[]{36,28,20,12}){BlockPos col=new BlockPos(posX+dx/len*radius,posY,posZ+dz/len*radius);for(int dy:new int[]{0,1,-1,3,-3,6,-6}){BlockPos p=col.up(dy);if(standable(p)){intermediate=p;break;}}if(intermediate!=null)break;}
                goal=intermediate;
            }
            if(goal!=null) plannedGoal=goal;
            if(goal!=null&&atNavigationGoal(goal)){path=PathResult.EMPTY;step=0;navigation="at goal";}
            else if (goal != null && world.isBlockLoaded(goal) && Math.hypot(goal.getX()+.5-posX,goal.getZ()+.5-posZ)<96 && Math.abs(goal.getY()-posY)<144) {
                cancelled=new AtomicBoolean();submittedGoal=goal;submittedFrom=getPosition();submittedAt=age;navigation="planning";SurvivorTrace.event(this,"path_request","goal="+goal+" action="+action+" chain="+chain+" terrain="+traceTerrain(getPosition()));
                submittedSearchGoal=action!=SurvivorBrain.Action.PATROL||recoveringNavigation||atlasWaypoint!=null?null:taskArbiter.current()==SurvivorTaskArbiter.Chain.RESOURCE?work.navigationGoal(goal):taskArbiter.current()==SurvivorTaskArbiter.Chain.ORDER?orders.navigationGoal(goal):null;
                if(submittedSearchGoal!=null&&submittedSearchGoal.isInGoal(new SurvivorRouteSearch.Cell(getPosition().getX(),getPosition().getY(),getPosition().getZ()))){
                    if(taskArbiter.current()==SurvivorTaskArbiter.Chain.RESOURCE&&work.adoptNavigationGoal(goal,getPosition())){jobGoal=getPosition();plannedGoal=jobGoal;submittedGoal=jobGoal;path=PathResult.EMPTY;step=0;navigation="valid mining stance";}
                    submittedSearchGoal=null;
                }else pending = PathfindingExecutor.submitServerGoal(world, getPosition(), goal, 2,
                        new PathfindingSettings(routeEditsAllowed(goal)&&!retreat&&!stressed&&autonomousEnabled()&&hasMiningToolForExpedition(),getFoodStats().getFoodLevel()>8,routeEditsAllowed(goal)&&!retreat&&!stressed&&constructionStock()>4,SurvivorSpatialPolicy.nodeBudget(stressed,searchDifficulty),2,Math.max(0,Math.min(8,constructionStock()-4)),SurvivorSpatialPolicy.timeBudget(stressed,searchDifficulty),true),cancelled,pathPenalties(goal),submittedSearchGoal,new SurvivorContinuousPhysics.Pose(posX,posY,posZ),navigationPhysicsProfile());
            }
        }
        moveForward = 0; moveStrafing = 0;
        setSprinting(false);
        if (target != null && action==SurvivorBrain.Action.RANGED) {
            squadCombat.claim(target,true,4);
            if(gunSlot>=0){
                cancelActiveUse();gunSlot=equipInventorySlot(gunSlot);
                lookAt(target.posX, target.posY + target.getEyeHeight() * .75, target.posZ);
                if(age>=nextAttack&&age>=reloadUntil)nextAttack=age+SurvivorWeapons.fire(this,target);
            }else driveBow(target);
            combatFootwork(target,true);
        } else if (target != null && action==SurvivorBrain.Action.MELEE) {
            if (isHandActive() && (getActiveHand()!=EnumHand.OFF_HAND || age>=nextAttack)) cancelActiveUse();
            int melee = findMelee();
            if (melee >= 0) equipInventorySlot(melee);
            lookAt(target.posX, target.posY + target.getEyeHeight(), target.posZ);
            var meleeProfile=com.x4yi.automata.ai.jobs.WeaponCombatProfile.resolve(getHeldItemMainhand());
            boolean rapid=meleeProfile.getStyle()==com.x4yi.automata.ai.jobs.WeaponCombatProfile.WeaponCombatStyle.RAPID_BRAWLER;
            boolean assigned=squadCombat.claim(target,false,Math.max(1,Math.min(4,(int)Math.ceil(target.getMaxHealth()/25.0))));
            if (melee >= 0 && age >= nextAttack && getCooledAttackStrength(0) >= .90F && (rapid||target.hurtResistantTime<=target.maxHurtResistantTime/2) && canEntityBeSeen(target) && getDistanceSq(target)<=8 && ManhuntCompat.isHostile(target)&&assigned&&squadCombat.attack(target,target.getMaxHealth()>=40)) {
                nextAttack = age + 5 + rand.nextInt(3);
                float before=target.getHealth();double expected=Math.max(1,com.x4yi.automata.ai.EquipmentSelector.getAttackDamage(getHeldItemMainhand())*.2);
                setSprinting(false);attackTargetEntityWithCurrentItem(target);squadCombat.afterAttack(target);
                swingArm(EnumHand.MAIN_HAND);sTapUntil=age+3;
                if(trackedHit!=target.getEntityId()){trackedHit=target.getEntityId();lowDamageStreak=0;}
                if(before-target.getHealth()<expected){if(++lowDamageStreak>=2){secondaryUntil=age+120;lowDamageStreak=0;}}else lowDamageStreak=0;
            } else if(getHeldItemOffhand().getItem()==Items.SHIELD && !isHandActive() && (age<nextAttack||getCooledAttackStrength(0)<.9F)) setActiveHand(EnumHand.OFF_HAND);
            combatFootwork(target,false);
        } else { if(!harvesting)followPath(); if(!harvesting&&!retreat&&(action==SurvivorBrain.Action.PATROL||action==SurvivorBrain.Action.BUILD)&&moveForward==0&&pending==null&&step>=path.length()){BlockPos local=action==SurvivorBrain.Action.BUILD?findBuildApproach():jobGoal;if(local!=null&&!orders.exactNavigation(local))walkLocal(local);} if(retreat && moveForward==0 && pending==null && step>=path.length())escapeStep(); if(action==SurvivorBrain.Action.APPROACH&&vagrantThreat()&&moveForward==0&&pending==null&&step>=path.length()&&visible&&target!=null){double dx=target.posX-posX,dz=target.posZ-posZ,len=Math.hypot(dx,dz);if(len>1&&safeFootstep(dx/len,dz/len)){lookAt(target.posX,posY+getEyeHeight(),target.posZ);moveForward=1;}} if((retreat||action==SurvivorBrain.Action.APPROACH&&vagrantThreat())&&moveForward>0&&getFoodStats().getFoodLevel()>6) setSprinting(true); }
        if (action==SurvivorBrain.Action.EAT && foodSlot >= 0 && inventory.getStackInSlot(foodSlot).getItem() instanceof ItemFood && !inventory.getStackInSlot(foodSlot).isEmpty()) {
            if(isHandActive()&&getActiveItemStack().getItem()==Items.BOW)cancelActiveUse();
            foodSlot=equipInventorySlot(foodSlot); moveForward = 0;
            if (!isHandActive()) setActiveHand(EnumHand.MAIN_HAND);
        } else {
            if(isHandActive()&&!(action==SurvivorBrain.Action.RANGED&&gunSlot<0&&humanRanged(getActiveItemStack()))&&!(action==SurvivorBrain.Action.MELEE&&getActiveHand()==EnumHand.OFF_HAND&&(age<nextAttack||getCooledAttackStrength(0)<.9F)))cancelActiveUse();
            if (action==SurvivorBrain.Action.BUILD) placeRequestedBlock();
            if(action==SurvivorBrain.Action.SCAVENGE&&loot!=null&&getDistanceSq(loot)<1.44&&canEntityBeSeen(loot)){
                int before=loot.getItem().getCount();String item=String.valueOf(loot.getItem().getItem().getRegistryName());
                moveForward=0;moveStrafing=0;setSprinting(false);
                String pickupMode=tryLootPickup(loot);
                boolean picked=loot.isDead||loot.getItem().getCount()<before;
                SurvivorTrace.event(this,"loot_pickup","item="+item+" before="+before+" remaining="+(loot.isDead?0:loot.getItem().getCount())+" success="+picked+" mode="+pickupMode);
                if(picked){SurvivorMemory.get((WorldServer)world).count(getUniqueID(),"loot");loot=null;invalidateRoute();nextLootScan=age+5;}
                else {failedLoot.put(loot.getEntityId(),age+40);while(failedLoot.size()>32)failedLoot.remove(failedLoot.keySet().iterator().next());loot=null;nextLootScan=age+10;}
            }
            if(action==SurvivorBrain.Action.PATROL&&buildGoal==null){switch(taskArbiter.current()){case FOOD -> foodRecovery.act(age);case ORDER -> orders.act(age);case RESOURCE -> {if(!recoveringNavigation)work.act();}case INFRASTRUCTURE -> {if(lavaTrap.destination()!=null)lavaTrap.tick(age);}default -> {}}}
        }
        if(flight.tick(age,target,hasLoadedGun(),visible&&!dangerousHere()&&!stressed&&action!=SurvivorBrain.Action.EAT&&action!=SurvivorBrain.Action.EVADE&&action!=SurvivorBrain.Action.RETREAT)){invalidateRoute();navigation="Automata aerial combat";}
        attemptedMovement=(Math.abs(moveForward)+Math.abs(moveStrafing)>.05)&&action!=SurvivorBrain.Action.EAT&&action!=SurvivorBrain.Action.RANGED&&action!=SurvivorBrain.Action.MELEE;
        onUpdateEntity();
    }
    void launchWings(){if(onGround)jump();}
    private static boolean humanRanged(ItemStack s){
        if(s.isEmpty())return false;
        if(s.getItem()==Items.BOW)return true;
        if(s.getItem().getRegistryName()==null||!"spartanweaponry".equals(s.getItem().getRegistryName().getNamespace()))return false;
        return com.x4yi.automata.compat.SpartanWeaponryCompat.isCrossbow(s)||com.x4yi.automata.compat.SpartanWeaponryCompat.isThrowableWeapon(s)||com.x4yi.automata.compat.SpartanWeaponryCompat.isBoomerang(s);
    }
    private int findBow(){
        boolean arrows=false,bolts=false;int slot=-1,alternate=-1;
        for(int i=0;i<36;i++){
            ItemStack s=inventory.getStackInSlot(i);if(s.isEmpty())continue;
            if(s.getItem()==Items.ARROW)arrows=true;
            if(com.x4yi.automata.compat.SpartanWeaponryCompat.isBoltItem(s))bolts=true;
        }
        for(int i=0;i<36;i++){
            ItemStack s=inventory.getStackInSlot(i);if(!humanRanged(s)||!com.x4yi.automata.ai.EquipmentSelector.hasSafeDurability(s))continue;
            if(s.getItem()==Items.BOW&&arrows)slot=i;
            else if(com.x4yi.automata.compat.SpartanWeaponryCompat.isCrossbow(s)){
                if(bolts||com.x4yi.automata.compat.SpartanWeaponryCompat.isCrossbowLoaded(s))alternate=i;
            }else if(com.x4yi.automata.compat.SpartanWeaponryCompat.getRemainingThrowingAmmo(s)>0)alternate=i;
        }
        return slot>=0?slot:alternate;
    }
    private void cancelActiveUse(){
        if(!isHandActive())return;
        if(humanRanged(getActiveItemStack()))resetActiveHand();else stopActiveHand();
    }
    private boolean safeBowShot(EntityLivingBase enemy){
        if(enemy==null||!enemy.isEntityAlive()||!ManhuntCompat.isHostile(enemy)||!canEntityBeSeen(enemy))return false;
        var from=getPositionEyes(1);
        var to=new net.minecraft.util.math.Vec3d(enemy.posX,enemy.posY+enemy.getEyeHeight()*.7,enemy.posZ);
        for(EntityLivingBase other:world.getEntitiesWithinAABB(EntityLivingBase.class,new net.minecraft.util.math.AxisAlignedBB(from.x,from.y,from.z,to.x,to.y,to.z).grow(1))){
            if(other==this||other==enemy||ManhuntCompat.isHostile(other))continue;
            if(other.getEntityBoundingBox().grow(.35).calculateIntercept(from,to)!=null)return false;
        }
        return true;
    }
    private void driveBow(EntityLivingBase enemy){
        if(bowSlot<0||findBow()<0||!safeBowShot(enemy)){cancelActiveUse();return;}
        double distance=Math.sqrt(getDistanceSq(enemy));
        if(distance<3||distance>24){cancelActiveUse();return;}
        bowSlot=equipInventorySlot(bowSlot);
        if(!clearTwoHandedOffhand()){cancelActiveUse();return;}
        if(getHeldItemMainhand().getItem()!=Items.BOW){driveSpartanRanged(enemy,distance);return;}
        float[] aim=SurvivorAutomataCombat.bowAim(this,enemy);
        rotationYaw+=MathHelper.clamp(MathHelper.wrapDegrees(aim[0]-rotationYaw),-25F,25F);
        rotationPitch+=MathHelper.clamp(aim[1]-rotationPitch,-20F,20F);rotationYawHead=rotationYaw;
        if(!isHandActive()&&age>=nextAttack)setActiveHand(EnumHand.MAIN_HAND);
        if(isHandActive()&&getActiveItemStack().getItem()==Items.BOW&&getItemInUseMaxCount()>=20){
            if(safeBowShot(enemy)&&Math.abs(MathHelper.wrapDegrees(aim[0]-rotationYaw))<4&&Math.abs(aim[1]-rotationPitch)<4&&SurvivorAutomataCombat.clearArc(this,enemy,rotationYaw,rotationPitch)){stopActiveHand();nextAttack=age+15;}else cancelActiveUse();
        }
    }
    private boolean directedEvasion(){
        double dx=directedDodge[0],dz=directedDodge[1];
        // Reversing an unsafe dodge can run straight toward the attacker.
        if(!safeFootstep(dx*.85,dz*.85))return false;
        // A dodge temporarily owns steering, not the entire retreat route.
        if(previousAction!=SurvivorBrain.Action.RETREAT&&(path.length()>0||pending!=null))invalidateRoute();
        cancelActiveUse();SurvivorWeapons.cancelReload(this);
        lookAt(posX+dx*3,posY+getEyeHeight(),posZ+dz*3);
        float desired=(float)Math.toDegrees(Math.atan2(dz,dx))-90;
        double yaw=Math.toRadians(rotationYaw);moveForward=(float)(-Math.sin(yaw)*dx+Math.cos(yaw)*dz);moveStrafing=(float)(Math.cos(yaw)*dx+Math.sin(yaw)*dz);setSprinting(moveForward>.65&&getFoodStats().getFoodLevel()>6);
        navigation="Automata directional evasion";return true;
    }
    private boolean boomerangInFlight(){
        for(var arrow:world.getEntitiesWithinAABB(net.minecraft.entity.projectile.EntityArrow.class,getEntityBoundingBox().grow(32))){
            if(arrow.isEntityAlive()&&arrow.shootingEntity==this&&com.x4yi.automata.compat.SpartanWeaponryCompat.isBoomerangEntity(arrow))return true;
        }
        return false;
    }
    private int thrownRecoveryUntil;
    private void recoverThrownWeapons(){
        if(age>=thrownRecoveryUntil||!com.x4yi.automata.compat.SpartanWeaponryCompat.isLoaded())return;
        for(var arrow:world.getEntitiesWithinAABB(net.minecraft.entity.projectile.EntityArrow.class,getEntityBoundingBox().grow(3,2,3))){
            if(!arrow.isEntityAlive()||arrow.shootingEntity!=this||arrow.ticksExisted<10||getDistanceSq(arrow)>4)continue;
            if(com.x4yi.automata.compat.SpartanWeaponryCompat.isBoomerangEntity(arrow)||com.x4yi.automata.compat.SpartanWeaponryCompat.isThrownWeaponEntity(arrow)){
                // Native pickup performs the actual projectile/stack accounting.
                arrow.onCollideWithPlayer(this);
            }
        }
    }
    private int rangedStart=-1;
    private boolean clearTwoHandedOffhand(){
        if(!com.x4yi.automata.compat.ModCompatBridge.isTwoHandedWeapon(getHeldItemMainhand())||getHeldItemOffhand().isEmpty())return true;
        for(int i=0;i<36;i++)if(inventory.getStackInSlot(i).isEmpty()){
            if(isHandActive()&&getActiveHand()==EnumHand.OFF_HAND)resetActiveHand();
            inventory.setInventorySlotContents(i,getHeldItemOffhand());setHeldItem(EnumHand.OFF_HAND,ItemStack.EMPTY);inventory.markDirty();return true;
        }
        return false;
    }
    private void driveSpartanRanged(EntityLivingBase enemy,double distance){
        ItemStack held=getHeldItemMainhand();
        if(!humanRanged(held)||!safeBowShot(enemy)||!clearTwoHandedOffhand()){cancelActiveUse();rangedStart=-1;return;}
        boolean cross=com.x4yi.automata.compat.SpartanWeaponryCompat.isCrossbow(held);
        if(com.x4yi.automata.compat.SpartanWeaponryCompat.isBoomerang(held)&&boomerangInFlight()){cancelActiveUse();return;}
        boolean loaded=cross&&com.x4yi.automata.compat.SpartanWeaponryCompat.isCrossbowLoaded(held);
        if(!cross&&distance>12){cancelActiveUse();rangedStart=-1;return;}
        double speed=cross?com.x4yi.automata.compat.SpartanWeaponryCompat.getCrossbowBoltSpeed(held)*3:1.5;
        float[] aim=com.x4yi.automata.ai.jobs.BallisticsSolver.solveProjectileAngles(getPositionEyes(1),enemy.getPositionVector().add(0,enemy.height*.55,0),new net.minecraft.util.math.Vec3d(enemy.motionX,enemy.motionY,enemy.motionZ),speed,.05);
        rotationYaw+=MathHelper.clamp(MathHelper.wrapDegrees(aim[0]-rotationYaw),-25F,25F);
        rotationPitch+=MathHelper.clamp(aim[1]-rotationPitch,-20F,20F);rotationYawHead=rotationYaw;
        if(age<nextAttack)return;
        boolean aimed=Math.abs(MathHelper.wrapDegrees(aim[0]-rotationYaw))<4&&Math.abs(aim[1]-rotationPitch)<4;
        if(!isHandActive()){
            if((!cross||loaded)&&(!aimed||!SurvivorAutomataCombat.clearArc(this,enemy,rotationYaw,rotationPitch,speed)))return;
            rangedStart=age;
            interactionManager.processRightClick(this,world,held,EnumHand.MAIN_HAND);
            if(!isHandActive()){rangedStart=-1;nextAttack=age+20;if(!cross)thrownRecoveryUntil=age+200;}
            return;
        }
        if(rangedStart<0)rangedStart=age;
        int required=cross?(loaded?com.x4yi.automata.compat.SpartanWeaponryCompat.getCrossbowAimTicks(held):com.x4yi.automata.compat.SpartanWeaponryCompat.getCrossbowReloadTicks(held)):(int)Math.max(6,com.x4yi.automata.ai.jobs.WeaponCombatProfile.resolve(held).getRangedChargeTicks());
        if(age-rangedStart<required)return;
        if(cross&&!loaded){
            // Use the item's own normal finish hook, as in Automata FakePlayerService.
            resetActiveHand();ItemStack result=held.onItemUseFinish(world,this);setHeldItem(EnumHand.MAIN_HAND,result);
        }else if(aimed&&SurvivorAutomataCombat.clearArc(this,enemy,rotationYaw,rotationPitch,speed)){stopActiveHand();if(!cross)thrownRecoveryUntil=age+200;}
        else resetActiveHand();
        rangedStart=-1;nextAttack=age+15;
    }
    private int nextConsumable,consumableUntil;
    private boolean emergencyConsumable(){
        boolean unsafe=dangerousHere()||target!=null&&target.isEntityAlive()&&(getDistanceSq(target)<64||lethalSrp(target)&&getDistanceSq(target)<36*36);
        if(consumableUntil>0){
            if(unsafe||age>=consumableUntil){if(isHandActive())resetActiveHand();consumableUntil=0;return false;}
            if(!isHandActive()){consumableUntil=0;return false;}
            moveForward=0;moveStrafing=0;setSprinting(false);return true;
        }
        if(unsafe||age<nextConsumable||stressed)return false;
        nextConsumable=age+40;
        boolean heal=getHealth()<getMaxHealth()*.65f&&!isPotionActive(net.minecraft.init.MobEffects.REGENERATION);
        boolean cure=false;for(var effect:getActivePotionEffects())if(effect.getPotion().isBadEffect()&&effect.getDuration()>60){cure=true;break;}
        if(!heal&&!cure)return false;
        for(int i=0;i<36;i++){
            ItemStack s=inventory.getStackInSlot(i);
            if(s.isEmpty()||!com.x4yi.automata.ai.EquipmentSelector.isHealingOrCureConsumable(s,heal,cure))continue;
            boolean valid=s.getItem()==Items.MILK_BUCKET&&cure;
            if(heal&&s.getItem()==Items.POTIONITEM){
                var effects=net.minecraft.potion.PotionUtils.getEffectsFromStack(s);
                valid=effects.stream().anyMatch(e->e.getPotion()==net.minecraft.init.MobEffects.INSTANT_HEALTH||e.getPotion()==net.minecraft.init.MobEffects.REGENERATION)&&effects.stream().noneMatch(e->e.getPotion().isBadEffect());
            }
            if(!valid)continue;
            if(isHandActive())resetActiveHand();invalidateRoute();SurvivorWeapons.cancelReload(this);
            equipInventorySlot(i);setActiveHand(EnumHand.MAIN_HAND);consumableUntil=age+getHeldItemMainhand().getMaxItemUseDuration()+5;
            moveForward=0;moveStrafing=0;setSprinting(false);navigation="healing or curing";return true;
        }
        return false;
    }
    private boolean safeFootstep(double dx,double dz){
        BlockPos p=new BlockPos(posX+dx,posY,posZ+dz);
        return SurvivorTerrain.safeStep(world,posX,posY,posZ,dx,dz);
    }
    private void combatFootwork(EntityLivingBase enemy,boolean ranged){
        if(enemy==null)return;
        if(isInWater()){
            double dy=enemy.posY+enemy.height*.5-posY-getEyeHeight();
            if(getAir()<90){handleJumpWater();moveForward=.4f;return;}
            if(dy>.35)handleJumpWater();
            else if(dy<-.45&&motionY>-.14)motionY-=.035;
            moveForward=ranged?-.35f:getCooledAttackStrength(0)>=.9f?.9f:.45f;
            moveStrafing=strafeSide*.65f;return;
        }
        if(!onGround)return;
        double d=getDistanceSq(enemy);
        if(age>=nextStrafe||age-lastDamageTick==1){strafeSide=rand.nextBoolean()?1:-1;nextStrafe=age+SurvivorPersonality.tactics(personality()).strafeTicks()+rand.nextInt(5);}
        double yaw=Math.toRadians(rotationYaw),fx=-Math.sin(yaw),fz=Math.cos(yaw),sx=Math.cos(yaw)*strafeSide,sz=Math.sin(yaw)*strafeSide;
        if(!ranged){
            var box=enemy.getEntityBoundingBox();
            double hitbox=com.x4yi.automata.ai.jobs.CombatJobSupport.computeDistanceSqToHitbox(posX,posY+getEyeHeight(),posZ,box.minX,box.minY,box.minZ,box.maxX,box.maxY,box.maxZ);
            boolean ready=getCooledAttackStrength(0)>=.9f;
            float[] input=com.x4yi.automata.ai.jobs.CombatJobSupport.computeMeleeSpacingInput(hitbox,ready,enemy.hurtResistantTime>enemy.maxHurtResistantTime/2,age<sTapUntil,false,strafeSide);
            double forward=input[0],side=input[1];
            if(safeFootstep(fx*forward*.9+Math.cos(yaw)*side*.9,fz*forward*.9+Math.sin(yaw)*side*.9)){moveForward=input[0];moveStrafing=input[1];return;}
            if(safeFootstep(fx*forward*.9,fz*forward*.9))moveForward=input[0];
        }
        if((ranged&&d<64)||(!ranged&&age-lastDamageTick<5)){
            if(safeFootstep(-fx*.9,-fz*.9))moveForward=-.7f;
        }
        if(safeFootstep(sx*.9,sz*.9))moveStrafing=.7f*strafeSide;
        else if(safeFootstep(-sx*.9,-sz*.9))moveStrafing=-.7f*strafeSide;
    }
    private void escapeStep(){
        BlockPos here=getPosition();
        if(escapeGoal==null&&!hardRetreat())return;
        BlockPos danger=age<srpRetreatUntil&&srpDanger!=null?srpDanger:fleeingVagrant()&&vagrantDanger!=null?vagrantDanger:lastThreat;
        BlockPos best=null;double score=Double.NEGATIVE_INFINITY;
        for(EnumFacing f:EnumFacing.HORIZONTALS)for(int dy:new int[]{0,1,-1}){
            BlockPos p=here.offset(f).up(dy);
            if(!localEdge(here,p)||!world.getWorldBorder().contains(p)||routeFailures.get(PackedPos.pack(p.getX(),p.getY(),p.getZ()))>=160)continue;
            if(dy==0&&!SurvivorTerrain.routeWalk(this,f.getXOffset()*.25,f.getZOffset()*.25))continue;
            if(hardRetreat()&&danger!=null&&p.distanceSq(danger)+4<here.distanceSq(danger))continue;
            double d=(escapeGoal==null?0:-p.distanceSq(escapeGoal))+(hardRetreat()&&danger!=null?p.distanceSq(danger)*.7:0)-Math.abs(dy)*2;
            if(d>score){score=d;best=p;}
        }
        if(best!=null){double dx=best.getX()+.5-posX,dz=best.getZ()+.5-posZ;float want=(float)Math.toDegrees(Math.atan2(dz,dx))-90;lookAt(best.getX()+.5,posY+getEyeHeight(),best.getZ()+.5);if(Math.abs(MathHelper.wrapDegrees(want-rotationYaw))<35){moveForward=hardRetreat()?1f:.8f;if(onGround&&best.getY()>here.getY())jump();}}
    }
    private BlockPos patrolGoal() {
        if(hasLoadedGun()&&(role()==SurvivorProgression.Role.GUARD||role()==SurvivorProgression.Role.SCOUT)){
            BlockPos ladderTop=home.add(1,3,1);
            if(world.isBlockLoaded(ladderTop)&&world.getBlockState(ladderTop).getBlock()==net.minecraft.init.Blocks.LADDER){
                BlockPos watch=home.add(-1,3,0);
                if(standable(watch))return watch;
            }
        }
        for (int i = 0; i < 8; i++) {
            BlockPos p = home.add(rand.nextInt(25) - 12, rand.nextInt(5) - 2, rand.nextInt(25) - 12);
            if (world.isBlockLoaded(p) && world.isBlockLoaded(p.up()) && world.isBlockLoaded(p.down()) && CellClassifier.isPassable(world, p) && CellClassifier.isPassable(world, p.up())
                    && CellClassifier.isSolidSupport(world, p.down())) return p;
        }
        return home;
    }
    private void markRouteFailure(long packed){
        if(routeFailures.size()>=128&&!routeFailures.containsKey(packed))routeFailures.remove(routeFailures.keySet().iterator().nextLong());
        routeFailures.put(packed,Math.min(240,routeFailures.get(packed)+80));searchDifficulty=Math.min(4,searchDifficulty+1);
        SurvivorMemory.get((WorldServer)world).routeFailure(getUniqueID(),world.provider.getDimension(),new BlockPos(PackedPos.unpackX(packed),PackedPos.unpackY(packed),PackedPos.unpackZ(packed)),world.getTotalWorldTime());
    }
    private BlockPos routeGate;
    private boolean openRouteDoor(BlockPos p){
        if(!world.isBlockLoaded(p)||!SurvivorPermissions.interact(this,p))return false;
        var state=world.getBlockState(p);var block=state.getBlock();
        if(!(block instanceof net.minecraft.block.BlockDoor||block instanceof net.minecraft.block.BlockFenceGate||block instanceof net.minecraft.block.BlockTrapDoor))return false;
        if(block instanceof net.minecraft.block.BlockDoor)state=state.getActualState(world,p);
        if(block instanceof net.minecraft.block.BlockDoor&&state.getValue(net.minecraft.block.BlockDoor.OPEN)||block instanceof net.minecraft.block.BlockFenceGate&&state.getValue(net.minecraft.block.BlockFenceGate.OPEN)||block instanceof net.minecraft.block.BlockTrapDoor&&state.getValue(net.minecraft.block.BlockTrapDoor.OPEN))return false;
        if(state.getMaterial()==net.minecraft.block.material.Material.IRON)return pressRouteButton(p);
        if(getDistanceSqToCenter(p)>16)return false;
        net.minecraft.util.math.RayTraceResult hit=null;
        var shape=state.getBoundingBox(world,p);
        var center=new net.minecraft.util.math.Vec3d(p.getX()+(shape.minX+shape.maxX)*.5,p.getY()+(shape.minY+shape.maxY)*.5,p.getZ()+(shape.minZ+shape.maxZ)*.5);
        var exact=world.rayTraceBlocks(getPositionEyes(1),center,false,false,false);if(exact!=null&&p.equals(exact.getBlockPos()))hit=exact;
        if(hit==null)for(double h:new double[]{.5,.85,.15}){var candidate=world.rayTraceBlocks(getPositionEyes(1),new net.minecraft.util.math.Vec3d(p).add(.5,h,.5),false,true,false);if(candidate!=null&&p.equals(candidate.getBlockPos())){hit=candidate;break;}}
        if(hit==null)return false;
        if(block instanceof net.minecraft.block.BlockDoor&&Boolean.TRUE.equals(state.getActualState(world,p).getValue(net.minecraft.block.BlockDoor.OPEN)))return false;
        if(block instanceof net.minecraft.block.BlockFenceGate&&Boolean.TRUE.equals(state.getValue(net.minecraft.block.BlockFenceGate.OPEN)))return false;
        boolean sneaking=isSneaking();setSneaking(false);boolean result;
        try{result=interactionManager.processRightClickBlock(this,world,ItemStack.EMPTY,EnumHand.MAIN_HAND,p,hit.sideHit,(float)(hit.hitVec.x-p.getX()),(float)(hit.hitVec.y-p.getY()),(float)(hit.hitVec.z-p.getZ()))==EnumActionResult.SUCCESS;}finally{setSneaking(sneaking);}
        if(result){com.x4yi.automata.navigation.WorldCacheManager.invalidateBlock(world,p);if(block instanceof net.minecraft.block.BlockFenceGate)routeGate=p.toImmutable();}
        return result;
    }
    private int nextDoorButton;
    private boolean pressRouteButton(BlockPos door){
        if(age<nextDoorButton||getDistanceSqToCenter(door)>16)return false;
        BlockPos best=null;net.minecraft.util.math.RayTraceResult hit=null;double score=Double.MAX_VALUE;
        for(int y=-2;y<=2;y++)for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
            BlockPos p=door.add(x,y,z);
            if(!world.isBlockLoaded(p)||getDistanceSqToCenter(p)>16||!SurvivorPermissions.interact(this,p))continue;
            var state=world.getBlockState(p);
            if(!(state.getBlock() instanceof net.minecraft.block.BlockButton)||state.getValue(net.minecraft.block.BlockButton.POWERED))continue;
            EnumFacing face=state.getValue(net.minecraft.block.BlockButton.FACING);BlockPos support=p.offset(face.getOpposite());
            if(!SurvivorPhysicsSnapshot.poweredNear(door.getX(),door.getY(),door.getZ(),p.getX(),p.getY(),p.getZ(),support.getX(),support.getY(),support.getZ()))continue;
            // Target the button on its actual mounting face, not the centre of its host block.
            var bb=state.getBoundingBox(world,p);
            var point=new net.minecraft.util.math.Vec3d(p.getX()+(bb.minX+bb.maxX)*.5,p.getY()+(bb.minY+bb.maxY)*.5,p.getZ()+(bb.minZ+bb.maxZ)*.5);
            var candidate=world.rayTraceBlocks(getPositionEyes(1),point,false,false,false);
            double distance=getDistanceSqToCenter(p);
            if(candidate!=null&&p.equals(candidate.getBlockPos())&&distance<score){score=distance;best=p;hit=candidate;}
        }
        if(best==null)return false;
        lookAt(hit.hitVec.x,hit.hitVec.y,hit.hitVec.z);
        boolean previous=isSneaking();setSneaking(false);
        try{
            interactionManager.processRightClickBlock(this,world,ItemStack.EMPTY,EnumHand.MAIN_HAND,best,hit.sideHit,(float)(hit.hitVec.x-best.getX()),(float)(hit.hitVec.y-best.getY()),(float)(hit.hitVec.z-best.getZ()));
        }finally{setSneaking(previous);}
        nextDoorButton=age+10;
        com.x4yi.automata.navigation.WorldCacheManager.invalidateBlock(world,door);
        com.x4yi.automata.navigation.WorldCacheManager.invalidateBlock(world,best);
        SurvivorTrace.event(this,"door_button","door="+door+" button="+best);return true;
    }
    private boolean climbRoute(BlockPos p){
        BlockPos here=getPosition();
        if(!world.isBlockLoaded(here)||!world.isBlockLoaded(p))return false;
        var state=world.getBlockState(here);
        if(state.getBlock()!=net.minecraft.init.Blocks.LADDER)state=world.getBlockState(p);
        if(state.getBlock()!=net.minecraft.init.Blocks.LADDER&&!(state.getBlock() instanceof net.minecraft.block.BlockVine)&&world.isBlockLoaded(here.down()))state=world.getBlockState(here.down());
        EnumFacing facing=null;
        if(state.getBlock() instanceof net.minecraft.block.BlockLadder)facing=state.getValue(net.minecraft.block.BlockLadder.FACING);
        else if(state.getBlock() instanceof net.minecraft.block.BlockVine){
            for(var f:EnumFacing.HORIZONTALS){
                for(var entry:state.getProperties().entrySet())if(entry.getKey().getName().equals(f.getName())&&Boolean.TRUE.equals(entry.getValue())){facing=f.getOpposite();break;}
                if(facing!=null)break;
            }
        }
        if(facing==null)return false;
        if(Math.abs(posX-(p.getX()+.5))>.8||Math.abs(posZ-(p.getZ()+.5))>.8)return false;
        if(p.getY()>posY+.1){
            lookAt(posX-facing.getXOffset(),posY+getEyeHeight(),posZ-facing.getZOffset());
            moveForward=.65f;
            // A ladder may start one block above the current standing surface.
            if(onGround&&!isOnLadder()&&p.getY()>here.getY())jump();
        }else{moveForward=0;moveStrafing=0;}
        return true;
    }
    private void closePassedGate(){
        if(routeGate==null||!world.isBlockLoaded(routeGate))return;
        double d=getDistanceSqToCenter(routeGate);if(d>16){routeGate=null;return;}if(d<2.25)return;
        var state=world.getBlockState(routeGate);
        if(!(state.getBlock() instanceof net.minecraft.block.BlockFenceGate)||!Boolean.TRUE.equals(state.getValue(net.minecraft.block.BlockFenceGate.OPEN))){routeGate=null;return;}
        if(!world.getEntitiesWithinAABB(EntityLivingBase.class,new net.minecraft.util.math.AxisAlignedBB(routeGate).grow(.7)).isEmpty()||!SurvivorPermissions.interact(this,routeGate))return;
        var hit=world.rayTraceBlocks(getPositionEyes(1),new net.minecraft.util.math.Vec3d(routeGate).add(.5,.5,.5),false,true,false);
        if(hit==null||routeGate.equals(hit.getBlockPos()))interactionManager.processRightClickBlock(this,world,getHeldItemMainhand(),EnumHand.MAIN_HAND,routeGate,hit==null?EnumFacing.UP:hit.sideHit,.5f,.5f,.5f);
        routeGate=null;
    }
    private boolean shortGapJump(BlockPos p,double dx,double dz,double distance){
        if(!standable(p)||distance>3.6||getFoodStats().getFoodLevel()<=8)return false;
        if(onGround){
            BlockPos here=getPosition();
            int x=p.getX()-here.getX(),z=p.getZ()-here.getZ(),dy=p.getY()-here.getY();
            if(Math.abs(x)+Math.abs(z)>3||x!=0&&z!=0||dy>1||dy< -1)return false;
            if(!world.isBlockLoaded(here.up(2))||!CellClassifier.isPassable(world,here.up(2)))return false;
            for(int n=1;n<Math.abs(x)+Math.abs(z);n++){
                BlockPos gap=here.add(Integer.signum(x)*n,0,Integer.signum(z)*n);
                for(int y=-1;y<=2;y++)if(SurvivorTerrain.hazardous(world,gap.up(y)))return false;
                if(!CellClassifier.isPassable(world,gap)||!CellClassifier.isPassable(world,gap.up())||!CellClassifier.isPassable(world,gap.up(2)))return false;
            }
            setSprinting(true);moveForward=1; jump();return true;
        }
        setSprinting(true);moveForward=distance<.45?0:.85f;return true;
    }
    private BlockPos localStep,localGoal,localOrigin;
    private int localRetry;
    private record LocalNode(BlockPos pos,BlockPos first){}
    private boolean localEdge(BlockPos from,BlockPos to){
        if(!standable(to))return false;
        int dy=to.getY()-from.getY();
        if(dy>0&&(!world.isBlockLoaded(from.up(2))||!CellClassifier.isPassable(world,from.up(2))))return false;
        if(dy<0&&(!world.isBlockLoaded(to.up(2))||!CellClassifier.isPassable(world,to.up(2))))return false;
        return true;
    }
    private BlockPos findLocalStep(BlockPos here,BlockPos goal){
        java.util.ArrayDeque<LocalNode> queue=new java.util.ArrayDeque<>();
        java.util.HashSet<BlockPos> seen=new java.util.HashSet<>();
        queue.add(new LocalNode(here,null));seen.add(here);
        BlockPos best=null;double score=here.distanceSq(goal);
        int count=0;long until=System.nanoTime()+600_000L;
        while(!queue.isEmpty()&&count++<72&&System.nanoTime()<until){
            LocalNode node=queue.removeFirst();
            for(EnumFacing f:EnumFacing.HORIZONTALS)for(int dy:new int[]{0,1,-1}){
                BlockPos p=node.pos().offset(f).up(dy);
                if(p.distanceSq(here)>36||seen.contains(p)||!localEdge(node.pos(),p))continue;
                seen.add(p);BlockPos first=node.first()==null?p:node.first();
                if(node.first()==null&&dy==0&&!SurvivorTerrain.routeWalk(this,f.getXOffset()*.25,f.getZOffset()*.25))continue;
                double d=p.distanceSq(goal)+Math.min(3,routeFailures.get(PackedPos.pack(p.getX(),p.getY(),p.getZ()))*.01);
                if(d<score){score=d;best=first;}
                queue.addLast(new LocalNode(p,first));
            }
        }
        return best;
    }
    private void walkLocal(BlockPos goal){
        if(atNavigationGoal(goal))return;
        BlockPos here=getPosition();
        if(localStep!=null&&goal.equals(localGoal)&&atNavigationGoal(localStep)){localStep=null;localRetry=age;}
        if(localStep==null||!goal.equals(localGoal)||!localEdge(here,localStep)||localOrigin!=null&&here.distanceSq(localOrigin)>4){
            localStep=null;
            if(age<localRetry)return;
            localRetry=age+10;localGoal=goal;localOrigin=here;localStep=findLocalStep(here,goal);
        }
        BlockPos best=localStep;
        if(best==null)return;
        if(vagrantMode&&vagrantTarget==null&&wouldReenterCorner(best)){
            localStep=null;localRetry=age+10;vagrantWander=null;vagrantNavGoal=null;nextVagrantWander=age+5;
            return;
        }
        double dx=best.getX()+.5-posX,dz=best.getZ()+.5-posZ,dist=Math.hypot(dx,dz);
        if(dist<.15)return;
        if(best.getY()==here.getY()&&!SurvivorTerrain.routeWalk(this,dx/dist*Math.min(.30,dist),dz/dist*Math.min(.30,dist))){localStep=null;return;}
        float yaw=(float)Math.toDegrees(Math.atan2(dz,dx))-90;
        lookAt(best.getX()+.5,posY+getEyeHeight(),best.getZ()+.5);
        if(Math.abs(MathHelper.wrapDegrees(yaw-rotationYaw))<7){moveForward=dist<.4?.3f:.55f;if(onGround&&best.getY()>here.getY())jump();navigation="local detour";}
    }
    private BlockPos routeDig;
    private net.minecraft.block.state.IBlockState routeDigState;
    private float routeDigProgress;
    private int routeDigTicks,routeBuilt;
    private void resetRouteDig(){
        if(routeDig!=null)world.sendBlockBreakProgress(getEntityId(),routeDig,-1);
        routeDig=null;routeDigState=null;routeDigProgress=0;routeDigTicks=0;
    }
    private boolean routeMine(BlockPos p){return routeMine(p,false);}
    private boolean routeMine(BlockPos p,boolean refill){return routeMine(p,refill,false);}
    boolean excavateBlock(BlockPos p){return routeMine(p,false,true);}
    static boolean excavationAllowed(net.minecraft.block.state.IBlockState s,net.minecraft.world.World w,BlockPos p){
        var b=s.getBlock();
        return b!=net.minecraft.init.Blocks.AIR&&!s.getMaterial().isLiquid()&&!b.hasTileEntity(s)&&s.getBlockHardness(w,p)>=0&&b.getRegistryName()!=null&&"minecraft".equals(b.getRegistryName().getNamespace())&&b!=net.minecraft.init.Blocks.PORTAL&&b!=net.minecraft.init.Blocks.END_PORTAL&&b!=net.minecraft.init.Blocks.END_PORTAL_FRAME&&b!=net.minecraft.init.Blocks.MOB_SPAWNER&&b!=net.minecraft.init.Blocks.BEDROCK;
    }
    private boolean routeMine(BlockPos p,boolean refill,boolean excavation){
        if(!castCleanup&&(journey.castProtects(p)||SurvivorPermissions.protectedBuild(this,p)))return false;
        if(p.equals(getPosition().down()))return false;
        if(!world.isBlockLoaded(p)||getDistanceSqToCenter(p)>16)return false;
        if(!SurvivorPermissions.allowed(this,p,false)){navigationEditDeniedUntil=age+600;return false;}
        var state=world.getBlockState(p);var block=state.getBlock();
        // No containers, machinery, claims, ritual blocks, portals or structural supports.
        if(excavation?!(excavationAllowed(state,world,p)||recoveringNavigation&&recoveryBreakable(state,p)):!SurvivorTerrain.routeBreakable(state))return false;
        var hit=world.rayTraceBlocks(getPositionEyes(1F),new net.minecraft.util.math.Vec3d(p).add(.5,.5,.5),false,true,false);
        if(hit==null||!p.equals(hit.getBlockPos()))return false;
        if(!p.equals(routeDig)||!state.equals(routeDigState)){resetRouteDig();routeDig=p.toImmutable();routeDigState=state;
            var event=net.minecraftforge.common.ForgeHooks.onLeftClickBlock(this,p,hit.sideHit,hit.hitVec);
            if(event.isCanceled()||event.getUseBlock()==net.minecraftforge.fml.common.eventhandler.Event.Result.DENY||event.getUseItem()==net.minecraftforge.fml.common.eventhandler.Event.Result.DENY){resetRouteDig();return false;}
        }
        int best=-1;float speed=com.x4yi.automata.ai.EquipmentSelector.scoreToolForBlock(ItemStack.EMPTY,(WorldServer)world,p,state);
        for(int i=0;i<36;i++){ItemStack stack=inventory.getStackInSlot(i);if(stack.isEmpty()||!com.x4yi.automata.ai.EquipmentSelector.hasSafeDurability(stack))continue;float value=com.x4yi.automata.ai.EquipmentSelector.scoreToolForBlock(stack,(WorldServer)world,p,state);if(value>speed){best=i;speed=value;}}
        if(best>=0)equipInventorySlot(best);
        if(!block.canHarvestBlock(world,p,this)&&!(recoveringNavigation&&recoveryBreakable(state,p)))return false;
        faceBlock(p);moveForward=0;moveStrafing=0;
        float delta=state.getPlayerRelativeBlockHardness(this,world,p);
        if(!Float.isFinite(delta)||delta<=0||++routeDigTicks>240)return false;
        routeDigProgress+=delta;navigation="route mining "+p+" "+Math.min(100,Math.round(routeDigProgress*100))+"%";
        if(age%5==0)swingArm(EnumHand.MAIN_HAND);
        if(routeDigProgress>=1){
            resetRouteDig();
            if(!interactionManager.tryHarvestBlock(p))return false;
            if(refill)rememberBackfill(p,state);
            SurvivorMemory.get((WorldServer)world).count(getUniqueID(),"mined");
        }else world.sendBlockBreakProgress(getEntityId(),p,Math.min(9,(int)(routeDigProgress*10)));
        return true;
    }
    private boolean routeBridge(BlockPos p){
        if(!world.isBlockLoaded(p)||!world.isAirBlock(p)||getDistanceSqToCenter(p)>9||constructionStock()<=4)return false;
        if(!SurvivorPermissions.allowed(this,p,true)){navigationEditDeniedUntil=age+600;SurvivorTrace.event(this,"bridge_denied","target="+p+" spawnProtected="+getServer().isBlockProtected((WorldServer)world,p,this));return false;}
        int slot=-1;
        for(int i=0;i<36;i++){ItemStack stack=inventory.getStackInSlot(i);if(!stack.isEmpty()&&stack.getItem() instanceof ItemBlock b&&safeBuildingBlock(b)&&b.getBlock()!=net.minecraft.init.Blocks.OBSIDIAN){slot=i;break;}}
        if(slot<0)return false;
        for(EnumFacing side:new EnumFacing[]{EnumFacing.UP,EnumFacing.NORTH,EnumFacing.SOUTH,EnumFacing.EAST,EnumFacing.WEST}){
            BlockPos support=p.offset(side.getOpposite());
            if(!world.isBlockLoaded(support)||!CellClassifier.isSolidSupport(world,support)||!SurvivorPermissions.allowed(this,support,true))continue;
            var box=world.getBlockState(support).getBoundingBox(world,support);
            for(double h:new double[]{.92,.75,.5,.25}){
                double sx=side.getXOffset()>0?box.maxX:side.getXOffset()<0?box.minX:(box.minX+box.maxX)*.5;
                double sy=side==EnumFacing.UP?box.maxY:box.minY+h*(box.maxY-box.minY);
                double sz=side.getZOffset()>0?box.maxZ:side.getZOffset()<0?box.minZ:(box.minZ+box.maxZ)*.5;
                var hit=new net.minecraft.util.math.Vec3d(support).add(sx,sy,sz);
                var trace=world.rayTraceBlocks(getPositionEyes(1F),hit.add(-side.getXOffset()*.01,-side.getYOffset()*.01,-side.getZOffset()*.01),false,true,false);
                if(trace==null||!support.equals(trace.getBlockPos())||trace.sideHit!=side)continue;
                equipInventorySlot(slot);lookAt(hit.x,hit.y,hit.z);
                boolean previous=isSneaking();setSneaking(true);
                try{
                    interactionManager.processRightClickBlock(this,world,getHeldItemMainhand(),EnumHand.MAIN_HAND,support,side,(float)(hit.x-support.getX()),(float)(hit.y-support.getY()),(float)(hit.z-support.getZ()));
                }finally{setSneaking(previous);}
                if(CellClassifier.isSolidSupport(world,p)){SurvivorMemory.get((WorldServer)world).protectStructure(world.provider.getDimension(),p,world.getTotalWorldTime());routeBuilt++;SurvivorMemory.get((WorldServer)world).count(getUniqueID(),"placed");swingArm(EnumHand.MAIN_HAND);navigation="bridge built";return true;}
            }
        }
        // Approach the edge slowly with vanilla sneak protection and live collision checks.
        double dx=p.getX()+.5-posX,dz=p.getZ()+.5-posZ,dist=Math.hypot(dx,dz);
        if(onGround&&dist>.34&&dist<1.6&&SurvivorTerrain.routeWalk(this,dx/dist*.12,dz/dist*.12)){
            float yaw=(float)Math.toDegrees(Math.atan2(dz,dx))-90;
            lookAt(p.getX()+.5,posY+getEyeHeight(),p.getZ()+.5);
            if(Math.abs(MathHelper.wrapDegrees(yaw-rotationYaw))<20){setSneaking(true);bridgeSneak=true;moveForward=.35f;}
            navigation="bridge edge approach";return true;
        }
        return false;
    }
    private boolean routePillar(BlockPos p){
        BlockPos place=p.down(),support=place.down();
        if(!world.isBlockLoaded(place)||!world.isBlockLoaded(support)||!world.isAirBlock(place)||!CellClassifier.isSolidSupport(world,support)||constructionStock()<=4)return false;
        if(!SurvivorPermissions.allowed(this,place,true)||!SurvivorPermissions.allowed(this,support,true)){navigationEditDeniedUntil=age+600;SurvivorTrace.event(this,"pillar_denied","target="+place+" spawnProtected="+getServer().isBlockProtected((WorldServer)world,place,this));return false;}
        double dx=place.getX()+.5-posX,dz=place.getZ()+.5-posZ,dist=Math.hypot(dx,dz);
        if(dist>.25){
            if(!onGround||dist>.85||!SurvivorTerrain.routeWalk(this,dx/dist*Math.min(.12,dist),dz/dist*Math.min(.12,dist)))return false;
            lookAt(place.getX()+.5,posY+getEyeHeight(),place.getZ()+.5);
            if(Math.abs(MathHelper.wrapDegrees((float)Math.toDegrees(Math.atan2(dz,dx))-90-rotationYaw))<20)moveForward=.22f;
            navigation="pillar centering";return true;
        }
        if(SurvivorTerrain.hazardous(world,p)||SurvivorTerrain.hazardous(world,p.up())||!CellClassifier.isPassable(world,p)||!CellClassifier.isPassable(world,p.up()))return false;
        moveForward=0;moveStrafing=0;
        if(onGround&&posY<place.getY()+.2){jump();navigation="pillar jump";return true;}
        if(posY<place.getY()+1.001)return true;
        if(getEntityBoundingBox().intersects(new net.minecraft.util.math.AxisAlignedBB(place)))return true;
        int slot=-1;
        for(int i=0;i<36;i++){ItemStack stack=inventory.getStackInSlot(i);if(!stack.isEmpty()&&stack.getItem() instanceof ItemBlock b&&safeBuildingBlock(b)&&b.getBlock()!=net.minecraft.init.Blocks.OBSIDIAN){slot=i;break;}}
        if(slot<0)return false;
        equipInventorySlot(slot);
        var surface=world.getBlockState(support).getBoundingBox(world,support);
        var hit=new net.minecraft.util.math.Vec3d(support).add((surface.minX+surface.maxX)*.5,surface.maxY,(surface.minZ+surface.maxZ)*.5);
        lookAt(hit.x,hit.y,hit.z);
        var trace=world.rayTraceBlocks(getPositionEyes(1F),hit.add(0,-.01,0),false,true,false);
        if(trace==null||!support.equals(trace.getBlockPos())||trace.sideHit!=EnumFacing.UP)return false;
        if(interactionManager.processRightClickBlock(this,world,getHeldItemMainhand(),EnumHand.MAIN_HAND,support,EnumFacing.UP,(float)(trace.hitVec.x-support.getX()),(float)(trace.hitVec.y-support.getY()),(float)(trace.hitVec.z-support.getZ()))!=EnumActionResult.SUCCESS||world.isAirBlock(place))return false;
        SurvivorMemory.get((WorldServer)world).protectStructure(world.provider.getDimension(),place,world.getTotalWorldTime());routeBuilt++;SurvivorMemory.get((WorldServer)world).count(getUniqueID(),"placed");navigation="pillar placed";return true;
    }
    private boolean shallowWaterCell(BlockPos p){
        if(!world.isBlockLoaded(p)||!world.isBlockLoaded(p.down())||!world.isBlockLoaded(p.up()))return false;
        var state=world.getBlockState(p);
        return state.getMaterial()==net.minecraft.block.material.Material.WATER
            &&state.getBlock() instanceof net.minecraft.block.BlockLiquid
            &&SurvivorTickPhysics.shallowLevel(state.getValue(net.minecraft.block.BlockLiquid.LEVEL))
            &&CellClassifier.isSolidSupport(world,p.down())&&CellClassifier.isPassable(world,p.up())
            &&world.getBlockState(p.up()).getMaterial()!=net.minecraft.block.material.Material.WATER
            &&!SurvivorTerrain.hazardous(world,p.down())&&!SurvivorTerrain.hazardous(world,p.up());
    }
    private boolean swimRoute(BlockPos p){
        if(!world.isBlockLoaded(p)||!world.isBlockLoaded(p.up())||SurvivorTerrain.hazardous(world,p)||SurvivorTerrain.hazardous(world,p.up())||isInLava())return false;
        var material=world.getBlockState(p).getMaterial();
        if(material!=net.minecraft.block.material.Material.WATER&&!standable(p))return false;
        boolean wading=material==net.minecraft.block.material.Material.WATER&&onGround&&isInWater()&&getAir()>=280
            &&Math.abs(p.getY()-posY)<.06&&shallowWaterCell(getPosition())&&shallowWaterCell(p);
        double dx=p.getX()+.5-posX,dz=p.getZ()+.5-posZ;
        if(Math.hypot(dx,dz)>.2){
            float yaw=(float)Math.toDegrees(Math.atan2(dz,dx))-90;
            lookAt(p.getX()+.5,posY+getEyeHeight(),p.getZ()+.5);
            if(Math.abs(MathHelper.wrapDegrees(yaw-rotationYaw))<(wading?20:30))moveForward=wading?1f:.85f;
        }
        if(wading){navigation="wading shallow current";return true;}
        if(isInWater()&&(getAir()<280||p.getY()+.3>posY||material!=net.minecraft.block.material.Material.WATER))handleJumpWater();
        if(!isInWater()&&onGround&&p.getY()>posY+.3)jump();
        navigation="swimming";return true;
    }
    private String traceTerrain(BlockPos p){
        StringBuilder b=new StringBuilder();
        for(int dy=-1;dy<=2;dy++)for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            BlockPos q=p.add(dx,dy,dz);b.append(dx).append('/').append(dy).append('/').append(dz).append('=');
            if(!world.isBlockLoaded(q))b.append("unloaded");
            else {var state=world.getBlockState(q);b.append(state.getBlock().getRegistryName()).append('@').append(state.getBlock().getMetaFromState(state)).append(':').append(CellClassifier.classify(world,q,state));}
            b.append(' ');
        }
        return b.toString();
    }
    private void rejectRouteStep(long packed,String reason){
        BlockPos node=new BlockPos(PackedPos.unpackX(packed),PackedPos.unpackY(packed),PackedPos.unpackZ(packed));
        SurvivorTrace.event(this,"step_rejected","reason="+reason+" action="+(step<path.length()?path.getAction(step):-1)+" node="+node+" goal="+plannedGoal+" step="+step+"/"+path.length()+" ground="+onGround+" yaw="+rotationYaw+" motion="+motionX+","+motionY+","+motionZ+" currentTerrain="+traceTerrain(getPosition())+" nodeTerrain="+traceTerrain(node));
        markRouteFailure(packed);routeResets++;routeStepRejected++;lastRouteFailure=reason;
        if(vagrantMode){vagrantRouteFailures++;invalidateRoute();navigation=reason;nextPlan=age+10;return;}
        noteNavigationFailure(plannedGoal);
        BlockPos failed=plannedGoal;
        if(taskArbiter.current()==SurvivorTaskArbiter.Chain.COMBAT||taskArbiter.current()==SurvivorTaskArbiter.Chain.SURVIVAL)abandonEscape(failed);
        if(!atlasFailed(failed)){
            if(taskArbiter.current()==SurvivorTaskArbiter.Chain.RESOURCE)work.routeFailed(failed);
            else if(taskArbiter.current()==SurvivorTaskArbiter.Chain.ORDER)orders.routeFailed(failed,age);
        }
        invalidateRoute();navigation=reason;nextPlan=age+Math.min(80,10+navigationFailures*4);
    }
    private SurvivorTickPhysics.Profile navigationPhysicsProfile(){
        double speed=getEntityAttribute(net.minecraft.entity.SharedMonsterAttributes.MOVEMENT_SPEED).getAttributeValue();
        if(isSprinting())speed/=1.3;
        var jumpEffect=getActivePotionEffect(net.minecraft.init.MobEffects.JUMP_BOOST);
        var levitate=getActivePotionEffect(net.minecraft.init.MobEffects.LEVITATION);
        return new SurvivorTickPhysics.Profile(speed,jumpEffect==null?0:jumpEffect.getAmplifier()+1,
            levitate==null?0:levitate.getAmplifier()+1,net.minecraft.enchantment.EnchantmentHelper.getDepthStriderModifier(this));
    }
    private final java.util.LinkedHashMap<BlockPos,Integer> partialVisits=new java.util.LinkedHashMap<>();
    private BlockPos partialDestination;
    private PathResult recordedPartial;
    private it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap pathPenalties(BlockPos goal){
        if(partialDestination==null||partialDestination.distanceSq(goal)>4){partialVisits.clear();partialDestination=goal.toImmutable();}
        var out=new it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap(routeFailures);
        if(recoveringNavigation){var it=out.long2FloatEntrySet().iterator();while(it.hasNext()){var e=it.next();if(e.getFloatValue()<160)e.setValue(Math.min(12,e.getFloatValue()*.10f));}}
        for(var e:partialVisits.entrySet()){
            BlockPos p=e.getKey();long key=PackedPos.pack(p.getX(),p.getY(),p.getZ());
            out.put(key,Math.min(240,out.get(key)+e.getValue()*12f));
        }
        return out;
    }
    private final SurvivorRouteProgress routeProgress=new SurvivorRouteProgress();
    private boolean atNavigationGoal(BlockPos p){
        if(p==null)return false;
        if(!getPosition().equals(p))return false;
        double dx=posX-p.getX()-.5,dz=posZ-p.getZ()-.5;
        return dx*dx+dz*dz<.20&&posY>=p.getY()-.03&&posY<p.getY()+1;
    }
    private void rememberPartial(){
        if(path.isComplete()||path.isEmpty()||recordedPartial==path)return;
        recordedPartial=path;
        BlockPos at=getPosition().toImmutable();
        partialVisits.merge(at,1,(a,b)->Math.min(8,a+b));
        while(partialVisits.size()>24)partialVisits.remove(partialVisits.keySet().iterator().next());
        SurvivorTrace.event(this,"partial_frontier","pos="+at+" visits="+partialVisits.get(at)+" goal="+plannedGoal);
        if(plannedGoal!=null&&routeProgress.partial(plannedGoal.toLong(),Math.sqrt(at.distanceSq(plannedGoal)),age)){
            BlockPos failed=plannedGoal;SurvivorTrace.event(this,"partial_route_stalled","goal="+failed+" at="+at);
            noteNavigationFailure(failed);if(taskArbiter.current()==SurvivorTaskArbiter.Chain.RESOURCE&&!recoveringNavigation&&!atlasFailed(failed))work.routeFailed(failed);
            invalidateRoute();nextPlan=age+60;
        }
    }
    private int navigationFailures,buildRetry,recoveryScan,recoveryDeadline,buildRouteFailures;
    private boolean recoveringNavigation;
    private BlockPos progressAnchor,recoveryAnchor,recoveryTarget;
    private int lastPhysicalProgress;
    private final java.util.LinkedHashMap<BlockPos,Integer> recoveryRejected=new java.util.LinkedHashMap<>();
    private void noteNavigationFailure(BlockPos goal){
        navigationFailures=Math.min(20,navigationFailures+1);
        if(recoveringNavigation&&goal!=null&&goal.equals(recoveryTarget)){
            recoveryRejected.put(goal.toImmutable(),age+2400);recoveryTarget=null;recoveryScan=age+10;
        }
        if(taskArbiter.current()==SurvivorTaskArbiter.Chain.BUILD){
            buildRouteFailures++;
            if(goal!=null){failedBuildApproaches.put(goal.toImmutable(),age+2400);while(failedBuildApproaches.size()>64)failedBuildApproaches.remove(failedBuildApproaches.keySet().iterator().next());}
            buildApproach=null;nextBuildApproach=0;
            if(buildRouteFailures>=3){buildGoal=null;skippedBlocks++;buildRetry=age+1200;buildRouteFailures=0;}
        }
    }
    private BlockPos physicalGoal;
    private double recoveryMicroX,recoveryMicroZ;
    private int recoveryMicroUntil,recoveryMicroRetry,recoveryMicroCursor;
    private boolean recoveryMicroActive;
    private int physicalUntil, ladderRecoveryUntil, ladderRecoveryRetry;
    // A block-centred graph cannot represent every legal position at the edge of a
    // partial collision box. Use short, real collision-checked steering to exit it.
    private boolean recoveryMicroStep(){
        if(recoveryMicroActive){
            if(age<recoveryMicroUntil&&Math.hypot(recoveryMicroX-posX,recoveryMicroZ-posZ)>.12){
                lookAt(recoveryMicroX,posY+getEyeHeight(),recoveryMicroZ);
                moveForward=.38f;moveStrafing=0;setSneaking(false);setSprinting(false);
                navigation="recovery: fractional collision escape";return true;
            }
            recoveryMicroActive=false;recoveryMicroRetry=age+10;
        }
        if(age<recoveryMicroRetry||!onGround)return false;
        recoveryMicroRetry=age+10;
        var body=getEntityBoundingBox().contract(.001,0,.001);
        for(int i=0;i<16;i++){
            int k=Math.floorMod(recoveryMicroCursor+i,16);
            double a=k*Math.PI/8,dx=Math.cos(a)*.55,dz=Math.sin(a)*.55;
            if(!SurvivorTerrain.routeWalk(this,dx,dz))continue;
            BlockPos p=new BlockPos(posX+dx,posY,posZ+dz);
            if(recoveryRejected.getOrDefault(p,0)>age&&!p.equals(getPosition()))continue;
            recoveryMicroCursor=k+3;
            recoveryMicroX=posX+dx;recoveryMicroZ=posZ+dz;
            recoveryMicroUntil=age+14;recoveryMicroActive=true;
            lookAt(recoveryMicroX,posY+getEyeHeight(),recoveryMicroZ);
            moveForward=.38f;moveStrafing=0;setSneaking(false);setSprinting(false);
            navigation="recovery: fractional collision escape";return true;
        }
        recoveryMicroCursor+=3;return false;
    }
    private BlockPos ladderRecoveryOrigin;
    private boolean recoveryBreakable(net.minecraft.block.state.IBlockState state,BlockPos p){
        var b=state.getBlock();var id=b.getRegistryName();
        if(id==null||state.getMaterial().isLiquid()||b.hasTileEntity(state)||state.getBlockHardness(world,p)<0)return false;
        String s=id.toString();
        return s.equals("minecraft:concrete")||s.equals("minecraft:stained_hardened_clay")||s.equals("srparasites:parasitestain")||s.equals("srparasites:cooked_flesh")||s.equals("srparasites:hair_follicle_block");
    }
    private boolean recoveryLadder(){
        BlockPos here=getPosition();
        if(age<ladderRecoveryRetry)return false;
        if(ladderRecoveryOrigin==null||ladderRecoveryOrigin.distanceSq(here)>=1){ladderRecoveryOrigin=here;ladderRecoveryUntil=age+60;}
        else if(age>=ladderRecoveryUntil){ladderRecoveryOrigin=null;ladderRecoveryRetry=age+100;return false;}
        for(BlockPos p:new BlockPos[]{here,here.up(),here.up(2)}){
            if(!world.isBlockLoaded(p)||!world.isBlockLoaded(p.up()))continue;
            var state=world.getBlockState(p);
            if(!(state.getBlock() instanceof net.minecraft.block.BlockLadder))continue;
            if(p.equals(here)&&world.getBlockState(p.up()).getBlock()!=net.minecraft.init.Blocks.LADDER)continue;
            if(p.getY()>here.getY()+1&&!isOnLadder())continue;
            EnumFacing face=state.getValue(net.minecraft.block.BlockLadder.FACING);
            moveForward=0;moveStrafing=0;setSneaking(false);setSprinting(false);
            double x=p.getX()+.5,z=p.getZ()+.5;
            if(Math.hypot(posX-x,posZ-z)>.28&&!isOnLadder()){
                lookAt(x,posY+getEyeHeight(),z);moveForward=.45f;
            }else{
                lookAt(posX-face.getXOffset(),posY+getEyeHeight(),posZ-face.getZOffset());
                moveForward=.65f;
            }
            if(onGround&&p.getY()>here.getY())jump();
            navigation="recovery: climb existing ladder";return true;
        }
        return false;
    }
    private boolean recoveryStand(BlockPos p){
        if(!world.isBlockLoaded(p)||!world.isBlockLoaded(p.up())||!world.isBlockLoaded(p.down())||!world.getWorldBorder().contains(p))return false;
        if(SurvivorTerrain.hazardous(world,p)||SurvivorTerrain.hazardous(world,p.up())||SurvivorTerrain.hazardous(world,p.down()))return false;
        var body=getEntityBoundingBox().offset(p.getX()+.5-posX,p.getY()-posY+.015,p.getZ()+.5-posZ).contract(.01,0,.01);
        if(!world.getCollisionBoxes(this,body).isEmpty())return false;
        return !world.getCollisionBoxes(null,body.offset(0,-.12,0)).isEmpty();
    }
    private boolean physicalWading;
    private BlockPos chooseRecoveryWading(BlockPos here){
        if(!isInWater()||!onGround||getAir()<280||Math.abs(posY-here.getY())>.06||!shallowWaterCell(here))return null;
        var motion=SurvivorPhysicsSnapshot.liveSpace(world,navigationPhysicsProfile());
        var from=new SurvivorContinuousPhysics.Pose(posX,posY,posZ);
        BlockPos best=null;double score=Double.NEGATIVE_INFINITY;
        for(var direction:EnumFacing.HORIZONTALS){
            BlockPos q=here.offset(direction);
            if(recoveryRejected.getOrDefault(q,0)>age||!world.getWorldBorder().contains(q)||!shallowWaterCell(q))continue;
            var to=new SurvivorContinuousPhysics.Pose(q.getX()+.5,q.getY(),q.getZ()+.5);
            if(!SurvivorContinuousPhysics.swept(motion,from,to))continue;
            double rank=q.distanceSq(recoveryAnchor==null?here:recoveryAnchor)+work.recoveryBias(q);
            if(rank>score){best=q;score=rank;}
        }
        return best;
    }
    private BlockPos counterflowCell;
    private double counterflowX,counterflowZ;
    private int counterflowUntil,counterflowRetry;
    private boolean shallowCornerCentering(BlockPos here){
        // The entity's wet/ground flags lag its first contact by one tick.
        // Permit pre-contact only at a nearly motionless supported water surface.
        if(getAir()<280||Math.abs(posY-here.getY())>.06||!shallowWaterCell(here)
            ||(!(isInWater()&&onGround)&&(Math.abs(motionY)>.025
                ||world.getCollisionBoxes(null,getEntityBoundingBox().grow(-.02,0,-.02).offset(0,-.04,0)).isEmpty()))){
            counterflowCell=null;
            return false;
        }
        var ground=SurvivorPhysicsSnapshot.liveSpace(world,navigationPhysicsProfile());
        var from=new SurvivorContinuousPhysics.Pose(posX,posY,posZ);
        if(counterflowCell==null){
            if(age<counterflowRetry||Math.hypot(motionX,motionZ)>.035)return false;
            var flow=SurvivorTickPhysics.waterFlow(ground,here.getX(),here.getY(),here.getZ());
            double x=posX-here.getX()-.5,z=posZ-here.getZ()-.5;
            if(Math.abs(x)<.17||Math.abs(z)<.17||x*flow.x()<.075||z*flow.z()<.075)return false;
            BlockPos wallX=here.add((int)Math.signum(x),0,0),wallZ=here.add(0,0,(int)Math.signum(z));
            if(!world.isBlockLoaded(wallX)||!world.isBlockLoaded(wallZ)||
                !world.getBlockState(wallX).isFullCube()||!world.getBlockState(wallZ).isFullCube())return false;
            double dx=-Math.signum(x)*Math.sqrt(.5),dz=-Math.signum(z)*Math.sqrt(.5);
            var center=new SurvivorContinuousPhysics.Pose(posX+dx*.17,posY,posZ+dz*.17);
            if(!SurvivorContinuousPhysics.swept(ground,from,center))return false;
            counterflowCell=here;
            counterflowX=dx;counterflowZ=dz;
            counterflowUntil=age+10;counterflowRetry=age+120;
        }
        if(!here.equals(counterflowCell)||age>=counterflowUntil){
            counterflowCell=null;
            return false;
        }
        var next=new SurvivorContinuousPhysics.Pose(posX+counterflowX*.055,posY,posZ+counterflowZ*.055);
        if(!SurvivorContinuousPhysics.swept(ground,from,next)){
            counterflowCell=null;
            return false;
        }
        double yaw=Math.toRadians(rotationYaw);
        moveForward=(float)(-Math.sin(yaw)*counterflowX+Math.cos(yaw)*counterflowZ);
        moveStrafing=(float)(Math.cos(yaw)*counterflowX+Math.sin(yaw)*counterflowZ);
        setSprinting(false);setSneaking(false);
        navigation="recovery: shallow corner centering";
        return true;
    }
    private boolean physicalRecovery(boolean allowDig){
        if(recoveryLadder())return true;
        if(allowDig&&shallowCornerCentering(getPosition()))return true;
        BlockPos here=getPosition();
        if(physicalGoal!=null&&(getDistanceSqToCenter(physicalGoal)<(physicalWading?.35:.55)||age>=physicalUntil)){
            recoveryRejected.put(physicalGoal,age+(here.equals(physicalGoal)?120:600));
            physicalGoal=null;
        }
        if(physicalGoal==null){
            physicalWading=false;
            if(allowDig){
                physicalGoal=chooseRecoveryWading(here);
                if(physicalGoal!=null){physicalWading=true;physicalUntil=age+65;}
            }
        }
        if(physicalWading&&physicalGoal!=null){
            if(allowDig&&isInWater()&&onGround&&getAir()>=280&&Math.abs(posY-physicalGoal.getY())<.06
                &&shallowWaterCell(here)&&shallowWaterCell(physicalGoal)){
                moveForward=0;moveStrafing=0;setSprinting(false);setSneaking(false);
                if(swimRoute(physicalGoal))return true;
            }
            physicalWading=false;physicalGoal=null;
        }
        if(physicalGoal==null){
            physicalWading=false;
            double best=-Double.MAX_VALUE;
            for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1}})for(int dy:new int[]{0,1,-1,-2,-3}){
                BlockPos q=here.add(d[0],dy,d[1]);
                if(dy<-1){
                    boolean clear=true;for(int y=dy+1;y<=1;y++){BlockPos air=here.add(d[0],y,d[1]);if(!world.isBlockLoaded(air)||SurvivorTerrain.hazardous(world,air)||!CellClassifier.isPassable(world,air)){clear=false;break;}}
                    if(!clear)continue;
                }
                if(recoveryRejected.getOrDefault(q,0)>age||!recoveryStand(q))continue;
                if(dy>0&&(!world.isBlockLoaded(here.up(2))||!CellClassifier.isPassable(world,here.up(2))))continue;
                double score=q.distanceSq(recoveryAnchor==null?here:recoveryAnchor)-Math.abs(dy)*.4+(SurvivorTerrain.safeExits(world,q)>0?3:0)+work.recoveryBias(q);
                if(score>best){best=score;physicalGoal=q;}
            }
            physicalUntil=age+60;
        }
        if(physicalGoal!=null){
            moveForward=0;moveStrafing=0;setSprinting(false);setSneaking(false);
            double dx=physicalGoal.getX()+.5-posX,dz=physicalGoal.getZ()+.5-posZ;
            lookAt(physicalGoal.getX()+.5,posY+getEyeHeight(),physicalGoal.getZ()+.5);
            float yaw=(float)Math.toDegrees(Math.atan2(dz,dx))-90;
            if(Math.abs(MathHelper.wrapDegrees(yaw-rotationYaw))<12){
                moveForward=.45f;if(onGround&&physicalGoal.getY()>here.getY())jump();
            }
            navigation="recovery: live collision detour";return true;
        }
        if(recoveryMicroStep())return true;
        // Only clear a legal, harvestable obstruction with a safe landing; never teleport or destroy claims.
        if(!allowDig||!onGround||age<lastPhysicalProgress+160)return false;
        // Continue a legal escape excavation until it completes; do not reset every route request.
        if(routeDig!=null&&routeMine(routeDig,false,true))return true;
        for(EnumFacing f:EnumFacing.HORIZONTALS){
            BlockPos q=here.offset(f);
            if(!world.isBlockLoaded(q)||!world.isBlockLoaded(q.up())||!world.isBlockLoaded(q.down())||SurvivorTerrain.hazardous(world,q.down())||!CellClassifier.isSolidSupport(world,q.down()))continue;
            for(BlockPos p:new BlockPos[]{q,q.up()}){
                if(CellClassifier.isPassable(world,p))continue;
                var state=world.getBlockState(p);
                if((SurvivorTerrain.routeBreakable(state)||recoveryBreakable(state,p))&&routeMine(p,false,true)){navigation="recovery: clear legal obstruction";return true;}
                break;
            }
        }
        return false;
    }
    private void updateNavigationRecovery(boolean calm){
        BlockPos here=getPosition();
        if(progressAnchor==null||progressAnchor.distanceSq(here)>=4){
            progressAnchor=here.toImmutable();lastPhysicalProgress=age;
            if(!recoveringNavigation)navigationFailures=Math.max(0,navigationFailures-1);
        }
        if(!calm)return;
        if(!recoveringNavigation&&navigationFailures>=3&&(age-lastPhysicalProgress>=100||navigationFailures>=5)){
            recoveringNavigation=true;recoveryAnchor=here.toImmutable();recoveryTarget=null;recoveryScan=age;
            recoveryDeadline=age+1200;buildRetry=age+1200;
            if(buildGoal!=null){skippedBlocks++;buildGoal=null;buildApproach=null;}
            physicalGoal=null;recoveryMicroActive=false;journey.deferForRecovery(600);work.prepareRecovery();invalidateRoute();
            SurvivorTrace.event(this,"navigation_recovery_start","failures="+navigationFailures+" origin="+here);
        }
        if(recoveringNavigation&&(here.distanceSq(recoveryAnchor)>=25||recoveryTarget!=null&&here.distanceSq(recoveryAnchor)>=4&&atNavigationGoal(recoveryTarget))){
            recoveringNavigation=false;navigationFailures=0;recoveryTarget=null;physicalGoal=null;recoveryMicroActive=false;work.afterPhysicalRecovery();journey.resumeAfterRecovery();invalidateRoute();
            SurvivorTrace.event(this,"navigation_recovery_complete","reached="+here);
        }else if(recoveringNavigation&&age>=recoveryDeadline){
            if(recoveryTarget!=null)recoveryRejected.put(recoveryTarget.toImmutable(),age+2400);
            recoveryTarget=null;recoveryScan=age+40;recoveryDeadline=age+1200;invalidateRoute();
            SurvivorTrace.event(this,"navigation_recovery_retry","origin="+here+" spawnProtected="+getServer().isBlockProtected((WorldServer)world,here,this));
        }
    }
    private BlockPos recoveryNavigationGoal(){
        if(recoveryTarget!=null)return recoveryTarget;
        if(age<recoveryScan)return null;
        recoveryScan=age+20;recoveryRejected.entrySet().removeIf(e->e.getValue()<=age);
        while(recoveryRejected.size()>64)recoveryRejected.remove(recoveryRejected.keySet().iterator().next());
        BlockPos here=getPosition(),best=null;double score=Double.POSITIVE_INFINITY;
        var space=SurvivorPhysicsSnapshot.liveSpace(world);
        var from=new SurvivorContinuousPhysics.Pose(posX,posY,posZ);
        long stop=System.nanoTime()+2_000_000L;
        scan: for(int r:new int[]{4,6,2,1,8})for(int a=0;a<8;a++){
            int dx=(int)Math.round(Math.cos(a*Math.PI/4)*r),dz=(int)Math.round(Math.sin(a*Math.PI/4)*r);
            for(int dy:new int[]{0,1,-1,2,-2,4,-4}){
                if(System.nanoTime()>=stop&&best!=null)break scan;
                BlockPos q=here.add(dx,dy,dz);
                if(routeFailures.get(PackedPos.pack(q.getX(),q.getY(),q.getZ()))>=160||recoveryRejected.containsKey(q)||!world.isBlockLoaded(q)||!world.getWorldBorder().contains(q)||SurvivorTerrain.hazardous(world,q)||SurvivorTerrain.hazardous(world,q.up())||SurvivorTerrain.hazardous(world,q.down())||world.getBlockState(q).getMaterial()==net.minecraft.block.material.Material.WATER)continue;
                var pose=SurvivorContinuousPhysics.stance(space,q.getX(),q.getY(),q.getZ());
                if(pose==null)continue;
                boolean direct=SurvivorContinuousPhysics.walk(space,from,pose)||r<=2&&dy>=0&&dy<=1&&SurvivorTickPhysics.reaches(space,from,pose,true,false,false);
                double value=(direct?0:25)+Math.abs(dy)*3+Math.abs(r-4)+Math.min(20,routeFailures.get(PackedPos.pack(q.getX(),q.getY(),q.getZ()))*.15)+SurvivorMemory.get((WorldServer)world).areaPenalty(getUniqueID(),world.provider.getDimension(),q,world.getTotalWorldTime())*.3+SurvivorCityTerrain.preference(world,q)-work.recoveryBias(q);
                if(value<score){score=value;best=q.toImmutable();}
            }
        }
        recoveryTarget=best;
        if(best!=null)SurvivorTrace.event(this,"navigation_recovery_goal","destination="+best+" origin="+here);
        return best;
    }
    private long checkedJump=Long.MIN_VALUE;
    private int checkedJumpStep=-1;
    private boolean validateLiveJump(long packed,double x,double y,double z,boolean sprint){
        if(!onGround)return true;
        if(checkedJump==packed&&checkedJumpStep==step)return true;
        var ground=SurvivorPhysicsSnapshot.liveSpace(world,navigationPhysicsProfile());
        var initial=new SurvivorTickPhysics.State(new SurvivorContinuousPhysics.Pose(posX,posY,posZ),motionX,motionY,motionZ,onGround,false);
        boolean valid=SurvivorTickPhysics.reachesFrom(ground,initial,new SurvivorContinuousPhysics.Pose(x,y,z),true,sprint,false,true);
        if(valid){checkedJump=packed;checkedJumpStep=step;}
        return valid;
    }
    private SurvivorContinuousPhysics.Pose cornerPocket;
    private PathResult cornerPath;
    private int cornerStep,cornerDeadline,cornerProgressAt,nextCornerScan;
    private double cornerBest;
    private boolean mayRejoinCorner(){
        return !vagrantMode&&!recoveringNavigation&&physicalGoal==null&&!stressed
            &&target==null&&age>=alertUntil&&age>=srpRetreatUntil&&age>=withdrawalHoldUntil
            &&hurtTime==0&&onGround&&!isInWater()&&!isOnLadder()&&!dangerousHere();
    }
    private boolean startCornerRejoin(double x,double y,double z){
        if(age<nextCornerScan||!mayRejoinCorner()||Math.abs(posY-y)>.025)return false;
        nextCornerScan=age+80;
        var from=new SurvivorContinuousPhysics.Pose(posX,y,posZ);
        var goal=new SurvivorContinuousPhysics.Pose(x,y,z);
        var pocket=SurvivorTerrain.findFlatCornerPocket(world,from,goal);
        if(pocket==null)return false;
        cornerPocket=pocket;cornerPath=path;cornerStep=step;cornerDeadline=age+32;cornerProgressAt=age;
        cornerBest=Math.hypot(pocket.x()-posX,pocket.z()-posZ);
        SurvivorTrace.event(this,"corner_rejoin","starting bounded lateral walk");
        return true;
    }
    private void clearCornerRejoin(){cornerPocket=null;cornerPath=null;}
    private boolean continueCornerRejoin(long packed,double x,double y,double z){
        if(cornerPocket==null)return false;
        if(cornerPath!=path||cornerStep!=step||path.getAction(step)!=PathNodeAction.WALK||!mayRejoinCorner()){
            clearCornerRejoin();return false;
        }
        double dx=cornerPocket.x()-posX,dz=cornerPocket.z()-posZ,d=Math.hypot(dx,dz);
        var from=new SurvivorContinuousPhysics.Pose(posX,posY,posZ);
        if(Math.abs(y-posY)>.025||age>=cornerDeadline||age-cornerProgressAt>=13){
            clearCornerRejoin();rejectRouteStep(packed,"lateral rejoin expired");return true;
        }
        if(d<=.085){
            var goal=new SurvivorContinuousPhysics.Pose(x,y,z);
            boolean valid=SurvivorTerrain.flatCornerSegment(world,SurvivorPhysicsSnapshot.liveSpace(world),from,goal);
            clearCornerRejoin();
            if(valid){SurvivorTrace.event(this,"corner_rejoin","actual side pocket reached");return false;}
            rejectRouteStep(packed,"lateral rejoin exit changed");return true;
        }
        if(d<cornerBest-.045){cornerBest=d;cornerProgressAt=age;}
        setSprinting(false);moveForward=moveStrafing=0;
        lookAt(cornerPocket.x(),posY+getEyeHeight(),cornerPocket.z());
        float yaw=(float)Math.toDegrees(Math.atan2(dz,dx))-90F;
        if(Math.abs(MathHelper.wrapDegrees(yaw-rotationYaw))>=7)return true;
        double stride=Math.min(d,.19),a=Math.toRadians(rotationYaw);
        double sx=-Math.sin(a)*stride,sz=Math.cos(a)*stride;
        var projected=new SurvivorContinuousPhysics.Pose(posX+sx,posY,posZ+sz);
        if(!SurvivorTerrain.flatCornerSegment(world,SurvivorPhysicsSnapshot.liveSpace(world),from,projected)
           ||!SurvivorTerrain.routeWalk(this,sx,sz)){
            clearCornerRejoin();rejectRouteStep(packed,"lateral rejoin footing changed");return true;
        }
        moveForward=d<.28?.21f:.42f;
        return true;
    }
    private void followPath() {
        while(step<path.length()){
            long packed=path.getStep(step);
            BlockPos p=new BlockPos(PackedPos.unpackX(packed),PackedPos.unpackY(packed),PackedPos.unpackZ(packed));
            if(vagrantMode&&vagrantTarget==null&&wouldReenterCorner(p)){
                invalidateRoute();vagrantWander=null;vagrantNavGoal=null;nextVagrantWander=age+5;
                return;
            }
            double feet=path.getFeetY(step);if(!Double.isFinite(feet))feet=p.getY();
            double dx=p.getX()+.5-posX,dz=p.getZ()+.5-posZ,dy=feet-posY;
            double distance=Math.hypot(dx,dz);
            byte action=path.getAction(step);
            if(continueCornerRejoin(packed,p.getX()+.5,feet,p.getZ()+.5))return;
            if(movementWatch.routeStalled(packed,Math.hypot(distance,dy),age,routeDig!=null)){
                rejectRouteStep(packed,"route step made no progress");return;
            }
            if(action==SurvivorPhysicsGraph.OPEN_PASSAGE){if(openRouteDoor(p)||openRouteDoor(p.up())||openRouteDoor(getPosition())||openRouteDoor(getPosition().up()))return;action=PathNodeAction.WALK;}
            if(action==PathNodeAction.PILLAR_UP){
                if(CellClassifier.isSolidSupport(world,p.down())){if(distance<.35&&Math.abs(dy)<.55){step++;continue;} if(onGround&&dy>.1&&dy<1.6&&distance<.7){jump();return;} if(distance>.35&&distance<1.6&&Math.abs(dy)<.55){lookAt(p.getX()+.5,posY+getEyeHeight(),p.getZ()+.5);moveForward=.4f;return;} if(!onGround&&Math.abs(dy)<1.6&&distance<.7)return;rejectRouteStep(packed,"pillar landing failed");return;}
                if(!routePillar(p)){rejectRouteStep(packed,"pillar placement failed");}return;
            }
            if(distance<(action==PathNodeAction.WALK?.22:.30)&&Math.abs(dy)<.30&&(action!=PathNodeAction.BRIDGE||CellClassifier.isSolidSupport(world,p.down()))&&(action!=PathNodeAction.JUMP&&action!=PathNodeAction.FALL&&action!=PathNodeAction.SPRINT_JUMP||onGround)){step++;continue;}
            if(action==PathNodeAction.DIG_DESCEND){
                if(distance>2.3||Math.abs(dy)>1.6||dangerousHere()||!world.isBlockLoaded(p.down())||!CellClassifier.isSolidSupport(world,p.down())||SurvivorTerrain.hazardous(world,p.down())){rejectRouteStep(packed,"terrain changed or step blocked");return;}
                for(BlockPos q:new BlockPos[]{p.up(),p.up(2),p}){
                    if(SurvivorTerrain.hazardous(world,q)||world.getBlockState(q).getMaterial()==net.minecraft.block.material.Material.WATER){rejectRouteStep(packed,"terrain changed or step blocked");return;}
                    if(!CellClassifier.isPassable(world,q)){
                        if(!routeMine(q)){rejectRouteStep(packed,"terrain changed or step blocked");}return;
                    }
                }
                resetRouteDig();action=PathNodeAction.FALL;
            }
            if(action==PathNodeAction.SWIM){if(!swimRoute(p)){rejectRouteStep(packed,"swim step failed");}return;}
            if(action==PathNodeAction.CLIMB){if(openRouteDoor(p)||openRouteDoor(p.up())||dy<-.3&&openRouteDoor(getPosition().down()))return;if(!climbRoute(p)){rejectRouteStep(packed,"ladder climb failed");}return;}
            if(action==PathNodeAction.BREAK_THROUGH||action==PathNodeAction.BRIDGE){
                if(!world.isBlockLoaded(p)||dangerousHere()||distance>2.5||Math.abs(dy)>.7){rejectRouteStep(packed,"terrain changed or step blocked");return;}
                if(action==PathNodeAction.BREAK_THROUGH){
                    if(!CellClassifier.isPassable(world,p)||!CellClassifier.isPassable(world,p.up())){
                        BlockPos obstruction=!CellClassifier.isPassable(world,p)?p:p.up();
                        if(routeMine(obstruction,true))return;
                        rejectRouteStep(packed,"cannot mine route obstruction");return;
                    }
                    resetRouteDig();action=PathNodeAction.WALK;
                }else{
                    if(!CellClassifier.isSolidSupport(world,p.down())){
                        if(routeBridge(p.down()))return;
                        rejectRouteStep(packed,"bridge placement failed");return;
                    }
                    action=PathNodeAction.WALK;
                }
            }
            if(!world.isBlockLoaded(p)||(action!=PathNodeAction.WALK&&action!=PathNodeAction.JUMP&&action!=PathNodeAction.FALL&&action!=PathNodeAction.SPRINT_JUMP)||SurvivorTerrain.hazardous(world,p)||SurvivorTerrain.hazardous(world,p.up())||SurvivorTerrain.hazardous(world,p.down())){
                rejectRouteStep(packed,"hazard unloaded or unsupported action");return;
            }
            float desired=(float)Math.toDegrees(Math.atan2(dz,dx))-90;
            lookAt(p.getX()+.5,posY+getEyeHeight(),p.getZ()+.5);
            if(Math.abs(MathHelper.wrapDegrees(desired-rotationYaw))>7)return;
            if(action==PathNodeAction.SPRINT_JUMP){if(!standable(p)||distance>4.7||getFoodStats().getFoodLevel()<=8||!validateLiveJump(packed,p.getX()+.5,feet,p.getZ()+.5,true)){rejectRouteStep(packed,"gap landing changed");return;}setSprinting(true);double momentum=distance<.001?0:(motionX*dx+motionZ*dz)/distance;moveForward=(float)SurvivorTickPhysics.steerPower(distance,momentum);if(onGround&&distance>.45)jump();return;}
            double probe=Math.min(.75,distance),ux=distance<.01?0:dx/distance,uz=distance<.01?0:dz/distance;
            BlockPos near=new BlockPos(posX+ux*probe,posY,posZ+uz*probe);
            if(action==PathNodeAction.WALK&&distance<1.5&&(world.getBlockState(p).getBlock()==net.minecraft.init.Blocks.LADDER||world.isBlockLoaded(getPosition())&&world.getBlockState(getPosition()).getBlock()==net.minecraft.init.Blocks.LADDER&&standable(p))){moveForward=.5f;return;}
            // A dry waypoint can be reached from a partially flooded stair or shore.
            // Swimming steering handles the water-to-land transition without classifying
            // the already occupied water cell as a new unsafe walking step.
            if(action==PathNodeAction.WALK&&isInWater()&&distance<1.7&&Math.abs(dy)<1.5&&standable(p)){
                if(swimRoute(p)){if(dy>.1||!onGround)handleJumpWater();return;}
            }
            if((action==PathNodeAction.WALK||action==PathNodeAction.JUMP)&&!onGround&&!isInWater()&&Math.abs(dy)<1.5){
                moveForward=distance>.35?.35f:0;return;
            }
            if(action==PathNodeAction.WALK||action==PathNodeAction.JUMP&&dy<=.6&&dy>=-.25){
                String failure=SurvivorTerrain.routeWalkFailure(this,ux*Math.min(.25,distance),uz*Math.min(.25,distance));
                if(failure!=null){
                    if(openRouteDoor(near)||openRouteDoor(near.up())||openRouteDoor(p)||openRouteDoor(p.up()))return;
                    if(action==PathNodeAction.JUMP&&onGround&&dy>.15&&standable(p)){jump();moveForward=.35f;return;}
                    // Try a safe short steering correction instead of blacklisting a valid
                    // waypoint when the live pose is slightly off the planned centreline.
                    for(double offset:new double[]{.35,-.35,.70,-.70,1.10,-1.10}){
                        double a=Math.atan2(uz,ux)+offset,ax=Math.cos(a),az=Math.sin(a);
                        if(ax*ux+az*uz<=0||!SurvivorTerrain.routeWalk(this,ax*.22,az*.22))continue;
                        lookAt(posX+ax,posY+getEyeHeight(),posZ+az);moveForward=.35f;return;
                    }
                    if(path.getAction(step)==PathNodeAction.WALK&&failure.startsWith("body collision")
                       &&startCornerRejoin(p.getX()+.5,feet,p.getZ()+.5))return;
                    rejectRouteStep(packed,"unsafe walking step: "+failure);return;
                }
            }
            if(action==PathNodeAction.FALL&&(dy< -2.35||!standable(p))||action==PathNodeAction.JUMP&&(!standable(p)||dy>1.6)){
                rejectRouteStep(packed,action==PathNodeAction.FALL?"unsafe fall landing":"unsafe jump landing");return;
            }
            if((action==PathNodeAction.JUMP||action==PathNodeAction.FALL)&&distance>2.2){rejectRouteStep(packed,"jump or fall out of reach");return;}
            double momentum=motionX*ux+motionZ*uz;
            moveForward=(float)SurvivorTickPhysics.steerPower(distance,momentum);
            // Tight OTG corridors need centered, low-momentum walking. Never skip a corner.
            if(action==PathNodeAction.WALK){
                boolean straight=step+1<path.length()&&path.getAction(step+1)==PathNodeAction.WALK;
                if(straight){long n=path.getStep(step+1);straight=Math.abs(path.getFeetY(step+1)-feet)<.05&&(PackedPos.unpackX(n)-p.getX())*ux+(PackedPos.unpackZ(n)-p.getZ())*uz>.95;}
                moveForward=Math.max(0,Math.min(moveForward,distance<.40?.45f:straight?1f:.75f));
            }
            if(onGround&&(action==PathNodeAction.JUMP&&dy>.58||dy>.65)){
                if(!validateLiveJump(packed,p.getX()+.5,feet,p.getZ()+.5,false)){rejectRouteStep(packed,"live jump simulation rejected");return;}jump();
            }
            return;
        }
        if(!path.isEmpty()&&!path.isComplete()&&plannedGoal!=null){rememberPartial();if(plannedGoal!=null)nextPlan=Math.min(nextPlan,age+1);}
    }

    private void lookAt(double x, double y, double z) {
        double dx = x - posX, dz = z - posZ, dy = y - posY - getEyeHeight();
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90F;
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
        rotationYaw = MathHelper.wrapDegrees(rotationYaw + MathHelper.clamp(MathHelper.wrapDegrees(yaw - rotationYaw), -25F, 25F));
        rotationPitch += MathHelper.clamp(MathHelper.wrapDegrees(pitch - rotationPitch), -20F, 20F);
        rotationYawHead = rotationYaw;
    }
}
