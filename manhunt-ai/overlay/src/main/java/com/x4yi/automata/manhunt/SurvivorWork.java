package com.x4yi.automata.manhunt;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemBlock;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.WorldServer;
import com.x4yi.automata.movement.CellClassifier;
/** Opt-in bounded local resource work. World mutations run exclusively on server thread. */
final class SurvivorWork {
    private record Claim(java.util.UUID owner,long expires) {}
    private static final java.util.Map<WorldServer,java.util.Map<BlockPos,Claim>> reservations=new java.util.WeakHashMap<>();
    private final SurvivorPlayer bot;
    private final BlockPos home;
    private final SurvivorProgression.Role role;
    private final SurvivorTechnology technology;
    private final SurvivorTaskChain taskChain=new SurvivorTaskChain();
    private final SurvivorNeuralPlanner neural=new SurvivorNeuralPlanner();
    private int nextNeural,neuralDeadline,neuralPhase=-999,neuralFailures,neuralAmmoStart;
    private boolean neuralFortifyIssued,checkedSavedPlan;
    private SurvivorNeuralPolicy.Goal neuralGoal=SurvivorNeuralPolicy.Goal.DEFAULT;
    private final java.util.EnumMap<SurvivorNeuralPolicy.Goal,Integer> neuralRetry=new java.util.EnumMap<>(SurvivorNeuralPolicy.Goal.class);
    private static final java.util.WeakHashMap<WorldServer,java.util.Map<java.util.UUID,NeuralClaim>> neuralClaims=new java.util.WeakHashMap<>();
    private record NeuralClaim(SurvivorNeuralPolicy.Goal goal,BlockPos home,long expiry){}
    private int nextTech,nextDefenseMaterials,nextEquipment,nextSeasonResource,nextCatalogue;
    private String missionKey="";
    private int nextMissionReport;
    private boolean missionFortifyIssued;
    private int missionFortifyBaseline;
    private final SurvivorTechnology catalogueCraft;
    private final SurvivorGatherTask gather;
    private final SurvivorTreeCare tree;
    private ItemStack collectGoal=ItemStack.EMPTY;
    private int catalogueSource;
    private String acquisition="idle";
    private enum Campaign { TOOLS, EQUIPMENT, EXPEDITION, SPECIMEN, ARENA, FINAL_BATTLE }
    private Campaign campaign;
    private ItemStack campaignGun=ItemStack.EMPTY;
    private int gunRotation,gunRetryAt;
    private int nextCampaignAction;
    private boolean industry;
    private int defenseDeficit;
    private net.minecraft.block.Block requestedOre;
    private boolean enabled,shelterQueued;
    private int age,nextPlan,scanCursor,deadline,lastWorkTick=-1;
    private void advanceWorkClock(){int tick=bot.ageTicks();if(tick!=lastWorkTick){lastWorkTick=tick;age++;}}
    private BlockPos target,destination,bench;
    private IBlockState miningState;
    private float progress;
    private int stage=-1;
    private BlockPos scanOrigin, expedition;
    private int expeditionDeadline, expeditionIndex, failedScans, nextExpedition;
    private String searchStatus="idle";
    private int woodSeen,woodDenied,woodUnreachable,nextCloseWood,closeCursor;
    private BlockPos failedRouteGoal;
    private int failedRouteCount,routeRecoveryFailures,recoveryRetry,journeyNeedSince;
    private String journeyNeedKey="";
    private BlockPos recoveryGoal;
    private SurvivorCityNavigator cityNavigator;
    private SurvivorCityNavigator city(){if(cityNavigator==null)cityNavigator=new SurvivorCityNavigator(bot);return cityNavigator;}
    private int recoveryDeadline;
    private int areaPenalty(BlockPos p){return memory().areaPenalty(bot.getUniqueID(),world().provider.getDimension(),p,world().getTotalWorldTime());}
    private void rememberArea(BlockPos p,boolean failed){if(p!=null)memory().visitRegion(bot.getUniqueID(),world().provider.getDimension(),p,world().getTotalWorldTime(),failed);}
    boolean relocating(){return recoveryGoal!=null;}
    boolean campaignEquipped(){return stock().stonePickaxe()&&bot.getTotalArmorValue()>=12&&bot.bestMelee()>=0;}
    boolean campaignInfrastructure(){return bot.arenaBeacon()||SurvivorKupolBase.active(bot);}
    boolean campaignReadyToTravel(){
        return campaignEquipped()&&has(Items.IRON_PICKAXE,Items.DIAMOND_PICKAXE)&&!hasAdminMissionExceptCampaign()
            &&(!net.minecraftforge.fml.common.Loader.isModLoaded("modularwarfare")||SurvivorWeapons.loadedGun(bot)>=0)
            &&(bot.bosses().hasEgg()||bot.bosses().specimen()||SurvivorEquipment.dragonReady(bot));
    }
    void saveCampaign(net.minecraft.nbt.NBTTagCompound n){
        if(campaign!=null)n.setString("ai2Campaign",campaign.name());
        n.setInteger("ai2GunRotation",gunRotation);
        if(!campaignGun.isEmpty())n.setTag("ai2Gun",campaignGun.writeToNBT(new net.minecraft.nbt.NBTTagCompound()));
    }
    void loadCampaign(net.minecraft.nbt.NBTTagCompound n){
        try{campaign=Campaign.valueOf(n.getString("ai2Campaign"));}catch(IllegalArgumentException ex){campaign=null;}
        gunRotation=Math.max(0,n.getInteger("ai2GunRotation"));
        if(n.hasKey("ai2Gun",10)){campaignGun=new ItemStack(n.getCompoundTag("ai2Gun"));gunRetryAt=age+1200;}
    }
    private boolean hasAdminMissionExceptCampaign(){var m=SurvivorMemory.missions(bot).mission(bot.getUniqueID());return !m.kind().isEmpty()&&!m.kind().equals("CAMPAIGN")&&!m.result().startsWith("выполнено");}
    private int unproductiveRecoveries, blockedAreaUntil, diagnosticStalls;
    private static final java.util.Set<String> REPLAN_DIAGNOSTICS=java.util.Set.of("WOOD","ROUTE","TOOL","HARVEST","STALL");
    void learnDiagnosis(String code){
        if(!enabled||!REPLAN_DIAGNOSTICS.contains(code)||bot.journey().expeditionActive()||bot.orders().active()||bot.schematic().active()||hasAdminMissionExceptCampaign())return;
        if(target!=null&&interacting()&&!code.equals("TOOL")&&!code.equals("HARVEST"))return;
        if(resourceSkill!=null&&resourceContext.equals(resourceContext()))resourceOutcome(-1,"diagnostic "+code);
        if(++diagnosticStalls>=3){blockedResourceArea=bot.getPosition().toImmutable();blockedAreaUntil=bot.ageTicks()+12000;diagnosticStalls=0;}
        if(target!=null)reject(target);if(destination!=null)reject(destination);
        clear();recoveryRetry=age;nextPlan=age;
        SurvivorTrace.event(bot,"learning_replan","diagnostic="+code+" campaign="+campaign);
    }
    private static final SurvivorLearning.Skill[] WOOD_SKILLS={SurvivorLearning.Skill.MIXED,SurvivorLearning.Skill.NATURAL_WOOD,SurvivorLearning.Skill.CITY_SALVAGE,SurvivorLearning.Skill.WIDE_SURVEY,SurvivorLearning.Skill.RELOCATE};
    private static final SurvivorLearning.Skill[] ORE_SKILLS={SurvivorLearning.Skill.MIXED,SurvivorLearning.Skill.WIDE_SURVEY,SurvivorLearning.Skill.RELOCATE};
    private SurvivorLearning.Skill resourceSkill;
    private String resourceContext="";
    private int resourceEpisodeEnd,resourceFailures,resourceSuccesses;
    private boolean resourceRelocated;
    private final java.util.EnumSet<SurvivorLearning.Skill> resourceFailedHere=java.util.EnumSet.noneOf(SurvivorLearning.Skill.class);
    private String resourceContext(){
        String terrain=SurvivorCityTerrain.active(world())?"CITY":"WILD";
        String type=task==SurvivorProgression.Task.WOOD||requestedOre==Blocks.LOG||requestedOre==Blocks.LOG2?"WOOD":"ORE";
        return type+"_"+terrain+"_"+(world().provider.getDimension()==-1?"NETHER":world().provider.getDimension()==1?"END":"OVERWORLD");
    }
    private SurvivorLearning.Skill[] resourceSkills(String context){return context.startsWith("WOOD")?WOOD_SKILLS:ORE_SKILLS;}
    private void resourceOutcome(double reward,String reason){
        if(resourceSkill==null)return;
        var learner=SurvivorLearning.shared();
        learner.observe(resourceContext,resourceSkill,reward);
        SurvivorTrace.event(bot,"learning_outcome","context="+resourceContext+" skill="+resourceSkill+" reward="+reward+" reason="+reason+" "+learner.summary(resourceContext,resourceSkills(resourceContext)));
        if(reward<0&&++resourceFailures>=2){SurvivorLearningTeacher.review(resourceContext,resourceSkills(resourceContext));resourceFailures=0;}
        if(reward>0){resourceFailures=0;resourceSuccesses++;resourceFailedHere.clear();}
        else {resourceSuccesses=0;resourceFailedHere.add(resourceSkill);}
        var prior=resourceSkill;
        var options=java.util.Arrays.stream(resourceSkills(resourceContext)).filter(s->!resourceFailedHere.contains(s)).toArray(SurvivorLearning.Skill[]::new);
        if(options.length==0){
            // All alternatives failed in this area. Change the environment instead of
            // continuously re-trying the same shortlist against an unchanged wall.
            blockedResourceArea=bot.getPosition().toImmutable();blockedAreaUntil=bot.ageTicks()+12000;
            resourceFailedHere.clear();options=resourceSkills(resourceContext);
            SurvivorTrace.event(bot,"learning_exhausted","context="+resourceContext+" all resource strategies failed; relocating");
        }
        // Exploit a productive tactic for several harvests; then explore alternatives.
        if(reward<0||resourceSuccesses%4==0)resourceSkill=learner.choose(resourceContext,prior,reward<0,options);
        resourceEpisodeEnd=age+600;resourceRelocated=false;
    }
    private void ensureResourceSkill(){
        String ctx=resourceContext();
        if(resourceSkill==null||!ctx.equals(resourceContext)){
            resourceContext=ctx;resourceFailedHere.clear();resourceSuccesses=0;resourceFailures=0;resourceSkill=SurvivorLearning.shared().choose(ctx,null,false,resourceSkills(ctx));resourceEpisodeEnd=age+600;resourceRelocated=false;
        }
    }
    private void resourceWatchdog(){
        if(resourceSkill==null||recoveryGoal==null&&!resourceContext.equals(resourceContext())||age<resourceEpisodeEnd)return;
        resourceOutcome(-1.5,"no verified resource progress");
        if(target!=null){reject(target);reject(destination);}
        if(recoveryGoal!=null){reject(recoveryGoal);recoveryGoal=null;}
        clear();scanOrigin=null;scanCursor=0;recoveryRetry=age;
    }
    private BlockPos blockedResourceArea;
    private double areaDistance(BlockPos p){
        if(blockedResourceArea==null)return 0;
        double dx=p.getX()-blockedResourceArea.getX(),dz=p.getZ()-blockedResourceArea.getZ();
        return dx*dx+dz*dz;
    }
    boolean leavingResourceArea(){return blockedResourceArea!=null&&bot.ageTicks()<blockedAreaUntil&&areaDistance(bot.getPosition())<32*32;}
    double recoveryBias(BlockPos p){return leavingResourceArea()?Math.sqrt(areaDistance(p))*3:0;}
    void afterPhysicalRecovery(){
        routeRecoveryFailures=0;recoveryRetry=age+40;finishNeural(false);
        if(++unproductiveRecoveries>=3&&!leavingResourceArea()){
            blockedResourceArea=bot.getPosition().toImmutable();blockedAreaUntil=bot.ageTicks()+12000;
            unproductiveRecoveries=0;clear();
            SurvivorTrace.event(bot,"resource_area_abandoned","origin="+blockedResourceArea+" reason=repeated recovery without harvest");
        }
    }
    private void productiveProgress(){unproductiveRecoveries=0;diagnosticStalls=0;blockedResourceArea=null;}
    void prepareRecovery(){
        // Blacklist the failed approach, not the entire resource type or campaign.
        if(target!=null&&!interacting()){if(resourceSkill!=null&&resourceContext.equals(resourceContext()))resourceOutcome(-1,"resource approach trapped");reject(target);reject(destination);}
        clear();
    }
    boolean recoveryHarvest(){
        advanceWorkClock();
        if(!enabled)return false;
        if(target!=null&&interacting()&&matches(target,task)&&SurvivorPermissions.allowed(bot,target,false))return true;
        if(age<nextCloseWood)return false;
        nextCloseWood=age+10;
        var s=stock();
        boolean needWood=!s.stonePickaxe()&&s.planks()<4&&s.logs()==0||!s.bench()&&s.planks()<4&&s.logs()==0;
        if(!needWood)return false;
        if(task!=SurvivorProgression.Task.WOOD||requestedOre!=null){clear();requestedOre=null;task=SurvivorProgression.Task.WOOD;}
        ensureResourceSkill();
        BlockPos here=bot.getPosition();
        // Search the immediate interaction radius first, before committing to a distant route.
        for(int i=0;i<64;i++){
            int[] o=SurvivorExplorationPolicy.scanOffset(Math.floorMod(closeCursor++,512));
            BlockPos p=here.add(o[0],o[1],o[2]);
            if(bot.getDistanceSqToCenter(p)<=16&&matches(p,task)&&visible(p)&&selectResource(p))return true;
        }
        return false;
    }
    private boolean relocate(){
        BlockPos here=bot.getPosition();BlockPos best=null;double score=Double.MAX_VALUE;
        BlockPos atlasWaypoint=city().next(age,stock().logs()==0&&stock().planks()<4);
        if(atlasWaypoint!=null&&!rejected(atlasWaypoint)&&(!leavingResourceArea()||areaDistance(atlasWaypoint)>areaDistance(here)+64)){clear();requestedOre=null;recoveryGoal=atlasWaypoint;destination=atlasWaypoint;recoveryDeadline=age+1200;searchStatus="city atlas relocation";return true;}
        boolean city=SurvivorCityTerrain.active(world());long limit=System.nanoTime()+2_000_000L;
        int visited=0;
        for(int i=0;i<24&&(i==0||System.nanoTime()<limit);i++){
            int index=Math.floorMod(expeditionIndex+i,24);visited++;
            int a=index%8,r=city?12+8*(index/8):4+2*(index/8);
            BlockPos column=here.add(Math.round(Math.cos(a*Math.PI/4)*r),0,Math.round(Math.sin(a*Math.PI/4)*r));
            for(int dy:city?new int[]{0,-1,1,-4,4,-8,8,-16,16,-24,24}:new int[]{0,1,-1,2,-2}){
                BlockPos pos=column.up(dy);
                if(!rejected(pos)&&standable(pos)&&SurvivorTerrain.safeExits(world(),pos)>=2){
                    double value=areaPenalty(pos)*2+Math.abs(dy)*1.5+here.distanceSq(pos)*.025+SurvivorCityTerrain.preference(world(),pos)-recoveryBias(pos)*3;
                    if(leavingResourceArea()&&areaDistance(pos)<areaDistance(here)+16)continue;
                    if(value<score){score=value;best=pos;}
                }
            }
        }
        expeditionIndex+=Math.max(1,visited);
        if(best!=null){clear();requestedOre=null;recoveryGoal=best;destination=best;recoveryDeadline=age+1200;
            searchStatus="recovery relocation "+best;SurvivorTrace.event(bot,"recovery_goal","destination="+best+" failedRoutes="+routeRecoveryFailures+" areaPenalty="+areaPenalty(best));return true;}
        recoveryRetry=age+100;return false;
    }
    void routeFailed(BlockPos p){
        if(p==null)return;
        if(cityNavigator!=null)cityNavigator.failed(p,age);
        if(p.equals(recoveryGoal)){resourceOutcome(-1,"relocation path failed");rememberArea(p,true);reject(p);recoveryGoal=null;clear();finishNeural(false);recoveryRetry=age+40;return;}
        if(p.equals(gather.destination())){routeRecoveryFailures=Math.min(20,routeRecoveryFailures+1);gather.routeFailed(p);if(routeRecoveryFailures>=3)recoveryRetry=age;return;}
        if(destination==null||!p.equals(destination))return;
        if(target!=null&&bot.getDistanceSqToCenter(target)<=16&&visible(target)){destination=bot.getPosition();return;}
        routeRecoveryFailures=Math.min(20,routeRecoveryFailures+1);
        if(routeRecoveryFailures>=3)recoveryRetry=age;
        if(!p.equals(failedRouteGoal)){failedRouteGoal=p;failedRouteCount=0;}
        if(++failedRouteCount<2)return;
        if(resourceContext.equals(resourceContext()))resourceOutcome(-1.0,"repeated resource route failure");
        rememberArea(p,true);
        reject(p);reject(target);reject(expedition);reject(salvage);clear();failedRouteGoal=null;failedRouteCount=0;searchStatus="route rejected";
    }
    private BlockPos salvage;
    private boolean naturalChest(BlockPos p){
        if(!world().isBlockLoaded(p)||rejected(p)||!(world().getTileEntity(p) instanceof net.minecraft.tileentity.TileEntityChest c)||c.isLocked())return false;
        return c.writeToNBT(new net.minecraft.nbt.NBTTagCompound()).hasKey("LootTable",8)&&SurvivorPermissions.interact(bot,p);
    }
    private boolean salvageChest(){
        if(salvage==null)return false;
        if(age>=deadline||!naturalChest(salvage)){reject(salvage);clear();return false;}
        if(bot.getDistanceSqToCenter(salvage)>16||!visible(salvage))return false;
        var c=(net.minecraft.tileentity.TileEntityChest)world().getTileEntity(salvage);
        if(c==null||!c.isUsableByPlayer(bot)){reject(salvage);clear();return false;}
        var trace=world().rayTraceBlocks(bot.getPositionEyes(1F),new Vec3d(salvage).add(.5,.5,.5),false,true,false);
        if(trace==null||!salvage.equals(trace.getBlockPos()))return false;
        var event=net.minecraftforge.common.ForgeHooks.onRightClickBlock(bot,net.minecraft.util.EnumHand.MAIN_HAND,salvage,trace.sideHit,trace.hitVec);
        if(event.isCanceled()||event.getUseBlock()==net.minecraftforge.fml.common.eventhandler.Event.Result.DENY){reject(salvage);clear();return false;}
        c.fillWithLoot(bot);
        int movedTotal=0;
        for(int i=0;i<c.getSizeInventory();i++){
            ItemStack source=c.getStackInSlot(i);if(source.isEmpty()||!bot.wantsLoot(source))continue;
            ItemStack offer=source.copy();int before=offer.getCount();bot.inventory.addItemStackToInventory(offer);int moved=before-offer.getCount();
            if(moved>0){c.decrStackSize(i,moved);movedTotal+=moved;}
        }
        if(movedTotal>0){c.markDirty();bot.inventory.markDirty();memory().count(bot.getUniqueID(),"loot");
            if(resourceSkill!=null&&resourceContext.equals(resourceContext()))resourceOutcome(1.0,"verified chest loot");
            productiveProgress();
        }
        reject(salvage);clear();return true;
    }
    private final java.util.LinkedHashMap<BlockPos,Integer> failedTargets=new java.util.LinkedHashMap<>();
    private static final int SCAN_SIZE=SurvivorExplorationPolicy.SCAN_SIZE+SurvivorExplorationPolicy.RESOURCE_SCAN_SIZE;
    private boolean inRange(BlockPos p){return p.distanceSq(bot.getPosition())<=128*128;}
    boolean wantsIngredient(ItemStack stack){
        if(stack.isEmpty())return false;
        for(ItemStack need:new ItemStack[]{technology.missingResource(),bot.seasonMissingResource(),bot.journey().supplyNeed(),collectGoal,bot.schematic().need(),bot.projectTurretNeed(),catalogueCraft.missingResource(),gather.wanted()})if(!need.isEmpty()&&need.getItem()==stack.getItem()&&(need.getMetadata()==32767||need.getMetadata()==stack.getMetadata()))return true;
        return false;
    }
    String searchStatus(){var mission=SurvivorMemory.missions(bot).mission(bot.getUniqueID());return searchStatus+" | learning="+resourceSkill+"/"+resourceContext+" | mission="+mission.kind()+":"+mission.result()+" | neural="+neural.status()+" | acquisition="+acquisition+" | tasks="+taskChain.status()+" | wood seen="+woodSeen+" denied="+woodDenied+" unreachable="+woodUnreachable+(target==null?"":" target="+target+" progress="+Math.round(progress*100)+"%");}
    private void reject(BlockPos p){if(p==null)return;failedTargets.put(p.toImmutable(),age+2400);while(failedTargets.size()>512)failedTargets.remove(failedTargets.keySet().iterator().next());}
    private boolean rejected(BlockPos p){return failedTargets.getOrDefault(p,0)>age;}
    private SurvivorProgression.Task task=SurvivorProgression.Task.IDLE;
    SurvivorWork(SurvivorPlayer bot,BlockPos home) {this.bot=bot;this.home=home;role=SurvivorProgression.role(bot.getUniqueID().hashCode());technology=new SurvivorTechnology(bot);catalogueCraft=new SurvivorTechnology(bot);gather=new SurvivorGatherTask(bot);tree=new SurvivorTreeCare(bot);}
    String spokenStatus(){
        if(recoveryGoal!=null)return "ищу нормальный проход";
        if(target!=null&&bot.getDistanceSqToCenter(target)>16)return "нашел ресурс, пытаюсь добраться";
        if(target!=null&&!visible(target))return "ресурс нашел, но пока не могу достать";
        if(task==SurvivorProgression.Task.IDLE&&!idleObjective.isEmpty())return "ищу "+idleObjective.getDisplayName().toLowerCase(java.util.Locale.ROOT);
        return SurvivorFastChat.work(task,enabled,target!=null,expedition!=null,salvage!=null,searchStatus);
    }
    SurvivorSelfDiagnosis.Sample diagnosticSample(long tick,SurvivorSelfDiagnosis.Counters c,int routes,int resets,int timeouts,String chain,boolean stressed){
        var s=stock();
        return new SurvivorSelfDiagnosis.Sample(tick,c,routes,resets,timeouts,woodSeen,woodDenied,woodUnreachable,s.logs(),s.planks(),s.stonePickaxe()&&s.bench()&&s.sword(),task.name(),chain,searchStatus,SurvivorNeuralPlanner.connectionStatus(),enabled,stressed);
    }
    String factualWood(){
        var s=stock();
        if(s.logs()+s.planks()>0)return "Древесина есть: брёвен "+s.logs()+", досок "+s.planks()+".";
        if(task==SurvivorProgression.Task.WOOD&&target!=null)return "Нашёл цель для добычи древесины, но в инвентаре её пока нет.";
        return "В инвентаре древесины пока нет. "+spokenStatus();
    }
    private String timedTask="";
    private int timedTaskSince;
    private void updateTaskClock(){String key=task.name()+":"+(requestedOre==null?"":requestedOre.getRegistryName());if(!key.equals(timedTask)){timedTask=key;timedTaskSince=bot.ageTicks();}}
    String elapsedReport(){updateTaskClock();int sec=Math.max(0,bot.ageTicks()-timedTaskSince)/20;return "текущую задачу выполняю "+(sec>=60?sec/60+" мин "+sec%60+" сек":sec+" сек")+" игрового времени. "+SurvivorFastChat.casual(spokenStatus());}
    String factualPlan(){
        var s=stock();
        if(!s.bench())return "Следующая цель — верстак; нужны доски.";
        if(!s.stonePickaxe())return "Следующая цель — каменная кирка.";
        if(!s.sword())return "Следующая цель — оружие ближнего боя.";
        var mission=SurvivorMemory.missions(bot).mission(bot.getUniqueID());
        if(!mission.kind().isEmpty())return "Поручение: "+mission.kind()+". "+mission.result();
        return "сейчас: "+SurvivorFastChat.casual(spokenStatus())+". дальше: "+SurvivorFastChat.casual(SurvivorFastChat.work(SurvivorProgression.choose(s,role),enabled,false,false,false,""));
    }
    String factualStock(){
        var s=stock();
        return "Брёвна "+s.logs()+", доски "+s.planks()+", камень "+s.stone()+", еда "+s.food()+". Верстак "+(s.bench()?"есть":"нет")+", каменная кирка "+(s.stonePickaxe()?"есть":"нет")+".";
    }
    String status(){return role.name()+"/"+(enabled?task.name():"DISABLED")+"/campaign="+(campaign==null?"ASSESS":campaign)+"/industry="+industry+(technology.active()?" goal="+technology.status():"");}
    boolean goal(net.minecraft.util.ResourceLocation id){return technology.setGoal(id);}
    boolean collect(net.minecraft.util.ResourceLocation id,int meta,int count){
        Item item=net.minecraftforge.fml.common.registry.ForgeRegistries.ITEMS.getValue(id);
        if(item==null||item==Items.AIR||count<1||count>64||meta<0||meta>32767)return false;
        collectGoal=new ItemStack(item,count,meta);catalogueSource=0;clear();requestedOre=null;return true;
    }
    void clearCollect(){collectGoal=ItemStack.EMPTY;gather.clear();clear();requestedOre=null;}
    ItemStack collectGoal(){return collectGoal.copy();}
    void restoreCollect(ItemStack stack){collectGoal=stack.copy();}
    private int exactCount(ItemStack need){int n=0;for(int i=0;i<36;i++){ItemStack s=bot.inventory.getStackInSlot(i);if(!s.isEmpty()&&s.getItem()==need.getItem()&&(need.getMetadata()==32767||s.getMetadata()==need.getMetadata()))n+=s.getCount();}return n;}
    void clearGoal(){technology.clear();}
    void industry(boolean value){industry=value;requestedOre=null;if(!value)clear();}
    SurvivorProgression.Role role(){return role;}
    boolean industryEnabled(){return industry;}
    boolean isEnabled(){return enabled;}
    String goalId(){return technology.goalId();}
    void enabled(boolean value){enabled=value;if(!value)clear();}
    BlockPos destination(){return enabled?(gather.destination()!=null?gather.destination():destination):null;}
    boolean huntTarget(net.minecraft.entity.EntityLivingBase e){return gather.targets(e);}
    private WorldServer world(){return (WorldServer)bot.world;}
    private SurvivorMemory memory(){return SurvivorMemory.get(world());}
    private int count(Item... items){
        int n=0;
        for(int i=0;i<36;i++){
            ItemStack stack=bot.inventory.getStackInSlot(i);
            for(Item item:items)if(!stack.isEmpty()&&stack.getItem()==item){n+=stack.getCount();break;}
        }
        return n;
    }
    private boolean has(Item... items){return count(items)>0;}
    private SurvivorProgression.Stock stock(){
        int food=0,blocks=0;
        for(int i=0;i<36;i++){
            ItemStack s=bot.inventory.getStackInSlot(i);
            if(s.isEmpty())continue;
            if(s.getItem() instanceof ItemFood)food+=s.getCount();
            if(s.getItem() instanceof ItemBlock b && b.getBlock()!=Blocks.CRAFTING_TABLE && b.getBlock().getDefaultState().isFullCube() && !b.getBlock().hasTileEntity(b.getBlock().getDefaultState()))blocks+=s.getCount();
        }
        boolean knownBench=bench!=null && !rejected(bench) && bench.distanceSq(bot.getPosition())<40*40 && world().isBlockLoaded(bench)&&world().getBlockState(bench).getBlock()==Blocks.CRAFTING_TABLE;
        return new SurvivorProgression.Stock(food,count(Item.getItemFromBlock(Blocks.LOG),Item.getItemFromBlock(Blocks.LOG2)),
            count(Item.getItemFromBlock(Blocks.PLANKS)),count(Items.STICK),count(Item.getItemFromBlock(Blocks.COBBLESTONE)),
            knownBench||has(Item.getItemFromBlock(Blocks.CRAFTING_TABLE)),
            has(Items.WOODEN_PICKAXE,Items.STONE_PICKAXE,Items.IRON_PICKAXE,Items.DIAMOND_PICKAXE,Items.GOLDEN_PICKAXE),
            has(Items.STONE_PICKAXE,Items.IRON_PICKAXE,Items.DIAMOND_PICKAXE),has(Items.WOODEN_AXE,Items.STONE_AXE,Items.IRON_AXE,Items.DIAMOND_AXE),
            has(Items.WOODEN_SWORD,Items.STONE_SWORD,Items.IRON_SWORD,Items.DIAMOND_SWORD),blocks,shelterQueued);
    }
    void interrupt(){if(stage>=0)resetMining();}
    void clear(){recoveryGoal=null;gather.clear();resetMining();release();target=null;destination=null;expedition=null;salvage=null;scanOrigin=null;scanCursor=0;task=SurvivorProgression.Task.IDLE;}
    private boolean reserve(BlockPos p){
        var map=reservations.computeIfAbsent(world(),w->new java.util.HashMap<>());
        long now=world().getTotalWorldTime();
        Claim old=map.get(p);
        if(old!=null&&old.expires()>now&&!old.owner().equals(bot.getUniqueID()))return false;
        if(map.size()>=128){map.entrySet().removeIf(e->e.getValue().expires()<=now);if(map.size()>=128&&!map.containsKey(p))return false;}
        map.put(p.toImmutable(),new Claim(bot.getUniqueID(),now+300));return true;
    }
    private void release(){
        if(target==null)return;
        var map=reservations.get(world());
        if(map!=null){Claim old=map.get(target);if(old!=null&&old.owner().equals(bot.getUniqueID()))map.remove(target);}
    }
    private void resetMining(){
        if(target!=null&&stage>=0)world().sendBlockBreakProgress(bot.getEntityId(),target,-1);
        progress=0;stage=-1;miningState=null;
    }
    private boolean standable(BlockPos p){
        return inRange(p)&&SurvivorTerrain.stand(world(),p);
    }
    // Choose all observed, reachable-in-principle mining stances. The pathfinder
    // decides which is actually connected, instead of assuming nearest is best.
    SurvivorGoals.Goal navigationGoal(BlockPos anchor){
        if(anchor==null||target==null||!anchor.equals(destination)||gather.destination()!=null)return null;
        if(!matches(target,task)||!SurvivorPermissions.allowed(bot,target,false))return null;
        java.util.ArrayList<SurvivorGoals.Goal> candidates=new java.util.ArrayList<>();
        for(EnumFacing face:EnumFacing.HORIZONTALS)for(int radius=1;radius<=2;radius++)for(int dy=-3;dy<=1;dy++){
            BlockPos q=target.offset(face,radius).up(dy);
            if(!standable(q)||rejected(q)||!world().getWorldBorder().contains(q))continue;
            Vec3d eye=new Vec3d(q).add(.5,bot.getEyeHeight(),.5),center=new Vec3d(target).add(.5,.5,.5);
            if(eye.squareDistanceTo(center)>16||q.distanceSq(target)>15)continue;
            var hit=world().rayTraceBlocks(eye,center,false,false,false);
            if(hit==null||!target.equals(hit.getBlockPos()))continue;
            candidates.add(new SurvivorGoals.Block(new SurvivorRouteSearch.Cell(q.getX(),q.getY(),q.getZ())));
        }
        if(candidates.isEmpty())return null;
        return new SurvivorGoals.Composite(candidates);
    }
    boolean adoptNavigationGoal(BlockPos anchor,BlockPos endpoint){
        if(target==null||anchor==null||!anchor.equals(destination)||endpoint==null||!standable(endpoint))return false;
        if(endpoint.distanceSq(target)>15)return false;
        var hit=world().rayTraceBlocks(new Vec3d(endpoint).add(.5,bot.getEyeHeight(),.5),new Vec3d(target).add(.5,.5,.5),false,false,false);
        if(hit==null||!target.equals(hit.getBlockPos()))return false;
        destination=endpoint;return true;
    }
    private BlockPos adjacent(BlockPos p){
        BlockPos best=null;double d=Double.MAX_VALUE;
        for(EnumFacing face:EnumFacing.HORIZONTALS)for(int radius=1;radius<=2;radius++)for(int dy=-3;dy<=1;dy++){
            BlockPos q=p.offset(face,radius).up(dy);
            if(rejected(q)||!standable(q))continue;
            var hit=world().rayTraceBlocks(new Vec3d(q).add(.5,bot.getEyeHeight(),.5),new Vec3d(p).add(.5,.5,.5),false,false,false);
            if(hit!=null&&p.equals(hit.getBlockPos())&&bot.getDistanceSqToCenter(q)<d){best=q;d=bot.getDistanceSqToCenter(q);}
        }
        return best;
    }
    private boolean visible(BlockPos p){
        var hit=world().rayTraceBlocks(bot.getPositionEyes(1F),new Vec3d(p).add(.5,.5,.5),false,false,false);
        return hit!=null&&p.equals(hit.getBlockPos());
    }
    private boolean matches(BlockPos p,SurvivorProgression.Task kind){
        if(!world().isBlockLoaded(p)||!inRange(p)||SurvivorPermissions.protectedBuild(bot,p)||p.equals(bot.getPosition().down()))return false;
        var block=world().getBlockState(p).getBlock();
        if(requestedOre!=null){
            if(block!=requestedOre)return false;
            var state=world().getBlockState(p);
            if(block==Blocks.TALLGRASS)return state.getValue(net.minecraft.block.BlockTallGrass.TYPE)==net.minecraft.block.BlockTallGrass.EnumType.GRASS;
            if(block==Blocks.REEDS)return world().isBlockLoaded(p.down())&&world().getBlockState(p.down()).getBlock()==Blocks.REEDS;
            if(block==Blocks.NETHER_WART)return state.getValue(net.minecraft.block.BlockNetherWart.AGE)==3;
            return requestedMeta<0||block.damageDropped(state)==requestedMeta;
        }
        return kind==SurvivorProgression.Task.WOOD?(block==Blocks.LOG||block==Blocks.LOG2||block==Blocks.PLANKS):
            kind==SurvivorProgression.Task.STONE?(block==Blocks.STONE||block==Blocks.COBBLESTONE):false;
    }
    private boolean selectResource(BlockPos p){
        if(!matches(p,task))return false;
        boolean immediatelyReachable=bot.getDistanceSqToCenter(p)<=16&&visible(p);
        if(!immediatelyReachable&&(rejected(p)||blockedResourceArea!=null&&bot.ageTicks()<blockedAreaUntil&&areaDistance(p)<24*24))return false;
        if(rejected(p))return false;
        boolean wood=task==SurvivorProgression.Task.WOOD&&requestedOre==null;
        if(wood)woodSeen++;
        if(!SurvivorPermissions.allowed(bot,p,false)){if(wood){woodDenied++;if(woodDenied%16==1)SurvivorTrace.event(bot,"resource_permission_denied","target="+p+" spawnProtected="+bot.getServer().isBlockProtected(world(),p,bot));}reject(p);return false;}
        if(!visible(p)&&p.distanceSq(bot.getPosition())>12*12)return false;
        if(!immediatelyReachable&&wood&&resourceSkill==SurvivorLearning.Skill.NATURAL_WOOD&&world().getBlockState(p).getBlock()==Blocks.PLANKS)return false;
        if(!immediatelyReachable&&wood&&resourceSkill==SurvivorLearning.Skill.CITY_SALVAGE&&world().getBlockState(p).getBlock()!=Blocks.PLANKS)return false;
        // Salvage city planks, not the immediate camp structure or a player claim.
        if(world().getBlockState(p).getBlock()==Blocks.PLANKS&&p.distanceSq(home)<64)return false;
        BlockPos stand=bot.getDistanceSqToCenter(p)<=16&&visible(p)?bot.getPosition():adjacent(p);
        if(stand==null||!stand.equals(bot.getPosition())&&rejected(stand)){if(wood)woodUnreachable++;return false;}
        if(!reserve(p))return false;
        target=p.toImmutable();destination=stand;deadline=age+600;expedition=null;failedScans=0;searchStatus="mining target "+task;
        SurvivorTrace.event(bot,"resource_target","task="+task+" block="+world().getBlockState(p).getBlock().getRegistryName()+" target="+p+" approach="+stand);
        if(requestedOre==null)memory().note(bot.getUniqueID(),task==SurvivorProgression.Task.WOOD?"wood":"stone",target,world().getTotalWorldTime());
        return true;
    }
    private boolean findResource(){
        ensureResourceSkill();
        if(target!=null)return true;
        if(resourceSkill==SurvivorLearning.Skill.RELOCATE&&!resourceRelocated){resourceRelocated=true;if(relocate())return true;}
        
        if(resourceSkill!=SurvivorLearning.Skill.CITY_SALVAGE&&(task==SurvivorProgression.Task.WOOD||requestedOre==Blocks.LOG||requestedOre==Blocks.LOG2)){
            for(int i=0;i<8;i++){BlockPos p=tree.nextLog();if(p==null)break;if(selectResource(p))return true;}
        }
        if(requestedOre!=veinBlock||requestedMeta!=veinMeta){vein.clear();veinBlock=requestedOre;veinMeta=requestedMeta;}
        for(int i=0;i<8&&!vein.isEmpty();i++){
            long key=vein.poll();BlockPos p=BlockPos.fromLong(key);
            if(selectResource(p))return true;
        }
        // Opportunistically harvest a visible, permitted block within reach even during an expedition.
        if((task==SurvivorProgression.Task.WOOD||task==SurvivorProgression.Task.STONE)&&age>=nextCloseWood){
            nextCloseWood=age+10;BlockPos here=bot.getPosition();long until=System.nanoTime()+450_000L;
            for(int i=0;i<96&&System.nanoTime()<until;i++){
                int[] o=SurvivorExplorationPolicy.scanOffset(Math.floorMod(closeCursor++,512));BlockPos p=here.add(o[0],o[1],o[2]);
                if(bot.getDistanceSqToCenter(p)<=16&&matches(p,task)&&visible(p)&&selectResource(p))return true;
            }
        }
        if(expedition!=null){
            if(bot.getDistanceSqToCenter(expedition)<9){if(cityNavigator!=null)cityNavigator.arrived(expedition,age);expedition=null;destination=null;scanOrigin=null;scanCursor=0;memory().count(bot.getUniqueID(),"explored");rememberArea(bot.getPosition(),false);}
            else if(age>=expeditionDeadline){if(cityNavigator!=null)cityNavigator.failed(expedition,age);rememberArea(expedition,true);reject(expedition);expedition=null;destination=null;scanOrigin=null;scanCursor=0;}
            else{destination=expedition;searchStatus="exploring "+task+" at "+expedition;return true;}
        }
        if(scanOrigin==null||scanOrigin.distanceSq(bot.getPosition())>=36){scanOrigin=bot.getPosition();scanCursor=0;}
        if(standable(scanOrigin))destination=scanOrigin;
        if(scanCursor==0&&requestedOre==null){
            BlockPos remembered=memory().recall(bot.getUniqueID(),task==SurvivorProgression.Task.WOOD?"wood":"stone",world().getTotalWorldTime(),12000);
            if(remembered!=null&&remembered.distanceSq(bot.getPosition())<40*40&&selectResource(remembered))return true;
        }
        searchStatus="survey "+task+" "+scanCursor+"/"+SCAN_SIZE;
        long stop=System.nanoTime()+500_000L;
        for(int i=0;i<192&&scanCursor<SCAN_SIZE&&System.nanoTime()<stop;i++){
            int k=scanCursor++;
            int[] offset=k<SurvivorExplorationPolicy.SCAN_SIZE?SurvivorExplorationPolicy.scanOffset(k):SurvivorExplorationPolicy.resourceOffset(k-SurvivorExplorationPolicy.SCAN_SIZE);
            BlockPos p=scanOrigin.add(offset[0],offset[1],offset[2]);
            if(selectResource(p))return true;
            if(world().isBlockLoaded(p)&&world().getBlockState(p).getBlock() instanceof net.minecraft.block.BlockChest&&visible(p)&&naturalChest(p)){
                BlockPos approach=adjacent(p);if(approach!=null){salvage=p.toImmutable();destination=approach;deadline=age+400;searchStatus="city loot";return true;}
            }
        }
        // Do not exhaust a huge stationary resource survey inside the protected spawn.
        // Once the nearby scan is exhausted, leave through a legal walking route.
        boolean protectedArea=bot.getServer().isBlockProtected(world(),bot.getPosition(),bot);
        if(scanCursor<SCAN_SIZE&&!(protectedArea&&scanCursor>=1024)&&!(SurvivorCityTerrain.active(world())&&scanCursor>=(resourceSkill==SurvivorLearning.Skill.WIDE_SURVEY?18000:6144)))return true;
        failedScans++;
        if(age<nextExpedition)return true;
        nextExpedition=age+100;
        BlockPos cityWaypoint=city().next(age,task==SurvivorProgression.Task.WOOD||requestedOre==Blocks.LOG||requestedOre==Blocks.LOG2);
        if(cityWaypoint!=null&&!rejected(cityWaypoint)){expedition=cityWaypoint;destination=cityWaypoint;expeditionDeadline=age+800;searchStatus="city atlas expedition "+task;return true;}
        // Bounded, staged waypoints within the existing 48-block path planner.
        BlockPos here=bot.getPosition();
        BlockPos bestWaypoint=null;double bestWaypointScore=Double.MAX_VALUE;
        for(int i=0;i<12;i++){
            int k=expeditionIndex++;
            int[] offset=SurvivorExplorationPolicy.waypoint(k);
            BlockPos column=here.add(offset[0],0,offset[1]);
            for(int dy:new int[]{0,1,-1,3,-3,5,-5,8,-8,12,-12,16,-16,24,-24}){
                BlockPos p=column.up(dy);
                if(rejected(p)||!standable(p)||SurvivorTerrain.safeExits(world(),p)==0)continue; // Moving is not a block placement.
                double score=areaPenalty(p)*2+Math.abs(dy)*1.5+here.distanceSq(p)*.015+SurvivorCityTerrain.preference(world(),p);
                if(protectedArea){if(bot.getServer().isBlockProtected(world(),p,bot))score+=100+Math.max(0,here.distanceSq(world().getSpawnPoint())-p.distanceSq(world().getSpawnPoint()));else score-=100;}
                if(score<bestWaypointScore){bestWaypointScore=score;bestWaypoint=p;}
            }
        }
        if(bestWaypoint!=null){expedition=bestWaypoint;destination=bestWaypoint;expeditionDeadline=age+800;searchStatus="expedition "+task;return true;}
        // No reachable loaded waypoint: retry from the current location, not one fixed home volume.
        scanOrigin=null;scanCursor=0;searchStatus="blocked "+task;return false;
    }
    private boolean craft(Item output,boolean table){
        if(SurvivorCrafting.craftOutput(bot,output,table)){
            routeRecoveryFailures=Math.max(0,routeRecoveryFailures-1);
            SurvivorTrace.event(bot,"craft","item="+output.getRegistryName()+" table="+table);memory().count(bot.getUniqueID(),"crafted");productiveProgress();return true;
        }
        return false;
    }
    private boolean ensureBench(){
        if(SurvivorCrafting.nearbyBench(bot)){destination=null;return true;}
        if(bench!=null && !rejected(bench) && bench.distanceSq(bot.getPosition())<40*40&&world().isBlockLoaded(bench)&&world().getBlockState(bench).getBlock()==Blocks.CRAFTING_TABLE){destination=adjacent(bench);if(destination!=null&&!rejected(destination))return false;bench=null;}
        BlockPos old=memory().recall(bot.getUniqueID(),"bench",world().getTotalWorldTime(),Long.MAX_VALUE);
        if(old!=null&&!rejected(old)&&old.distanceSq(bot.getPosition())<40*40&&world().isBlockLoaded(old)&&world().getBlockState(old).getBlock()==Blocks.CRAFTING_TABLE){destination=adjacent(old);if(destination!=null&&!rejected(destination)){bench=old;return false;}}
        if(!has(Item.getItemFromBlock(Blocks.CRAFTING_TABLE))){if(!craft(Item.getItemFromBlock(Blocks.CRAFTING_TABLE),false))acquire(new ItemStack(Item.getItemFromBlock(Blocks.PLANKS),4,32767));return false;}
        for(EnumFacing f:EnumFacing.HORIZONTALS){
            BlockPos p=bot.getPosition().offset(f,2);
            if(world().isBlockLoaded(p)&&world().isAirBlock(p)&&world().isBlockLoaded(p.down())&&CellClassifier.isSolidSupport(world(),p.down())&&SurvivorPermissions.allowed(bot,p,true)){
                if(bot.requestFieldBench(p)){bench=p;memory().note(bot.getUniqueID(),"bench",p,world().getTotalWorldTime());}
                return false;
            }
        }
        return false;
    }
    void plan(boolean stressed){
        advanceWorkClock();
        if(gunSkill!=null&&SurvivorWeapons.loadedGun(bot)>=0)weaponLearningSuccess();
        updateTaskClock();
        if(!enabled||stressed&&age%10!=0)return;
        if(resourceSkill!=null&&(target!=null||recoveryGoal!=null||expedition!=null||task==SurvivorProgression.Task.WOOD||task==SurvivorProgression.Task.STONE))resourceWatchdog();
        if(recoveryGoal!=null){
            // A nearby legal wood source is more valuable than finishing relocation when basic supplies are missing.
            if(age>=nextCloseWood&&stock().logs()==0&&stock().planks()<4){
                nextCloseWood=age+10;task=SurvivorProgression.Task.WOOD;requestedOre=null;
                BlockPos here=bot.getPosition();long limit=System.nanoTime()+450_000L;
                for(int i=0;i<96&&System.nanoTime()<limit;i++){
                    int[] o=SurvivorExplorationPolicy.scanOffset(Math.floorMod(closeCursor++,512));BlockPos q=here.add(o[0],o[1],o[2]);
                    if(bot.getDistanceSqToCenter(q)<=16&&matches(q,task)&&visible(q)&&selectResource(q)){
                        recoveryGoal=null;routeRecoveryFailures=0;finishNeural(false);SurvivorTrace.event(bot,"recovery_resource_found","target="+q);return;
                    }
                }
            }
            if(bot.getPosition().equals(recoveryGoal)){if(cityNavigator!=null)cityNavigator.arrived(recoveryGoal,age);SurvivorTrace.event(bot,"recovery_complete","reached="+recoveryGoal);rememberArea(recoveryGoal,false);recoveryGoal=null;clear();routeRecoveryFailures=0;finishNeural(true);recoveryRetry=age+100;}
            else if(age>=recoveryDeadline){if(cityNavigator!=null)cityNavigator.failed(recoveryGoal,age);rememberArea(recoveryGoal,true);reject(recoveryGoal);recoveryGoal=null;clear();finishNeural(false);recoveryRetry=age+100;}
            else{destination=recoveryGoal;return;}
        }
        if(salvage!=null){if(age>=deadline||!naturalChest(salvage)){reject(salvage);clear();}else return;}
        if(target!=null && (age>=deadline||!matches(target,task))){if(age>=deadline)reject(target);clear();}
        if(target!=null){gather.clear();return;}
        if(age<nextPlan)return;nextPlan=age+(scanOrigin!=null?3:10);
        var initial=stock();
        if(recoveryHarvest())return;
        if(leavingResourceArea()){if(age>=recoveryRetry&&relocate())return;destination=null;searchStatus="leaving exhausted resource area";return;}
        // One owner chooses the next meaningful prerequisite. Emergency combat and food
        // suspend it in SurvivorPlayer; they do not select a different campaign objective.
        if(performBasic(initial))return;
        if(!collectGoal.isEmpty()){
            if(exactCount(collectGoal)>=collectGoal.getCount()){collectGoal=ItemStack.EMPTY;gather.clear();acquisition="collection complete";}
            else{acquire(collectGoal);return;}
        }
        if(hasAdminMissionExceptCampaign()&&missionWork(initial))return;
        ItemStack schematicNeed=bot.schematic().need();
        if(!schematicNeed.isEmpty()){acquire(schematicNeed);return;}
        if(SurvivorKupolBase.active(bot)&&SurvivorKupolBase.center(bot)!=null){
            ItemStack turretNeed=bot.projectTurretNeed();
            if(!turretNeed.isEmpty()&&exactCount(turretNeed)<turretNeed.getCount()){acquire(turretNeed);return;}
            if(bot.projectTurretSite()!=null&&!SurvivorCrafting.nearbyBench(bot)){ensureBench();return;}
            destination=null;return;
        }
        if(technology.active()){
            if(age>=nextTech){nextTech=age+20;
                if(!SurvivorCrafting.nearbyBench(bot)){ensureBench();return;}
                if(technology.step(true)){memory().count(bot.getUniqueID(),"crafted");return;}
                if(acquire(technology.missingResource()))return;
            }
            if(destination()!=null)return;
        }
        if(routeRecoveryFailures>=3&&age>=recoveryRetry){
            // A navigation failure changes the local approach, not the strategic objective.
            if(relocate())return;
        }
        if(expedition!=null&&findResource())return;
        if(!industry){if(!productiveIdle())destination=null;return;}
        campaignPlan(initial);
    }
    private boolean performBasic(SurvivorProgression.Stock stock){
        SurvivorProgression.Task next=taskChain.selectBasic(stock);
        if(next==SurvivorProgression.Task.IDLE)return false;
        setCampaign(Campaign.TOOLS);
        if(next!=task||requestedOre!=null){clear();requestedOre=null;task=next;}
        switch(task){
            case WOOD,STONE -> findResource();
            case PLANKS -> craft(Item.getItemFromBlock(Blocks.PLANKS),false);
            case STICKS -> craft(Items.STICK,false);
            case BENCH -> craft(Item.getItemFromBlock(Blocks.CRAFTING_TABLE),false);
            case PICKAXE -> {if(ensureBench())craft(Items.WOODEN_PICKAXE,true);}
            case STONE_PICKAXE -> {if(ensureBench())craft(Items.STONE_PICKAXE,true);}
            case AXE -> {if(ensureBench())craft(Items.STONE_AXE,true);}
            case SWORD -> {if(ensureBench()&&!craft(Items.STONE_SWORD,true))craft(Items.WOODEN_SWORD,true);}
            default -> {}
        }
        return true;
    }
    private void setCampaign(Campaign next){
        if(campaign==next)return;
        SurvivorTrace.event(bot,"campaign_stage",(campaign==null?"ASSESS":campaign.name())+" -> "+next.name());
        campaign=next;
    }
    private static final SurvivorLearning.Skill[] GUN_SKILLS={SurvivorLearning.Skill.GUN_RECIPE,SurvivorLearning.Skill.GUN_ALTERNATE,SurvivorLearning.Skill.GUN_SCAVENGE};
    private SurvivorLearning.Skill gunSkill;
    private int gunTrialEnd,gunFailures,gunScan;
    private void weaponLearningSuccess(){
        if(gunSkill==null)return;
        SurvivorLearning.shared().observe("HUMAN_WEAPON",gunSkill,4.0);
        SurvivorTrace.event(bot,"learning_outcome","context=HUMAN_WEAPON skill="+gunSkill+" reward=4.0 reason=loaded gun ready");
        gunSkill=null;gunFailures=0;
    }
    private boolean searchWeaponLoot(){
        BlockPos here=bot.getPosition();long stop=System.nanoTime()+700_000L;
        for(int i=0;i<96&&System.nanoTime()<stop;i++){
            int[] o=SurvivorExplorationPolicy.scanOffset(Math.floorMod(gunScan++,SurvivorExplorationPolicy.SCAN_SIZE));
            BlockPos p=here.add(o[0],o[1],o[2]);
            if(world().isBlockLoaded(p)&&world().getBlockState(p).getBlock() instanceof net.minecraft.block.BlockChest&&visible(p)&&naturalChest(p)){
                BlockPos approach=adjacent(p);if(approach!=null){salvage=p.toImmutable();destination=approach;deadline=age+400;searchStatus="weapon loot search";return true;}
            }
        }
        if(gunScan%512<96&&age>=recoveryRetry)return relocate();
        return false;
    }
    private boolean campaignWeapon(){
        if(SurvivorWeapons.loadedGun(bot)>=0){weaponLearningSuccess();return true;}
        var learner=SurvivorLearning.shared();
        if(gunSkill==null){gunSkill=learner.choose("HUMAN_WEAPON",null,false,GUN_SKILLS);gunTrialEnd=age+2400;}
        else if(age>=gunTrialEnd){
            learner.observe("HUMAN_WEAPON",gunSkill,-1.5);
            SurvivorTrace.event(bot,"learning_outcome","context=HUMAN_WEAPON skill="+gunSkill+" reward=-1.5 reason=no loaded weapon");
            if(++gunFailures>=2){SurvivorLearningTeacher.review("HUMAN_WEAPON",GUN_SKILLS);gunFailures=0;}
            gunSkill=learner.choose("HUMAN_WEAPON",gunSkill,true,GUN_SKILLS);gunTrialEnd=age+2400;campaignGun=ItemStack.EMPTY;gunRetryAt=0;
        }
        if(SurvivorEquipment.hasGun(bot)){
            if(SurvivorWeapons.craftAmmo(bot))return false;
            ItemStack ammo=SurvivorWeapons.ammoNeed(bot);
            if(!ammo.isEmpty())acquire(ammo);
            return false;
        }
        if(gunSkill==SurvivorLearning.Skill.GUN_SCAVENGE){searchWeaponLoot();return false;}
        if(campaignGun.isEmpty()||age>=gunRetryAt){
            campaignGun=SurvivorEquipment.gunNeed(bot,gunRotation++);
            gunRetryAt=age+(gunSkill==SurvivorLearning.Skill.GUN_ALTERNATE?400:2400);
        }
        if(!campaignGun.isEmpty())acquire(campaignGun);
        return false;
    }
    private void campaignPlan(SurvivorProgression.Stock s){
        boolean ironTool=has(Items.IRON_PICKAXE,Items.DIAMOND_PICKAXE);
        if(!ironTool||bot.getTotalArmorValue()<12){
            setCampaign(Campaign.EQUIPMENT);
            if(!ironTool){industrialStep(false);return;}
            if(!SurvivorCrafting.nearbyBench(bot)){ensureBench();return;}
            if(SurvivorEquipment.improve(bot))return;
            industrialStep(true);return;
        }
        ItemStack journeyNeed=bot.journey().supplyNeed();
        if(!journeyNeed.isEmpty()){
            setCampaign(Campaign.EXPEDITION);acquire(journeyNeed);return;
        }
        if(world().provider.getDimension()==-1&&count(Item.getItemFromBlock(Blocks.SOUL_SAND))<4&&bot.bosses().needsStar()){
            setCampaign(Campaign.EXPEDITION);mineOre(Blocks.SOUL_SAND);return;
        }
        ItemStack ranged=SurvivorEquipment.rangedNeed(bot);
        if(!ranged.isEmpty()){setCampaign(Campaign.EQUIPMENT);acquire(ranged);return;}
        // The native battle and Wither policy require a real loaded gun. Choose a stable
        // registered recipe for a bounded attempt, not a random different goal each tick.
        if(SurvivorWeapons.loadedGun(bot)<0&&net.minecraftforge.fml.common.Loader.isModLoaded("modularwarfare")){
            setCampaign(Campaign.EQUIPMENT);campaignWeapon();return;
        }
        // Food is owned by SurvivorFood, which uses real farms, hunting and cooking.
        if(bot.constructionStock()<12){mineOre(Blocks.STONE);return;}
        if(SurvivorFinalBattle.current()!=null)setCampaign(Campaign.FINAL_BATTLE);
        else if(bot.bosses().needsStar()||!bot.bosses().specimen()&&!bot.bosses().hasEgg())setCampaign(Campaign.EXPEDITION);
        else if(bot.bosses().specimen())setCampaign(Campaign.ARENA);
        else setCampaign(Campaign.SPECIMEN);
        if(bot.bosses().specimen()||campaign==Campaign.SPECIMEN){
            if(bot.seasonWork(age))return;
            if(!SurvivorCrafting.nearbyBench(bot)&&!bot.arenaBeacon()){ensureBench();return;}
            if(bot.seasonNeedsIron()){industrialStep(true);return;}
            if(acquire(bot.seasonMissingResource()))return;
        }
        if(campaign==Campaign.EXPEDITION){
            if(bot.journey().expeditionActive()){searchStatus="campaign expedition: awaiting native journey";return;}
            // Collect legitimate lure components while a portal or boss prerequisite is prepared.
            if(!SurvivorCrafting.nearbyBench(bot)&&!bot.bosses().specimen()){ensureBench();return;}
            if(bot.seasonWork(age))return;
            if(acquire(bot.seasonMissingResource()))return;
        }
        // Never start unrelated machines or repeatedly refill generic wood quotas here.
        if(age>=recoveryRetry&&relocate())return;
        searchStatus="campaign "+campaign+"; no reachable prerequisite yet";
    }
    // Ollama stays available for conversation; strategy suggestions cannot mutate the task.
    void bootstrapNeural(){}
    boolean hasAdminMission(){var m=SurvivorMemory.missions(bot).mission(bot.getUniqueID());return !m.kind().isEmpty()&&!m.result().startsWith("выполнено");}
    private boolean missionWork(SurvivorProgression.Stock stock){
        var memory=SurvivorMemory.missions(bot);var mission=memory.mission(bot.getUniqueID());
        if(mission.kind().isEmpty()||mission.result().startsWith("выполнено"))return false;
        String signature=mission.kind()+":"+mission.item()+":"+mission.count()+":"+mission.request();
        if(!signature.equals(missionKey)){missionKey=signature;missionFortifyIssued=false;nextMissionReport=0;}
        if(!stock.stonePickaxe()||!stock.bench()||!stock.sword()){
            memory.missionResult(bot.getUniqueID(),"готовлю базовые инструменты");return false;
        }
        boolean acted=false;String result="в работе";
        switch(mission.kind()){
            case "COLLECT","TECH" -> {
                var item=net.minecraftforge.fml.common.registry.ForgeRegistries.ITEMS.getValue(new net.minecraft.util.ResourceLocation(mission.item()));
                if(item==null||item==Items.AIR){result="предмет недоступен";break;}
                int goal=Math.max(1,mission.count());
                ItemStack need=new ItemStack(item,goal,32767);int have=exactCount(need);
                if(have>=goal)result="выполнено: "+have+"/"+goal+" "+mission.item();
                else{result="добываю "+mission.item()+" "+have+"/"+goal;acted=acquire(need);}
            }
            case "FORTIFY" -> {
                if(missionFortifyIssued&&!bot.neuralBuildPending()){
                    result=bot.neuralBlocksPlaced()>missionFortifyBaseline?"выполнено: поставлено "+bot.neuralBlocksPlaced()+" блоков":"не удалось поставить блоки; повторю";
                    if(!result.startsWith("выполнено"))missionFortifyIssued=false;
                }else if(missionFortifyIssued){result="строю укрепление";acted=true;}
                else if(bot.constructionStock()<24){result="собираю блоки для укрепления";acted=acquire(new ItemStack(Item.getItemFromBlock(Blocks.COBBLESTONE),32,32767));}
                else{bot.fortify();missionFortifyIssued=true;missionFortifyBaseline=0;result="поставил строительство в очередь";acted=true;}
            }
            case "EQUIP","CAMPAIGN" -> {
                boolean gun=SurvivorEquipment.hasGun(bot);
                if(bot.getTotalArmorValue()<12){result="добываю броню";acted=SurvivorEquipment.improve(bot)||industrialStep(true);}
                else if(!gun){
                    result="ищу рецепт и компоненты огнестрельного оружия";
                    ItemStack wanted=SurvivorEquipment.gunNeed(bot,age/1200);
                    if(!wanted.isEmpty())acted=acquire(wanted);
                }else if(SurvivorWeapons.loadedGun(bot)<0){result="заряжаю оружие и добываю боеприпасы";acted=SurvivorWeapons.craftAmmo(bot);if(!acted){ItemStack ammo=SurvivorWeapons.ammoNeed(bot);if(!ammo.isEmpty())acted=acquire(ammo);}}
                else if(mission.kind().equals("EQUIP"))result="выполнено: броня и заряженное оружие";
                else {
                    result="готовлю материалы финальной битвы: "+bot.activity();
                    if(bot.seasonWork(age))acted=true;
                    else if(acquire(bot.seasonMissingResource()))acted=true;
                    else if(bot.seasonNeedsIron())acted=industrialStep(true);
                    // Existing journey/boss/arena logic handles genuine boss fights and placement.
                }
            }
            default -> {return false;}
        }
        if(result.length()>400)result=result.substring(0,400);
        memory.missionResult(bot.getUniqueID(),result);
        if(result.startsWith("выполнено")||age>=nextMissionReport&&nextMissionReport!=0){
            SurvivorTelemetry.event("chat",bot,"Поручение: "+result);nextMissionReport=age+12000;
        }else if(nextMissionReport==0)nextMissionReport=age+12000;
        return acted;
    }
    private void finishNeural(boolean success){
        if(neuralGoal==SurvivorNeuralPolicy.Goal.DEFAULT)return;
        memory().neuralOutcome(bot.getUniqueID(),neuralGoal.name(),success);memory().clearPlan(bot.getUniqueID());
        if(!success)neuralRetry.put(neuralGoal,age+600);
        var claims=neuralClaims.get(world());if(claims!=null)claims.remove(bot.getUniqueID());
        neuralGoal=SurvivorNeuralPolicy.Goal.DEFAULT;neuralFailures=0;
    }
    private boolean neuralWork(){
        if(age<nextNeural)return neuralGoal!=SurvivorNeuralPolicy.Goal.DEFAULT&&destination()!=null;
        nextNeural=age+10;
        var s=stock();
        int coal=count(Items.COAL),iron=count(Items.IRON_INGOT),arrows=count(Items.ARROW);
        ItemStack tech=bot.seasonMissingResource();
        var phase=SurvivorSrpPhase.state(world());
        var legal=SurvivorNeuralPolicy.available(s,industry,coal,iron,arrows,has(Items.BOW),!tech.isEmpty(),world().provider.getDimension()==0);
        int ammo=0;boolean gun=false;
        for(int i=0;i<36;i++){ItemStack item=bot.inventory.getStackInSlot(i);if(SurvivorWeapons.isGun(item))gun=true;if(SurvivorWeapons.isAmmo(item))ammo+=item.getCount();}
        if(legal.size()>1){
            if(industry&&SurvivorEquipment.needsIron(bot))legal.add(SurvivorNeuralPolicy.Goal.ARMOR);
            if(gun&&ammo<32)legal.add(SurvivorNeuralPolicy.Goal.AMMO);
        }
        if(routeRecoveryFailures>=3&&age>=recoveryRetry&&world().provider.getDimension()==0)legal.add(SurvivorNeuralPolicy.Goal.RELOCATE);
        if(neuralGoal==SurvivorNeuralPolicy.Goal.FORTIFY&&neuralFortifyIssued){
            if(bot.neuralBuildPending())return true;
            boolean built=bot.neuralBlocksPlaced()>0;
            if(!built)shelterQueued=false;
            finishNeural(built);neuralFortifyIssued=false;
        }
        if(neuralGoal==SurvivorNeuralPolicy.Goal.ARMOR&&!SurvivorEquipment.needsIron(bot))finishNeural(true);
        if(neuralGoal==SurvivorNeuralPolicy.Goal.AMMO&&ammo>neuralAmmoStart)finishNeural(true);
        if(neuralGoal!=SurvivorNeuralPolicy.Goal.DEFAULT){
            if(neuralPhase!=phase.phase()||age>=neuralDeadline||neuralFailures>=5)finishNeural(false);
            else if(!legal.contains(neuralGoal)){
                boolean completed=SurvivorNeuralPolicy.completed(neuralGoal,s,coal,iron,arrows,tech.isEmpty());
                finishNeural(completed);
            }
        }
        var claims=neuralClaims.computeIfAbsent(world(),w->new java.util.HashMap<>());
        long now=world().getTotalWorldTime();claims.entrySet().removeIf(e->e.getValue().expiry()<=now);
        StringBuilder peers=new StringBuilder();
        for(var e:claims.entrySet()){
            if(e.getKey().equals(bot.getUniqueID())||e.getValue().home().distanceSq(bot.getPosition())>96*96)continue;
            peers.append(e.getValue().goal()).append(' ');
            if(neuralGoal==SurvivorNeuralPolicy.Goal.DEFAULT)legal.remove(e.getValue().goal());
        }
        legal.removeIf(g->g!=SurvivorNeuralPolicy.Goal.DEFAULT&&neuralRetry.getOrDefault(g,0)>age);
        if(!checkedSavedPlan){
            checkedSavedPlan=true;
            var saved=memory().strategicPlan(bot.getUniqueID());
            if(now>=saved.tick()&&now-saved.tick()<6000&&saved.phase()==phase.phase()){
                var restored=SurvivorNeuralPolicy.validate(saved.goal(),legal);
                if(restored!=SurvivorNeuralPolicy.Goal.DEFAULT&&restored!=SurvivorNeuralPolicy.Goal.RELOCATE&&restored!=SurvivorNeuralPolicy.Goal.FORTIFY){
                    neuralGoal=restored;neuralPhase=phase.phase();neuralDeadline=age+(int)(6000-(now-saved.tick()));neuralFailures=0;neuralAmmoStart=ammo;
                    SurvivorTrace.event(bot,"strategy_restored","goal="+restored);
                }
            }
        }
        if(neuralGoal==SurvivorNeuralPolicy.Goal.DEFAULT){
            String observation="routeFailures="+routeRecoveryFailures+" "+bot.navigationEvidence()+" role="+role+" phase="+phase.phase()+" generation="+phase.generation()
                +" health="+bot.getHealth()+"/"+bot.getMaxHealth()+" hunger="+bot.getFoodStats().getFoodLevel()
                +" stock="+s+" coal="+coal+" iron="+iron+" arrows="+arrows+" armor="+bot.getTotalArmorValue()+" gun="+gun+" gunAmmo="+ammo
                +" techNeed="+(tech.isEmpty()?"none":tech.getItem().getRegistryName())
                +" role specialization="+switch(role){case ENGINEER -> "industry, equipment, ammunition";case SCOUT -> "exploration, relocate, resources";case GUARD -> "defense, armor, ammunition";case BUILDER -> "shelter, wood, stone";case SUPPLIER -> "wood, coal, iron, arrows";case MEDIC -> "survival stocks and defense";}
                +" local area cost="+areaPenalty(bot.getPosition())+" nearby allied strategic objectives="+peers
                +" admin objective="+SurvivorMemory.missions(bot).mission(bot.getUniqueID()).kind()+" prior objective outcomes="+memory().neuralHistory(bot.getUniqueID())
                +" history="+memory().progress(bot.getUniqueID())+" search="+searchStatus;
            var suggestion=neural.decide(observation,legal,phase.phase());
            if(suggestion==SurvivorNeuralPolicy.Goal.DEFAULT)return false;
            neuralGoal=suggestion;neuralPhase=phase.phase();neuralDeadline=age+6000;neuralFailures=0;neuralFortifyIssued=false;neuralAmmoStart=ammo;
            memory().rememberNeural(bot.getUniqueID(),suggestion.name(),true);memory().storePlan(bot.getUniqueID(),suggestion.name(),phase.phase(),now);SurvivorTrace.event(bot,"strategy_selected","goal="+suggestion+" role="+role+" peers="+peers);
        }
        claims.put(bot.getUniqueID(),new NeuralClaim(neuralGoal,bot.getPosition(),now+600));
        boolean accepted=switch(neuralGoal){
            case WOOD -> acquire(new ItemStack(Item.getItemFromBlock(Blocks.LOG),8,32767));
            case STONE -> mineOre(Blocks.STONE);
            case COAL -> mineOre(Blocks.COAL_ORE);
            case IRON -> industrialStep(true);
            case ARROWS -> acquire(new ItemStack(Items.ARROW,24));
            case FORTIFY -> {bot.fortify();shelterQueued=true;neuralFortifyIssued=true;yield true;}
            case ARMOR -> SurvivorEquipment.improve(bot)||industrialStep(true);
            case AMMO -> SurvivorWeapons.craftAmmo(bot);
            case TECH_RESOURCE -> acquire(tech);
            case RELOCATE -> relocate();
            default -> false;
        };
        if(accepted){neuralFailures=0;}
        else if(++neuralFailures>=5)finishNeural(false);
        return accepted;
    }
    private boolean acquire(ItemStack need){return acquire(need,0,new java.util.HashSet<>());}
    private boolean acquire(ItemStack need,int depth,java.util.Set<String> chain){
        if(need.isEmpty()||depth>=6||!chain.add(need.getItem().getRegistryName()+":"+need.getMetadata()))return false;
        Item item=need.getItem();
        acquisition=String.valueOf(item.getRegistryName());
        if(item==Item.getItemFromBlock(Blocks.LOG)||item==Item.getItemFromBlock(Blocks.LOG2)||item==Item.getItemFromBlock(Blocks.PLANKS)){
            if(item==Item.getItemFromBlock(Blocks.PLANKS)&&SurvivorCrafting.craftOutput(bot,item,need.getMetadata()==32767?-1:need.getMetadata(),false))return true;
            if(need.getMetadata()!=32767){
                int meta=need.getMetadata();
                if(item==Item.getItemFromBlock(Blocks.PLANKS)&&meta>=0&&meta<=5)return mineOre(meta<4?Blocks.LOG:Blocks.LOG2,meta%4);
                if(item==Item.getItemFromBlock(Blocks.LOG))return mineOre(Blocks.LOG,meta%4);
                if(item==Item.getItemFromBlock(Blocks.LOG2))return mineOre(Blocks.LOG2,meta%4);
            }
            if(task!=SurvivorProgression.Task.WOOD||requestedOre!=null){clear();requestedOre=null;task=SurvivorProgression.Task.WOOD;}
            return findResource();
        }
        if(item==Items.STICK){if(craft(Items.STICK,false))return true;if(stock().planks()<2){if(stock().logs()>0)return craft(Item.getItemFromBlock(Blocks.PLANKS),false);return acquire(new ItemStack(Item.getItemFromBlock(Blocks.LOG),2,32767),depth+1,chain);}return false;}
        if(item==Items.COAL&&need.getMetadata()!=1){if(!stock().pickaxe())return false;return mineOre(Blocks.COAL_ORE);}
        if(item==Item.getItemFromBlock(Blocks.WOOL)){
            if(SurvivorCrafting.craftOutput(bot,item,need.getMetadata()==32767?-1:need.getMetadata(),false))return true;
            if(!has(Items.SHEARS)){if(count(Items.IRON_INGOT)<2)return industrialStep(true);return craft(Items.SHEARS,false);}
            return gather.plan(need,age);
        }
        if(item==Items.WATER_BUCKET||item==Items.LAVA_BUCKET||item==Items.MILK_BUCKET){
            if(!has(Items.BUCKET)){
                if(count(Items.IRON_INGOT)<3)return industrialStep(true);
                if(!stock().bench()&&stock().planks()<4)return false;
                if(ensureBench())craft(Items.BUCKET,true);
                return true;
            }
            return gather.plan(need,age);
        }
        if(item==Items.ARROW&&SurvivorCrafting.craftOutput(bot,item,false))return true;
        if(SurvivorGatherTask.supported(need))return gather.plan(need,age);
        if(item==Items.FLINT)return mineOre(Blocks.GRAVEL);
        if(item==Items.WHEAT_SEEDS)return mineOre(Blocks.TALLGRASS);
        if(item==Items.REEDS)return mineOre(Blocks.REEDS);
        if(item==Items.NETHER_WART)return mineOre(Blocks.NETHER_WART);
        if(item==Items.FLINT_AND_STEEL){if(craft(item,false))return true;if(!has(Items.FLINT))return acquire(new ItemStack(Items.FLINT),depth+1,chain);if(!has(Items.IRON_INGOT))return industrialStep(true);return false;}
        if(item==Item.getItemFromBlock(Blocks.TORCH)){if(craft(item,false))return true;if(!has(Items.STICK))return acquire(new ItemStack(Items.STICK),depth+1,chain);if(!has(Items.COAL))return acquire(new ItemStack(Items.COAL),depth+1,chain);return false;}
        if(item==Items.ENDER_EYE){if(craft(item,false))return true;if(!has(Items.BLAZE_POWDER)&&has(Items.BLAZE_ROD))return craft(Items.BLAZE_POWDER,false);acquisition="hunt enderman or collect blaze rods";return gather.plan(new ItemStack(has(Items.BLAZE_POWDER,Items.BLAZE_ROD)?Items.ENDER_PEARL:Items.BLAZE_ROD),age);}
        if(item==Items.DIAMOND||item==Items.REDSTONE||item==Item.getItemFromBlock(Blocks.OBSIDIAN)){
            if(item==Item.getItemFromBlock(Blocks.OBSIDIAN)&&!has(Items.DIAMOND_PICKAXE)){
                if(count(Items.DIAMOND)>=3){if(count(Items.STICK)<2)return craft(Items.STICK,false);if(!stock().bench()&&stock().planks()<4)return false;if(ensureBench())craft(Items.DIAMOND_PICKAXE,true);return true;}
                return acquire(new ItemStack(Items.DIAMOND),depth+1,chain);
            }
            if(!has(Items.IRON_PICKAXE,Items.DIAMOND_PICKAXE))return industrialStep();
            return mineOre(item==Items.DIAMOND?Blocks.DIAMOND_ORE:item==Items.REDSTONE?Blocks.REDSTONE_ORE:Blocks.OBSIDIAN);
        }
        // Only actual registered furnace recipes; choose an obtainable input, never synthesize a drop.
        for(var entry:net.minecraft.item.crafting.FurnaceRecipes.instance().getSmeltingList().entrySet()){
            ItemStack output=entry.getValue(),input=entry.getKey();
            if(output.isEmpty()||output.getItem()!=item||(need.getMetadata()!=32767&&output.getMetadata()!=need.getMetadata()))continue;
            var block=net.minecraft.block.Block.getBlockFromItem(input.getItem());
            Item raw=input.getItem();
            if(block!=Blocks.IRON_ORE&&block!=Blocks.GOLD_ORE&&block!=Blocks.SAND&&block!=Blocks.COBBLESTONE&&block!=Blocks.LOG&&block!=Blocks.LOG2&&block!=Blocks.CACTUS&&block!=Blocks.CLAY&&block!=Blocks.STONE&&block!=Blocks.NETHERRACK
                &&!SurvivorResourceCatalogue.modOre(input)&&raw!=Items.CLAY_BALL&&raw!=Items.BEEF&&raw!=Items.PORKCHOP&&raw!=Items.CHICKEN&&raw!=Items.MUTTON&&raw!=Items.RABBIT&&raw!=Items.POTATO)continue;
            boolean available=false;
            for(int i=0;i<36;i++)if(SurvivorFurnace.suitable(bot.inventory.getStackInSlot(i),input,need)){available=true;break;}
            if(!available){
                if(block==Blocks.GOLD_ORE&&!has(Items.IRON_PICKAXE,Items.DIAMOND_PICKAXE))return industrialStep();
                if(block==Blocks.IRON_ORE&&!has(Items.STONE_PICKAXE,Items.IRON_PICKAXE,Items.DIAMOND_PICKAXE))return false;
                if(acquire(input,depth+1,new java.util.HashSet<>(chain)))return true;
                continue;
            }
            if(bot.furnaceBusy())return true;
            if(!bot.hasFurnaceStation()){
                Item furnace=Item.getItemFromBlock(Blocks.FURNACE);
                if(has(furnace))return bot.furnaceStation();
                if(!stock().pickaxe())return false;
                if(count(Item.getItemFromBlock(Blocks.COBBLESTONE))<8)return mineOre(Blocks.STONE);
                if(!stock().bench()&&stock().planks()<4)return false;
                if(ensureBench())craft(furnace,true);return true;
            }
            boolean fuel=false;for(int i=0;i<36;i++)if(SurvivorFurnace.usableFuel(bot.inventory.getStackInSlot(i))){fuel=true;break;}
            if(!fuel){if(!stock().pickaxe())return false;return mineOre(Blocks.COAL_ORE);}
            return bot.smelt(input,need);
        }
        var sources=SurvivorResourceCatalogue.sources(need,world().provider.getDimension());
        if(!sources.isEmpty()){
            var source=sources.get(Math.floorMod(catalogueSource,sources.size()));
            if(source.tier()>=4&&!has(Items.DIAMOND_PICKAXE)){
                if(count(Items.DIAMOND)>=3){if(count(Items.STICK)<2)return craft(Items.STICK,false);if(ensureBench())craft(Items.DIAMOND_PICKAXE,true);return true;}
                return acquire(new ItemStack(Items.DIAMOND),depth+1,chain);
            }
            if(source.tier()>=3&&!has(Items.IRON_PICKAXE,Items.DIAMOND_PICKAXE))return industrialStep();
            if(source.tier()>=2&&!has(Items.STONE_PICKAXE,Items.IRON_PICKAXE,Items.DIAMOND_PICKAXE))return false;
            if(source.tier()>=1&&!has(Items.WOODEN_PICKAXE,Items.STONE_PICKAXE,Items.IRON_PICKAXE,Items.DIAMOND_PICKAXE))return false;
            if(mineOre(source.block(),source.meta()))return true;
            catalogueSource++;return false;
        }
        if(!SurvivorCrafting.recipesFor(item).isEmpty()){
            if(SurvivorCrafting.craftOutput(bot,item,need.getMetadata()==32767?-1:need.getMetadata(),false))return true;
            if(!SurvivorCrafting.nearbyBench(bot)){
                if(!stock().bench()&&stock().planks()<4){if(has(Item.getItemFromBlock(Blocks.LOG),Item.getItemFromBlock(Blocks.LOG2)))return craft(Item.getItemFromBlock(Blocks.PLANKS),false);return acquire(new ItemStack(Item.getItemFromBlock(Blocks.LOG),1,32767),depth+1,chain);}
                ensureBench();return true;
            }
            if(catalogueCraft.produceOnce(item.getRegistryName(),need.getMetadata()==32767?-1:need.getMetadata()))return true;
            ItemStack leaf=catalogueCraft.missingResource();
            if(!leaf.isEmpty()&&leaf.getItem()!=item&&acquire(leaf,depth+1,chain))return true;
        }
        acquisition+=" (requires other source)";
        return false;
    }
    private ItemStack idleObjective=ItemStack.EMPTY;
    private int idleDeadline,idleCursor;
    private boolean productiveIdle(){
        if(!enabled)return false;
        if(!idleObjective.isEmpty()&&age<idleDeadline&&exactCount(idleObjective)<idleObjective.getCount()){
            if(acquire(idleObjective))return true;
            idleObjective=ItemStack.EMPTY;
        }
        if(!idleObjective.isEmpty()&&exactCount(idleObjective)>=idleObjective.getCount())SurvivorTrace.event(bot,"idle_objective_complete","item="+idleObjective.getItem().getRegistryName());
        idleObjective=ItemStack.EMPTY;
        var logs=new ItemStack(Item.getItemFromBlock(Blocks.LOG),12,32767);
        var coal=new ItemStack(Items.COAL,12);var iron=new ItemStack(Items.IRON_INGOT,12);var arrows=new ItemStack(Items.ARROW,32);
        var stone=new ItemStack(Item.getItemFromBlock(Blocks.COBBLESTONE),48);var redstone=new ItemStack(Items.REDSTONE,16);
        ItemStack[] pool=switch(role){case ENGINEER -> new ItemStack[]{iron,coal,redstone,logs};case SUPPLIER -> new ItemStack[]{logs,coal,iron,stone};case GUARD -> new ItemStack[]{arrows,iron,logs,stone};case BUILDER -> new ItemStack[]{stone,logs,coal,iron};case MEDIC -> new ItemStack[]{logs,coal,iron,stone};case SCOUT -> new ItemStack[]{arrows,coal,logs,iron};};
        for(int i=0;i<pool.length;i++){
            ItemStack goal=pool[Math.floorMod(idleCursor++,pool.length)];
            if(exactCount(goal)>=goal.getCount()||!industry&&(goal.getItem()==Items.IRON_INGOT||goal.getItem()==Items.REDSTONE))continue;
            idleObjective=goal;idleDeadline=age+1200;
            if(acquire(goal)){SurvivorTrace.event(bot,"idle_objective","item="+goal.getItem().getRegistryName()+" need="+goal.getCount());return true;}
        }
        idleObjective=ItemStack.EMPTY;
        // All quotas fulfilled: explore new loaded areas rather than endlessly overfilling inventory.
        if(age>=recoveryRetry&&relocate()){searchStatus="exploring new area for supplies";return true;}
        return false;
    }
    private boolean industrialStep(){return industrialStep(false);}
    private boolean industrialStep(boolean forceIron){
        if(!stock().stonePickaxe())return false;
        boolean ironTool=has(Items.IRON_PICKAXE,Items.DIAMOND_PICKAXE);
        if(!forceIron&&ironTool&&!bot.seasonNeedsIron()&&(!SurvivorEquipment.needsIron(bot)||count(Items.IRON_INGOT)>=12))return false;
        Item ore=Item.getItemFromBlock(Blocks.IRON_ORE),furnace=Item.getItemFromBlock(Blocks.FURNACE);
        if(!ironTool&&count(Items.IRON_INGOT)>=3){
            if(count(Items.STICK)<2){if(!craft(Items.STICK,false))return acquire(new ItemStack(Items.STICK,2));return true;}
            if(!stock().bench()&&stock().planks()<4)return false;
            if(ensureBench())return craft(Items.IRON_PICKAXE,true);
            return destination!=null||bot.hasBuildRequest();
        }
        if(bot.furnaceBusy())return true;
        if(!bot.hasFurnaceStation()){
            if(has(furnace))return bot.furnaceStation();
            if(count(Item.getItemFromBlock(Blocks.COBBLESTONE))>=8){
                if(!stock().bench()&&stock().planks()<4)return false;
                if(ensureBench())return craft(furnace,true);
                return destination!=null||bot.hasBuildRequest();
            }
            return mineOre(Blocks.STONE);
        }
        boolean fuel=false;
        for(int i=0;i<36;i++)if(SurvivorFurnace.usableFuel(bot.inventory.getStackInSlot(i))){fuel=true;break;}
        if(!fuel)return mineOre(Blocks.COAL_ORE);
        if(!has(ore))return mineOre(Blocks.IRON_ORE);
        return bot.furnaceBusy()||bot.smelt(ore.getRegistryName());
    }
    private int requestedMeta=-1;
    private final com.x4yi.automata.ai.jobs.BlockWorkQueue vein=new com.x4yi.automata.ai.jobs.BlockWorkQueue(64);
    private net.minecraft.block.Block veinBlock;
    private int veinMeta=-1;
    private boolean mineOre(net.minecraft.block.Block ore){return mineOre(ore,-1);}
    private boolean mineOre(net.minecraft.block.Block ore,int meta){
        if(requestedOre!=ore||requestedMeta!=meta){clear();requestedOre=ore;requestedMeta=meta;}
        task=SurvivorProgression.Task.STONE;return findResource();
    }
    boolean interacting(){return target!=null&&bot.getDistanceSqToCenter(target)<=16&&visible(target)||salvage!=null&&bot.getDistanceSqToCenter(salvage)<=16&&visible(salvage);}
    boolean act(){
        if(!enabled)return false;
        if(gather.act(age))return true;
        if(target==null&&age%20==0&&tree.replant())return true;
        if(salvage!=null)return salvageChest();
        if(target==null)return false;
        if(!matches(target,task)||!SurvivorPermissions.allowed(bot,target,false)||!reserve(target)){reject(target);clear();return false;}
        if(bot.getDistanceSqToCenter(target)>16||!visible(target)){resetMining();return false;}
        searchStatus="harvesting "+task;
        if(!bot.onGround&&!bot.isInWater()){searchStatus="waiting for grounded mining stance";return false;}
        IBlockState state=world().getBlockState(target);
        if(state.getBlock().hasTileEntity(state)||state.getBlockHardness(world(),target)<0){clear();return false;}
        if(miningState!=null&&!miningState.equals(state))resetMining();
        boolean newMining=miningState==null;
        miningState=state;
        int best=-1;float speed=com.x4yi.automata.ai.EquipmentSelector.scoreToolForBlock(ItemStack.EMPTY,world(),target,state);
        for(int i=0;i<36;i++){
            ItemStack s=bot.inventory.getStackInSlot(i);
            if(s.isEmpty()||!com.x4yi.automata.ai.EquipmentSelector.hasSafeDurability(s))continue;
            float value=com.x4yi.automata.ai.EquipmentSelector.scoreToolForBlock(s,world(),target,state);
            if(value>speed){speed=value;best=i;}
        }
        if(best>=0)bot.equipInventorySlot(best);
        if(!state.getBlock().canHarvestBlock(world(),target,bot)){BlockPos p=target;reject(p);clear();searchStatus="tool cannot harvest "+p;return false;}
        bot.faceBlock(target);bot.moveForward=0;bot.moveStrafing=0;
        if(newMining){
            var trace=world().rayTraceBlocks(bot.getPositionEyes(1F),new Vec3d(target).add(.5,.5,.5),false,false,false);
            if(trace==null||!target.equals(trace.getBlockPos())){resetMining();return false;}
            var event=net.minecraftforge.common.ForgeHooks.onLeftClickBlock(bot,target,trace.sideHit,trace.hitVec);
            if(event.isCanceled()||event.getUseItem()==net.minecraftforge.fml.common.eventhandler.Event.Result.DENY||event.getUseBlock()==net.minecraftforge.fml.common.eventhandler.Event.Result.DENY){BlockPos p=target;reject(p);clear();searchStatus="left-click denied "+p;return false;}
        }
        if(age%5==0)bot.swingArm(EnumHand.MAIN_HAND);
        float delta=state.getPlayerRelativeBlockHardness(bot,world(),target);
        if(delta<=0||!Float.isFinite(delta)){reject(target);clear();return false;}
        progress=Math.min(1,progress+delta);
        if(progress>=1){
            BlockPos p=target;boolean natural=tree.natural(p,state);resetMining();
            boolean harvested=bot.interactionManager.tryHarvestBlock(p);
            if(harvested){
                if(resourceSkill!=null&&resourceContext.equals(resourceContext()))resourceOutcome(3.0,"verified block harvested");
                productiveProgress();routeRecoveryFailures=Math.max(0,routeRecoveryFailures-1);memory().count(bot.getUniqueID(),"mined");tree.harvested(p,state,natural);bot.resourceHarvested(p);
                if(requestedOre!=null&&com.x4yi.automata.ai.jobs.ModdedOreCatalog.isOreBlock(world(),p,state)){
                    veinBlock=requestedOre;veinMeta=requestedMeta;
                    for(EnumFacing f:EnumFacing.values()){
                        BlockPos neighbor=p.offset(f);long key=neighbor.toLong();
                        if(matches(neighbor,task)&&visible(neighbor)&&!rejected(neighbor)&&!vein.contains(key))vein.append(key);
                    }
                }
            }else reject(p);
            SurvivorTrace.event(bot,"harvest","block="+state.getBlock().getRegistryName()+" target="+p+" success="+harvested);clear();searchStatus=harvested?"harvested "+p:"harvest denied "+p;nextPlan=age+10;return true;
        }
        int nextStage=Math.min(9,(int)(progress*10));
        if(stage!=nextStage){stage=nextStage;world().sendBlockBreakProgress(bot.getEntityId(),target,stage);}
        return true;
    }
}
