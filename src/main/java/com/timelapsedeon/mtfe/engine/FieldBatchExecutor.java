package com.timelapsedeon.mtfe.engine;

import java.util.*;

/**
 * Demand-driven regional evaluator. Dense arrays are indexed by projected coordinates,
 * not by chunk. Only demanded branches are evaluated. Large independent normal-noise
 * batches may use OpenCL; all other operations retain exact JVM arithmetic.
 * Diagnostic backend: no substitution of NoiseChunk context or interpolation.
 */
public final class FieldBatchExecutor {
    private static final long MAX_VALUES=1_048_576;
    private final OpenClNoiseBackend gpu;
    private final int gpuThreshold;
    private boolean gpuUnavailable;
    private long cpuSamples,gpuSamples,gpuDispatches,gpuFailures,splits,coordinateRequests,coordinateDuplicates;
    public record Counters(long cpuSamples,long gpuSamples,long gpuDispatches,long gpuFailures,long splits,long coordinateRequests,long coordinateDuplicates) {}
    public FieldBatchExecutor(OpenClNoiseBackend gpu,int gpuThreshold) {
        if(gpuThreshold<1 || gpuThreshold>FieldPlan.MAX_BATCH) throw new IllegalArgumentException("Invalid dispatch threshold");
        this.gpu=gpu; this.gpuThreshold=gpuThreshold;
    }
    public Counters counters() { return new Counters(cpuSamples,gpuSamples,gpuDispatches,gpuFailures,splits,coordinateRequests,coordinateDuplicates); }
    public FieldPlan.Result evaluate(List<FieldPlan.Node> roots,List<FieldPlan.Point> points) {
        if(points.size()>FieldPlan.MAX_BATCH || roots.size()>256) throw new IllegalArgumentException("Batch exceeds budget");
        var session=new Session(points);
        if(!session.preflight(roots)) {
            if(points.size()<2) throw new IllegalArgumentException("Graph exceeds batch storage budget");
            splits++;
            int mid=points.size()/2;
            var a=evaluate(roots,points.subList(0,mid));
            var b=evaluate(roots,points.subList(mid,points.size()));
            double[][] result=new double[roots.size()][points.size()];
            for(int i=0;i<roots.size();i++) {
                System.arraycopy(a.values()[i],0,result[i],0,mid);
                System.arraycopy(b.values()[i],0,result[i],mid,points.size()-mid);
            }
            var sa=a.stats(); var sb=b.stats();
            return new FieldPlan.Result(result,new FieldPlan.Stats(sa.hits()+sb.hits(),sa.evaluations()+sb.evaluations(),sa.nativeLeafCalls()+sb.nativeLeafCalls()));
        }
        double[][] result=new double[roots.size()][points.size()];
        int[] all=new int[points.size()];
        for(int i=0;i<all.length;i++) all[i]=i;
        for(int i=0;i<roots.size();i++) {
            var root=roots.get(i);
            session.ensure(root,all);
            for(int j=0;j<all.length;j++) result[i][j]=session.value(root,j);
        }
        return new FieldPlan.Result(result,new FieldPlan.Stats(session.hits,session.evaluations,session.leafCalls));
    }
    private double[] sample(FieldPlan.NoiseSampler sampler,double[] coords) {
        coordinateRequests+=coords.length/3;
        // Deduplicate only known deterministic seeded samplers, not arbitrary callbacks.
        if(sampler instanceof SeededNoise.Session && coords.length>=384){
            var compact=CoordinateBatch.of(coords);
            coordinateDuplicates+=coords.length/3-compact.uniqueCount();
            return compact.expand(sampleUnique(sampler,compact.unique()));
        }
        return sampleUnique(sampler,coords);
    }
    private double[] sampleUnique(FieldPlan.NoiseSampler sampler,double[] coords){
        int n=coords.length/3;
        if(gpu!=null && !gpuUnavailable && n>=gpuThreshold && sampler instanceof SeededNoise.Session seeded) {
            try {
                double[] result=gpu.evaluate(seeded.state(),coords);
                gpuDispatches++; gpuSamples+=n;
                return result;
            } catch(RuntimeException | LinkageError e) {
                gpuFailures++; gpuUnavailable=true; // never retry a failed driver during this executor's lifetime
            }
        }
        double[] result=new double[n];
        for(int i=0;i<n;i++) result[i]=sampler.sample(coords[i*3],coords[i*3+1],coords[i*3+2]);
        cpuSamples+=n;
        return result;
    }
    private record Projection(int[] ids,int[] representatives) {}
    private static final class Cache {
        final Projection projection;
        final double[] values;
        final BitSet valid=new BitSet();
        Cache(Projection p) { projection=p; values=new double[p.representatives.length]; }
    }
    private static final class Indices {
        int[] values=new int[16];
        int size;
        void add(int x) { if(size==values.length) values=Arrays.copyOf(values,size*2); values[size++]=x; }
        int[] array() { return Arrays.copyOf(values,size); }
    }
    private final class Session {
        final List<FieldPlan.Point> points;
        final Projection[] projections=new Projection[8];
        final IdentityHashMap<FieldPlan.Node,Cache> caches=new IdentityHashMap<>();
        long hits,evaluations,leafCalls;
        Session(List<FieldPlan.Point> points) { this.points=points; }
        Projection projection(int axes) {
            var old=projections[axes];
            if(old!=null) return old;
            Map<FieldPlan.Point,Integer> map=new HashMap<>();
            int[] ids=new int[points.size()];
            var reps=new Indices();
            for(int i=0;i<points.size();i++) {
                var key=points.get(i).project(axes);
                Integer id=map.get(key);
                if(id==null) { id=map.size(); map.put(key,id); reps.add(i); }
                ids[i]=id;
            }
            return projections[axes]=new Projection(ids,reps.array());
        }
        boolean preflight(List<FieldPlan.Node> roots) {
            Set<FieldPlan.Node> seen=Collections.newSetFromMap(new IdentityHashMap<>());
            Deque<FieldPlan.Node> todo=new ArrayDeque<>(roots);
            long entries=0;
            while(!todo.isEmpty()) {
                var n=todo.pop();
                if(!seen.add(n)) continue;
                if(seen.size()>32768) throw new IllegalArgumentException("Graph exceeds node limit");
                entries+=projection(n.axes()).representatives.length;
                if(entries>MAX_VALUES) return false;
                switch(n) {
                    case FieldPlan.NoiseSample s -> {todo.push(s.x());todo.push(s.y());todo.push(s.z());}
                    case FieldPlan.Unary u -> todo.push(u.input());
                    case FieldPlan.Binary b -> {todo.push(b.left());todo.push(b.right());}
                    case FieldPlan.BoundedExtremum b -> {todo.push(b.left());todo.push(b.right());}
                    case FieldPlan.Clamp c -> {todo.push(c.input());todo.push(c.min());todo.push(c.max());}
                    case FieldPlan.Choice c -> {todo.push(c.input());todo.push(c.inside());todo.push(c.outside());}
                    case FieldPlan.ScalarMarker m -> todo.push(m.wrapped());
                    case FieldPlan.Spline s -> {todo.push(s.coordinate());todo.addAll(s.values());}
                    case FieldPlan.WeirdNoise w -> todo.push(w.rarity());
                    case FieldPlan.CoordinateShift s -> {todo.push(s.input());todo.push(s.dx());todo.push(s.dy());todo.push(s.dz());}
                    default -> {}
                }
            }
            return true;
        }
        Cache cache(FieldPlan.Node n) { return caches.computeIfAbsent(n,k->new Cache(projection(k.axes()))); }
        double value(FieldPlan.Node n,int point) {
            var c=cache(n); int id=c.projection.ids[point];
            if(!c.valid.get(id)) throw new IllegalStateException("Undemanded graph value");
            return c.values[id];
        }
        void store(Cache c,int point,double v) { int id=c.projection.ids[point];c.values[id]=v;c.valid.set(id); }
        void ensure(FieldPlan.Node n,int[] requested) {
            if(requested.length==0) return;
            var c=cache(n);
            var pending=new Indices();
            var seen=new BitSet();
            for(int p:requested) {
                int id=c.projection.ids[p];
                if(!c.valid.get(id) && !seen.get(id)) {seen.set(id);pending.add(c.projection.representatives[id]);}
            }
            int[] missing=pending.array();
            hits+=requested.length-missing.length; evaluations+=missing.length;
            if(missing.length==0) return;
            switch(n) {
                case FieldPlan.Constant k -> {for(int p:missing) store(c,p,k.value());}
                case FieldPlan.Axis a -> {for(int p:missing){var v=points.get(p);store(c,p,switch(a.axes()){case FieldPlan.X->v.x();case FieldPlan.Y->v.y();default->v.z();});}}
                case FieldPlan.Leaf l -> {for(int p:missing) store(c,p,l.sampler().sample(points.get(p)));leafCalls+=missing.length;}
                case FieldPlan.ScalarMarker m -> {ensure(m.wrapped(),missing);for(int p:missing) store(c,p,value(m.wrapped(),p));}
                case FieldPlan.CoordinateShift s -> {
                    ensure(s.dx(),missing);ensure(s.dy(),missing);ensure(s.dz(),missing);
                    var shifted=new ArrayList<FieldPlan.Point>(missing.length);
                    for(int p:missing) shifted.add(s.shifted(points.get(p),value(s.dx(),p),value(s.dy(),p),value(s.dz(),p)));
                    // A separate coordinate domain is necessary; never alias original point indices.
                    var transformed=FieldBatchExecutor.this.evaluate(List.of(s.input()),shifted);
                    hits+=transformed.stats().hits(); evaluations+=transformed.stats().evaluations(); leafCalls+=transformed.stats().nativeLeafCalls();
                    for(int i=0;i<missing.length;i++) store(c,missing[i],transformed.values()[0][i]);
                }
                case FieldPlan.Gradient g -> {
                    for(int p:missing) {
                        double t=((double)points.get(p).y()-g.fromY())/((double)g.toY()-g.fromY());
                        store(c,p,t<0?g.fromValue():t>1?g.toValue():g.fromValue()+t*(g.toValue()-g.fromValue()));
                    }
                }
                case FieldPlan.NoiseSample s -> {
                    ensure(s.x(),missing);ensure(s.y(),missing);ensure(s.z(),missing);
                    double[] coords=new double[missing.length*3];
                    for(int i=0;i<missing.length;i++) {
                        int p=missing[i];coords[i*3]=value(s.x(),p);coords[i*3+1]=value(s.y(),p);coords[i*3+2]=value(s.z(),p);
                    }
                    var out=sample(s.sampler(),coords);
                    for(int i=0;i<missing.length;i++) store(c,missing[i],out[i]);
                    leafCalls+=missing.length;
                }
                case FieldPlan.WeirdNoise w -> {
                    ensure(w.rarity(),missing);
                    double[] coords=new double[missing.length*3],rarity=new double[missing.length];
                    for(int i=0;i<missing.length;i++) {
                        int p=missing[i];double v=value(w.rarity(),p);
                        double d=w.type2()?(v<-.75?.5:v<-.5?.75:v<.5?1:v<.75?2:3):(v<-.5?.75:v<0?1:v<.5?1.5:2);
                        var pos=points.get(p);rarity[i]=d;
                        coords[i*3]=pos.x()/d;coords[i*3+1]=pos.y()/d;coords[i*3+2]=pos.z()/d;
                    }
                    var out=sample(w.sampler(),coords);
                    for(int i=0;i<missing.length;i++) store(c,missing[i],rarity[i]*Math.abs(out[i]));
                    leafCalls+=missing.length;
                }
                case FieldPlan.Unary u -> {
                    ensure(u.input(),missing);
                    for(int p:missing) {
                        double v=value(u.input(),p);
                        store(c,p,switch(u.op()){
                            case ABS->Math.abs(v);case SQUARE->v*v;case CUBE->v*v*v;
                            case HALF_NEGATIVE->v>0?v:v*.5;case QUARTER_NEGATIVE->v>0?v:v*.25;
                            case RECIPROCAL->1.0/v;
                            case SQUEEZE->{double d=v<-1?-1:Math.min(v,1);yield d/2-d*d*d/24;}
                        });
                    }
                }
                case FieldPlan.Binary b -> {
                    ensure(b.left(),missing);
                    var right=new Indices();
                    for(int p:missing) if(b.op()!=FieldPlan.BinaryOp.MULTIPLY_ZERO_SHORT_CIRCUIT || value(b.left(),p)!=0.0) right.add(p);
                    ensure(b.right(),right.array());
                    for(int p:missing) {
                        double a=value(b.left(),p);
                        store(c,p,switch(b.op()){
                            case ADD->a+value(b.right(),p);case MULTIPLY->a*value(b.right(),p);
                            case MULTIPLY_ZERO_SHORT_CIRCUIT->a==0?0.0:a*value(b.right(),p);
                            case MIN->Math.min(a,value(b.right(),p));case MAX->Math.max(a,value(b.right(),p));
                        });
                    }
                }
                case FieldPlan.BoundedExtremum b -> {
                    ensure(b.left(),missing);var right=new Indices();
                    for(int p:missing) {double a=value(b.left(),p);if(!(b.maximum()?a>b.rightBound():a<b.rightBound())) right.add(p);}
                    ensure(b.right(),right.array());
                    for(int p:missing) {
                        double a=value(b.left(),p);
                        store(c,p,(b.maximum()?a>b.rightBound():a<b.rightBound())?a:
                            b.maximum()?Math.max(a,value(b.right(),p)):Math.min(a,value(b.right(),p)));
                    }
                }
                case FieldPlan.Clamp k -> {
                    ensure(k.input(),missing);ensure(k.min(),missing);ensure(k.max(),missing);
                    for(int p:missing) {
                        double v=value(k.input(),p),lo=value(k.min(),p),hi=value(k.max(),p);
                        store(c,p,k.mathMinMax()?Math.min(Math.max(v,lo),hi):v<lo?lo:Math.min(v,hi));
                    }
                }
                case FieldPlan.Choice k -> {
                    ensure(k.input(),missing);var yes=new Indices();var no=new Indices();
                    for(int p:missing) {double v=value(k.input(),p);(v>=k.minInclusive()&&v<k.maxExclusive()?yes:no).add(p);}
                    int[] in=yes.array(),out=no.array();ensure(k.inside(),in);ensure(k.outside(),out);
                    for(int p:in) store(c,p,value(k.inside(),p));
                    for(int p:out) store(c,p,value(k.outside(),p));
                }
                case FieldPlan.Spline s -> spline(c,s,missing);
            }
        }
        private void spline(Cache cache,FieldPlan.Spline s,int[] missing) {
            ensure(s.coordinate(),missing);
            float[] locations=s.locations(),derivatives=s.derivatives();
            int[] starts=new int[missing.length];
            int last=locations.length-1;
            Map<FieldPlan.Node,Indices> demands=new IdentityHashMap<>();
            for(int k=0;k<missing.length;k++) {
                int p=missing[k];float x=(float)value(s.coordinate(),p);
                int lo=0,hi=locations.length;
                while(lo<hi) {int mid=(lo+hi)>>>1;if(x<locations[mid]) hi=mid;else lo=mid+1;}
                int i=starts[k]=lo-1;
                demands.computeIfAbsent(s.values().get(Math.max(0,i)),ignored->new Indices()).add(p);
                if(i>=0 && i<last) demands.computeIfAbsent(s.values().get(i+1),ignored->new Indices()).add(p);
            }
            for(var e:demands.entrySet()) ensure(e.getKey(),e.getValue().array());
            for(int k=0;k<missing.length;k++) {
                int p=missing[k],i=starts[k];float x=(float)value(s.coordinate(),p);
                if(i<0 || i==last) {
                    int end=i<0?0:last;float v=(float)value(s.values().get(end),p);
                    store(cache,p,derivatives[end]==0?v:v+derivatives[end]*(x-locations[end]));
                } else {
                    float a=locations[i],b=locations[i+1],width=b-a,t=(x-a)/width;
                    float va=(float)value(s.values().get(i),p),vb=(float)value(s.values().get(i+1),p);
                    float delta=vb-va,left=derivatives[i]*width-delta,right=-derivatives[i+1]*width+delta;
                    store(cache,p,lerp(t,va,vb)+t*(1.0f-t)*lerp(t,left,right));
                }
            }
        }
        private static float lerp(float t,float a,float b) {return a+t*(b-a);}
    }
}
