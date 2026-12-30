package com.openai.pocodualcam;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.projection.MediaProjectionManager;
import android.os.*;
import android.util.Size;
import android.view.*;
import android.widget.*;
import java.util.Collections;
import java.util.Set;

public class MainActivity extends Activity implements TextureView.SurfaceTextureListener {
    private static final int REQ_PERMS=10, REQ_CAPTURE=11;
    private static final String STOPPED="com.openai.pocodualcam.RECORDING_STOPPED";
    private static final String ERROR="com.openai.pocodualcam.RECORDING_ERROR";
    private FrameLayout pipFrame;
    private TextureView rearView, frontView;
    private LinearLayout controls;
    private TextView status;
    private Button action;
    private CameraManager manager;
    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private CameraDevice rearCamera, frontCamera;
    private CameraCaptureSession rearSession, frontSession;
    private android.view.Surface rearSurface, frontSurface;
    private String rearId, frontId;
    private Size rearSize, frontSize;
    private boolean camerasRequested, rearReady, frontReady, recording;
    private BroadcastReceiver receiver;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        immersive();
        manager=(CameraManager)getSystemService(CAMERA_SERVICE);
        buildUi();
        rearView.setSurfaceTextureListener(this);
        frontView.setSurfaceTextureListener(this);
        receiver=new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                recording=false;
                controls.setVisibility(View.VISIBLE);
                status.setText(ERROR.equals(i.getAction())
                    ? "Запись не удалась. Проверьте разрешения и свободное место."
                    : "Видео сохранено в Movies/DualCam.");
                action.setText("Начать запись MP4");
            }
        };
        IntentFilter f=new IntentFilter(); f.addAction(STOPPED); f.addAction(ERROR);
        if(Build.VERSION.SDK_INT>=33) registerReceiver(receiver,f,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver,f);
    }

    private void buildUi() {
        FrameLayout root=new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        rearView=new TextureView(this);
        root.addView(rearView,new FrameLayout.LayoutParams(-1,-1));
        pipFrame=new FrameLayout(this);
        int w=(int)(getResources().getDisplayMetrics().widthPixels*.31f);
        FrameLayout.LayoutParams pp=new FrameLayout.LayoutParams(w,(int)(w*1.25f),Gravity.TOP|Gravity.END);
        pp.setMargins(0,dp(42),dp(14),0);
        root.addView(pipFrame,pp);
        frontView=new TextureView(this);
        pipFrame.addView(frontView,new FrameLayout.LayoutParams(-1,-1));

        controls=new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(dp(20),dp(18),dp(20),dp(18));
        controls.setBackgroundColor(0xCC101014);
        FrameLayout.LayoutParams cp=new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);
        cp.setMargins(dp(16),0,dp(16),dp(24));
        root.addView(controls,cp);
        TextView title=new TextView(this);
        title.setText("POCO DualCam"); title.setTextColor(Color.WHITE);
        title.setTextSize(23); title.setGravity(Gravity.CENTER);
        controls.addView(title,new LinearLayout.LayoutParams(-1,-2));
        status=new TextView(this);
        status.setText("Задняя камера на весь экран, фронтальная — PiP. Итог — один MP4 со звуком.");
        status.setTextColor(0xFFE0E0E0); status.setTextSize(14); status.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-1,-2);
        sp.setMargins(0,dp(10),0,dp(14)); controls.addView(status,sp);
        action=new Button(this); action.setText("Разрешить камеру и микрофон");
        controls.addView(action,new LinearLayout.LayoutParams(-1,-2));
        action.setOnClickListener(v->mainButton());
        TextView note=new TextView(this);
        note.setText("Во время записи остановка — через уведомление POCO DualCam.");
        note.setTextColor(0xFFBDBDC5); note.setTextSize(12); note.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams np=new LinearLayout.LayoutParams(-1,-2);
        np.setMargins(0,dp(8),0,0); controls.addView(note,np);
        setContentView(root);
    }

    private int dp(float v){return (int)(v*getResources().getDisplayMetrics().density+.5f);}
    private void immersive(){
        if(Build.VERSION.SDK_INT>=30){
            WindowInsetsController c=getWindow().getInsetsController();
            if(c!=null){c.hide(WindowInsets.Type.statusBars()|WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);}
        } else getWindow().getDecorView().setSystemUiVisibility(5894|1024|512);
    }
    private boolean granted(String p){return checkSelfPermission(p)==PackageManager.PERMISSION_GRANTED;}

    private void mainButton(){
        if(!granted(Manifest.permission.CAMERA)||!granted(Manifest.permission.RECORD_AUDIO)){
            requestPermissions(new String[]{Manifest.permission.CAMERA,Manifest.permission.RECORD_AUDIO},REQ_PERMS); return;
        }
        if(!camerasRequested){camerasRequested=true;findAndOpenPair();}
        else if(rearReady&&frontReady){
            MediaProjectionManager m=(MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);
            startActivityForResult(m.createScreenCaptureIntent(),REQ_CAPTURE);
        }
    }

    @Override public void onRequestPermissionsResult(int code,String[] p,int[] r){
        super.onRequestPermissionsResult(code,p,r);
        if(code==REQ_PERMS){
            if(granted(Manifest.permission.CAMERA)&&granted(Manifest.permission.RECORD_AUDIO)){
                camerasRequested=true;findAndOpenPair();
            } else status.setText("Нужны разрешения на камеру и микрофон.");
        }
    }

    private void findAndOpenPair(){
        try{
            for(Set<String> combo:manager.getConcurrentCameraIds()){
                String back=null,selfie=null;
                for(String id:combo){
                    Integer facing=manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                    if(facing!=null&&facing==CameraCharacteristics.LENS_FACING_BACK)back=id;
                    if(facing!=null&&facing==CameraCharacteristics.LENS_FACING_FRONT)selfie=id;
                }
                if(back!=null&&selfie!=null){rearId=back;frontId=selfie;break;}
            }
            if(rearId==null||frontId==null){
                fail("Прошивка HyperOS не предоставляет режим одновременной работы задней и фронтальной камер. Приложение не может снять это системное ограничение.");
                return;
            }
            cameraThread=new HandlerThread("DualCamCamera");cameraThread.start();
            cameraHandler=new Handler(cameraThread.getLooper());
            status.setText("Подключаю обе камеры…");action.setEnabled(false);
            openOne(rearId,true);openOne(frontId,false);
        }catch(Exception e){fail("Не удалось проверить камеры: "+e.getMessage());}
    }

    private void openOne(String id,boolean rear)throws CameraAccessException{
        manager.openCamera(id,new CameraDevice.StateCallback(){
            @Override public void onOpened(CameraDevice c){
                if(rear)rearCamera=c;else frontCamera=c;
                TextureView v=rear?rearView:frontView;
                if(v.isAvailable())makeSession(c,v,rear);
            }
            @Override public void onDisconnected(CameraDevice c){c.close();fail("Камера отключилась.");}
            @Override public void onError(CameraDevice c,int e){c.close();fail("Система не открыла вторую камеру (ошибка "+e+").");}
        },cameraHandler);
    }

    private void makeSession(CameraDevice c,TextureView view,boolean rear){
        try{
            StreamConfigurationMap map=manager.getCameraCharacteristics(c.getId()).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size size=choose(map.getOutputSizes(SurfaceTexture.class));
            SurfaceTexture texture=view.getSurfaceTexture();if(texture==null)return;
            texture.setDefaultBufferSize(size.getWidth(),size.getHeight());
            android.view.Surface surface=new android.view.Surface(texture);
            if(rear){rearSize=size;rearSurface=surface;}else{frontSize=size;frontSurface=surface;}
            CaptureRequest.Builder req=c.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            req.addTarget(surface);req.set(CaptureRequest.CONTROL_MODE,CaptureRequest.CONTROL_MODE_AUTO);
            c.createCaptureSession(Collections.singletonList(surface),new CameraCaptureSession.StateCallback(){
                @Override public void onConfigured(CameraCaptureSession s){
                    try{
                        s.setRepeatingRequest(req.build(),null,cameraHandler);
                        if(rear){rearSession=s;rearReady=true;}else{frontSession=s;frontReady=true;}
                        transform(view,size,!rear);
                        runOnUiThread(()->{
                            if(rearReady&&frontReady){
                                status.setText("Обе камеры работают. Нажмите, чтобы записать один MP4.");
                                action.setText("Начать запись MP4");action.setEnabled(true);
                            }
                        });
                    }catch(CameraAccessException e){fail("Не удалось запустить предпросмотр: "+e.getMessage());}
                }
                @Override public void onConfigureFailed(CameraCaptureSession s){fail("Прошивка отклонила одновременную работу камер.");}
            },cameraHandler);
        }catch(Exception e){fail("Ошибка настройки камеры: "+e.getMessage());}
    }

    private Size choose(Size[] choices){
        Size best=choices[0];long area=0;
        for(Size s:choices){long a=(long)s.getWidth()*s.getHeight();
            if(s.getWidth()<=1920&&s.getHeight()<=1080&&a>area){best=s;area=a;}}
        return best;
    }
    private void transform(TextureView v,Size s,boolean mirror){
        v.post(()->{
            int w=v.getWidth(),h=v.getHeight();if(w==0||h==0)return;
            Matrix m=new Matrix();RectF dst=new RectF(0,0,w,h);
            RectF src=new RectF(0,0,s.getHeight(),s.getWidth());
            float cx=dst.centerX(),cy=dst.centerY();
            src.offset(cx-src.centerX(),cy-src.centerY());
            m.setRectToRect(dst,src,Matrix.ScaleToFit.FILL);
            float scale=Math.max((float)h/s.getWidth(),(float)w/s.getHeight());
            m.postScale(scale,scale,cx,cy);m.postRotate(90,cx,cy);
            if(mirror)m.postScale(-1f,1f,cx,cy);
            v.setTransform(m);
        });
    }

    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code==REQ_CAPTURE){
            if(result==RESULT_OK&&data!=null){
                Intent i=new Intent(this,ScreenRecordService.class);
                i.putExtra(ScreenRecordService.EXTRA_RESULT_CODE,result);
                i.putExtra(ScreenRecordService.EXTRA_RESULT_DATA,data);
                if(Build.VERSION.SDK_INT>=26)startForegroundService(i);else startService(i);
                recording=true;controls.setVisibility(View.GONE);
                Toast.makeText(this,"Запись началась. Остановить — в уведомлении POCO DualCam.",Toast.LENGTH_LONG).show();
            }else status.setText("Запись экрана не разрешена.");
        }
    }

    private void fail(String message){
        runOnUiThread(()->{status.setText(message);action.setText("Повторить проверку");
            action.setEnabled(true);camerasRequested=false;});
    }
    @Override public void onSurfaceTextureAvailable(SurfaceTexture t,int w,int h){
        if(camerasRequested){
            if(rearCamera!=null&&rearSession==null)makeSession(rearCamera,rearView,true);
            if(frontCamera!=null&&frontSession==null)makeSession(frontCamera,frontView,false);
        }
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t,int w,int h){
        if(rearSize!=null)transform(rearView,rearSize,false);
        if(frontSize!=null)transform(frontView,frontSize,true);
    }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t){return true;}
    @Override public void onSurfaceTextureUpdated(SurfaceTexture t){}
    @Override protected void onResume(){super.onResume();immersive();}

    private void closeCameras(){
        try{if(rearSession!=null)rearSession.close();}catch(Exception ignored){}
        try{if(frontSession!=null)frontSession.close();}catch(Exception ignored){}
        try{if(rearCamera!=null)rearCamera.close();}catch(Exception ignored){}
        try{if(frontCamera!=null)frontCamera.close();}catch(Exception ignored){}
        try{if(rearSurface!=null)rearSurface.release();}catch(Exception ignored){}
        try{if(frontSurface!=null)frontSurface.release();}catch(Exception ignored){}
    }
    @Override protected void onDestroy(){
        closeCameras();
        if(cameraThread!=null){cameraThread.quitSafely();try{cameraThread.join(500);}catch(InterruptedException ignored){}}
        if(receiver!=null)try{unregisterReceiver(receiver);}catch(Exception ignored){}
        super.onDestroy();
    }
}
