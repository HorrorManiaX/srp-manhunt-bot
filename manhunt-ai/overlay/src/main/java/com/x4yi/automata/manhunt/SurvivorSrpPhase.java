package com.x4yi.automata.manhunt;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.Loader;
import java.lang.reflect.Method;
import java.util.WeakHashMap;
/** Read only native SRP dimension phase/generation; one query per world per 100 ticks. */
final class SurvivorSrpPhase{
    record State(int phase,int generation,long tick){}
    private static final WeakHashMap<WorldServer,State> cache=new WeakHashMap<>();
    private static boolean initialized;
    private static Method data,phase,generation;
    private SurvivorSrpPhase(){}
    static State state(WorldServer world){
        long now=world.getTotalWorldTime();
        State old=cache.get(world);
        if(old!=null&&now>=old.tick()&&now-old.tick()<100)return old;
        int p=-1,g=-1;
        try{
            if(!initialized){
                initialized=true;
                if(Loader.isModLoaded("srparasites")){
                    Class<?> cls=Class.forName("com.dhanantry.scapeandrunparasites.world.SRPSaveData");
                    data=cls.getMethod("get",World.class,int.class);
                    phase=cls.getMethod("getEvolutionPhase",int.class);generation=cls.getMethod("getGeneration",int.class);
                }
            }
            if(data!=null&&phase!=null&&generation!=null){
                int dim=world.provider.getDimension();Object save=data.invoke(null,world,dim);
                if(save!=null){p=((Number)phase.invoke(save,dim)).intValue();g=((Number)generation.invoke(save,dim)).intValue();}
            }
        }catch(ReflectiveOperationException|RuntimeException|LinkageError ex){p=-1;g=-1;}
        State s=new State(p,g,now);cache.put(world,s);return s;
    }
}
