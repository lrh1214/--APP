package com.example.stm32camera;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import java.io.*;
import java.net.*;
final class WifiLink implements CameraLink {
    static final String HOST="192.168.4.1";
    static final int PORT=5008;
    volatile boolean hd;
    private volatile Socket socket;
    private volatile DataInputStream input;
    private volatile OutputStream output;
    private int seq=(int)System.nanoTime();
    int width(){return hd?240:120;}
    int height(){return hd?320:160;}
    void open(Context c) throws IOException {
        close();
        ConnectivityManager cm=(ConnectivityManager)c.getSystemService(Context.CONNECTIVITY_SERVICE);
        Socket s=null;
        for(Network n:cm.getAllNetworks()){
            NetworkCapabilities cap=cm.getNetworkCapabilities(n);
            if(cap!=null&&cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)){
                s=n.getSocketFactory().createSocket();break;
            }
        }
        if(s==null)throw new IOException("请先在系统设置连接 STM32_CAMERA 热点");
        socket=s;
        try{
            s.connect(new InetSocketAddress(HOST,PORT),5000);
            s.setSoTimeout(12000);s.setTcpNoDelay(true);
            input=new DataInputStream(s.getInputStream());output=s.getOutputStream();
            start();
        }catch(IOException|RuntimeException e){close();throw e;}
    }
    private void request(int type,int mode,byte[] rgb) throws IOException{
        OutputStream out=output;DataInputStream in=input;
        if(socket==null||out==null||in==null)throw new IOException("Wi-Fi 未连接");
        int id=++seq;
        out.write(WifiCodec.header(type,mode,rgb.length,id));
        if(rgb.length!=0)out.write(rgb);
        out.flush();
        byte[] a=new byte[12];in.readFully(a);
        int status=WifiCodec.ack(a,id);
        if(status==0)return;
        if(status==4)throw new IOException("ESP8266 已连接，但 SPI/READY 握手超时");
        if(status==2)throw new IOException("开发板 USB 或蓝牙模式正忙");
        if(status==5||status==1)throw new IOException("SPI 校验或应答失败，请检查接线");
        throw new IOException("Wi-Fi 协议错误："+status);
    }
    void sendAI(byte[] status) throws IOException {if(status.length!=4)throw new IOException("AI status size");request(5,0,status);}
    public void start() throws IOException {request(1,0,new byte[0]);}
    public void send(byte[] rgb) throws IOException {
        int mode=rgb.length==153600?1:0;
        if(rgb.length!=38400&&rgb.length!=153600)throw new IOException("分辨率不支持");
        request(2,mode,rgb);
    }
    public void stop(){try{if(socket!=null)request(3,0,new byte[0]);}catch(IOException|RuntimeException ignored){}}
    public void close(){
        Socket s=socket;socket=null;input=null;output=null;
        if(s!=null)try{s.close();}catch(IOException ignored){}
    }
}
