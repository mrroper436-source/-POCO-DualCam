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
    private boolean camerasRequested, rearReady, frontReady, sessionsStarted;
    private boolean rearOpened, frontOpened;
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
                controls.setVisibility(View.VISIBLE);
                status.setText(ERROR.equals(i.getAction())
                    ? "Не удалось сохранить видео. Проверьте разрешения и свободное место."
                    : "Видео сохранено: Галерея → Альбомы → DualCam.");
                action.setText("Начать запись MP4");
            }
        };
        IntentFilter f=new IntentFilter();
        f.addAction(STOPPED);
        f.addAction(ERROR);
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
        title.setText("POCO DualCam");
        title.setTextColor(Color.WHITE);
        title.setTextSize(23);
        title.setGravity(Gravity.CENTER);
        controls.addView(title,new LinearLayout.LayoutParams(-1,-2));

        status=new TextView(this);
        status.setText("Задняя камера — на весь экран, фронтальная — PiP. Запись сохраняется одним MP4 со звуком.");
        status.setTextColor(0xFFE0E0E0);
        status.setTextSize(14);
        status.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-1,-2);
        sp.setMargins(0,dp(10),0,dp(14));
        controls.addView(status,sp);

        action=new Button(this);
        action.setText("Разрешить камеру и микрофон");
        controls.addView(action,new LinearLayout.LayoutParams(-1,-2));
        action.setOnClickListener(v->mainButton());

        TextView note=new TextView(this);
        note.setText("Остановка записи — кнопкой в уведомлении POCO DualCam.");
        note.setTextColor(0xFFBDBDC5);
        note.setTextSize(12);
        note.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams np=new LinearLayout.LayoutParams(-1,-2);
        np.setMargins(0,dp(8),0,0);
        controls.addView(note,np);
        setContentView(root);
    }

    private int dp(float v) {
        return (int)(v*getResources().getDisplayMetrics().density+.5f);
    }

    private void immersive() {
        if(Build.VERSION.SDK_INT>=30) {
            WindowInsetsController c=getWindow().getInsetsController();
            if(c!=null) {
                c.hide(WindowInsets.Type.statusBars()|WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(5894|1024|512);
        }
    }

    private boolean granted(String permission) {
        return checkSelfPermission(permission)==PackageManager.PERMISSION_GRANTED;
    }

    private void mainButton() {
        if(!granted(Manifest.permission.CAMERA)||!granted(Manifest.permission.RECORD_AUDIO)) {
            requestPermissions(new String[]{Manifest.permission.CAMERA,Manifest.permission.RECORD_AUDIO},REQ_PERMS);
            return;
        }
        if(!rearReady||!frontReady) {
            if(!camerasRequested) {
                camerasRequested=true;
                findAndOpenPair();
            }
            return;
        }
        MediaProjectionManager m=(MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);
        startActivityForResult(m.createScreenCaptureIntent(),REQ_CAPTURE);
    }

    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(code,permissions,results);
        if(code==REQ_PERMS) {
            if(granted(Manifest.permission.CAMERA)&&granted(Manifest.permission.RECORD_AUDIO)) {
                camerasRequested=true;
                findAndOpenPair();
            } else {
                status.setText("Для работы нужны разрешения на камеру и микрофон.");
            }
        }
    }

    private void findAndOpenPair() {
        closeCameras();
        rearId=null;
        frontId=null;
        camerasRequested=true;
        try {
            for(Set<String> combo:manager.getConcurrentCameraIds()) {
                String back=null, selfie=null;
                for(String id:combo) {
                    Integer facing=manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                    if(facing!=null&&facing==CameraCharacteristics.LENS_FACING_BACK) back=id;
                    if(facing!=null&&facing==CameraCharacteristics.LENS_FACING_FRONT) selfie=id;
                }
                if(back!=null&&selfie!=null) {
                    rearId=back;
                    frontId=selfie;
                    break;
                }
            }
            if(rearId==null||frontId==null) {
                camerasRequested=false;
                fail("Эта версия прошивки не открывает заднюю и фронтальную камеры одновременно для сторонних приложений. Проверьте, есть ли режим «Двойное видео» в штатной Камере Xiaomi.");
                return;
            }

            cameraThread=new HandlerThread("POCO-DualCam-Camera");
            cameraThread.start();
            cameraHandler=new Handler(cameraThread.getLooper());
            status.setText("Подключаю обе камеры…");
            action.setEnabled(false);

            // Важно: сначала открыть ОБЕ камеры и только потом создавать сессии.
            // Android Camera2 требует именно такой порядок для concurrent-режима.
            openOne(rearId,true);
            openOne(frontId,false);
        } catch(Exception e) {
            fail("Не удалось открыть камеры: "+messageOf(e));
        }
    }

    private void openOne(String id,boolean rear) throws CameraAccessException {
        manager.openCamera(id,new CameraDevice.StateCallback() {
            @Override public void onOpened(CameraDevice camera) {
                if(rear) {
                    rearCamera=camera;
                    rearOpened=true;
                } else {
                    frontCamera=camera;
                    frontOpened=true;
                }
                maybeConfigureSessions();
            }
            @Override public void onDisconnected(CameraDevice camera) {
                camera.close();
                fail("Система отключила одну из камер.");
            }
            @Override public void onError(CameraDevice camera,int error) {
                camera.close();
                fail("Не удалось открыть камеру (код "+error+").");
            }
        },cameraHandler);
    }

    private void maybeConfigureSessions() {
        if(sessionsStarted||!rearOpened||!frontOpened) return;
        if(!rearView.isAvailable()||!frontView.isAvailable()) return;
        if(rearCamera==null||frontCamera==null) return;
        sessionsStarted=true;
        makeSession(rearCamera,rearView,true);
        makeSession(frontCamera,frontView,false);
    }

    private void makeSession(CameraDevice camera,TextureView view,boolean rear) {
        try {
            StreamConfigurationMap map=manager.getCameraCharacteristics(camera.getId())
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if(map==null) throw new IllegalStateException("Камера не сообщила доступные форматы.");
            Size size=chooseConcurrentSize(map.getOutputSizes(SurfaceTexture.class));
            SurfaceTexture texture=view.getSurfaceTexture();
            if(texture==null) throw new IllegalStateException("Поверхность предпросмотра недоступна.");
            texture.setDefaultBufferSize(size.getWidth(),size.getHeight());
            android.view.Surface surface=new android.view.Surface(texture);
            if(rear) {
                rearSize=size;
                rearSurface=surface;
            } else {
                frontSize=size;
                frontSurface=surface;
            }

            CaptureRequest.Builder request=camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            request.addTarget(surface);
            request.set(CaptureRequest.CONTROL_MODE,CaptureRequest.CONTROL_MODE_AUTO);

            camera.createCaptureSession(Collections.singletonList(surface),new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession session) {
                    try {
                        session.setRepeatingRequest(request.build(),null,cameraHandler);
                        if(rear) {
                            rearSession=session;
                            rearReady=true;
                        } else {
                            frontSession=session;
                            frontReady=true;
                        }
                        transform(view,size,!rear);
                        runOnUiThread(()->{
                            if(rearReady&&frontReady) {
                                status.setText("Обе камеры работают. Можно записывать.");
                                action.setText("Начать запись MP4");
                                action.setEnabled(true);
                            }
                        });
                    } catch(Exception e) {
                        fail("Не удалось запустить предпросмотр: "+messageOf(e));
                    }
                }
                @Override public void onConfigureFailed(CameraCaptureSession session) {
                    fail("Телефон отклонил совместную настройку камер. Попробуйте перезапустить штатную Камеру и приложение.");
                }
            },cameraHandler);
        } catch(Exception e) {
            fail("Ошибка настройки камеры: "+messageOf(e));
        }
    }

    private Size chooseConcurrentSize(Size[] choices) {
        if(choices==null||choices.length==0) throw new IllegalStateException("Нет доступных размеров изображения.");
        Size best=null;
        long bestArea=-1;
        // В concurrent-режиме сначала выбираем умеренный поток 720p,
        // а не максимальное разрешение каждого сенсора по отдельности.
        for(Size s:choices) {
            if(s.getWidth()<=1280&&s.getHeight()<=720) {
                long area=(long)s.getWidth()*s.getHeight();
                if(area>bestArea) {
                    best=s;
                    bestArea=area;
                }
            }
        }
        if(best!=null) return best;
        best=choices[0];
        long smallest=(long)best.getWidth()*best.getHeight();
        for(Size s:choices) {
            long area=(long)s.getWidth()*s.getHeight();
            if(area<smallest) {
                best=s;
                smallest=area;
            }
        }
        return best;
    }

    private void transform(TextureView view,Size size,boolean mirror) {
        view.post(()->{
            int w=view.getWidth(),h=view.getHeight();
            if(w==0||h==0) return;
            Matrix matrix=new Matrix();
            RectF destination=new RectF(0,0,w,h);
            RectF source=new RectF(0,0,size.getHeight(),size.getWidth());
            source.offset(destination.centerX()-source.centerX(),destination.centerY()-source.centerY());
            matrix.setRectToRect(destination,source,Matrix.ScaleToFit.FILL);
            float scale=Math.max((float)h/size.getWidth(),(float)w/size.getHeight());
            matrix.postScale(scale,scale,destination.centerX(),destination.centerY());
            matrix.postRotate(90,destination.centerX(),destination.centerY());
            if(mirror) matrix.postScale(-1f,1f,destination.centerX(),destination.centerY());
            view.setTransform(matrix);
        });
    }

    @Override protected void onActivityResult(int code,int result,Intent data) {
        super.onActivityResult(code,result,data);
        if(code==REQ_CAPTURE) {
            if(result==RESULT_OK&&data!=null) {
                Intent service=new Intent(this,ScreenRecordService.class);
                service.putExtra(ScreenRecordService.EXTRA_RESULT_CODE,result);
                service.putExtra(ScreenRecordService.EXTRA_RESULT_DATA,data);
                try {
                    if(Build.VERSION.SDK_INT>=26) startForegroundService(service);
                    else startService(service);
                    controls.setVisibility(View.GONE);
                    Toast.makeText(this,"Запись началась. Остановить её можно из уведомления.",Toast.LENGTH_LONG).show();
                } catch(Exception e) {
                    status.setText("Не удалось начать запись: "+messageOf(e));
                    controls.setVisibility(View.VISIBLE);
                }
            } else {
                status.setText("Разрешение на запись экрана не получено.");
            }
        }
    }

    private String messageOf(Exception e) {
        String message=e.getMessage();
        return message==null?e.getClass().getSimpleName():message;
    }

    private void fail(String message) {
        closeCameras();
        camerasRequested=false;
        runOnUiThread(()->{
            status.setText(message);
            action.setText("Повторить проверку");
            action.setEnabled(true);
        });
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture,int width,int height) {
        maybeConfigureSessions();
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture,int width,int height) {
        if(rearSize!=null) transform(rearView,rearSize,false);
        if(frontSize!=null) transform(frontView,frontSize,true);
    }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
        return true;
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {}

    @Override protected void onResume() {
        super.onResume();
        immersive();
    }

    private void closeCameras() {
        try { if(rearSession!=null) rearSession.close(); } catch(Exception ignored) {}
        try { if(frontSession!=null) frontSession.close(); } catch(Exception ignored) {}
        try { if(rearCamera!=null) rearCamera.close(); } catch(Exception ignored) {}
        try { if(frontCamera!=null) frontCamera.close(); } catch(Exception ignored) {}
        try { if(rearSurface!=null) rearSurface.release(); } catch(Exception ignored) {}
        try { if(frontSurface!=null) frontSurface.release(); } catch(Exception ignored) {}
        rearSession=null;
        frontSession=null;
        rearCamera=null;
        frontCamera=null;
        rearSurface=null;
        frontSurface=null;
        rearReady=false;
        frontReady=false;
        rearOpened=false;
        frontOpened=false;
        sessionsStarted=false;
    }

    @Override protected void onDestroy() {
        closeCameras();
        if(cameraThread!=null) {
            cameraThread.quitSafely();
            try { cameraThread.join(500); } catch(InterruptedException ignored) {}
        }
        if(receiver!=null) {
            try { unregisterReceiver(receiver); } catch(Exception ignored) {}
        }
        super.onDestroy();
    }
}
