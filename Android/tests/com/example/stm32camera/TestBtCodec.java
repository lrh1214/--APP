package com.example.stm32camera;
import java.nio.file.*;
import java.util.Arrays;
public class TestBtCodec {
    public static void main(String[] args) throws Exception {
        int[] c={0xf800,0x07e0,0x001f,0xffff};
        int[] e={224,28,3,255};
        byte[] src=new byte[FrameCodec.BYTES];
        for(int i=0;i<c.length;i++){
            for(int j=0;j<src.length;j+=2)FrameCodec.put(src,j,c[i]);
            byte[] reduced=BtCodec.reduce(src,30,40);
            for(byte b:reduced)if((b&255)!=e[i])throw new AssertionError();
        }
        byte[] raw=new byte[4800];
        for(int i=0;i<raw.length;i++)raw[i]=(byte)i;
        byte[] a=BtCodec.packet(2,60,80,42,raw);
        byte[] b=BtCodec.packet(2,30,40,43,BtCodec.reduce(src,30,40));
        byte[] ping=BtCodec.packet(1,0,0,44,new byte[0]);
        if(a[7]!=0||b[7]!=1||ping.length!=20)throw new AssertionError();
        if(args.length>0){Files.write(Path.of(args[0],"raw.bin"),a);Files.write(Path.of(args[0],"rle.bin"),b);Files.write(Path.of(args[0],"ping.bin"),ping);}
        System.out.println("Java Bluetooth codec PASS");
    }
}
