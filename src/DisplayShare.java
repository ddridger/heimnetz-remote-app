package de.heimnetz.remote;

import android.app.Activity;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public final class DisplayShare extends Activity {
    private static final ExecutorService io=Executors.newFixedThreadPool(4);
    private final List<Target> targets=new ArrayList<>();
    private SharedContent content;
    private LinearLayout page;
    private Spinner selection;
    private Button submit, close, retry;
    private TextView status;
    private ProgressBar progress;
    private int remaining;
    private boolean sending;
    private ImageView preview;
    private LanDiscovery lan;

    private static final class Target {
        final Store.Device device;
        final Api api;
        final String token;
        final long limit;
        Target(Store.Device device,Api api,String token,long limit){
            this.device=device;this.api=api;this.token=token;this.limit=limit;
        }
        @Override public String toString(){return device.name;}
    }

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().getDecorView().setOnApplyWindowInsetsListener((view,insets)->{
            view.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets.consumeSystemWindowInsets();
        });
        getWindow().setStatusBarColor(0xff103348);
        getWindow().setNavigationBarColor(0xff103348);
        ScrollView scroll=new ScrollView(this);
        scroll.setBackgroundColor(0xfff0f5f6);
        LinearLayout outer=new LinearLayout(this);
        outer.setGravity(Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        outer.setPadding(dp(20),dp(26),dp(20),dp(26));
        page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18),dp(18),dp(18),dp(18));
        GradientDrawable background=new GradientDrawable();
        background.setColor(Color.WHITE);
        background.setCornerRadius(dp(18));
        page.setBackground(background);
        outer.addView(page,new LinearLayout.LayoutParams(width(),-2));
        scroll.addView(outer);
        setContentView(scroll);
        page.addView(label("Auf dem großen Bildschirm öffnen",23,true));
        status=label("",15,false);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleSmall);
        progress.setVisibility(View.GONE);
        try{
            content=SharedContent.from(getIntent(),getContentResolver());
        }catch(Exception e){
            page.addView(status);
            status.setText(e instanceof IOException?e.getMessage():"Der geteilte Inhalt ist nicht verfügbar.");
            page.addView(button("Schließen",this::finish));
            return;
        }
        page.addView(label(content.link!=null?"Webseite":content.mime.equals("application/pdf")?"PDF-Dokument":"Bild",14,true));
        TextView summary=label(content.link==null?"Geteilte Datei":content.link,16,false);
        summary.setMaxLines(4);
        summary.setEllipsize(android.text.TextUtils.TruncateAt.END);
        page.addView(summary);
        if(content.mime.startsWith("image/")){
            preview=new ImageView(this);
            preview.setContentDescription("Bildvorschau");
            preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
            preview.setVisibility(View.GONE);
            page.addView(preview,new LinearLayout.LayoutParams(-1,dp(144)));
        }
        if(content.file!=null)io.execute(()->readPreview(summary));
        page.addView(label("Zielgerät",14,true));
        selection=new Spinner(this);
        selection.setMinimumHeight(dp(48));
        selection.setContentDescription("Zielgerät für die Anzeige");
        page.addView(selection);
        page.addView(status);
        page.addView(progress,new LinearLayout.LayoutParams(dp(28),dp(28)));
        submit=button("Öffnen",this::send);
        submit.setEnabled(false);
        page.addView(submit);
        close=button("Abbrechen",this::finish);
        page.addView(close);
        retry=button("Erneut suchen",this::discover);
        retry.setVisibility(View.GONE);
        page.addView(retry);
        lan=new LanDiscovery(this);
    }

    @Override protected void onStart(){
        super.onStart();
        if(lan!=null){
            lan.start();
            if(!sending&&remaining==0&&targets.isEmpty())discover();
        }
    }

    @Override protected void onStop(){
        if(lan!=null)lan.stop();
        super.onStop();
    }

    private int dp(int value){return Math.round(getResources().getDisplayMetrics().density*value);}
    private int width(){return Math.min(dp(500),Math.max(dp(160),getResources().getDisplayMetrics().widthPixels-dp(40)));}
    @Override public void onConfigurationChanged(Configuration configuration){
        super.onConfigurationChanged(configuration);
        if(page!=null){
            ViewGroup.LayoutParams params=page.getLayoutParams();
            params.width=width();page.setLayoutParams(params);
        }
    }
    private TextView label(String value,int size,boolean bold){
        TextView text=new TextView(this);
        text.setText(value);text.setTextColor(0xff103348);text.setTextSize(size);
        text.setPadding(0,dp(5),0,dp(7));
        if(bold)text.setTypeface(Typeface.DEFAULT_BOLD);
        return text;
    }
    private Button button(String text,Runnable click){
        Button b=new Button(this);
        b.setText(text);b.setAllCaps(false);b.setMinimumHeight(dp(48));
        b.setOnClickListener(v->click.run());
        return b;
    }
    private void readPreview(TextView name){
        String description=content.description(getContentResolver());
        Bitmap bitmap=null;
        if(preview!=null){
            BitmapFactory.Options options=new BitmapFactory.Options();
            options.inJustDecodeBounds=true;
            try(InputStream input=getContentResolver().openInputStream(content.file)){
                if(input!=null)BitmapFactory.decodeStream(input,null,options);
            }catch(IOException|RuntimeException ignored){}
            if(options.outWidth>0&&options.outHeight>0){
                options.inSampleSize=Math.max(1,(Math.max(options.outWidth,options.outHeight)+719)/720);
                options.inJustDecodeBounds=false;
                try(InputStream input=getContentResolver().openInputStream(content.file)){
                    if(input!=null)bitmap=BitmapFactory.decodeStream(input,null,options);
                }catch(IOException|RuntimeException ignored){}
            }
        }
        Bitmap image=bitmap;
        runOnUiThread(()->{
            if(isDestroyed())return;
            name.setText(description);
            if(image!=null){preview.setImageBitmap(image);preview.setVisibility(View.VISIBLE);}
        });
    }

    private void discover(){
        retry.setVisibility(View.GONE);
        List<Store.Device> devices;
        try{
            Store stored=Main.store==null?Store.open(this):Main.store;
            devices=new ArrayList<>();
            for(Store.Device device:stored.devices)if(device.ready())devices.add(device);
        }catch(Exception e){
            status.setText("Die gekoppelten Rechner können nicht gelesen werden.");
            return;
        }
        remaining=devices.size();
        if(remaining==0){
            status.setText("Kopple zuerst den MediaPC in Heimnetz Remote.");
            return;
        }
        status.setText("Suche verfügbare Bildschirme …");
        progress.setVisibility(View.VISIBLE);
        Tokens vault=new Tokens(getApplicationContext());
        for(Store.Device device:devices){
            String url=device.apiUrl, pin=device.certificate, ref=device.credential;
            io.execute(()->{
                Target result=null;
                try{
                    Api api=Api.paired(url,pin,lan);
                    String token=vault.read(ref);
                    JSONObject capabilities=api.displayCapabilities(token);
                    JSONArray types=capabilities.getJSONArray("types");
                    boolean supported=false;
                    for(int i=0;i<types.length();i++)supported|=content.mime.equals(types.getString(i));
                    long limit=Math.min(SharedContent.MAX_BYTES,capabilities.getLong("max_bytes"));
                    if(capabilities.getBoolean("ready")&&supported&&limit>0)result=new Target(device,api,token,limit);
                }catch(Exception ignored){}
                Target found=result;
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    remaining--;
                    Target selected=selection.getSelectedItem() instanceof Target?(Target)selection.getSelectedItem():null;
                    if(found!=null){
                        targets.add(found);
                        targets.sort(Comparator.comparing(t->t.device.name,String.CASE_INSENSITIVE_ORDER));
                        ArrayAdapter<Target> list=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,new ArrayList<>(targets));
                        list.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                        selection.setAdapter(list);
                        String preferred=getSharedPreferences("display",MODE_PRIVATE).getString("target","");
                        int chosen=selected==null?0:targets.indexOf(selected);
                        for(int i=0;i<targets.size();i++)if(targets.get(i).device.id.equals(preferred)){chosen=i;break;}
                        selection.setSelection(Math.max(0,chosen));
                    }
                    if(remaining==0){
                        progress.setVisibility(View.GONE);
                        if(targets.isEmpty()){
                            status.setText("Kein Bildschirm verfügbar. Prüfe WLAN-Verbindung, Gerätefreigabe und Anzeige-Empfänger.");
                            retry.setVisibility(View.VISIBLE);
                        }
                        else status.setText("Der zuletzt verwendete Bildschirm wird gemerkt.");
                        submit.setEnabled(!targets.isEmpty());
                    }
                });
            });
        }
    }

    private void send(){
        if(sending||!(selection.getSelectedItem() instanceof Target))return;
        Target target=(Target)selection.getSelectedItem();
        sending=true;submit.setEnabled(false);selection.setEnabled(false);
        close.setText("Schließen");
        status.setText(content.link==null?"Datei wird vorbereitet …":"Link wird gesendet …");
        progress.setVisibility(View.VISIBLE);
        io.execute(()->{
            String result;
            boolean success=false;
            File staged=null;
            try{
                staged=File.createTempFile("display-",".upload",getCacheDir());
                content.stage(getContentResolver(),staged,target.limit);
                String id=UUID.randomUUID().toString();
                JSONObject transfer;
                try{
                    transfer=target.api.displaySend(target.token,id,content.mime,staged,percent->{
                        if(content.file!=null)updateStatus("Datei wird übertragen · "+percent+" %");
                    });
                }catch(Api.Error refusal){throw refusal;}
                catch(IOException uncertain){
                    // Die Antwort kann nach Annahme verloren gehen. Dann nur Status abfragen.
                    try{transfer=target.api.displayStatus(target.token,id);}
                    catch(Exception statusError){throw new IOException("Keine Bestätigung vom MediaPC erhalten.");}
                }
                updateStatus("Warte auf den Bildschirm …");
                String state=transfer.getString("state");
                long deadline=android.os.SystemClock.elapsedRealtime()+50000;
                while(("queued".equals(state)||"opening".equals(state))&&
                      android.os.SystemClock.elapsedRealtime()<deadline){
                    Thread.sleep(1000);
                    transfer=target.api.displayStatus(target.token,id);
                    state=transfer.getString("state");
                }
                success="opened".equals(state);
                if(success)result="Am Bildschirm geöffnet.";
                else if("failed".equals(state))result=displayError(transfer.optString("reason"));
                else result="Der Bildschirm hat das Öffnen noch nicht bestätigt.";
            }catch(Api.Error e){result=displayError(e.reason);}
            catch(IOException e){
                result="Keine Bestätigung vom MediaPC erhalten.".equals(e.getMessage())?e.getMessage():
                    "Die Datei konnte nicht gelesen oder die Übertragung nicht bestätigt werden. Maximal "+(target.limit/(1024*1024))+" MiB.";
            }catch(Exception e){result="Der Inhalt konnte nicht übertragen werden.";}
            finally{if(staged!=null)staged.delete();}
            String message=result;
            boolean opened=success;
            runOnUiThread(()->{
                if(isDestroyed()||isFinishing())return;
                sending=false;progress.setVisibility(View.GONE);
                status.setText(message);
                if(opened)getSharedPreferences("display",MODE_PRIVATE).edit().putString("target",target.device.id).apply();
                else{submit.setEnabled(true);selection.setEnabled(true);}
            });
        });
    }
    private void updateStatus(String message){
        runOnUiThread(()->{if(!isDestroyed()&&!isFinishing())status.setText(message);});
    }
    private static String displayError(String reason){
        switch(reason){
            case "display_denied": return "Dieses Gerät hat keine Anzeigefreigabe am MediaPC.";
            case "display_unavailable": return "In der Desktop-Sitzung läuft kein Empfänger.";
            case "display_too_large": return "Die Datei ist größer als das Limit des MediaPC.";
            case "invalid_display_url": return "Die Adresse ist kein unterstützter Weblink.";
            case "invalid_display_type": case "invalid_display_content": return "Der MediaPC unterstützt dieses Dateiformat nicht.";
            case "desktop_open_failed": return "Der MediaPC konnte den Inhalt nicht öffnen. Prüfe die Standardanwendung.";
            case "display_busy": return "Der Bildschirm verarbeitet bereits mehrere Übertragungen.";
            default: return "Der MediaPC hat die Übertragung nicht bestätigt.";
        }
    }
}
