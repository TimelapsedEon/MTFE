package com.timelapsedeon.mtfe.engine;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class ExtendedFieldPlanTest {
    private static double run(FieldPlan.Node n,int x,int y,int z) {
        return FieldPlan.evaluate(List.of(n),List.of(new FieldPlan.Point(x,y,z))).values()[0][0];
    }
    @Test void boundPruningDoesNotTouchUnreachableBranch() {
        var poison=new FieldPlan.Leaf("not called",7,p->{throw new AssertionError();});
        assertEquals(2,run(new FieldPlan.BoundedExtremum(true,new FieldPlan.Constant(2),poison,1),0,0,0));
        assertEquals(-2,run(new FieldPlan.BoundedExtremum(false,new FieldPlan.Constant(-2),poison,-1),0,0,0));
        var negativeZero=new FieldPlan.BoundedExtremum(false,new FieldPlan.Constant(0.0),new FieldPlan.Constant(-0.0),0.0);
        assertEquals(Double.doubleToRawLongBits(-0.0),Double.doubleToRawLongBits(run(negativeZero,0,0,0)));
    }
    @Test void cubicAndExtrapolationUseFloatContract() {
        var curve=new FieldPlan.Spline(new FieldPlan.Axis(FieldPlan.X),new float[]{0,4},
                List.of(new FieldPlan.Constant(0),new FieldPlan.Constant(4)),new float[]{0,0});
        assertEquals(0,run(curve,-2,0,0));
        assertEquals(0.625,run(curve,1,0,0));
        assertEquals(2,run(curve,2,0,0));
        assertEquals(4,run(curve,10,0,0));
        assertThrows(IllegalArgumentException.class,()->new FieldPlan.Spline(new FieldPlan.Axis(1),new float[]{1,0},
                List.of(new FieldPlan.Constant(0),new FieldPlan.Constant(1)),new float[]{0,0}));
    }
    @Test void repeatedKnotKeepsUpperBoundSelection() {
        var curve=new FieldPlan.Spline(new FieldPlan.Axis(FieldPlan.X),new float[]{0,1,1,2},
                List.of(new FieldPlan.Constant(0),new FieldPlan.Constant(1),new FieldPlan.Constant(3),new FieldPlan.Constant(4)),new float[]{0,0,0,0});
        assertEquals(3,run(curve,1,0,0));
    }
    @Test void gradientClampsAndRetainsYDependency() {
        var n=new FieldPlan.Gradient(-64,320,2,-2);
        assertEquals(2,run(n,0,-65,0));
        assertEquals(0,run(n,0,128,0));
        assertEquals(-2,run(n,0,321,0));
        assertEquals(FieldPlan.Y,n.axes());
    }
}
