package com.example.stm32camera;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.RectF;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.opencv.android.OpenCVLoader;
import org.opencv.android.Utils;
import org.opencv.core.*;
import org.opencv.imgproc.Imgproc;
import org.opencv.objdetect.FaceDetectorYN;
import org.opencv.objdetect.FaceRecognizerSF;
import org.json.*;
import java.io.*;
import java.security.KeyStore;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** 手机端离线推理。只在 AI 工作线程调用，不占用摄像头或网络线程。
 * YuNet 检测位置和五点；SFace 对齐并提取特征；余弦相似度比较本机录入模板。
 * 注意：没有活体检测，绝不是实际门锁鉴权。 */
final class FaceEngine {
    static final int NONE=0, UNKNOWN=1, MATCH=2, MULTIPLE=3;
    static final float THRESHOLD=0.50f; // 实验阈值，不是准确率或概率
    static final String KEY="v9_face_template_key";
    private final Context context;
    private final FaceDetectorYN detector;
    private final FaceRecognizerSF recognizer;
    private final ArrayList<float[]> templates=new ArrayList<>();
    private int previousSlot=0, streak=0;
    static final class Result {
        final int state,score,slot; final RectF box; final String message;
        Result(int state,int score,int slot,RectF box,String message){
            this.state=state;this.score=score;this.slot=slot;this.box=box;this.message=message;
        }
        byte[] packet(){return new byte[]{(byte)state,(byte)score,(byte)slot,0};}
    }
    FaceEngine(Context c) throws Exception {
        context=c.getApplicationContext();
        if(!OpenCVLoader.initLocal())throw new IOException("OpenCV 初始化失败");
        detector=FaceDetectorYN.create(asset("face_detection_yunet_2023mar.onnx"),"",new Size(320,320),0.90f,0.3f,5000);
        recognizer=FaceRecognizerSF.create(asset("face_recognition_sface_2021dec.onnx"),"");
        load();
    }
    private String asset(String name) throws IOException{
        File f=new File(context.getFilesDir(),name);
        if(!f.exists()){
            File tmp=new File(context.getFilesDir(),name+".tmp");
            try(InputStream in=context.getAssets().open(name);OutputStream out=new FileOutputStream(tmp)){
                byte[] b=new byte[16384];int n;while((n=in.read(b))!=-1)out.write(b,0,n);
            }
            if(!tmp.renameTo(f))throw new IOException("模型文件写入失败");
        }
        return f.getAbsolutePath();
    }
    private javax.crypto.SecretKey key() throws Exception{
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
        if(!ks.containsAlias(KEY)){
            KeyGenerator g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
            g.init(new KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            return g.generateKey();
        }
        return (javax.crypto.SecretKey)ks.getKey(KEY,null);
    }
    // 只保留加密后的特征向量，不保存人脸照片。录入编号由模板在数组中的位置决定。
    private void load() throws Exception{
        String stored=context.getSharedPreferences("face_demo",0).getString("data",null);
        if(stored==null)return;
        byte[] all=Base64.decode(stored,Base64.NO_WRAP);
        if(all.length<29)throw new IOException("模板文件损坏，请清空应用数据");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Arrays.copyOf(all,12)));
        JSONArray arr=new JSONArray(new String(cipher.doFinal(Arrays.copyOfRange(all,12,all.length)),java.nio.charset.StandardCharsets.UTF_8));
        if(arr.length()>20)throw new IOException("模板数量异常");
        for(int i=0;i<arr.length();i++){
            JSONArray v=arr.getJSONArray(i);if(v.length()!=128)throw new IOException("模板维度异常");
            float[] a=new float[128];for(int j=0;j<a.length;j++)a[j]=(float)v.getDouble(j);
            FaceMath.normalize(a);templates.add(a);
        }
    }
    private void save() throws Exception{
        JSONArray arr=new JSONArray();
        for(float[] a:templates){JSONArray v=new JSONArray();for(float x:a)v.put((double)x);arr.put(v);}
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key());
        byte[] iv=cipher.getIV(), enc=cipher.doFinal(arr.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        if(iv.length!=12)throw new IOException("加密 IV 异常");
        byte[] all=new byte[iv.length+enc.length];System.arraycopy(iv,0,all,0,iv.length);System.arraycopy(enc,0,all,iv.length,enc.length);
        if(!context.getSharedPreferences("face_demo",0).edit().putString("data",Base64.encodeToString(all,Base64.NO_WRAP)).commit())
            throw new IOException("模板保存失败");
    }
    void clear() throws Exception{
        if(!context.getSharedPreferences("face_demo",0).edit().clear().commit())throw new IOException("清除失败");
        templates.clear();reset();
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);ks.deleteEntry(KEY);
    }
    void reset(){previousSlot=0;streak=0;}
    Result analyze(Bitmap bitmap,boolean enroll) throws Exception{
        Mat rgba=new Mat(), bgr=new Mat(), faces=new Mat(), aligned=new Mat(), feature=new Mat(), face=null;
        try{
            Utils.bitmapToMat(bitmap,rgba);Imgproc.cvtColor(rgba,bgr,Imgproc.COLOR_RGBA2BGR);
            detector.setInputSize(bgr.size());detector.detect(bgr,faces);
            if(faces.rows()==0){reset();return new Result(NONE,0,0,null,"未检测到人脸");}
            if(faces.rows()!=1){reset();return new Result(MULTIPLE,0,0,null,"请仅保留一张人脸");}
            float[] f=new float[15];faces.get(0,0,f);
            RectF box=new RectF(f[0]/bitmap.getWidth(),f[1]/bitmap.getHeight(),
                (f[0]+f[2])/bitmap.getWidth(),(f[1]+f[3])/bitmap.getHeight());
            if(f[2]<80||f[3]<80){reset();return new Result(UNKNOWN,0,0,box,"请靠近摄像头");}
            face=faces.row(0);recognizer.alignCrop(bgr,face,aligned);recognizer.feature(aligned,feature);
            float[] vector=new float[(int)feature.total()];feature.get(0,0,vector);
            if(vector.length!=128)throw new IOException("SFace 特征维度错误");
            FaceMath.normalize(vector);
            if(enroll){
                reset();
                if(templates.size()>=20)return new Result(UNKNOWN,0,0,box,"模板已满（20个）");
                templates.add(vector);
                try{save();}catch(Exception e){templates.remove(templates.size()-1);throw e;}
                return new Result(UNKNOWN,0,0,box,"已录入编号 "+templates.size()+"，请再次面对摄像头");
            }
            float best=-1;int slot=0;
            for(int i=0;i<templates.size();i++){
                float sim=FaceMath.cosine(vector,templates.get(i));
                if(sim>best){best=sim;slot=i+1;}
            }
            int score=Math.round(100*Math.max(0,Math.min(1,best)));
            // 连续三次同一候选才显示匹配，避免单帧波动；不代表活体检测。
            if(slot!=0&&best>=THRESHOLD){
                if(slot==previousSlot)streak++;else{previousSlot=slot;streak=1;}
                if(streak>=3)return new Result(MATCH,score,slot,box,"匹配编号 "+slot+" · 相似度 "+score+"/100");
                return new Result(UNKNOWN,score,0,box,"正在确认 "+streak+"/3");
            }
            reset();return new Result(UNKNOWN,score,0,box,templates.isEmpty()?"尚未录入模板":"陌生人 · 相似度 "+score+"/100");
        }finally{
            if(face!=null)face.release();feature.release();aligned.release();faces.release();bgr.release();rgba.release();
        }
    }
}
