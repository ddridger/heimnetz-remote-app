package de.heimnetz.remote;

import android.app.*;
import android.content.*;
import android.os.*;
import java.io.*;
import java.nio.file.*;
import org.json.*;
import static de.heimnetz.remote.Store.*;

public class Check extends Instrumentation {
    private String pin,stage;
    public void onCreate(Bundle b){super.onCreate(b);pin=b.getString("pin");start();}
    void check(boolean ok){if(!ok)throw new AssertionError(stage);}
    void checkQr() throws Exception {
        String fingerprint=pin;
        String valid=new JSONObject().put("api_version","v1").put("server_name","Prüfrechner")
            .put("url","https://localhost:18473").put("certificate_sha256",fingerprint)
            .put("pairing_secret","fixture-pairing").put("expires_in",300).toString();
        int size=480;
        com.google.zxing.common.BitMatrix qr=new com.google.zxing.qrcode.QRCodeWriter().encode(valid,
            com.google.zxing.BarcodeFormat.QR_CODE,size,size,
            java.util.Collections.singletonMap(com.google.zxing.EncodeHintType.CHARACTER_SET,"UTF-8"));
        byte[] image=new byte[size*size];
        for(int y=0;y<size;y++)for(int x=0;x<size;x++)
            image[x*size+size-1-y]=(byte)(qr.get(x,y)?0:255);
        Api.Pairing pairing=Api.Pairing.parse(QrCode.decode(image,size,size));
        check(pairing.serverName.equals("Prüfrechner")&&pairing.url.equals("https://localhost:18473")&&pairing.pin.equals(pin));
        check(QrCode.decode(new byte[size*size],size,size)==null);
        for(String invalid:new String[]{"https://localhost:18473",valid+"!",valid.replace("https:","http:"),
                valid.replace(fingerprint,"abc"),valid.replace("v1","v2"),valid.replace("300","0")}){
            try{Api.Pairing.parse(invalid);throw new AssertionError();}
            catch(Exception expected){}
        }
    }
    private android.view.View findText(android.view.View view,String caption){
        if(view instanceof android.widget.TextView&&caption.contentEquals(((android.widget.TextView)view).getText()))
            return view;
        if(view instanceof android.view.ViewGroup){
            android.view.ViewGroup group=(android.view.ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++){
                android.view.View match=findText(group.getChildAt(i),caption);
                if(match!=null)return match;
            }
        }
        return null;
    }
    private void checkGroupedJobs(Context context) throws Exception {
        Store original=Main.store;
        Store isolated=Store.open(context);
        isolated.devices.clear();isolated.jobs.clear();
        Device alpha=new Device("Alpha"), beta=new Device("Beta");
        isolated.devices.add(alpha);isolated.devices.add(beta);
        for(int i=1;i<=27;i++){
            Job finished=new Job(alpha,new Action("Ergebnis "+i),true,Store.id(),20000-i);
            finished.state="success";finished.code="0";isolated.jobs.add(finished);
        }
        Job active=new Job(alpha,new Action("Laufender Auftrag"),true);active.state="running";isolated.jobs.add(active);
        Job other=new Job(beta,new Action("Nur auf Beta"),true);other.state="success";isolated.jobs.add(other);
        runOnMainSync(()->Main.store=isolated);
        Main activity=null;
        try{
            activity=(Main)startActivitySync(new Intent(getTargetContext(),Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Main screen=activity;
            runOnMainSync(()->{
                screen.switchTo(true);
                android.view.ViewGroup header=screen.scroll.findViewWithTag("jobs:"+JobGroups.key(alpha));
                check(header!=null&&findText(screen.scroll,"Alpha  ·  Ergebnis 1")==null);
                header.getChildAt(0).performClick();
                check(findText(screen.scroll,"Alpha  ·  Laufender Auftrag")!=null);
                check(findText(screen.scroll,"Alpha  ·  Ergebnis 5")!=null);
                check(findText(screen.scroll,"Alpha  ·  Ergebnis 6")==null);
                check(findText(screen.scroll,"Beta  ·  Nur auf Beta")==null);
                findText(screen.scroll,"Ältere Aufträge").performClick();
                check(findText(screen.scroll,"Verlauf · Alpha")!=null);
                check(findText(screen.scroll,"Alpha  ·  Ergebnis 20")!=null);
                check(findText(screen.scroll,"Alpha  ·  Ergebnis 21")==null);
                check(findText(screen.scroll,"Beta  ·  Nur auf Beta")==null);
                findText(screen.scroll,"Ältere").performClick();
                check(findText(screen.scroll,"Seite 2")!=null);
                check(findText(screen.scroll,"Alpha  ·  Ergebnis 21")!=null);
                check(findText(screen.scroll,"Alpha  ·  Ergebnis 1")==null);
                screen.onBackPressed();
                check(findText(screen.scroll,"Alpha  ·  Ergebnis 5")!=null);
            });
        }finally{
            Main screen=activity;
            runOnMainSync(()->{if(screen!=null)screen.finish();Main.store=original;});
        }
    }
    private void checkArchiveCursors() throws Exception {
        Api api=new Api((method,path,body,token,ok)->{
            check(method.equals("GET"));
            if(path.equals("/api/v1/jobs?limit=50"))
                return new JSONObject().put("jobs",new JSONArray()).put("api_version","v1").put("next_before","42");
            check(path.equals("/api/v1/jobs?limit=50&before=42"));
            return new JSONObject().put("jobs",new JSONArray()).put("api_version","v1").put("next_before",JSONObject.NULL);
        });
        SharedJobs.Snapshot first=SharedJobs.page(api,"fixture",null);
        check(!first.complete&&"42".equals(first.nextBefore));
        SharedJobs.Snapshot older=SharedJobs.page(api,"fixture",first.nextBefore);
        check(!older.complete&&older.nextBefore==null);
    }
    public void onStart(){
        Bundle out=new Bundle();
        File scratch=null;
        String tokenRef=null;
        Tokens vault=null;
        try{
            stage="QR decoder and pairing payload";
            checkQr();
            stage="WoL";
            byte[] data=Network.magic("00:11:22:33:44:55");check(data.length==102);
            for(int i=0;i<102;i++)check((data[i]&255)==(i<6?255:(i%6)*17));
            stage="TLS rejection";
            String base="https://localhost:18473";
            try{Api.https(base,new String(new char[64]).replace('\0','0')).pair("fixture-pairing","Android-Test");throw new AssertionError();}
            catch(javax.net.ssl.SSLException expected){}
            try{Api.https("https://127.0.0.1:18473",pin).pair("fixture-pairing","Android-Test");throw new AssertionError();}
            catch(IOException expected){check(!(expected instanceof Api.Error));}
            stage="pair and protected persistence";
            Api api=Api.https(base,pin);
            JSONObject pair=api.pair("fixture-pairing","Android-Test");
            tokenRef=Store.id();
            vault=new Tokens(getTargetContext());
            vault.save(tokenRef,pair.getString("token"));
            String token=new Tokens(getTargetContext()).read(tokenRef);
            check(token.equals(pair.getString("token")));
            stage="consumed pairing code";
            try{api.pair("fixture-pairing","Android-Test");throw new AssertionError();}
            catch(Api.Error e){check(e.status==403&&e.reason.equals("pairing_denied"));}
            stage="actions and storage";
            Context target=getTargetContext();
            scratch=Files.createTempDirectory(target.getCacheDir().toPath(),"api-check").toFile();
            final File folder=scratch;
            Context context=new ContextWrapper(target){public File getFilesDir(){return folder;}};
            Store store=Store.open(context);
            Device device=store.devices.get(1);
            device.apiUrl=base;device.certificate=pin;device.credential=tokenRef;
            JSONArray actions=api.actions(token);
            check(actions.length()==1);
            Action action=Action.from(actions.getJSONObject(0));
            check(action.key.equals("diagnose")&&!action.privileged);
            stage="durable UUID, lost response, idempotent retry";
            Job job=new Job(device,action,false);store.jobs.add(job);check(store.save());
            JobApi.Result result=JobApi.advance(api,token,job.uid,job.action.key,false,0);
            // HttpURLConnection may itself retry a lost response. In both paths the UUID is identical.
            String uid=job.uid;
            Store restored=Store.open(context);
            job=restored.jobs.get(0);
            check(uid.equals(job.uid)&&job.state.equals("requested"));
            if(result.error!=null)result=JobApi.advance(api,token,job.uid,job.action.key,job.accepted,job.offset());
            check(result.error==null&&result.acknowledged);
            job.response(result.status);
            stage="UTF-8 across chunks and resume";
            check(job.state.equals("running")&&job.offset()==65536&&job.outputPending&&!job.decoded().contains("�"));
            check(restored.save());
            job=Store.open(context).jobs.get(0);
            check(job.accepted&&job.state.equals("running")&&job.offset()==65536);
            JSONObject finalPage=api.status(token,job.uid,job.offset());
            job.response(finalPage);
            check(job.done()&&job.decoded().endsWith("€ später")&&job.code.equals("0")&&!job.outputPending);
            stage="action denied and revoke";
            try{api.start(token,java.util.UUID.randomUUID().toString(),"denied");throw new AssertionError();}
            catch(Api.Error e){check(e.status==403&&e.reason.equals("action_denied"));}
            api.revoke(token);
            try{api.actions(token);throw new AssertionError();}
            catch(Api.Error e){check(e.status==401);}
            stage="grouped jobs and server archive";
            checkGroupedJobs(context);
            checkArchiveCursors();
            out.putString("result","OK: server groups; five recent results; filtered paged archive; rotated UTF-8 QR, invalid payloads; WoL; TLS pin & hostname; pairing; Keystore; actions; persisted UUID; retry; paged UTF-8; exit code; revoke");
            finish(Activity.RESULT_OK,out);
        }catch(Throwable e){
            out.putString("failure",stage+" "+e.getClass().getName());finish(0,out);
        }finally{
            if(vault!=null&&tokenRef!=null)vault.delete(tokenRef);
            if(scratch!=null){
                File[] files=scratch.listFiles();
                if(files!=null)for(File file:files)file.delete();
                scratch.delete();
            }
        }
    }
}
