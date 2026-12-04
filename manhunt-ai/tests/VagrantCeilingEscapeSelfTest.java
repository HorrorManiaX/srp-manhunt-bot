package com.x4yi.automata.manhunt;

final class VagrantCeilingEscapeSelfTest {
    private static void must(boolean condition,String name){if(!condition)throw new AssertionError(name);}
    public static void main(String[] args){
        must(VagrantCeilingEscape.nativeLift(.15000000000000002,0,0),"observed lift signature");
        must(!VagrantCeilingEscape.nativeLift(-.0784,0,0),"normal falling ignored");
        must(!VagrantCeilingEscape.nativeLift(.15,.13,0),"normal climb motion ignored");
        var heading=VagrantCeilingEscape.select((dx,dz)->Math.abs(dx)<1e-8&&dz<0);
        must(heading!=null&&heading.z()<0,"leave the captured south stone contact northwards");
        must(VagrantCeilingEscape.select((dx,dz)->false)==null,"no action across an unsafe landing");
        for(double yaw:new double[]{0,45,90,179,-90,-177}){
            double r=Math.toRadians(yaw);
            var input=VagrantCeilingEscape.input(heading,yaw);
            double x=input.x()*Math.cos(r)-input.z()*Math.sin(r);
            double z=input.z()*Math.cos(r)+input.x()*Math.sin(r);
            must(Math.abs(x)<1e-8&&z<-.2&&z>=-.45,"low ordinary movement input independent of facing");
        }
        must(VagrantCeilingEscape.floor(4.200000047,false),"observed 4.2-block normal landing");
        must(!VagrantCeilingEscape.floor(4.51,false)&&!VagrantCeilingEscape.floor(1,true),"reject deep or dangerous shafts");
        System.out.println("VagrantCeilingEscapeSelfTest: passed");
    }
}
