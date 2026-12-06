package com.timelapsedeon.mtfe.engine;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static com.timelapsedeon.mtfe.engine.FieldPlan.*;

class FieldPlanTest {
    @Test void sharesOnlyProvenAxesAndPreservesOrder() {
        var calls = new AtomicInteger();
        var leaf = new Leaf("xz", X | Z, p -> { calls.incrementAndGet(); return p.x() - p.z(); });
        var sum = new Binary(BinaryOp.ADD, leaf, leaf);
        var points = List.of(new Point(-16, 0, 16), new Point(-16, 10, 16),
                new Point(0, 0, 0), new Point(-16, 0, 16));
        var r = evaluate(List.of(sum, leaf), points);
        assertArrayEquals(new double[]{-64, -64, 0, -64}, r.values()[0]);
        assertArrayEquals(new double[]{-32, -32, 0, -32}, r.values()[1]);
        assertEquals(2, calls.get());
        assertEquals(2, r.stats().nativeLeafCalls());
        assertEquals(2, evaluate(List.of(leaf), points).stats().nativeLeafCalls());
        assertEquals(4, calls.get(), "no state shared across batches");
    }
    @Test void keepsSignedZeroAndLazyBranchSemantics() {
        var bad = new Leaf("unreachable", XYZ, p -> { throw new AssertionError(); });
        var choice = new Choice(new Constant(1), 0, 2, new Constant(-0.0), bad);
        var mul = new Binary(BinaryOp.MULTIPLY_ZERO_SHORT_CIRCUIT, new Constant(-0.0), bad);
        var result = evaluate(List.of(choice, mul), List.of(new Point(0, 0, 0))).values();
        assertEquals(Double.doubleToRawLongBits(-0.0), Double.doubleToRawLongBits(result[0][0]));
        assertEquals(Double.doubleToRawLongBits(0.0), Double.doubleToRawLongBits(result[1][0]));
    }
    @Test void exactDistinctCoordinatesAndDistinctLeafIdentity() {
        var a = new Leaf("noise", XYZ, p -> p.x() + p.y() * 2.0 + p.z() * 3.0);
        var b = new Leaf("noise", XYZ, p -> -a.sampler().sample(p));
        var p = List.of(new Point(Integer.MIN_VALUE, -1, Integer.MAX_VALUE), new Point(0, 0, 0),
                new Point(Integer.MIN_VALUE, 0, Integer.MAX_VALUE));
        var result = evaluate(List.of(a, b), p);
        assertEquals(6, result.stats().nativeLeafCalls());
        for (int i = 0; i < p.size(); i++) {
            assertEquals(Double.doubleToRawLongBits(a.sampler().sample(p.get(i))),
                    Double.doubleToRawLongBits(result.values()[0][i]));
            assertEquals(Double.doubleToRawLongBits(b.sampler().sample(p.get(i))),
                    Double.doubleToRawLongBits(result.values()[1][i]));
        }
    }
    @Test void batchBoundAndInvalidAxes() {
        assertThrows(IllegalArgumentException.class, () -> new Leaf("bad", 8, p -> 0));
        assertThrows(IllegalArgumentException.class, () -> evaluate(List.of(new Constant(0)),
                java.util.Collections.nCopies(MAX_BATCH + 1, new Point(0, 0, 0))));
    }
    @Test void explicitCoordinatesAndMarkerPreserveScalarSemantics() {
        var count = new AtomicInteger();
        var x = new Axis(X);
        var z = new Axis(Z);
        var noise = new NoiseSample(x, new Constant(0), z, (a,b,c) -> { count.incrementAndGet(); return a + c; });
        var marker = new ScalarMarker("interpolated", noise);
        var res = evaluate(List.of(marker), List.of(new Point(4, 0, 8), new Point(4, 16, 8)));
        assertArrayEquals(new double[]{12,12}, res.values()[0]);
        assertEquals(1, count.get());
    }
    @Test void dynamicClampAndReciprocalKeepSemantics() {
        var inverse = new Unary(UnaryOp.RECIPROCAL, new Constant(-0.0));
        var clamped = new Clamp(inverse, new Constant(-2.0), new Constant(3.0), true);
        var v = evaluate(List.of(inverse, clamped), List.of(new Point(0,0,0))).values();
        assertEquals(Double.NEGATIVE_INFINITY, v[0][0]);
        assertEquals(-2.0, v[1][0]);
    }
}
