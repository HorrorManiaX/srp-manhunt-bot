package com.x4yi.automata.manhunt;
import java.nio.file.*;
import java.util.*;
import java.io.*;
/** Optional asynchronous expansion of installed OTG road and junction templates.
 * It reads BO4 files, never chunks, and ignores optional random branches.
 * Relative rotations follow OTG cardinal orientations; every proposed waypoint
 * still requires live road/stance validation before movement. */
final class SurvivorCityImport {
    private record Branch(int x,int y,int z,String name,int rotation){}
    private record Template(List<Branch> branches,Map<Integer,Integer> concrete){}
    private record Visit(String name,int x,int y,int z,int rotation){}
    private final Map<String,Path> files=new HashMap<>();
    private final Map<String,Template> cache=new HashMap<>();
    private final Set<Visit> visited=new HashSet<>();
    private final Set<SurvivorCityAtlas.Point> road=new HashSet<>();
    private static int rotation(String s){return switch(s.toUpperCase(Locale.ROOT)){case "EAST"->1;case "SOUTH"->2;case "WEST"->3;default->0;};}
    static int[] rotate(int x,int z,int r){return switch(Math.floorMod(r,4)){case 1->new int[]{-z,x};case 2->new int[]{-x,-z};case 3->new int[]{z,-x};default->new int[]{x,z};};}
    static Set<SurvivorCityAtlas.Point> expand(Path root)throws IOException{
        if(!Files.isDirectory(root))return Set.of();
        var c=new SurvivorCityImport();
        try(var stream=Files.walk(root)){stream.filter(Files::isRegularFile).filter(p->p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".bo4")).sorted().forEach(p->{
            String n=p.getFileName().toString();c.files.putIfAbsent(n.substring(0,n.length()-4).toLowerCase(Locale.ROOT),p);
        });}
        if(c.files.isEmpty())return Set.of();
        // Follow the real CityGrid's macro, not a second assumed grid.
        c.visit(new Visit("MG-UrbanMaster",-32,0,16,0),0);
        c.visit(new Visit("MG-BypassMaster",-32,0,16,0),0);
        return Set.copyOf(c.road);
    }
    private Template read(String name)throws IOException{
        String key=name.toLowerCase(Locale.ROOT);
        Template t=cache.get(key);if(t!=null)return t;
        Path file=files.get(key);if(file==null)return new Template(List.of(),Map.of());
        List<Branch> children=new ArrayList<>();Map<Integer,Integer> concrete=new HashMap<>();
        try(BufferedReader r=Files.newBufferedReader(file)){
            for(String l;(l=r.readLine())!=null;){
                if(l.startsWith("Branch(")){
                    String[] a=l.substring(7,l.length()-1).split(",");
                    if(a.length>=8&&Double.parseDouble(a[6])>=100){
                        // Ignore building/park geometry here, preserving them as POIs.
                        if(a[4].startsWith("park_")||a[4].startsWith("skyscraper_"))continue;
                        children.add(new Branch(Integer.parseInt(a[0]),Integer.parseInt(a[1]),Integer.parseInt(a[2]),a[4],rotation(a[5])));
                    }
                }else if(l.startsWith("Block(")&&l.contains("CONCRETE")){
                    String[] a=l.substring(6,l.length()-1).split(",");
                    if(a.length>=4&&a[3].startsWith("CONCRETE"))concrete.merge(Integer.parseInt(a[1]),1,Integer::sum);
                }
            }
        }
        t=new Template(List.copyOf(children),Map.copyOf(concrete));cache.put(key,t);return t;
    }
    private void visit(Visit v,int depth)throws IOException{
        if(depth>1024||visited.size()>=16000||!visited.add(v))return;
        if(Math.abs(v.x)>1400||Math.abs(v.z)>1500)return;
        Template t=read(v.name);
        // A road tile has at least 64 concrete floor blocks at the published
        // street height. This includes nested junctions and links, not just master anchors.
        if(t.concrete.getOrDefault(16-v.y,0)>=64)road.add(new SurvivorCityAtlas.Point(v.x,v.z));
        for(Branch b:t.branches){
            int[] d=rotate(b.x,b.z,v.rotation);
            visit(new Visit(b.name,v.x+d[0],v.y+b.y,v.z+d[1],(v.rotation+b.rotation)%4),depth+1);
        }
    }
}
