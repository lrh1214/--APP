package com.example.stm32camera;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.os.SystemClock;
import java.io.*;
import java.nio.*;
import java.util.UUID;
final class BtLink implements CameraLink {
    private static final UUID SPP=UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private volatile BluetoothSocket socket;
    private volatile InputStream in; private volatile OutputStream out;
    private int seq=(int)SystemClock.elapsedRealtime();
    volatile int width=30,height=40;
    @SuppressWarnings("MissingPermission")
    void open(BluetoothDevice d) throws IOException {
        close();
        BluetoothSocket s=d.createRfcommSocketToServiceRecord(SPP);
        socket=s;
        try{s.connect();in=s.getInputStream();out=s.getOutputStream();start();}
        catch(IOException|RuntimeException e){close();throw e;}
    }
    private void request(int type,int w,int h,byte[] data,int timeout) throws IOException {
        InputStream input=in; OutputStream output=out;
        if(socket==null||output==null||input==null)throw new IOException("蓝牙未连接");
        int id=++seq;
        byte[] packet=BtCodec.packet(type,w,h,id,data);
        output.write(packet);output.flush();
        long deadline=SystemClock.elapsedRealtime()+timeout;
        byte[] a=new byte[8];int n=0;
        while(SystemClock.elapsedRealtime()<deadline){
            if(input.available()==0){SystemClock.sleep(5);continue;}
            int b=input.read();if(b<0)throw new IOException("蓝牙已断开");
            if(n<3){
                int expected="BAK".charAt(n);
                if(b==expected)a[n++]=(byte)b;
                else {n=b=='B'?1:0;if(n==1)a[0]='B';}
            }else{
                a[n++]=(byte)b;
                if(n==8){
                    if(ByteBuffer.wrap(a,4,4).order(ByteOrder.LITTLE_ENDIAN).getInt()==id){
                        if(a[3]==1)throw new IOException("蓝牙帧校验失败");
                        if(a[3]==2)throw new IOException("开发板 USB 模式正忙");
                        if(a[3]!=0)throw new IOException("蓝牙会话已结束");
                        return;
                    }
                    n=0;
                }
            }
        }
        throw new IOException("蓝牙应答超时，请检查 UART 波特率和 TXD/RXD 接线");
    }
    public void start() throws IOException{request(1,0,0,new byte[0],4000);}
    public void send(byte[] rgb) throws IOException{
        int w=width,h=height;request(2,w,h,BtCodec.reduce(rgb,w,h),15000);
    }
    public void stop(){try{if(socket!=null)request(3,0,0,new byte[0],1500);}catch(IOException ignored){}}
    public void close(){BluetoothSocket s=socket;socket=null;if(s!=null)try{s.close();}catch(IOException ignored){}in=null;out=null;}
}
