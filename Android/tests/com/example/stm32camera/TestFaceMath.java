package com.example.stm32camera;
public final class TestFaceMath {
    public static void main(String[] args){
        float[] x={3,4},y={6,8},z={-4,3};
        FaceMath.normalize(x);FaceMath.normalize(y);FaceMath.normalize(z);
        if(Math.abs(FaceMath.cosine(x,y)-1)>1e-6||Math.abs(FaceMath.cosine(x,z))>1e-6)throw new AssertionError();
        try{FaceMath.normalize(new float[]{0,0});throw new AssertionError();}catch(IllegalArgumentException expected){}
        System.out.println("PASS FaceMath normalize, cosine and invalid vector");
    }
}
