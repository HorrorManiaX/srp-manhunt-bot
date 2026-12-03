package com.x4yi.automata.manhunt;
import java.util.Properties;
import static com.x4yi.automata.manhunt.SurvivorLearning.Skill.*;
/** Model-free regression tests. Run even when Ollama and Minecraft are absent. */
public final class LearningSelfTest {
    private static void check(boolean c,String message){if(!c)throw new AssertionError(message);}
    public static void main(String[] args){
        var a=new SurvivorLearning();
        var skills=new SurvivorLearning.Skill[]{LOCAL_EXIT,MICRO_EXIT,LEGAL_DIG,GRAPH_EXIT};
        String room="OVERWORLD_ESCAPE_ENCLOSED";
        for(int i=0;i<32;i++){
            a.observe(room,LOCAL_EXIT,-2);
            a.observe(room,MICRO_EXIT,3);
            a.observe(room,LEGAL_DIG,-1);
            a.observe(room,GRAPH_EXIT,-2);
        }
        check(a.choose(room,null,false,skills)==MICRO_EXIT,"must learn productive escape");
        check(a.choose(room,MICRO_EXIT,true,skills)!=MICRO_EXIT,"must not retry failed incumbent immediately");
        var other="OVERWORLD_ESCAPE_OPEN";
        check(a.choose(other,null,false,skills)==LOCAL_EXIT,"terrain contexts must be isolated");
        var saved=a.snapshot();
        var b=new SurvivorLearning();b.restore(saved);
        check(b.choose(room,null,false,skills)==MICRO_EXIT,"restored shared policy lost experience");
        check(b.snapshot().equals(saved),"experience round trip");
        b.hint(room,LEGAL_DIG);
        check(b.choose(room,null,false,skills)==MICRO_EXIT,"weak model suggestion cannot override proven results");
        check(b.choose(room,null,false,GRAPH_EXIT)==GRAPH_EXIT,"executor legal whitelist");
        for(int i=0;i<40;i++){b.observe(room,MICRO_EXIT,-3);b.observe(room,GRAPH_EXIT,3);}
        check(b.choose(room,null,false,skills)==GRAPH_EXIT,"must adapt to changing world");
        Properties invalid=new Properties();
        invalid.setProperty("OVERWORLD_ESCAPE_ENCLOSED.MICRO_EXIT","99,NaN,0");
        invalid.setProperty("OVERWORLD_ESCAPE_ENCLOSED.LOCAL_EXIT","999999,4,0");
        invalid.setProperty("INVALID_CONTEXT.BAD_SKILL","2,3,0");
        invalid.setProperty("OVERWORLD_ESCAPE_ENCLOSED.GRAPH_EXIT","2,99,0");
        var c=new SurvivorLearning();c.restore(invalid);
        check(c.snapshot().isEmpty(),"reject corrupted/unsafe data");
        c.observe("WOOD_CITY_OVERWORLD",MIXED,-4);
        c.observe("WOOD_CITY_OVERWORLD",NATURAL_WOOD,4);
        check(c.choose("WOOD_CITY_OVERWORLD",MIXED,true,MIXED,NATURAL_WOOD)==NATURAL_WOOD,"resource alternative");
        c.observe("WOOD_CITY_OVERWORLD",MIXED,Double.NaN);
        check(c.snapshot().getProperty("WOOD_CITY_OVERWORLD.MIXED").startsWith("1,"),"reject nonfinite reward");
        var d=new SurvivorLearning();
        var preferred=new Properties();preferred.setProperty(other,"GRAPH_EXIT");
        d.replaceFileHints(preferred);
        check(d.choose(other,null,false,skills)==GRAPH_EXIT,"live file hint applied");
        d.replaceFileHints(new Properties());
        check(d.choose(other,null,false,skills)==LOCAL_EXIT,"removed file hint rolls back");
        d.hint(other,MICRO_EXIT);
        d.replaceFileHints(preferred);
        check(d.choose(other,null,false,skills)==GRAPH_EXIT,"explicit file hint overrides weak teacher prior");
        d.replaceFileHints(new Properties());
        check(d.choose(other,null,false,skills)==MICRO_EXIT,"rollback leaves teacher intact");
        check(d.snapshot().isEmpty(),"hint reload never changes experience");
        System.out.println("ManhuntAI learning regression: 16 checks passed");
    }
}
