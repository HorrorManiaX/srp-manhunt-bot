package com.x4yi.automata.manhunt;
final class SurvivorFarmPolicy {
    enum Action { NONE,HARVEST,PLANT,FERTILIZE }
    static int size(int r){if(r<1||r>24)throw new IllegalArgumentException("radius");int side=2*r+1;return side*side*7;}
    static boolean inArea(int x,int y,int z,int r){return Math.abs(y)<=3&&((long)x*x+(long)z*z<=(long)r*r);}
    static int[] offset(int i,int r){int n=size(r),side=2*r+1;if(i<0||i>=n)throw new IllegalArgumentException("index");return new int[]{i%side-r,i/(side*side)-3,(i/side)%side-r};}
}
