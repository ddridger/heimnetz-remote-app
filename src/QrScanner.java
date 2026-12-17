package de.heimnetz.remote;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.hardware.Camera;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@SuppressWarnings("deprecation")
public final class QrScanner extends Activity implements SurfaceHolder.Callback {
    static final String PAYLOAD="pairing_payload";
    static final String ERROR="scanner_error";
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final AtomicBoolean decoding=new AtomicBoolean();
    private Camera camera;
    private Camera.CameraInfo cameraInfo;
    private Camera.Size preview;
    private SurfaceView surface;
    private FrameLayout frame;
    private TextView hint;
    private boolean foreground;
    private boolean finished;
    private String previousInvalid;

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE|WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){
            fail("Kamerazugriff fehlt. Kopplungsdaten können als JSON eingegeben werden.");
            return;
        }
        LinearLayout page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Color.BLACK);
        page.setFitsSystemWindows(true);
        hint=new TextView(this);
        hint.setText("QR-Code aus „Gerät koppeln“ in die Kamera halten");
        hint.setTextColor(Color.WHITE);
        hint.setTextSize(17);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(dp(16),dp(10),dp(16),dp(10));
        page.addView(hint);
        frame=new FrameLayout(this);
        page.addView(frame,new LinearLayout.LayoutParams(-1,0,1));
        surface=new SurfaceView(this);
        surface.getHolder().addCallback(this);
        frame.addView(surface,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        surface.setOnClickListener(v->focus());
        frame.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->fit());
        Button cancel=new Button(this);
        cancel.setText("Zurück zur Kopplung");
        cancel.setAllCaps(false);
        cancel.setOnClickListener(v->finish());
        page.addView(cancel,new LinearLayout.LayoutParams(-1,-2));
        setContentView(page);
    }
    private int dp(int size){return Math.round(getResources().getDisplayMetrics().density*size);}
    @Override protected void onResume(){
        super.onResume();
        foreground=true;
        if(surface!=null&&surface.getHolder().getSurface().isValid())open();
    }
    @Override protected void onPause(){
        foreground=false;
        close();
        super.onPause();
    }
    @Override protected void onDestroy(){
        worker.shutdownNow();
        super.onDestroy();
    }
    @Override public void surfaceCreated(SurfaceHolder holder){open();}
    @Override public void surfaceDestroyed(SurfaceHolder holder){close();}
    @Override public void surfaceChanged(SurfaceHolder holder,int format,int width,int height){orient();}
    @Override public void onConfigurationChanged(Configuration configuration){
        super.onConfigurationChanged(configuration);
        orient();
    }
    private void open(){
        if(!foreground||finished||camera!=null)return;
        try{
            int id=-1;
            cameraInfo=new Camera.CameraInfo();
            for(int i=0;i<Camera.getNumberOfCameras();i++){
                Camera.getCameraInfo(i,cameraInfo);
                if(cameraInfo.facing==Camera.CameraInfo.CAMERA_FACING_BACK){id=i;break;}
            }
            if(id<0&&Camera.getNumberOfCameras()>0){id=0;Camera.getCameraInfo(id,cameraInfo);}
            if(id<0){fail("Dieses Gerät hat keine verfügbare Kamera.");return;}
            camera=Camera.open(id);
            Camera.Parameters params=camera.getParameters();
            params.setPreviewFormat(ImageFormat.NV21);
            List<Camera.Size> sizes=params.getSupportedPreviewSizes();
            if(sizes!=null&&!sizes.isEmpty()){
                Camera.Size choice=sizes.get(0);
                for(Camera.Size size:sizes)
                    if(Math.abs(size.width-1280)<Math.abs(choice.width-1280)||
                        (size.width==choice.width&&size.height>choice.height))choice=size;
                params.setPreviewSize(choice.width,choice.height);
            }
            List<String> modes=params.getSupportedFocusModes();
            if(modes!=null){
                if(modes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
                    params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
                else if(modes.contains(Camera.Parameters.FOCUS_MODE_AUTO))params.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
            }
            camera.setParameters(params);
            preview=camera.getParameters().getPreviewSize();
            camera.setPreviewDisplay(surface.getHolder());
            orient();
            camera.setPreviewCallbackWithBuffer(this::frame);
            int bytes=preview.width*preview.height*ImageFormat.getBitsPerPixel(ImageFormat.NV21)/8;
            for(int i=0;i<3;i++)camera.addCallbackBuffer(new byte[bytes]);
            camera.setErrorCallback((error,owner)->{
                if(camera==owner)fail("Kamera wurde unterbrochen. Versuche es erneut oder verwende die JSON-Eingabe.");
            });
            camera.startPreview();
            focus();
        }catch(Exception e){
            fail("Kamera konnte nicht geöffnet werden. Versuche es erneut oder verwende die JSON-Eingabe.");
        }
    }
    private int rotation(){
        int degrees=90*getWindowManager().getDefaultDisplay().getRotation();
        if(cameraInfo.facing==Camera.CameraInfo.CAMERA_FACING_FRONT)
            return (360-(cameraInfo.orientation+degrees)%360)%360;
        return (cameraInfo.orientation-degrees+360)%360;
    }
    private void orient(){
        if(camera==null||preview==null)return;
        try{camera.setDisplayOrientation(rotation());fit();}
        catch(RuntimeException e){fail("Kameravorschau konnte nicht angezeigt werden.");}
    }
    private void fit(){
        if(preview==null||frame.getWidth()==0||frame.getHeight()==0)return;
        boolean sideways=rotation()%180!=0;
        float ratio=sideways?(float)preview.height/preview.width:(float)preview.width/preview.height;
        int w=Math.min(frame.getWidth(),Math.round(frame.getHeight()*ratio));
        int h=Math.min(frame.getHeight(),Math.round(w/ratio));
        ViewGroup.LayoutParams current=surface.getLayoutParams();
        if(current.width!=w||current.height!=h)
            surface.setLayoutParams(new FrameLayout.LayoutParams(w,h,Gravity.CENTER));
    }
    private void focus(){
        if(camera==null)return;
        try{
            String mode=camera.getParameters().getFocusMode();
            if(Camera.Parameters.FOCUS_MODE_AUTO.equals(mode)||
               Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE.equals(mode)){
                camera.cancelAutoFocus();
                if(Camera.Parameters.FOCUS_MODE_AUTO.equals(mode))camera.autoFocus(null);
            }
        }catch(RuntimeException ignored){}
    }
    private void frame(byte[] bytes,Camera owner){
        if(owner!=camera||finished||bytes==null)return;
        if(!decoding.compareAndSet(false,true)){owner.addCallbackBuffer(bytes);return;}
        int width=preview.width,height=preview.height;
        worker.execute(()->{
            String text=null;
            try{text=QrCode.decode(bytes,width,height);}
            catch(RuntimeException ignored){}
            final String result=text;
            runOnUiThread(()->{
                decoding.set(false);
                if(owner!=camera||finished)return;
                if(result!=null&&!result.equals(previousInvalid)){
                    try{
                        Api.Pairing.parse(result);
                        finished=true;
                        setResult(RESULT_OK,new Intent().putExtra(PAYLOAD,result));
                        finish();
                        return;
                    }catch(Exception e){
                        previousInvalid=result;
                        hint.setText("Kein gültiger Heimnetz-Remote-Kopplungscode. Öffne „Gerät koppeln“ auf dem Rechner.");
                    }
                }
                owner.addCallbackBuffer(bytes);
            });
        });
    }
    private void close(){
        Camera old=camera;
        camera=null;
        preview=null;
        if(old==null)return;
        try{old.setPreviewCallbackWithBuffer(null);old.stopPreview();}
        catch(RuntimeException ignored){}
        old.release();
    }
    private void fail(String message){
        if(finished)return;
        finished=true;
        close();
        setResult(RESULT_CANCELED,new Intent().putExtra(ERROR,message));
        finish();
    }
}
