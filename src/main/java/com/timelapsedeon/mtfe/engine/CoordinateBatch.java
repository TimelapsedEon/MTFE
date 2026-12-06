package com.timelapsedeon.mtfe.engine;

import java.util.Arrays;

/** Exact coordinate compression after transformations. Raw bits, including signed zero, are keys. */
public final class CoordinateBatch {
    private final double[] unique;
    private final int[] remap;
    private CoordinateBatch(double[] unique,int[] remap){this.unique=unique;this.remap=remap;}
    public static CoordinateBatch of(double[] coords){
        if(coords.length%3!=0||coords.length/3>OpenClNoiseBackend.MAX_POINTS)throw new IllegalArgumentException("Invalid coordinate batch");
        int n=coords.length/3;
        int size=1;while(size<2*n)size*=2;
        int[] slots=new int[size],map=new int[n];
        Arrays.fill(slots,-1);
        double[] compact=new double[coords.length];
        int count=0;
        for(int i=0;i<n;i++){
            int off=i*3;
            long x=Double.doubleToRawLongBits(coords[off]),y=Double.doubleToRawLongBits(coords[off+1]),z=Double.doubleToRawLongBits(coords[off+2]);
            int slot=(int)mix(mix(x)^Long.rotateLeft(mix(y),21)^Long.rotateLeft(mix(z),42))&(size-1);
            while(slots[slot]>=0){
                int j=slots[slot]*3;
                if(Double.doubleToRawLongBits(compact[j])==x&&Double.doubleToRawLongBits(compact[j+1])==y&&Double.doubleToRawLongBits(compact[j+2])==z)break;
                slot=(slot+1)&(size-1);
            }
            if(slots[slot]<0){
                slots[slot]=count;
                System.arraycopy(coords,off,compact,count*3,3);
                count++;
            }
            map[i]=slots[slot];
        }
        return new CoordinateBatch(count==n?coords:Arrays.copyOf(compact,count*3),count==n?null:map);
    }
    private static long mix(long x){x^=x>>>33;x*=0xff51afd7ed558ccdL;x^=x>>>33;x*=0xc4ceb9fe1a85ec53L;return x^(x>>>33);}
    public double[] unique(){return unique;}
    public int uniqueCount(){return unique.length/3;}
    public double[] expand(double[] values){
        if(values.length!=uniqueCount())throw new IllegalArgumentException("Wrong result size");
        if(remap==null)return values;
        double[] out=new double[remap.length];
        for(int i=0;i<out.length;i++)out[i]=values[remap[i]];
        return out;
    }
}
