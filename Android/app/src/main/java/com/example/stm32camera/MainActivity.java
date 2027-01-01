package com.example.stm32camera;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import java.util.ArrayList;
import java.util.Set;
import android.app.PendingIntent;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.hardware.usb.*;
import android.media.Image;
import android.media.ImageReader;
import android.os.*;
import android.util.Size;
import android.view.*;
import android.widget.*;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainActivity extends Activity {
    private static final String USB_PERMISSION="com.example.stm32camera.USB_PERMISSION";
    private static final int CAMERA_PERMISSION=10, BT_PERMISSION=11;
    private UsbManager usbManager;
    private final UsbLink usbLink=new UsbLink();
    private final BtLink btLink=new BtLink();
    private final WifiLink wifiLink=new WifiLink();
    private volatile CameraLink link=usbLink;
    private volatile boolean connecting;
    private HandlerThread cameraThread,usbThread;
    private Handler cameraHandler,usbHandler;
    private volatile boolean connected,streaming,foreground;
    private volatile int generation;
    private final AtomicBoolean sending=new AtomicBoolean();
    private volatile long lastSend;
    // 三个独立工作通道：camera 采集+预览；usb 负责USB/BT/Wi-Fi；ai 负责模型。
    private HandlerThread aiThread;
    private Handler aiHandler;
    private FaceEngine faceEngine; // 仅 AI 线程访问
    private final AtomicBoolean aiBusy=new AtomicBoolean(),previewPending=new AtomicBoolean();
    private volatile boolean aiMode,localOnly,front,sessionAI,sessionNetwork;
    private volatile boolean enrollPending, aiFailed;
    private volatile FaceEngine.Result result;
    private volatile long resultAt;
    private long lastPreview,lastAI;
    private TextView aiInfo;
    private Button modeButton,localButton,frontButton,enrollButton,clearButton;
    private View faceOverlay;
    private volatile int frames;private volatile long started;
    private int previewFrames;private long lastStats;
    private CameraDevice camera;
    private CameraCaptureSession capture;
    private ImageReader reader;
    private int rotation;
    private TextView status,counter;
    private ImageView preview;
    private Button connectButton,btButton,wifiButton,qualityButton,testButton,startButton,stopButton;
    private final BroadcastReceiver receiver=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){
            UsbDevice d=i.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            if(USB_PERMISSION.equals(i.getAction())){
                if(!foreground)return;
                if(i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED,false)&&UsbLink.matches(d))openUsb(d);
                else say("USB 授权未通过");
            }else if(UsbManager.ACTION_USB_DEVICE_DETACHED.equals(i.getAction())&&UsbLink.matches(d)&&link==usbLink){
                stopAll(true);say("USB 已拔出");
            }
        }
    };
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        usbManager=(UsbManager)getSystemService(USB_SERVICE);
        cameraThread=new HandlerThread("camera");cameraThread.start();cameraHandler=new Handler(cameraThread.getLooper());
        aiThread=new HandlerThread("face-ai");aiThread.start();aiHandler=new Handler(aiThread.getLooper());
        usbThread=new HandlerThread("usb");usbThread.start();usbHandler=new Handler(usbThread.getLooper());
        IntentFilter f=new IntentFilter(USB_PERMISSION);f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(receiver,f,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver,f);
        buildUi();
    }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView text(String s,int size,int color){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);return t;
    }
    private Button button(String s,Runnable r){
        Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setOnClickListener(v->r.run());return b;
    }
    private void buildUi(){
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18),dp(16),dp(18),dp(12));root.setBackgroundColor(0xFFF0F4F5);
        TextView title=text("STM32 Camera V9",23,0xFF132E3A);title.setTypeface(null,Typeface.BOLD);
        root.addView(title);
        status=text("请选择 USB、蓝牙或 Wi-Fi（先连接 STM32_CAMERA 热点）",14,0xFF335563);status.setPadding(0,dp(10),0,dp(6));root.addView(status);
        counter=text("Wi-Fi 120×160 / 240×320",13,0xFF335563);root.addView(counter);
        preview=new ImageView(this);preview.setBackgroundColor(0xFF10242C);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setImageBitmap(Bitmap.createBitmap(FrameCodec.W,FrameCodec.H,Bitmap.Config.ARGB_8888));
        LinearLayout.LayoutParams pp=new LinearLayout.LayoutParams(-1,0,1);pp.topMargin=dp(12);pp.bottomMargin=dp(12);
        FrameLayout holder=new FrameLayout(this);
        holder.addView(preview,new FrameLayout.LayoutParams(-1,-1));
        faceOverlay=new View(this){
            private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas c){
                FaceEngine.Result r=result;
                if(!streaming||!sessionAI||r==null||r.box==null||SystemClock.elapsedRealtime()-resultAt>2000)return;
                float w=Math.min(getWidth(),getHeight()*0.75f),h=w/0.75f;
                float x=(getWidth()-w)/2,y=(getHeight()-h)/2;
                paint.setColor(r.state==FaceEngine.MATCH?0xFF49D69B:0xFFFFC857);
                paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(2));
                c.drawRect(x+r.box.left*w,y+r.box.top*h,x+r.box.right*w,y+r.box.bottom*h,paint);
            }
        };
        holder.addView(faceOverlay,new FrameLayout.LayoutParams(-1,-1));
        root.addView(holder,pp);
        aiInfo=text("AI 仅供演示；无活体检测",13,0xFF335563);root.addView(aiInfo);
        LinearLayout aiRow=new LinearLayout(this);
        modeButton=button("模式：图传",()->{aiMode=!aiMode;if(aiMode&&link!=wifiLink)localOnly=true;updateButtons();});
        localButton=button("本机/联机",()->{localOnly=!localOnly;updateButtons();});
        frontButton=button("摄像头：后",()->{front=!front;updateButtons();});
        aiRow.addView(modeButton,new LinearLayout.LayoutParams(0,-2,1));
        aiRow.addView(localButton,new LinearLayout.LayoutParams(0,-2,1));
        aiRow.addView(frontButton,new LinearLayout.LayoutParams(0,-2,1));root.addView(aiRow);
        LinearLayout enrollRow=new LinearLayout(this);
        enrollButton=button("录入本人",()->new AlertDialog.Builder(this).setTitle("录入人脸模板")
            .setMessage("仅录入本人或明确同意的人。特征在本机加密保存，不保存照片。保持正脸、单人并靠近摄像头，然后确认。")
            .setPositiveButton("同意并录入",(d,i)->{if(streaming&&sessionAI){enrollPending=true;aiInfo.setText("等待下一次识别采样…");}})
            .setNegativeButton("取消",null).show());
        clearButton=button("清空模板",()->new AlertDialog.Builder(this).setTitle("删除所有录入模板？")
            .setPositiveButton("删除",(d,i)->{result=null;resultAt=0;enrollPending=false;aiHandler.post(()->{
                try{
                    if(faceEngine!=null)faceEngine.clear();
                    else {
                        if(!getSharedPreferences("face_demo",0).edit().clear().commit())throw new Exception("删除失败");
                        java.security.KeyStore ks=java.security.KeyStore.getInstance("AndroidKeyStore");ks.load(null);ks.deleteEntry(FaceEngine.KEY);
                    }
                    runOnUiThread(()->aiInfo.setText("模板已清空"));
                }catch(Exception e){runOnUiThread(()->aiInfo.setText("清空失败："+e.getMessage()));}
            });}).setNegativeButton("取消",null).show());
        enrollRow.addView(enrollButton,new LinearLayout.LayoutParams(0,-2,1));enrollRow.addView(clearButton,new LinearLayout.LayoutParams(0,-2,1));root.addView(enrollRow);
        LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);
        connectButton=button("连接 USB",this::findUsb);
        btButton=button("连接蓝牙",this::findBluetooth);
        wifiButton=button("连接 Wi-Fi",this::openWifi);
        row.addView(connectButton,new LinearLayout.LayoutParams(0,-2,1));row.addView(btButton,new LinearLayout.LayoutParams(0,-2,1));
        row.addView(wifiButton,new LinearLayout.LayoutParams(0,-2,1));root.addView(row);
        LinearLayout toolsRow=new LinearLayout(this);toolsRow.setOrientation(LinearLayout.HORIZONTAL);
        testButton=button("发送彩条",this::testPattern);
        qualityButton=button("画质",()->{
            if(link==wifiLink)wifiLink.hd=!wifiLink.hd;
            else if(link==btLink){
                if(btLink.width==30){btLink.width=60;btLink.height=80;}
                else{btLink.width=30;btLink.height=40;}
            }
            updateButtons();
        });
        toolsRow.addView(testButton,new LinearLayout.LayoutParams(0,-2,1));toolsRow.addView(qualityButton,new LinearLayout.LayoutParams(0,-2,1));root.addView(toolsRow);
        LinearLayout row2=new LinearLayout(this);row2.setOrientation(LinearLayout.HORIZONTAL);
        startButton=button("开始摄像头",this::requestCamera);
        stopButton=button("停止传输",()->{stopAll(false);say("已停止传输");});
        row2.addView(startButton,new LinearLayout.LayoutParams(0,-2,1));row2.addView(stopButton,new LinearLayout.LayoutParams(0,-2,1));root.addView(row2);
        setContentView(root);updateButtons();
    }
    private void say(String s){runOnUiThread(()->{if(!isFinishing()){status.setText(s);updateButtons();}});}
    private void updateButtons(){
        connectButton.setEnabled(!streaming&&!connecting);
        btButton.setEnabled(!streaming&&!connecting);
        wifiButton.setEnabled(!streaming&&!connecting);
        qualityButton.setEnabled(connected&&link!=usbLink&&!streaming&&!connecting);
        qualityButton.setText(link==wifiLink?("Wi-Fi "+wifiLink.width()+"×"+wifiLink.height()):link==btLink?("蓝牙 "+btLink.width+"×"+btLink.height):"USB 120×160");
        
        testButton.setEnabled(connected&&!streaming&&!connecting);
        modeButton.setEnabled(!streaming&&!connecting);
        modeButton.setText(aiMode?"模式：人脸":"模式：图传");
        localButton.setEnabled(!streaming&&!connecting);
        localButton.setText(localOnly?"仅本机":"联机");
        frontButton.setEnabled(!streaming&&!connecting);frontButton.setText(front?"摄像头：前":"摄像头：后");
        enrollButton.setEnabled(streaming&&sessionAI&&!aiFailed);
        clearButton.setEnabled(!streaming&&!connecting);
        startButton.setEnabled(!streaming&&!connecting&&(localOnly||connected)&&(!aiMode||localOnly||link==wifiLink));
        stopButton.setEnabled((streaming||connected)&&!connecting);
    }
    @Override protected void onStart(){super.onStart();foreground=true;}
    @Override protected void onStop(){foreground=false;stopAll(true);super.onStop();}
    @Override protected void onDestroy(){
        unregisterReceiver(receiver);
        cameraThread.quitSafely();usbThread.quitSafely();aiThread.quitSafely();super.onDestroy();
    }
    private void findUsb(){
        UsbDevice found=null;
        for(UsbDevice d:usbManager.getDeviceList().values())if(UsbLink.matches(d)){found=d;break;}
        if(found==null){say("未找到 CAFE:F103。确认 OTG、USB/CAN 跳帽及新固件");return;}
        if(usbManager.hasPermission(found)){openUsb(found);return;}
        PendingIntent p=PendingIntent.getBroadcast(this,0,new Intent(USB_PERMISSION).setPackage(getPackageName()),PendingIntent.FLAG_IMMUTABLE);
        usbManager.requestPermission(found,p);
    }
    @SuppressWarnings("MissingPermission")
    private void findBluetooth(){
        if(Build.VERSION.SDK_INT>=31&&checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT},BT_PERMISSION);return;
        }
        BluetoothAdapter a=BluetoothAdapter.getDefaultAdapter();
        if(a==null){say("本手机不支持蓝牙");return;}
        try{
            if(!a.isEnabled()){say("请先在系统设置打开蓝牙并配对模块");return;}
            Set<BluetoothDevice> paired=a.getBondedDevices();
            if(paired.isEmpty()){say("请先在手机系统蓝牙设置配对 HC05 / HC06");return;}
            ArrayList<BluetoothDevice> devices=new ArrayList<>(paired);
            String[] names=new String[devices.size()];
            for(int i=0;i<names.length;i++){
                BluetoothDevice d=devices.get(i);
                names[i]=(d.getName()==null?"未知设备":d.getName())+"  "+d.getAddress();
            }
            new AlertDialog.Builder(this).setTitle("选择已配对的串口蓝牙模块")
                .setItems(names,(d,i)->openBluetooth(devices.get(i))).setNegativeButton("取消",null).show();
        }catch(SecurityException e){say("蓝牙授权失败");}
    }
    private void openBluetooth(BluetoothDevice d){
        final int token=++generation;
        connecting=true;connected=false;say("正在连接蓝牙并测试串口握手…");
        new Handler(Looper.getMainLooper()).postDelayed(()->{
            if(connecting&&generation==token)new Thread(btLink::close,"bt-cancel").start();
        },15000);
        usbHandler.post(()->{
            try{
                link.stop();link.close();link=btLink;
                if(!foreground||generation!=token)return;
                btLink.open(d);
                if(!foreground||generation!=token){btLink.close();return;}
                connected=true;say("蓝牙握手成功，可以发送彩条");
            }catch(Exception e){connected=false;btLink.close();say("蓝牙连接失败："+e.getMessage());}
            finally{connecting=false;runOnUiThread(this::updateButtons);}
        });
    }
    private void openWifi(){
        final int token=++generation;
        connecting=true;connected=false;say("正在连接 Wi-Fi 192.168.4.1 并检查 SPI…");
        usbHandler.post(()->{
            try{
                link.stop();link.close();link=wifiLink;
                if(!foreground||generation!=token)return;
                wifiLink.open(this);
                if(!foreground||generation!=token){wifiLink.close();return;}
                connected=true;say("Wi-Fi / SPI 握手成功，可以发送彩条");
            }catch(Exception e){connected=false;wifiLink.close();say("Wi-Fi 连接失败："+e.getMessage());}
            finally{connecting=false;runOnUiThread(this::updateButtons);}
        });
    }
    private void openUsb(UsbDevice d){
        final int token=++generation;
        connecting=true;connected=false;say("正在连接 USB…");
        usbHandler.post(()->{
            try{
                link.stop();link.close();link=usbLink;usbLink.open(usbManager,d);
                if(!foreground||generation!=token){link.close();return;}
                connected=true;say("USB 已连接，可以发送彩条或开始摄像头");
            }catch(Exception e){connected=false;link.close();say("连接失败："+e.getMessage());}
            finally{connecting=false;runOnUiThread(this::updateButtons);}
        });
    }
    private void testPattern(){
        if(!connected)return;
        final int token=++generation;
        sessionAI=false;result=null;streaming=true;updateButtons();
        usbHandler.post(()->{
            if(token!=generation||!foreground)return;
            try{
                byte[] rgb=link==wifiLink?FrameCodec.testPattern(wifiLink.width(),wifiLink.height()):FrameCodec.testPattern();
                link.start();link.send(rgb);show(rgb);
                say("彩条已成功显示。按停止传输可返回触摸画板");
            }catch(Exception e){if(token==generation)usbFailure(e);}
        });
    }
    private void requestCamera(){
        if(!localOnly&&!connected){say("先连接设备或选择仅本机");return;}
        if(aiMode&&!localOnly&&link!=wifiLink){say("联机 AI 需要 V9 Wi-Fi 固件");return;}
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.CAMERA},CAMERA_PERMISSION);
        }else beginCamera();
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){
        super.onRequestPermissionsResult(r,p,g);
        if(r==CAMERA_PERMISSION&&g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED&&foreground)beginCamera();
        else if(r==CAMERA_PERMISSION)say("需要摄像头权限");
        else if(r==BT_PERMISSION){if(g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED) findBluetooth();else say("需要附近设备权限");}
    }
    private void beginCamera(){
        if(!foreground||(!localOnly&&!connected))return;
        final int token=++generation;
        sessionAI=aiMode;sessionNetwork=!localOnly;
        result=null;resultAt=0;enrollPending=false;aiFailed=false;
        streaming=true;updateButtons();frames=0;previewFrames=0;lastStats=0;lastSend=0;lastPreview=0;lastAI=0;started=SystemClock.elapsedRealtime();
        aiHandler.post(()->{if(faceEngine!=null)faceEngine.reset();});
        say("正在启动摄像头…");
        // 预览立即启动，不需要等网络握手。网络任务必须排在后续发包之前。
        if(sessionNetwork)usbHandler.post(()->{
            if(generation!=token||!foreground)return;
            try{link.start();}catch(Exception e){if(token==generation)usbFailure(e);}
        });
        cameraHandler.post(()->openCamera(token));
    }
    private static Size selectSize(Size[] sizes){
        Size best=null;double bestScore=Double.MAX_VALUE;
        if(sizes==null)return null;
        for(Size z:sizes){
            int w=z.getWidth(),h=z.getHeight();
            if(w<=0||h<=0)continue;
            double score=Math.abs((double)w/h-4.0/3)*100000+Math.abs((long)w*h-640L*480);
            if(w>1280||h>960)score+=1e7;
            if(score<bestScore){bestScore=score;best=z;}
        }
        return best;
    }
    @SuppressWarnings("MissingPermission")
    private void openCamera(int token){
        if(token!=generation||!streaming||!foreground)return;
        closeCamera();
        try{
            CameraManager m=(CameraManager)getSystemService(CAMERA_SERVICE);
            String picked=null;CameraCharacteristics ch=null;
            for(String id:m.getCameraIdList()){
                CameraCharacteristics x=m.getCameraCharacteristics(id);
                Integer facing=x.get(CameraCharacteristics.LENS_FACING);
                if(facing!=null&&facing==(front?CameraCharacteristics.LENS_FACING_FRONT:CameraCharacteristics.LENS_FACING_BACK)){picked=id;ch=x;break;}
            }
            if(ch==null)throw new IllegalStateException("找不到所选摄像头");
            StreamConfigurationMap map=ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size size=map==null?null:selectSize(map.getOutputSizes(ImageFormat.YUV_420_888));
            if(size==null)throw new IllegalStateException("没有 YUV_420_888 输出");
            Integer sensor=ch.get(CameraCharacteristics.SENSOR_ORIENTATION);
            rotation=sensor==null?90:sensor;
            reader=ImageReader.newInstance(size.getWidth(),size.getHeight(),ImageFormat.YUV_420_888,3);
            reader.setOnImageAvailableListener(r->onImage(r,token),cameraHandler);
            m.openCamera(picked,new CameraDevice.StateCallback(){
                public void onOpened(CameraDevice c){
                    if(token!=generation||!streaming||!foreground){c.close();return;}
                    camera=c;
                    try{
                        CaptureRequest.Builder b=c.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        b.addTarget(reader.getSurface());
                        b.set(CaptureRequest.CONTROL_MODE,CaptureRequest.CONTROL_MODE_AUTO);
                        c.createCaptureSession(Collections.singletonList(reader.getSurface()),new CameraCaptureSession.StateCallback(){
                            public void onConfigured(CameraCaptureSession s){
                                if(token!=generation||!streaming){s.close();return;}
                                capture=s;
                                try{s.setRepeatingRequest(b.build(),null,cameraHandler);say(sessionAI?"本机人脸识别演示（非门锁鉴权）":sessionNetwork?"预览与图传独立运行":"本机预览中");}
                                catch(Exception e){cameraFailure(e,token);}
                            }
                            public void onConfigureFailed(CameraCaptureSession s){s.close();cameraFailure(new Exception("摄像头会话配置失败"),token);}
                        },cameraHandler);
                    }catch(Exception e){cameraFailure(e,token);}
                }
                public void onDisconnected(CameraDevice c){c.close();cameraFailure(new Exception("摄像头断开"),token);}
                public void onError(CameraDevice c,int error){c.close();cameraFailure(new Exception("Camera2 错误 "+error),token);}
            },cameraHandler);
        }catch(Exception e){cameraFailure(e,token);}
    }
    private FrameCodec.Plane plane(Image.Plane p){return new FrameCodec.Plane(p.getBuffer(),p.getRowStride(),p.getPixelStride());}
    private void onImage(ImageReader r,int token){
        Image image=null;boolean acquired=false,posted=false;
        try{
            image=r.acquireLatestImage();
            if(image==null||token!=generation||!streaming||!foreground)return;
            long now=SystemClock.elapsedRealtime();
            Image.Plane[] ps=image.getPlanes();Rect rect=image.getCropRect();
            FrameCodec.Plane y=plane(ps[0]),u=plane(ps[1]),v=plane(ps[2]);
            // 预览不再受 sending 控制：即便 Wi-Fi/蓝牙 等待应答，也能显示最新图像。
            if(now-lastPreview>=66&&previewPending.compareAndSet(false,true)){
                lastPreview=now;
                try{
                    byte[] rgb=FrameCodec.convert(y,u,v,rect.left,rect.top,rect.width(),rect.height(),rotation,360,480);
                    Bitmap b=Bitmap.createBitmap(FrameCodec.toArgb(rgb),360,480,Bitmap.Config.ARGB_8888);
                    if(sessionAI&&!aiFailed&&now-lastAI>=500&&aiBusy.compareAndSet(false,true)){
                        lastAI=now;
                        final boolean enroll=enrollPending;enrollPending=false;
                        if(!aiHandler.post(()->{
                            try{
                                if(token!=generation||!streaming)return;
                                if(faceEngine==null)faceEngine=new FaceEngine(this);
                                FaceEngine.Result found=faceEngine.analyze(b,enroll);
                                if(token==generation&&streaming){
                                    result=found;resultAt=SystemClock.elapsedRealtime();
                                    runOnUiThread(()->{if(token==generation){aiInfo.setText(found.message);faceOverlay.invalidate();}});
                                }
                            }catch(Exception|LinkageError e){
                                if(token==generation){result=null;resultAt=0;aiFailed=true;
                                    runOnUiThread(()->{if(token==generation){aiInfo.setText("AI 初始化/推理失败："+e.getMessage()+"，请停止并重试");updateButtons();}});}
                            }finally{aiBusy.set(false);}
                        }))aiBusy.set(false);
                    }
                    runOnUiThread(()->{
                        try{if(token==generation&&foreground){
                            preview.setImageBitmap(b);faceOverlay.invalidate();previewFrames++;
                            long t=SystemClock.elapsedRealtime();
                            if(t-lastStats>=1000){
                                lastStats=t;double seconds=Math.max(0.001,(t-started)/1000.0);
                                String sent=sessionNetwork?String.format(java.util.Locale.US," | %s %.1f/s",sessionAI?"状态应答":"图传应答",frames/seconds):" | 仅本机";
                                counter.setText(String.format(java.util.Locale.US,"预览 %.1f FPS",previewFrames/seconds)+sent);
                            }
                        }}
                        finally{previewPending.set(false);}
                    });
                }catch(Exception e){previewPending.set(false);throw e;}
            }
            if(!sessionNetwork)return;
            // AI 模式仅发送状态（每约1秒），不发送全图。旧结果超过两秒视为无结果。
            if(now-lastSend<(sessionAI?1000:link==wifiLink?67:200)||!sending.compareAndSet(false,true))return;
            acquired=true;lastSend=now;
            final boolean ai=sessionAI;
            final FaceEngine.Result found=result;
            final byte[] payload;
            if(ai)payload=found!=null&&now-resultAt<=2000?found.packet():new byte[4];
            else{
                int w=link==wifiLink?wifiLink.width():FrameCodec.W,h=link==wifiLink?wifiLink.height():FrameCodec.H;
                payload=FrameCodec.convert(y,u,v,rect.left,rect.top,rect.width(),rect.height(),rotation,w,h);
            }
            posted=usbHandler.post(()->{
                try{
                    if(token!=generation||!streaming||!foreground)return;
                    if(ai)wifiLink.sendAI(payload);else link.send(payload);
                    if(token==generation)frames++;
                }catch(Exception e){if(token==generation)usbFailure(e);}
                finally{sending.set(false);}
            });
        }catch(Exception e){cameraFailure(e,token);}
        finally{
            if(image!=null)image.close();
            if(acquired&&!posted)sending.set(false);
        }
    }
    private void show(byte[] data){
        if(link==btLink)data=BtCodec.preview(data,btLink.width,btLink.height);
        int w=data.length==153600?240:FrameCodec.W,h=data.length==153600?320:FrameCodec.H;
        Bitmap b=Bitmap.createBitmap(FrameCodec.toArgb(data),w,h,Bitmap.Config.ARGB_8888);
        runOnUiThread(()->{if(foreground)preview.setImageBitmap(b);});
    }
    private void closeCamera(){
        if(capture!=null){capture.close();capture=null;}
        if(camera!=null){camera.close();camera=null;}
        if(reader!=null){reader.close();reader=null;}
    }
    private void cameraFailure(Exception e,int token){
        if(token!=generation)return;
        runOnUiThread(()->{if(token==generation){stopAll(false);say("摄像头错误："+e.getMessage());}});
    }
    private void usbFailure(Exception e){
        generation++;streaming=false;connected=false;sending.set(false);result=null;enrollPending=false;
        link.stop();link.close();cameraHandler.post(this::closeCamera);
        say("传输失败："+e.getMessage()+"，请重新连接");
    }
    private void stopAll(boolean closeUsb){
        generation++;streaming=false;result=null;enrollPending=false;
        if(closeUsb){
            connected=false;
            if(connecting&&link==btLink)new Thread(btLink::close,"bt-cancel").start();
            if(link==wifiLink)new Thread(wifiLink::close,"wifi-cancel").start();
        }
        if(cameraHandler!=null)cameraHandler.post(this::closeCamera);
        if(usbHandler!=null)usbHandler.post(()->{link.stop();if(closeUsb)link.close();sending.set(false);});
        if(connectButton!=null)runOnUiThread(this::updateButtons);
    }
}
