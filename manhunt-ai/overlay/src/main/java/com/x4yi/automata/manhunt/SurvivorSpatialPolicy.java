package com.x4yi.automata.manhunt;
/** Compact immutable collision geometry. Coordinates are local to the block. */
public final class SurvivorSpatialPolicy {
    private SurvivorSpatialPolicy(){}
    public static final byte LOW=9, STEP=10, WEST=11, EAST=12, NORTH=13, SOUTH=14, CEILING=15;
    public static byte shape(double x,double y,double z,double X,double Y,double Z){
        if(Y-y<=0||X-x<=0||Z-z<=0)return 0;
        if(Y-y>=.7&&X-x<=.25){if(X<=.251)return WEST;if(x>=.749)return EAST;}
        if(Y-y>=.7&&Z-z<=.25){if(Z<=.251)return NORTH;if(z>=.749)return SOUTH;}
        if(x<=.21&&X>=.79&&z<=.21&&Z>=.79){
            if(y>=.749&&Y>=.99)return CEILING;
            if(y<=.001&&Y<=.19)return LOW;
            if(y<=.001&&Y<=.60)return STEP;
        }
        return 0;
    }
    public static boolean panel(byte c){return c>=WEST&&c<=SOUTH;}
    public static boolean low(byte c){return c==LOW||c==STEP;}
    public static boolean blocksExit(byte c,int dx,int dz){
        return c==WEST&&dx<0||c==EAST&&dx>0||c==NORTH&&dz<0||c==SOUTH&&dz>0;
    }
    public static boolean crosses(byte from,byte to,int dx,int dz){
        return !blocksExit(from,dx,dz)&&!blocksExit(to,-dx,-dz);
    }
    public static int nodeBudget(boolean stressed,int failures){return stressed?4096:Math.min(32768,8192+Math.max(0,failures)*6144);}
    public static long timeBudget(boolean stressed,int failures){return stressed?35_000_000L:Math.min(320_000_000L,100_000_000L+Math.max(0,failures)*55_000_000L);}
}
