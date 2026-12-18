package de.heimnetz.remote;

import android.app.*;
import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.*;
import android.view.*;
import android.widget.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.content.res.Configuration;
import android.text.InputType;
import java.util.*;
import java.io.IOException;
import java.util.concurrent.*;
import org.json.*;
import javax.net.ssl.SSLException;
import java.text.SimpleDateFormat;
import static de.heimnetz.remote.Store.*;

public class Main extends Activity {
    static Store store;
    static final Set<String> busy=new HashSet<>();
    static Main current;
    static final ExecutorService io=Executors.newFixedThreadPool(4);
    static final Set<String> changing=new HashSet<>();
    static final Map<String,List<Action>> actions=new HashMap<>();
    static final Map<String,String> actionErrors=new HashMap<>();
    static final ExecutorService syncIo=Executors.newFixedThreadPool(3);
    static final Set<String> syncing=new HashSet<>();
    final Map<String,Long> nextShared=new HashMap<>();
    static final class HistoryEdge {
        String before;
        boolean known,loading;
    }
    final Map<String,HistoryEdge> historyEdges=new HashMap<>();
    final Map<String,String> sharingNotes=new HashMap<>();
    boolean started;
    int archivePage;
    String expandedJobServer,archiveServer;
    final Handler timer=new Handler(Looper.getMainLooper());
    final Runnable tick=new Runnable(){
        public void run(){
            if(store==null)return;
            for(Job j:new ArrayList<>(store.jobs)){
                if(j.needsPoll()&&SystemClock.elapsedRealtime()>=j.retryAfter)poll(j);
            }
            syncVisible(false);
            timer.postDelayed(this,1500);
        }
    };
    boolean history;
    String expandedDeviceId;
    Tokens tokens;
    LanDiscovery lan;
    ScrollView scroll;
    final int ink=0xff103348, teal=0xff006857, muted=0xff516976, pale=0xffe2f3ee,
        red=0xffa53c35, paper=0xfff0f5f6, white=Color.WHITE;

