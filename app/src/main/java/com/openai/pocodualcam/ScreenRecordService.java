package com.openai.pocodualcam;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.content.ContentValues;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

public class ScreenRecordService extends Service {
    public static final String ACTION_STOP="com.openai.pocodualcam.STOP_RECORDING";
    public static final String EXTRA_RESULT_CODE="result_code";
    public static final String EXTRA_RESULT_DATA="result_data";
    private static final String CHANNEL="dualcam_recording";
    private static final int NOTIFICATION_ID=4201;
    private static final String STOPPED="com.openai.pocodualcam.RECORDING_STOPPED";
    private static final String ERROR="com.openai.pocodualcam.RECORDING_ERROR";
    private final AtomicBoolean stopped=new AtomicBoolean(false);
    private MediaProjection projection;
    private VirtualDisplay display;
    private MediaRecorder recorder;
    private ParcelFileDescriptor fileDescriptor;
    private Uri fileUri;
    private boolean started;

    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent!=null&&ACTION_STOP.equals(intent.getAction())){
            stopRecording(false);return START_NOT_STICKY;
        }
        createChannel();
        if(Build.VERSION.SDK_INT>=29){
            int types=ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            if(Build.VERSION.SDK_INT>=30)types|=ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            startForeground(NOTIFICATION_ID,notification("Подготовка записи…"),types);
        }else startForeground(NOTIFICATION_ID,notification("Подготовка записи…"));
        if(intent==null){stopRecording(true);return START_NOT_STICKY;}
        int code=intent.getIntExtra(EXTRA_RESULT_CODE,0);
        Intent data;
        if(Build.VERSION.SDK_INT>=33)data=intent.getParcelableExtra(EXTRA_RESULT_DATA,Intent.class);
        else data=intent.getParcelableExtra(EXTRA_RESULT_DATA);
        if(data==null){stopRecording(true);return START_NOT_STICKY;}
        new Handler(Looper.getMainLooper()).post(()->begin(code,data));
        return START_NOT_STICKY;
    }

    private void begin(int resultCode,Intent data){
        try{
            MediaProjectionManager pm=(MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);
            projection=pm.getMediaProjection(resultCode,data);
            if(projection==null)throw new IllegalStateException("MediaProjection недоступен");
            DisplayMetrics dm=new DisplayMetrics();
            ((WindowManager)getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(dm);
            int width=dm.widthPixels&~1,height=dm.heightPixels&~1;
            if(width<2||height<2)throw new IllegalStateException("Некорректный размер экрана");
            createFile();
            recorder=new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setOutputFile(fileDescriptor.getFileDescriptor());
            recorder.setVideoSize(width,height);
            recorder.setVideoFrameRate(30);
            recorder.setVideoEncodingBitRate(8000000);
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            recorder.setAudioSamplingRate(44100);
            recorder.setAudioEncodingBitRate(128000);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.prepare();
            projection.registerCallback(new MediaProjection.Callback(){
                @Override public void onStop(){stopRecording(false);}
            },new Handler(Looper.getMainLooper()));
            display=projection.createVirtualDisplay("POCO-DualCam",width,height,dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,recorder.getSurface(),null,null);
            recorder.start();started=true;
            ((NotificationManager)getSystemService(NOTIFICATION_SERVICE))
                .notify(NOTIFICATION_ID,notification("Идёт запись. Нажмите «Остановить» для сохранения MP4."));
        }catch(Exception e){stopRecording(true);}
    }

    private void createFile() throws IOException{
        String time=new SimpleDateFormat("yyyyMMdd_HHmmss",Locale.US).format(new Date());
        ContentValues v=new ContentValues();
        v.put(MediaStore.Video.Media.DISPLAY_NAME,"DualCam_"+time+".mp4");
        v.put(MediaStore.Video.Media.MIME_TYPE,"video/mp4");
        if(Build.VERSION.SDK_INT>=29){
            v.put(MediaStore.Video.Media.RELATIVE_PATH,Environment.DIRECTORY_MOVIES+"/DualCam");
            v.put(MediaStore.Video.Media.IS_PENDING,1);
        }
        fileUri=getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,v);
        if(fileUri==null)throw new IOException("Не удалось создать MP4");
        fileDescriptor=getContentResolver().openFileDescriptor(fileUri,"w");
        if(fileDescriptor==null)throw new IOException("Не удалось открыть MP4");
    }

    private Notification notification(String message){
        Intent stop=new Intent(this,ScreenRecordService.class);stop.setAction(ACTION_STOP);
        PendingIntent stopPi=PendingIntent.getService(this,42,stop,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Intent open=new Intent(this,MainActivity.class);
        PendingIntent openPi=PendingIntent.getActivity(this,43,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(this,CHANNEL):new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.presence_video_online).setContentTitle("POCO DualCam")
            .setContentText(message).setContentIntent(openPi).setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(android.R.drawable.ic_media_pause,"Остановить",stopPi);
        return b.build();
    }

    private void createChannel(){
        if(Build.VERSION.SDK_INT>=26){
            NotificationChannel c=new NotificationChannel(CHANNEL,"Запись DualCam",NotificationManager.IMPORTANCE_LOW);
            c.setDescription("Управление записью видео с двух камер");
            ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(c);
        }
    }

    private void stopRecording(boolean error){
        if(!stopped.compareAndSet(false,true))return;
        boolean valid=false;
        try{
            if(recorder!=null){
                if(started){try{recorder.stop();valid=true;}catch(RuntimeException ignored){}}
                recorder.reset();recorder.release();recorder=null;
            }
        }catch(Exception ignored){}
        started=false;
        try{if(display!=null)display.release();}catch(Exception ignored){}
        display=null;
        try{if(projection!=null)projection.stop();}catch(Exception ignored){}
        projection=null;
        try{if(fileDescriptor!=null)fileDescriptor.close();}catch(Exception ignored){}
        fileDescriptor=null;
        if(fileUri!=null){
            try{
                if(valid&&!error){
                    ContentValues v=new ContentValues();
                    if(Build.VERSION.SDK_INT>=29)v.put(MediaStore.Video.Media.IS_PENDING,0);
                    getContentResolver().update(fileUri,v,null,null);
                }else getContentResolver().delete(fileUri,null,null);
            }catch(Exception ignored){}
        }
        sendBroadcast(new Intent(error||!valid?ERROR:STOPPED));
        try{stopForeground(STOP_FOREGROUND_REMOVE);}catch(Exception ignored){}
        stopSelf();
    }
    @Override public void onDestroy(){if(!stopped.get())stopRecording(true);super.onDestroy();}
    @Override public IBinder onBind(Intent intent){return null;}
}
