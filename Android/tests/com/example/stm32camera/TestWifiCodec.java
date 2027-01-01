package com.example.stm32camera;
import java.nio.*;
import java.nio.file.*;
public class TestWifiCodec {
    static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        byte[] a=FrameCodec.testPattern(240,320),b=WifiCodec.header(2,1,a.length,42);
        check(a.length==153600&&FrameCodec.toArgb(a).length==76800);
        ByteBuffer q=ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        check(q.getInt()==0x314e3857&&q.get()==2&&q.get()==1&&q.getShort()==0&&q.getInt()==153600&&q.getInt()==42);
        ByteBuffer ai=ByteBuffer.wrap(WifiCodec.header(5,0,4,45)).order(ByteOrder.LITTLE_ENDIAN);
        check(ai.getInt()==0x314e3857&&ai.get()==5&&ai.get()==0&&ai.getShort()==0&&ai.getInt()==4&&ai.getInt()==45);
        byte[] ack={'W','8','N','A',42,0,0,0,0,0,0,0};
        check(WifiCodec.ack(ack,42)==0&&WifiCodec.ack(ack,43)==-1);
        // Full resolution really samples alternating source columns, not pixel replication.
        ByteBuffer y=ByteBuffer.allocate(240*320),u=ByteBuffer.allocate(120*160),v=ByteBuffer.allocate(120*160);
        for(int i=0;i<y.capacity();i++)y.put(i,(byte)((i%2==0)?16:235));
        for(int i=0;i<u.capacity();i++){u.put(i,(byte)128);v.put(i,(byte)128);}
        byte[] rgb=FrameCodec.convert(new FrameCodec.Plane(y,240,1),new FrameCodec.Plane(u,120,1),new FrameCodec.Plane(v,120,1),0,0,240,320,0,240,320);
        int[] pixels=FrameCodec.toArgb(rgb);check(pixels[0]==0xff000000&&pixels[1]==0xffffffff);
        if(args.length>0){Path p=Path.of(args[0]);Files.write(p.resolve("wifi-net-header.bin"),b);Files.write(p.resolve("wifi-hd-pattern.bin"),a);}
        System.out.println("PASS V8 Java header, ACK, native 240x320 pattern and sampling");
    }
}
