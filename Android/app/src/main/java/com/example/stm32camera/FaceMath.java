package com.example.stm32camera;
/** 纯 Java 数学函数，可在电脑上单元测试，不需要 Android 或模型。 */
final class FaceMath {
    static void normalize(float[] a){
        double sum=0;for(float v:a)sum+=(double)v*v;
        if(Double.isNaN(sum)||Double.isInfinite(sum)||sum<1e-12)throw new IllegalArgumentException("无效人脸特征");
        double n=Math.sqrt(sum);for(int i=0;i<a.length;i++)a[i]=(float)(a[i]/n);
    }
    static float cosine(float[] a,float[] b){
        if(a.length!=b.length)throw new IllegalArgumentException("维度不符");
        double s=0;for(int i=0;i<a.length;i++)s+=(double)a[i]*b[i];
        return (float)Math.max(-1,Math.min(1,s));
    }
}
