package com.x4yi.automata.manhunt;
import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
/** Immutable, server-independent graph of the published OTG city master templates.
 * Edges are proposals between adjoining road tile anchors, not proof of passage. */
final class SurvivorCityAtlas {
    record Point(int x,int z){
        int distance(Point p){return Math.abs(x-p.x)+Math.abs(z-p.z);}
        Point shift(int dx,int dz){return new Point(x+dx,z+dz);}
    }
    record Site(Point point,String kind,String name,String rotation){}
    private final Set<Point> roads;
    Set<Point> roads(){return roads;}
    SurvivorCityAtlas withRoads(Set<Point> added){Set<Point> all=new HashSet<>(roads);all.addAll(added);return new SurvivorCityAtlas(all,parks,buildings);}
    private final List<Site> parks,buildings;
    private final Map<Point,List<Point>> edges=new HashMap<>();
    private SurvivorCityAtlas(Set<Point> roads,List<Site> parks,List<Site> buildings){
        this.roads=Set.copyOf(roads);this.parks=List.copyOf(parks);this.buildings=List.copyOf(buildings);
        for(Point p:roads){
            List<Point> next=new ArrayList<>(4);
            for(int d:new int[]{15,16,17})for(int[] v:new int[][]{{d,0},{-d,0},{0,d},{0,-d}}){
                Point q=p.shift(v[0],v[1]);if(roads.contains(q))next.add(q);
            }
            edges.put(p,List.copyOf(next));
        }
    }
    static SurvivorCityAtlas read(InputStream input)throws IOException{
        if(input==null)throw new IOException("missing city atlas");
        Set<Point> roads=new LinkedHashSet<>();List<Site> parks=new ArrayList<>(),buildings=new ArrayList<>();
        try(BufferedReader r=new BufferedReader(new InputStreamReader(input,StandardCharsets.UTF_8))){
            for(String line;(line=r.readLine())!=null;){
                if(line.isBlank()||line.startsWith("#"))continue;
                String[] a=line.split("\\t");if(a.length!=5)throw new IOException("invalid atlas row");
                Point p=new Point(Integer.parseInt(a[0]),Integer.parseInt(a[1]));
                Site s=new Site(p,a[2],a[3],a[4]);
                switch(a[2]){case "road" -> roads.add(p);case "park" -> parks.add(s);case "building" -> buildings.add(s);default -> throw new IOException("invalid atlas type");}
            }
        }
        return new SurvivorCityAtlas(roads,parks,buildings);
    }
    int roadCount(){return roads.size();}
    List<Site> parks(){return parks;}
    List<Site> buildings(){return buildings;}
    boolean roadNear(Point p,int radius){
        for(int x=-radius;x<=radius;x++)for(int z=-radius;z<=radius;z++)if(roads.contains(p.shift(x,z)))return true;
        return false;
    }
    Point nearest(Point p,int max,Set<Point> blocked){
        Point best=null;int cost=max+1;
        for(Point q:roads){int d=q.distance(p);if(d<cost&&!blocked.contains(q)){cost=d;best=q;}}
        return best;
    }
    private record Node(Point p,int cost,int priority){}
    List<Point> route(Point start,Point end,Set<Point> blocked){
        if(start==null||end==null||!roads.contains(start)||!roads.contains(end))return List.of();
        PriorityQueue<Node> open=new PriorityQueue<>(Comparator.comparingInt(Node::priority));Map<Point,Integer> costs=new HashMap<>();Map<Point,Point> parents=new HashMap<>();
        costs.put(start,0);open.add(new Node(start,0,start.distance(end)));int expanded=0;
        while(!open.isEmpty()&&expanded++<6000){
            Node n=open.poll();if(n.cost()!=costs.getOrDefault(n.p(),Integer.MAX_VALUE))continue;
            if(n.p().equals(end)){ArrayList<Point> out=new ArrayList<>();for(Point p=end;p!=null;p=parents.get(p))out.add(p);Collections.reverse(out);return List.copyOf(out);}
            for(Point q:edges.getOrDefault(n.p(),List.of())){
                if(blocked.contains(q))continue;int cost=n.cost()+n.p().distance(q);
                if(cost>=costs.getOrDefault(q,Integer.MAX_VALUE))continue;
                costs.put(q,cost);parents.put(q,n.p());open.add(new Node(q,cost,cost+q.distance(end)));
            }
        }
        return List.of();
    }
}
