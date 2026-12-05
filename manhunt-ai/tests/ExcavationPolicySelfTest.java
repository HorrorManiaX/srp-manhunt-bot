package com.x4yi.automata.manhunt;
public final class ExcavationPolicySelfTest {
    public static void main(String[] args){
        for(int w=1;w<=8;w++)for(int h=1;h<=8;h++)for(int l=1;l<=8;l++){
            var seen=new java.util.HashSet<String>();int prev=h;
            for(int i=0;i<SurvivorExcavationPolicy.size(w,h,l);i++){
                int[] p=SurvivorExcavationPolicy.offset(i,w,h,l);
                if(p[0]<0||p[0]>=w||p[1]<0||p[1]>=h||p[2]<0||p[2]>=l||p[1]>prev||!seen.add(java.util.Arrays.toString(p)))throw new AssertionError("stream");
                prev=p[1];
            }
        }
        try{SurvivorExcavationPolicy.size(32,32,32);throw new AssertionError("volume");}catch(IllegalArgumentException expected){}
        System.out.println("ExcavationPolicySelfTest passed");
    }
}
