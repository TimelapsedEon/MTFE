package com.timelapsedeon.mtfe.engine;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class CoordinateShiftTest {
    @Test void shiftedDomainsAreIndependentAndNarrowTowardZero() {
        var x=new FieldPlan.Axis(FieldPlan.X); var y=new FieldPlan.Axis(FieldPlan.Y);
        var input=new FieldPlan.Binary(FieldPlan.BinaryOp.ADD,x,new FieldPlan.Binary(FieldPlan.BinaryOp.MULTIPLY,y,new FieldPlan.Constant(100)));
        var root=new FieldPlan.CoordinateShift(input,new FieldPlan.Constant(.75),new FieldPlan.Constant(-.75),new FieldPlan.Constant(0));
        var points=List.of(new FieldPlan.Point(-2,2,0),new FieldPlan.Point(2,-2,0),new FieldPlan.Point(-2,2,0));
        var scalar=FieldPlan.evaluate(List.of(root,input),points);
        var batched=new FieldBatchExecutor(null,512).evaluate(List.of(root,input),points);
        assertArrayEquals(new double[]{99,-198,99},scalar.values()[0]);
        assertArrayEquals(new double[]{198,-198,198},scalar.values()[1]);
        assertArrayEquals(scalar.values()[0],batched.values()[0]);
        assertArrayEquals(scalar.values()[1],batched.values()[1]);
    }
    @Test void allShiftsReadOriginalPosition() {
        var x=new FieldPlan.Axis(FieldPlan.X);var y=new FieldPlan.Axis(FieldPlan.Y);
        var root=new FieldPlan.CoordinateShift(y,new FieldPlan.Constant(100),x,new FieldPlan.Constant(0));
        var points=List.of(new FieldPlan.Point(4,8,0));
        assertEquals(12,FieldPlan.evaluate(List.of(root),points).values()[0][0]);
        assertEquals(12,new FieldBatchExecutor(null,1).evaluate(List.of(root),points).values()[0][0]);
    }
}
