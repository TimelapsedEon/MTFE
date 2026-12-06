package com.timelapsedeon.mtfe.engine;

import java.util.*;

/**
 * A bounded regional corner lattice. Each horizontal column is allocated once, even
 * for adjacent or duplicate chunk requests. No Minecraft chunk is generated here.
 * Point coordinates are absolute; the grid is a storage layout, not interpolation.
 */
public final class RegionalLattice {
    public static final int MAX_CHUNKS = 64, MAX_POINTS = 262144;
    public record Chunk(int x, int z) {}
    private record Column(int x, int z) {}
    private final int stepXZ, minY, stepY, verticalCount;
    private final List<Chunk> chunks;
    private final List<Column> columns;
    private final Map<Column,Integer> columnIndices;
    private final long independentPoints;

    public RegionalLattice(Collection<Chunk> requests, int stepXZ, int minY, int height, int stepY) {
        Objects.requireNonNull(requests);
        if (requests.isEmpty() || requests.size()>MAX_CHUNKS || stepXZ<1 || 16%stepXZ!=0
                || height<1 || stepY<1 || height%stepY!=0)
            throw new IllegalArgumentException("Invalid lattice dimensions or request count");
        Math.addExact(minY,height);
        this.stepXZ=stepXZ; this.minY=minY; this.stepY=stepY;
        verticalCount=Math.addExact(height/stepY,1);
        chunks=List.copyOf(new LinkedHashSet<>(requests));
        int width=16/stepXZ+1;
        independentPoints=Math.multiplyExact((long)chunks.size()*width*width,verticalCount);
        if (independentPoints>MAX_POINTS) throw new IllegalArgumentException("Lattice exceeds point budget");
        Map<Column,Integer> index=new LinkedHashMap<>();
        for (Chunk c:chunks) {
            int bx=Math.multiplyExact(c.x(),16), bz=Math.multiplyExact(c.z(),16);
            for (int dx=0;dx<=16;dx+=stepXZ) for (int dz=0;dz<=16;dz+=stepXZ) {
                Column column=new Column(Math.addExact(bx,dx),Math.addExact(bz,dz));
                index.computeIfAbsent(column,k->index.size());
            }
        }
        columns=List.copyOf(index.keySet());
        columnIndices=Map.copyOf(index);
    }
    public List<Chunk> chunks() { return chunks; }
    public long independentPoints() { return independentPoints; }
    public int pointCount() { return Math.multiplyExact(columns.size(),verticalCount); }
    public int verticalCount() { return verticalCount; }
    public int horizontalCount() { return 16/stepXZ+1; }
    public FieldPlan.Point point(int index) {
        Objects.checkIndex(index,pointCount());
        Column c=columns.get(index/verticalCount);
        return new FieldPlan.Point(c.x(),minY+(index%verticalCount)*stepY,c.z());
    }
    public int index(Chunk chunk,int ix,int iy,int iz) {
        Objects.checkIndex(ix,horizontalCount()); Objects.checkIndex(iz,horizontalCount());
        Objects.checkIndex(iy,verticalCount);
        if (!chunks.contains(chunk)) throw new IllegalArgumentException("Chunk not requested");
        Integer col=columnIndices.get(new Column(Math.addExact(Math.multiplyExact(chunk.x(),16),ix*stepXZ),
                Math.addExact(Math.multiplyExact(chunk.z(),16),iz*stepXZ)));
        if(col==null) throw new IllegalStateException("Missing column");
        return col*verticalCount+iy;
    }
    public record Result(double[][] fields,FieldPlan.Stats stats) {}
    /** Bounded batch dispatch; unique sample slots are never evaluated twice per root. */
    public Result evaluate(List<FieldPlan.Node> roots) { return evaluate(roots,FieldPlan::evaluate); }
    public Result evaluate(List<FieldPlan.Node> roots,java.util.function.BiFunction<List<FieldPlan.Node>,List<FieldPlan.Point>,FieldPlan.Result> executor) {
        Objects.requireNonNull(executor);
        Objects.requireNonNull(roots);
        if(roots.isEmpty() || roots.size()>16 || (long)roots.size()*pointCount()>1_048_576)
            throw new IllegalArgumentException("Field output exceeds budget");
        double[][] fields=new double[roots.size()][pointCount()];
        long hits=0, evaluations=0, leafCalls=0;
        for(int offset=0;offset<pointCount();offset+=FieldPlan.MAX_BATCH) {
            int n=Math.min(FieldPlan.MAX_BATCH,pointCount()-offset);
            List<FieldPlan.Point> batch=new ArrayList<>(n);
            for(int i=0;i<n;i++) batch.add(point(offset+i));
            var result=executor.apply(roots,batch);
            for(int i=0;i<roots.size();i++) System.arraycopy(result.values()[i],0,fields[i],offset,n);
            hits+=result.stats().hits(); evaluations+=result.stats().evaluations(); leafCalls+=result.stats().nativeLeafCalls();
        }
        return new Result(fields,new FieldPlan.Stats(hits,evaluations,leafCalls));
    }
}