    public void onCreate(Bundle b){
        super.onCreate(b);
        current=this;
        tokens=new Tokens(getApplicationContext());
        lan=new LanDiscovery(this);
        if(b!=null){
            history=b.getBoolean("history");
            expandedDeviceId=b.getString("expandedDevice");
            expandedJobServer=b.getString("expandedJobServer");
            archiveServer=b.getString("archiveServer");
            archivePage=b.getInt("archivePage");
        }
        getWindow().getDecorView().setBackgroundColor(ink);
        getWindow().setStatusBarColor(ink);
        getWindow().setNavigationBarColor(ink);
        getWindow().getDecorView().setOnApplyWindowInsetsListener((v,i)->{
            v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),
                i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());
            return i.consumeSystemWindowInsets();
        });
        try{if(store==null)store=Store.open(this);}
        catch(Exception e){new AlertDialog.Builder(this).setMessage("Lokale Daten nicht lesbar. Keine Daten überschrieben.")
            .setCancelable(false).setPositiveButton("Schließen",(d,i)->finish()).show();return;}
        render();
    }
    public void onStart(){
        super.onStart();
        started=true;
        lan.start();
        if(store!=null){
            timer.post(tick);
            if(!history)refreshExpandedDevice();
            for(Device device:store.devices)syncShared(device,true);
        }
    }
    @Override protected void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);
        state.putBoolean("history",history);
        state.putString("expandedDevice",expandedDeviceId);
        state.putString("expandedJobServer",expandedJobServer);
        state.putString("archiveServer",archiveServer);
        state.putInt("archivePage",archivePage);
    }
    public void onStop(){started=false;timer.removeCallbacks(tick);lan.stop();super.onStop();}
    public void onDestroy(){if(current==this)current=null;super.onDestroy();}
    public void onConfigurationChanged(Configuration c){super.onConfigurationChanged(c);if(store!=null)render();}
    int dp(int n){return Math.round(getResources().getDisplayMetrics().density*n);}
    void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    void bg(View v,int color,int r){
        GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(r));v.setBackground(g);
    }
    LinearLayout box(boolean row){
        LinearLayout l=new LinearLayout(this);l.setOrientation(row?0:1);l.setGravity(Gravity.CENTER_VERTICAL);return l;
    }
    void flex(LinearLayout row, View v){row.addView(v,new LinearLayout.LayoutParams(0,-2,1));}
    TextView text(String s,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);
        if(bold)t.setTypeface(Typeface.DEFAULT_BOLD);pad(t,0,3);return t;
    }
    Button button(String s,int color,int fill,Runnable click){
        Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setTextColor(color);b.setTextSize(15);
        b.setMinWidth(0);b.setMinimumWidth(0);b.setMinimumHeight(dp(48));b.setStateListAnimator(null);
        bg(b,fill,12);pad(b,12,8);b.setOnClickListener(v->click.run());return b;
    }
    void render(){
        int y=scroll==null?0:scroll.getScrollY();
        LinearLayout page=box(false);page.setBackgroundColor(paper);
        LinearLayout top=box(true);top.setBackgroundColor(ink);pad(top,18,14);
        ImageView mark=new ImageView(this);mark.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));
        top.addView(mark,dp(36),dp(36));
        TextView title=text("Heimnetz Remote",21,white,true);pad(title,10,0);flex(top,title);
        top.addView(button("+ Gerät",ink,0xff85e5c7,()->edit(null)));
        page.addView(top);
        if(!history||archiveServer==null){
            LinearLayout tabs=box(true);pad(tabs,14,12);
            flex(tabs,button("Geräte  ·  "+store.devices.size(),history?muted:white,history?paper:teal,()->switchTo(false)));
            long active=store.jobs.stream().filter(j->!j.done()&&!j.blocked).count();
            String label=active>0?"Aufträge  ·  "+active:"Aufträge";
            flex(tabs,button(label,history?white:muted,history?teal:paper,()->switchTo(true)));
            page.addView(tabs);
        }
        scroll=new ScrollView(this);
        LinearLayout list=box(false);pad(list,8,0);scroll.addView(list);
        page.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        if(history)renderJobs(list);
        else if(store.devices.isEmpty()){
            TextView info=text("Über + Gerät legst du ein Profil an.",17,muted,false);
            pad(info,16,24);list.addView(info);
        }else for(Device device:store.devices)deviceCard(addCard(list,false),device);
        setContentView(page);
        ScrollView restored=scroll;
        restored.post(()->restored.scrollTo(0,y));
    }
    private LinearLayout addCard(LinearLayout list,boolean job){
        LinearLayout card=box(false);
        if(job)pad(card,16,12);
        bg(card,white,job?18:14);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(dp(6),dp(4),dp(6),dp(job?9:4));
        list.addView(card,lp);
        return card;
    }
    void switchTo(boolean jobs){
        scroll=null;history=jobs;archiveServer=null;render();
        if(!jobs)refreshExpandedDevice();
        else for(Job j:store.jobs)if(j.needsPoll())poll(j);
        syncVisible(jobs);
    }
    private void toggleDevice(Device device){
        boolean opening=!device.id.equals(expandedDeviceId);
        expandedDeviceId=opening?device.id:null;
        render();
        if(!opening)return;
        ScrollView list=scroll;
        View selected=list.findViewWithTag(device.id);
        list.post(()->{
            if(list==scroll&&selected!=null)
                selected.requestRectangleOnScreen(new Rect(0,0,selected.getWidth(),
                    Math.min(selected.getHeight(),dp(220))),false);
        });
        refresh(device);
        syncShared(device,true);
    }
    private Map<String,JobGroups.Group> jobGroups(){return JobGroups.collect(store.devices,store.jobs);}
    private HistoryEdge historyEdge(Device device){
        return historyEdges.computeIfAbsent(device.id,k->new HistoryEdge());
    }
    private void renderJobs(LinearLayout list){
        Map<String,JobGroups.Group> groups=jobGroups();
        JobGroups.Group archive=groups.get(archiveServer);
        if(archive!=null){renderArchive(list,archive);return;}
        if(archiveServer!=null)list.addView(deviceButton("‹ Aufträge",teal,paper,this::closeArchive));
        if(groups.isEmpty()){
            TextView info=text("Noch keine Aufträge. Wähle eine Aktion unter Geräte.",17,muted,false);
            pad(info,16,24);list.addView(info);return;
        }
        for(JobGroups.Group group:groups.values()){
            boolean expanded=group.key.equals(expandedJobServer);
            LinearLayout card=addCard(list,false);
            card.setTag("jobs:"+group.key);
            String summary;
            if(group.active.size()==1)
                summary=group.active.get(0).action.label()+" · "+group.active.get(0).label();
            else if(group.active.size()>1)summary=group.active.size()+" offene Aufträge";
            else if(!group.completed.isEmpty()){
                Job latest=group.completed.get(0);
                summary="Zuletzt: "+latest.action.label()+" · "+latest.label();
            }else summary="Noch keine Aufträge";
            accordionHeader(card,group.name,summary,expanded,()->{
                expandedJobServer=expanded?null:group.key;
                render();
                if(!expanded){
                    reveal("jobs:"+group.key);
                    syncShared(group.device,true);
                }
            });
            if(!expanded)continue;
            String issue=sharingNotes.get(group.device.id);
            if(issue!=null)addNotice(list,issue);
            if(!group.active.isEmpty()){
                addSection(list,"Offene Aufträge");
                for(Job job:group.active)jobCard(addCard(list,true),job);
            }
            if(!group.completed.isEmpty()){
                addSection(list,"Letzte Ergebnisse");
                for(Job job:group.recent())jobCard(addCard(list,true),job);
            }
            boolean older=group.completed.size()>JobGroups.RECENT_LIMIT||historyEdge(group.device).before!=null;
            if(older||group.completed.stream().anyMatch(Main::canClear))
                list.addView(button(older?"Ältere Aufträge":"Verlauf öffnen",teal,pale,()->{
                    archiveServer=group.key;archivePage=0;scroll=null;render();syncShared(group.device,true);
                }));
        }
    }
    private void addNotice(LinearLayout list,String message){
        TextView notice=text(message,14,muted,false);pad(notice,16,8);list.addView(notice);
    }
    private void addSection(LinearLayout list,String title){
        TextView heading=text(title,15,ink,true);pad(heading,16,8);list.addView(heading);
    }
    private void renderArchive(LinearLayout list,JobGroups.Group group){
        list.addView(deviceButton("‹ Aufträge",teal,paper,this::closeArchive));
        addSection(list,"Verlauf · "+group.name);
        String issue=sharingNotes.get(group.device.id);
        if(issue!=null)addNotice(list,issue);
        if(group.completed.isEmpty())addNotice(list,"Keine abgeschlossenen Aufträge auf diesem Rechner.");
        int page=Math.min(archivePage,Math.max(0,(group.completed.size()-1)/JobGroups.PAGE_SIZE));
        for(Job job:group.page(page))jobCard(addCard(list,true),job);
        HistoryEdge edge=historyEdge(group.device);
        if(page>0||(page+1)*JobGroups.PAGE_SIZE<group.completed.size()||edge.before!=null||edge.loading){
            LinearLayout pages=box(true);pad(pages,12,10);
            if(page>0)flex(pages,button("Neuere",teal,pale,()->{archivePage=page-1;scroll=null;render();}));
            TextView number=text("Seite "+(page+1),14,muted,true);
            number.setGravity(Gravity.CENTER);flex(pages,number);
            if((page+1)*JobGroups.PAGE_SIZE<group.completed.size()||edge.before!=null||edge.loading){
                Button older=button(edge.loading?"Lädt …":"Ältere",teal,pale,()->{
                    if((page+1)*JobGroups.PAGE_SIZE<group.completed.size()){
                        archivePage=page+1;scroll=null;render();
                    }else loadOlder(group,page+1);
                });
                older.setEnabled(!edge.loading);flex(pages,older);
            }
            list.addView(pages);
        }
        if(group.completed.stream().anyMatch(Main::canClear))list.addView(button("Lokale Einträge entfernen",teal,paper,()->
            new AlertDialog.Builder(this).setMessage("Abgeschlossene lokale Einträge dieses Rechners entfernen?")
                .setNegativeButton("Abbrechen",null).setPositiveButton("Entfernen",(dialog,index)->{
                    List<Job> before=new ArrayList<>(store.jobs);
                    store.jobs.removeIf(j->group.completed.contains(j)&&canClear(j));
                    if(!persist())store.jobs=before;
                    render();
                }).show()));
    }
    private void closeArchive(){
        archiveServer=null;scroll=null;render();
        if(expandedJobServer!=null)reveal("jobs:"+expandedJobServer);
    }
    @Override public void onBackPressed(){
        if(history&&archiveServer!=null)closeArchive();else super.onBackPressed();
    }
    private void reveal(String tag){
        ScrollView list=scroll;
        View selected=list.findViewWithTag(tag);
        list.post(()->{
            if(list==scroll&&selected!=null)
                selected.requestRectangleOnScreen(new Rect(0,0,selected.getWidth(),
                    Math.min(selected.getHeight(),dp(220))),false);
        });
    }
    private void showJobGroup(Device device){
        expandedJobServer=JobGroups.key(device);
        switchTo(true);
        reveal("jobs:"+expandedJobServer);
    }

    void deviceCard(LinearLayout card,Device device){
        card.setTag(device.id);
        boolean expanded=device.id.equals(expandedDeviceId);
        String subtitle=device.ready()?device.apiUrl:
            device.mac.isEmpty()?"Nicht gekoppelt":"Wake-on-LAN eingerichtet";
        accordionHeader(card,device.name,subtitle,expanded,()->toggleDevice(device));
        if(expanded)deviceActions(card,device);
    }
    private void accordionHeader(LinearLayout card,String name,String subtitle,boolean expanded,Runnable action){
        LinearLayout row=box(true);
        row.setMinimumHeight(dp(68));
        pad(row,16,8);
        card.addView(row,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout details=box(false);flex(row,details);
        details.addView(text(name,19,ink,true));
        details.addView(text(subtitle,13,muted,false));
        TextView chevron=text(expanded?"⌃":"⌄",24,teal,true);
        chevron.setGravity(Gravity.CENTER);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(chevron,dp(36),-1);
        row.setContentDescription(name+". "+subtitle+". "+(expanded?"Einklappen":"Aufklappen"));
        row.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View view,android.view.accessibility.AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(view,info);
                info.setClassName(Button.class.getName());
            }
        });
        row.setFocusable(true);
        android.util.TypedValue ripple=new android.util.TypedValue();
        if(getTheme().resolveAttribute(android.R.attr.selectableItemBackground,ripple,true))
            row.setForeground(getDrawable(ripple.resourceId));
        row.setOnClickListener(v->action.run());
    }
    private void deviceActions(LinearLayout card,Device device){
        View divider=new View(this);divider.setBackgroundColor(paper);
        card.addView(divider,new LinearLayout.LayoutParams(-1,dp(1)));
        LinearLayout commands=box(false);pad(commands,16,8);
        card.addView(commands,new LinearLayout.LayoutParams(-1,-2));
        if(!device.mac.isEmpty())
            commands.addView(deviceButton("Aufwecken",teal,white,()->launch(device,new Action("wake"),true)));
        if(device.ready()){
            if(actionErrors.containsKey(device.id))commands.addView(text(actionErrors.get(device.id),14,red,false));
            List<Action> available=actions.get(device.id);
            if(available==null&&!actionErrors.containsKey(device.id))
                commands.addView(text("Aktionen werden geladen",14,muted,false));
            else if(available!=null&&available.isEmpty())
                commands.addView(text("Keine freigegebenen Aktionen",14,muted,false));
            else if(available!=null)for(Action action:available){
                Job conflict=SharedJobs.exclusiveJob(device,action,store.jobs);
                Button command=deviceButton(action.label(),action.privileged?red:teal,white,()->launch(device,action,false));
                command.setEnabled(conflict==null);
                if(conflict!=null)command.setTextColor(muted);
                commands.addView(command);
                if(conflict!=null){
                    TextView active=text(conflict.action.label()+" · "+conflict.label(),13,muted,false);
                    active.setPadding(dp(12),0,dp(12),dp(6));
                    commands.addView(active);
                }else if(!action.description.isEmpty()){
                    TextView description=text(action.description,13,muted,false);
                    description.setPadding(dp(12),0,dp(12),dp(6));
                    commands.addView(description);
                }
            }
        }
        LinearLayout tools=box(true);tools.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        tools.addView(button("Bearbeiten",teal,pale,()->edit(device)));
        Button secondary=device.ready()?button("Aktualisieren",teal,white,()->{refresh(device);syncShared(device,true);}):
            button("Koppeln",teal,white,()->pair(device));
        tools.addView(secondary);
        commands.addView(tools);
    }
    private Button deviceButton(String label,int color,int fill,Runnable action){
        Button b=button(label,color,fill,action);
        b.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        return b;
    }
    static boolean canClear(Job job){
        return !job.shared&&job.done()&&!job.outputPending&&!busy.contains(job.networkKey());
    }
    void jobCard(LinearLayout card,Job job){
        card.setTag(job.networkKey());
        card.addView(text(job.target.name+"  ·  "+job.action.label(),19,ink,true));
        card.addView(text(new SimpleDateFormat("dd.MM.yyyy  HH:mm:ss",Locale.GERMANY).format(new Date(job.time))+
            "    ·    Exit "+job.code,14,muted,false));
        LinearLayout row=box(true);card.addView(row);
        if(job.deviceName!=null&&!job.deviceName.isEmpty())card.addView(text("Gestartet von "+job.deviceName,13,muted,false));
        if(job.api&&(job.state.equals("queued")||job.state.equals("running"))&&!job.blocked){
            ProgressBar spinner=new ProgressBar(this,null,android.R.attr.progressBarStyleSmall);
            spinner.setContentDescription(job.label());row.addView(spinner,dp(22),dp(22));
        }
        TextView state=text(job.label(),17,job.state.equals("failed")?red:teal,true);pad(state,8,2);row.addView(state);
        if(job.reason!=null)card.addView(text("Grund: "+job.reason,14,muted,false));
        if(!job.note.isEmpty())card.addView(text(job.note,14,red,false));
        if(job.truncated)card.addView(text("Serverausgabe auf 1 MiB begrenzt",14,muted,false));
        String output=job.decoded();
        if(!output.isEmpty()){
            int preview=Math.min(output.length(),4000);
            int start=output.length()-preview;
            if(Character.isLowSurrogate(output.charAt(start)))start--;
            TextView out=text(output.substring(start),14,ink,false);
            out.setTypeface(Typeface.MONOSPACE);out.setTextIsSelectable(true);pad(out,10,8);bg(out,paper,8);card.addView(out);
            if(preview<output.length())card.addView(button("Gesamte Ausgabe",teal,pale,()->outputPage(output,0)));
        }
        TextView uid=text(job.uid,12,muted,false);uid.setTextIsSelectable(true);card.addView(uid);
        if(job.canLoadOutput()){
            Button load=button("Ausgabe laden",teal,pale,()->loadOutput(job,true));
            load.setEnabled(!busy.contains(job.networkKey()));card.addView(load);
        }else if(!job.discovered&&job.needsPoll()){
            Button refresh=button("Status abfragen",teal,pale,()->poll(job));
            refresh.setEnabled(!busy.contains(job.networkKey()));card.addView(refresh);
        }
    }
    void outputPage(String output,int start){
        int end=Math.min(output.length(),8000+start);
        if(end<output.length()&&Character.isHighSurrogate(output.charAt(end-1)))end--;
        final int next=end;
        ScrollView view=new ScrollView(this);
        TextView content=text(output.substring(start,end),14,ink,false);
        content.setTypeface(Typeface.MONOSPACE);content.setTextIsSelectable(true);pad(content,16,12);view.addView(content);
        AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle("Ausgabe ab Zeichen "+(start+1))
            .setView(view).setNegativeButton("Schließen",null);
        if(end<output.length())builder.setPositiveButton("Weiter",(d,i)->outputPage(output,next));
        builder.show();
    }
    EditText field(LinearLayout c,String label,String value){
        c.addView(text(label,14,teal,true));EditText e=new EditText(this);e.setSingleLine();
        e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setText(value);e.setTextSize(16);e.setTextColor(ink);c.addView(e);return e;
    }
    String val(EditText e){return e.getText().toString().trim();}
    void edit(Device old){
        Device device=old==null?new Device(""):old;
        LinearLayout form=box(false);pad(form,22,10);
        EditText name=field(form,"Gerätename",device.name);
        EditText mac=field(form,"MAC für Wake-on-LAN (optional)",device.mac);
        mac.setHint("00:11:22:33:44:55");
        AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle(old==null?"Neues Gerät":"Gerät bearbeiten")
            .setView(form).setNegativeButton("Abbrechen",null).setPositiveButton("Speichern",null);
        if(old!=null)builder.setNeutralButton(device.ready()?"Kopplung widerrufen":"Löschen",(a,b)->{
            if(changing.contains(device.id))return;
            if(device.ready())confirmRevoke(device);
            else new AlertDialog.Builder(this).setMessage(device.name+" entfernen?")
                .setNegativeButton("Abbrechen",null).setPositiveButton("Entfernen",(x,z)->{
                    int index=store.devices.indexOf(device);
                    if(index<0)return;
                    store.devices.remove(index);if(!persist())store.devices.add(index,device);render();
                }).show();
        });
        AlertDialog dialog=builder.create();dialog.show();
        dialog.getButton(-1).setOnClickListener(v->{
            if(val(name).isEmpty()){error(name,"Name fehlt");return;}
            try{if(!val(mac).isEmpty())Network.magic(val(mac));}
            catch(IllegalArgumentException ex){error(mac,"Format 00:11:22:33:44:55");return;}
            String previousName=device.name, previousMac=device.mac;
            device.name=val(name);device.mac=val(mac);
            if(old==null)store.devices.add(device);
            if(!persist()){
                device.name=previousName;device.mac=previousMac;
                if(old==null)store.devices.remove(device);
                return;
            }
            dialog.dismiss();switchTo(false);
        });
    }
    private static final int CAMERA_PERMISSION=41, QR_SCAN=42;
    private PairingForm pairingForm;
    private static final class PairingForm {
        final Device target;
        final EditText client, json;
        final AlertDialog dialog;
        PairingForm(Device target,EditText client,EditText json,AlertDialog dialog){
            this.target=target;this.client=client;this.json=json;this.dialog=dialog;
        }
    }
    void pair(Device device){
        if(!changing.add(device.id))return;
        LinearLayout form=box(false);pad(form,22,10);
        EditText client=field(form,"Name dieses Android-Geräts",Build.MODEL);
        form.addView(button("QR-Code scannen",teal,pale,this::scan));
        EditText info=field(form,"Kopplungsdaten als JSON eingeben","");
        info.setSingleLine(false);
        info.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        info.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        info.setMinLines(4);info.setSaveEnabled(false);info.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        ScrollView view=new ScrollView(this);view.addView(form);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(device.name+" koppeln").setView(view)
            .setNegativeButton("Abbrechen",null).setPositiveButton("Koppeln",null).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        PairingForm fields=new PairingForm(device,client,info,dialog);
        pairingForm=fields;
        dialog.setOnDismissListener(d->{
            if(pairingForm==fields)pairingForm=null;
            changing.remove(device.id);
        });
        dialog.show();
        dialog.getButton(-1).setOnClickListener(v->{
            if(!validClient(fields))return;
            try{submitPairing(fields,Api.Pairing.parse(val(info)));}
            catch(Exception e){error(info,"Ungültige Kopplungsdaten. Erzeuge in „Gerät koppeln“ einen neuen Code.");}
        });
    }
    private boolean validClient(PairingForm fields){
        String name=val(fields.client);
        if(!name.isEmpty()&&name.codePointCount(0,name.length())<=80)return true;
        error(fields.client,"1 bis 80 Zeichen");
        return false;
    }
    private void scan(){
        if(pairingForm==null||!validClient(pairingForm))return;
        PackageManager pm=getPackageManager();
        if(!pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)&&
           !pm.hasSystemFeature(PackageManager.FEATURE_CAMERA)&&!pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT)){
            message("Keine Kamera verfügbar. Du kannst die Kopplungsdaten als JSON eingeben.");
            return;
        }
        if(checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)openScanner();
        else requestPermissions(new String[]{Manifest.permission.CAMERA},CAMERA_PERMISSION);
    }
    private void openScanner(){startActivityForResult(new Intent(this,QrScanner.class),QR_SCAN);}
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results){
        super.onRequestPermissionsResult(code,permissions,results);
        if(code!=CAMERA_PERMISSION||pairingForm==null)return;
        if(results.length>0&&results[0]==PackageManager.PERMISSION_GRANTED)openScanner();
        else new AlertDialog.Builder(this).setTitle("Kamerazugriff verweigert")
            .setMessage("Gib die Kopplungsdaten als JSON ein oder erlaube die Kamera in den App-Einstellungen.")
            .setPositiveButton("OK",null).show();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        PairingForm fields=pairingForm;
        if(request!=QR_SCAN||fields==null||!fields.dialog.isShowing()||data==null)return;
        if(result!=RESULT_OK){
            if(data.hasExtra(QrScanner.ERROR))message(data.getStringExtra(QrScanner.ERROR));
            return;
        }
        Api.Pairing pairing;
        try{pairing=Api.Pairing.parse(data.getStringExtra(QrScanner.PAYLOAD));}
        catch(Exception e){message("Ungültiger QR-Code. Scanne den Code aus „Gerät koppeln“ erneut.");return;}
        new AlertDialog.Builder(this).setTitle("Rechner koppeln?")
            .setMessage(pairing.serverName+"\n"+pairing.url)
            .setNegativeButton("Abbrechen",null)
            .setPositiveButton("Koppeln",(dialog,which)->submitPairing(fields,pairing)).show();
    }
    private void submitPairing(PairingForm fields,Api.Pairing pairing){
        if(pairingForm!=fields||!validClient(fields))return;
        Device device=fields.target;
        String name=val(fields.client);
        fields.json.setText("");
        pairingForm=null;
        fields.dialog.setOnDismissListener(null);
        fields.dialog.dismiss();
        String ref=id();
        io.execute(()->{
            Exception problem=null;
            try{
                JSONObject response=Api.https(pairing.url,pairing.pin).pair(pairing.secret,name);
                tokens.save(ref,response.getString("token"));
            }catch(Exception e){problem=e;}
            final Exception failure=problem;
            runOnUiThread(()->{
                changing.remove(device.id);
                Main ui=current==null?this:current;
                if(failure!=null){
                    if(current!=null&&store.devices.contains(device))
                        new AlertDialog.Builder(ui).setTitle("Kopplung fehlgeschlagen")
                            .setMessage(problem(failure)).setNegativeButton("Schließen",null)
                            .setPositiveButton("Erneut versuchen",(d,w)->ui.pair(device)).show();
                    else ui.message("Kopplung fehlgeschlagen. "+problem(failure));
                    return;
                }
                if(!store.devices.contains(device)){tokens.delete(ref);return;}
                device.apiUrl=pairing.url;device.certificate=pairing.pin;device.credential=ref;
                if(!ui.persist()){
                    device.apiUrl=null;device.certificate=null;device.credential=null;tokens.delete(ref);return;
                }
                ui.renderIfVisible(false);
                ui.refresh(device);
            });
        });
    }
    void confirmRevoke(Device device){
        new AlertDialog.Builder(this).setTitle(device.name+" entkoppeln?")
            .setMessage("Wartende Aufträge werden abgebrochen. Laufende Aufträge werden auf dem Rechner fortgesetzt.")
            .setNegativeButton("Abbrechen",null).setPositiveButton("Widerrufen",(a,b)->revoke(device)).show();
    }
    void revoke(Device device){
        if(!changing.add(device.id))return;
        String ref=device.credential, base=device.apiUrl, pin=device.certificate;
        io.execute(()->{
            Exception failure=null;
            try{Api.paired(base,pin,lan).revoke(tokens.read(ref));}
            catch(Api.Error e){if(e.status!=401)failure=e;}
            catch(Exception e){failure=e;}
            final Exception result=failure;
            runOnUiThread(()->{
                changing.remove(device.id);
                Main ui=current==null?this:current;
                if(result!=null){ui.message("Widerruf fehlgeschlagen. "+problem(result));return;}
                device.credential=null;device.apiUrl=null;device.certificate=null;actions.remove(device.id);actionErrors.remove(device.id);
                ui.sharingNotes.remove(device.id);ui.historyEdges.remove(device.id);
                if(!tokens.delete(ref))ui.message("Lokaler Token konnte nicht entfernt werden");
                for(Job job:store.jobs)if(ref.equals(job.credential)&&job.needsPoll()){
                    job.blocked=true;job.note="Kopplung widerrufen. Letzter bekannter Stand.";
                }
                ui.persist();ui.renderIfVisible(false);
            });
        });
    }
    void refreshExpandedDevice(){
        for(Device device:store.devices){
            if(device.id.equals(expandedDeviceId)){refresh(device);return;}
        }
    }
    void refresh(Device d){
        if(!d.ready()||!busy.add(d.id))return;
        String base=d.apiUrl, pin=d.certificate, ref=d.credential;
        io.execute(()->{
            List<Action> fresh=new ArrayList<>();
            String issue=null;
            try{
                JSONArray list=Api.paired(base,pin,lan).actions(tokens.read(ref));
                for(int i=0;i<list.length();i++)fresh.add(Action.from(list.getJSONObject(i)));
            }catch(Exception e){issue=problem(e);}
            final String result=issue;
            runOnUiThread(()->{
                busy.remove(d.id);
                if(!ref.equals(d.credential))return;
                if(result==null){actions.put(d.id,fresh);actionErrors.remove(d.id);}
                else{actions.remove(d.id);actionErrors.put(d.id,result);}
                if(current!=null)current.renderIfVisible(false);
            });
        });
    }
    void syncVisible(boolean force){
        for(Device device:store.devices){
            if(history||device.id.equals(expandedDeviceId))syncShared(device,force);
        }
        if(history){
            JobGroups.Group group=jobGroups().get(archiveServer==null?expandedJobServer:archiveServer);
            if(group!=null){
                List<Job> visible=new ArrayList<>(group.active);
                visible.addAll(archiveServer==null?group.recent():group.page(archivePage));
                int automatic=0;
                for(Job job:visible){
                    if(automatic>=5)break;
                    if(job.canLoadOutput()){
                        loadOutput(job,false);
                        automatic++;
                    }
                }
            }
        }
    }
    void syncShared(Device device,boolean force){
        if(!started||!device.ready()||changing.contains(device.id))return;
        if(!force&&SystemClock.elapsedRealtime()<nextShared.getOrDefault(device.id,0L))return;
        if(!syncing.add(device.id))return;
        String ref=device.credential, base=device.apiUrl, pin=device.certificate;
        syncIo.execute(()->{
            SharedJobs.Snapshot snapshot=null;
            Exception failure=null;
            try{snapshot=SharedJobs.page(Api.paired(base,pin,lan),tokens.read(ref),null);}
            catch(Exception e){failure=e;}
            SharedJobs.Snapshot result=snapshot;
            Exception error=failure;
            runOnUiThread(()->{
                syncing.remove(device.id);
                if(!store.devices.contains(device)||!ref.equals(device.credential))return;
                Main ui=current==null?this:current;
                long finished=SystemClock.elapsedRealtime();
                if(error!=null){
                    boolean unsupported=error instanceof Api.Error&&
                        (((Api.Error)error).status==404||((Api.Error)error).status==405||
                         ((Api.Error)error).status==501);
                    ui.nextShared.put(device.id,finished+(unsupported?60000:5000));
                    String issue=unsupported?"Gemeinsamer Verlauf auf diesem Server noch nicht verfügbar.":
                        "Gemeinsame Aufträge derzeit nicht abrufbar. Letzter bekannter Stand.";
                    if(!issue.equals(ui.sharingNotes.put(device.id,issue)))ui.renderIfVisible(true);
                    return;
                }
                ui.nextShared.put(device.id,finished+2500);
                HistoryEdge edge=ui.historyEdge(device);
                boolean paginationChanged=!edge.known||result.complete&&edge.before!=null;
                if(!edge.known||result.complete){edge.known=true;edge.before=result.nextBefore;}
                boolean changed=SharedJobs.merge(device,store.jobs,result,busy);
                if(changed)ui.persist();
                if(ui.sharingNotes.remove(device.id)!=null||changed||paginationChanged)ui.render();
            });
        });
    }
    private void loadOlder(JobGroups.Group group,int targetPage){
        Device device=group.device;
        HistoryEdge edge=historyEdge(device);
        if(!device.ready()||edge.loading||edge.before==null)return;
        String before=edge.before, ref=device.credential, base=device.apiUrl, pin=device.certificate;
        edge.loading=true;
        render();
        syncIo.execute(()->{
            SharedJobs.Snapshot result=null;
            Exception failure=null;
            try{result=SharedJobs.page(Api.paired(base,pin,lan),tokens.read(ref),before);}
            catch(Exception e){failure=e;}
            SharedJobs.Snapshot page=result;
            Exception error=failure;
            runOnUiThread(()->{
                edge.loading=false;
                if(!ref.equals(device.credential))return;
                if(error!=null){
                    message("Ältere Aufträge konnten nicht geladen werden. "+problem(error));
                    renderIfVisible(true);
                    return;
                }
                if(Objects.equals(edge.before,before))edge.before=page.nextBefore;
                if(SharedJobs.merge(device,store.jobs,page,busy))persist();
                JobGroups.Group updated=jobGroups().get(group.key);
                if(group.key.equals(archiveServer)&&updated!=null){
                    if(!updated.page(targetPage).isEmpty()){
                        archivePage=targetPage;scroll=null;
                    }else if(edge.before!=null){
                        loadOlder(updated,targetPage);return;
                    }
                }
                renderIfVisible(true);
            });
        });
    }
    void loadOutput(Job job,boolean manual){
        if(!manual&&SystemClock.elapsedRealtime()<job.retryAfter)return;
        job.fetchRequested=true;
        poll(job);
    }
    void error(EditText e,String msg){e.requestFocus();e.setError(msg);}
    void message(String msg){Toast.makeText(getApplicationContext(),msg,Toast.LENGTH_LONG).show();}
    boolean persist(){
        if(store.save())return true;
        message("Speichern fehlgeschlagen");return false;
    }
    void renderIfVisible(boolean jobs){if(current==this&&history==jobs)render();}
    void launch(Device d,Action a,boolean wake){
        if(wake){begin(d,a,true);return;}
        if(!d.ready()||changing.contains(d.id))return;
        if(a.privileged||a.key.equals("shutdown"))new AlertDialog.Builder(this).setTitle(a.label()+" auf "+d.name+" starten?")
            .setMessage(a.description).setNegativeButton("Abbrechen",null)
            .setPositiveButton("Starten",(x,y)->begin(d,a,false)).show();
        else begin(d,a,false);
    }
    void begin(Device d,Action a,boolean wake){
        if(!wake&&(!d.ready()||changing.contains(d.id)))return;
        if(!wake&&SharedJobs.exclusiveJob(d,a,store.jobs)!=null){
            showJobGroup(d);
            message("Für diese Aktion wartet oder läuft bereits ein Auftrag.");
            return;
        }
        Job job=new Job(d,a,wake);
        store.jobs.add(0,job);
        if(!persist()){store.jobs.remove(job);return;}
        showJobGroup(d);
        reveal(job.networkKey());
        if(!wake){poll(job);return;}
        io.execute(()->{
            String issue=null;
            try{Network.wake(d.mac);}catch(Exception e){issue="Magic Packet konnte nicht gesendet werden";}
            final String failed=issue;
            runOnUiThread(()->{
                job.state=failed==null?"success":"failed";
                job.output=failed==null?"Magic Packet gesendet. Gerätestart nicht geprüft.":failed;
                persist();if(current!=null)current.renderIfVisible(true);
            });
        });
    }
    void poll(Job job){
        if(!job.needsPoll()||!busy.add(job.networkKey()))return;
        boolean accepted=job.accepted;int offset=job.offset();
        io.execute(()->{
            JobApi.Result result;
            try{result=JobApi.advance(Api.paired(job.base,job.pin,lan),tokens.read(job.credential),job.uid,job.action.key,accepted,offset);}
            catch(Exception e){result=new JobApi.Result();result.error=e;}
            final JobApi.Result received=result;
            runOnUiThread(()->apply(job,received));
        });
    }
    void apply(Job job,JobApi.Result result){
        busy.remove(job.networkKey());
        if(job.blocked)return;
        String oldState=job.state,oldNote=job.note;
        int offset=job.offset();
        boolean wasPending=job.outputPending,wasAccepted=job.accepted,wasCut=job.truncated;
        if(result.acknowledged&&!job.accepted){job.accepted=true;job.state="accepted";}
        Exception error=result.error;
        if(error==null){
            try{job.response(result.status);job.retryAfter=0;job.retryCount=0;}
            catch(Exception invalid){error=invalid;}
        }
        if(error!=null){
            job.note=problem(error);
            long backoff=Math.min(30000,2000L<<Math.min(4,job.retryCount++));
            job.retryAfter=SystemClock.elapsedRealtime()+backoff;
            if(error instanceof Api.Error){
                Api.Error api=(Api.Error)error;
                if(!job.accepted&&api.status==409&&api.reason.equals("action_in_progress")){
                    store.jobs.remove(job);
                    Main ui=current==null?this:current;
                    ui.openActiveJob(job,api);
                    return;
                }
                if(api.status==401||api.status==404){job.blocked=true;}
                if(!job.accepted&&(api.status==400||api.status==403||api.status==409||api.status==415)){
                    job.state="failed";
                    if(api.reason.equals("action_denied")&&current!=null)current.refresh(job.target);
                }
            }
        }
        if(wasAccepted!=job.accepted||offset!=job.offset()||wasPending!=job.outputPending||wasCut!=job.truncated||
            !oldState.equals(job.state)||!oldNote.equals(job.note)){
            persist();if(current!=null)current.render();
        }
        if(job.outputPending&&error==null&&current!=null&&current.started&&current.history)poll(job);
    }
    void openActiveJob(Job attempted,Api.Error conflict){
        message("Für diese Aktion wartet oder läuft bereits ein Auftrag.");
        Job active=null;
        if(conflict.activeJobId!=null&&("queued".equals(conflict.activeState)||"running".equals(conflict.activeState))){
            try{
                Api.path(conflict.activeJobId);
                for(Job known:store.jobs)if(known.uid.equals(conflict.activeJobId)&&SharedJobs.sameServer(attempted.target,known)){
                    active=known;break;
                }
                if(active==null){
                    active=new Job(attempted.target,attempted.action,false,conflict.activeJobId,System.currentTimeMillis());
                    active.state=conflict.activeState;
                    active.accepted=true;
                    active.shared=true;
                    active.discovered=true;
                    store.jobs.add(0,active);
                }
            }catch(IllegalArgumentException ignored){}
        }
        persist();
        showJobGroup(attempted.target);
        if(active!=null){
            View card=scroll.findViewWithTag(active.networkKey());
            if(card!=null)card.post(()->card.requestRectangleOnScreen(new Rect(0,0,card.getWidth(),
                Math.min(card.getHeight(),dp(220))),false));
            poll(active);
        }
        syncShared(attempted.target,true);
    }
    static String problem(Exception error){
        if(error instanceof SSLException)return "TLS-Verbindung abgelehnt. DNS-Name und Zertifikat-Fingerabdruck prüfen.";
        if(error instanceof java.net.UnknownHostException)return "DNS-Name derzeit nicht auflösbar.";
        if(error instanceof Api.Error){
            Api.Error e=(Api.Error)error;
            switch(e.reason){
                case "pairing_denied": return "Kopplungscode ungültig, abgelaufen oder verbraucht. Erzeuge unter „Gerät koppeln“ einen neuen Code.";
                case "action_denied": return "Aktion ist nicht mehr freigegeben.";
                case "unauthorized": return "Kopplung vom Server abgelehnt.";
                case "queue_full": case "job_capacity": return "Server ausgelastet. Derselbe Auftrag wird erneut angefragt.";
                case "id_conflict": return "Auftragskennung ist bereits anders belegt.";
                case "action_in_progress": return "Für diese Aktion wartet oder läuft bereits ein Auftrag.";
                case "job_not_found": return "Der Server kennt diesen Auftrag nicht mehr.";
                case "network_denied": return "Der Server verweigert Anfragen aus diesem Netz.";
                default:return "Server meldet "+e.status+".";
            }
        }
        if(error instanceof JSONException||error instanceof IllegalArgumentException)return "Ungültige API-Antwort.";
        return "Rechner derzeit nicht erreichbar oder keine gültige Antwort.";
    }
}
