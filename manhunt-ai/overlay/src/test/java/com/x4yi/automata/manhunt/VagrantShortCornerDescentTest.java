package com.x4yi.automata.manhunt;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.math.AxisAlignedBB;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class VagrantShortCornerDescentTest {
    private static final AxisAlignedBB BODY=new AxisAlignedBB(.4,.2,.4,1,2,1);
    private static final class Corner implements VagrantCeilingSteering.Volume{
        boolean loaded=true,dry=true,ceiling=true,exitObstructed,narrowFloor;
        double floor=-1;
        public boolean loaded(AxisAlignedBB q){return loaded;}
        public boolean knownDry(AxisAlignedBB q){return loaded&&(dry||q.minY>=.2);}
        public List<AxisAlignedBB> collisions(AxisAlignedBB q){
            var bs=new ArrayList<AxisAlignedBB>();
            if(ceiling)bs.add(new AxisAlignedBB(-2,2,-2,3,3,3));
            bs.add(new AxisAlignedBB(1,1,-1,2,1.5,2));
            bs.add(new AxisAlignedBB(-1,1,1,2,1.5,2));
            bs.add(new AxisAlignedBB(-1,1,-1,2,1.5,0));
            bs.add(new AxisAlignedBB(narrowFloor?.55:-2,floor-1,-2,3,floor,3));
            if(exitObstructed)bs.add(new AxisAlignedBB(-1,1,-1,.4,1.3,2));
            return bs.stream().filter(b->b.intersects(q)).toList();
        }
    }
    @Test void leavesBothContactsWithShortClearanceAndFullDryFooting(){
        var v=new Corner();
        assertNull(VagrantCeilingSteering.plan(v,BODY));
        var direction=VagrantCeilingSteering.shortDrop(v,BODY);
        assertNotNull(direction);
        assertTrue(direction.x()<0&&direction.z()<0);
    }
    @Test void refusesDeepWetNarrowObstructedOrUnloadedFloor(){
        var v=new Corner();
        v.floor=-2;assertNull(VagrantCeilingSteering.shortDrop(v,BODY));v.floor=-1;
        v.dry=false;assertNull(VagrantCeilingSteering.shortDrop(v,BODY));v.dry=true;
        v.narrowFloor=true;assertNull(VagrantCeilingSteering.shortDrop(v,BODY));v.narrowFloor=false;
        v.exitObstructed=true;assertNull(VagrantCeilingSteering.shortDrop(v,BODY));v.exitObstructed=false;
        v.loaded=false;assertNull(VagrantCeilingSteering.shortDrop(v,BODY));v.loaded=true;
        v.ceiling=false;assertNull(VagrantCeilingSteering.shortDrop(v,BODY));
    }
}
