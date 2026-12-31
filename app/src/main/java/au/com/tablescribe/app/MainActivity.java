package au.com.tablescribe.app;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;

public final class MainActivity extends Activity {
    private static final int IMPORT_AUDIO=20, IMPORT_MODEL=30, EXPORT_MD=40, EXPORT_JSON=41;
    private static final int PAPER=0xfff5f3ed, INK=0xff243b36, MUTED=0xff5d6e69, GREEN=0xff35685d, WHITE=0xffffffff;
    private SessionStore store;
    private LinearLayout page, modelSection, sessions;
    private TextView currentStatus,selectedAudio,modelsStatus;
    private ProgressBar progress;
    private Button start,pause,exportMd,exportJson,review,choose,delete;
    private EditText vocab,speakerLimit;
    private Uri pendingAudio;
    private String pendingName, selectedId, exportId;
    private String importingModel;
    private boolean importing;
    private MediaPlayer player;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private String listSignature="";
    private final Runnable ticker=new Runnable() {
        @Override public void run(){ refresh();handler.postDelayed(this,900); }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store=new SessionStore(this);
        if(state!=null) {
            selectedId=state.getString("selected"); importingModel=state.getString("model");
            exportId=state.getString("exportId"); pendingName=state.getString("pendingName");
            String audio=state.getString("pendingAudio"); if(audio!=null)pendingAudio=Uri.parse(audio);
        }
        if(selectedId==null && !store.list().isEmpty()) selectedId=store.list().get(0).optString("id");
        build(); refresh();
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},1);
    }
    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);b.putString("selected",selectedId);b.putString("model",importingModel);
        b.putString("exportId",exportId);b.putString("pendingName",pendingName);
        if(pendingAudio!=null)b.putString("pendingAudio",pendingAudio.toString());
    }
    @Override protected void onResume(){super.onResume();handler.removeCallbacks(ticker);handler.post(ticker);}
    @Override protected void onPause(){handler.removeCallbacks(ticker);super.onPause();}
    @Override protected void onDestroy(){handler.removeCallbacks(ticker);releasePlayer();super.onDestroy();}
    private int dp(float v){return (int)(v*getResources().getDisplayMetrics().density+0.5f);}
    private GradientDrawable bg(int color,int radius) {var d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private TextView label(String text,int size,int color,boolean bold) {
        TextView t=new TextView(this);t.setText(text);t.setTextSize(size);t.setTextColor(color);
        if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        t.setPadding(0,dp(4),0,dp(4));return t;
    }
    private void add(LinearLayout group,View view,int gap) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(gap);group.addView(view,p);
    }
    private LinearLayout column(int colour,int padding) {
        var v=new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);v.setBackground(bg(colour,18));
        v.setPadding(dp(padding),dp(padding),dp(padding),dp(padding));return v;
    }
    private Button button(String text,boolean primary,Runnable action) {
        Button b=new Button(this);b.setText(text);b.setAllCaps(false);b.setTextSize(15);
        b.setTextColor(primary?WHITE:INK);b.setBackground(bg(primary?GREEN:0xffe4ece6,12));
        b.setMinHeight(dp(48));b.setPadding(dp(12),dp(7),dp(12),dp(7));b.setOnClickListener(v->action.run());return b;
    }
    private EditText field(String hint,int inputType) {
        var e=new EditText(this);e.setHint(hint);e.setTextSize(15);e.setInputType(inputType);
        e.setTextColor(INK);e.setHintTextColor(MUTED);return e;
    }
    private void build(){
        var sc=new ScrollView(this);sc.setFillViewport(true);
        page=column(PAPER,20);sc.addView(page);setContentView(sc);
        add(page,label("TableScribe",32,INK,true),0);
        add(page,label("Local, speaker-labelled session transcripts",16,MUTED,false),0);
        LinearLayout current=column(WHITE,16);
        add(page,current,20);add(current,label("Selected session",19,INK,true),0);
        currentStatus=label("No session selected",15,MUTED,false);add(current,currentStatus,6);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setMax(100);add(current,progress,8);
        start=button("Start / resume transcription",true,this::startSelected);add(current,start,14);
        pause=button("Pause after current window",false,()->startService(new Intent(this,TranscriptionService.class).setAction("pause")));add(current,pause,8);
        review=button("Review speakers and listen",false,this::reviewSpeakers);add(current,review,8);
        exportMd=button("Export Markdown",false,()->export(EXPORT_MD));add(current,exportMd,8);
        exportJson=button("Export timestamped JSON",false,()->export(EXPORT_JSON));add(current,exportJson,8);
        delete=button("Delete local session",false,this::deleteSession);add(current,delete,8);
        var newJob=column(WHITE,16);add(page,newJob,16);add(newJob,label("New session",19,INK,true),0);
        choose=button("Choose a recording",false,()->pick(IMPORT_AUDIO,"audio/*"));add(newJob,choose,8);
        selectedAudio=label(pendingName==null?"No recording chosen":pendingName,14,MUTED,false);add(newJob,selectedAudio,4);
        vocab=field("Character names, places, unusual terms (optional)",android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        vocab.setMinLines(2);add(newJob,vocab,8);
        speakerLimit=field("Maximum speakers (0 = automatic)",android.text.InputType.TYPE_CLASS_NUMBER);speakerLimit.setText("0");add(newJob,speakerLimit,6);
        add(newJob,button("Create session",true,this::createSession),12);
        var history=column(WHITE,16);add(page,history,16);add(history,label("Session library",19,INK,true),0);
        sessions=column(WHITE,0);add(history,sessions,6);
        modelSection=column(WHITE,16);add(page,modelSection,16);add(modelSection,label("Offline models",19,INK,true),0);
        modelsStatus=label("",14,MUTED,false);add(modelSection,modelsStatus,6);
        String[] labels={"TinyASR English (.tzf or .tzf.gz)","Silero VAD (.onnx)","Pyannote segmentation (.onnx)","Speaker embedding (.onnx)"};
        for(int i=0;i<labels.length;i++){
            int k=i;Button b=button("Import "+labels[k],false,()->{
                if(TranscriptionService.runningId!=null||importing){toast("Pause processing before changing models");return;}
                importingModel=SessionStore.MODELS[k];pick(IMPORT_MODEL,"*/*");
            });add(modelSection,b,6);
        }
        add(modelSection,label("Model files are imported once. The app has no internet permission. See the project README for sources.",13,MUTED,false),8);
    }
    private void refresh(){
        if(isFinishing())return;
        modelsStatus.setText((store.ready()?"All four model files imported":"Import all four model files before starting")+"\n"+
            (importing?"Import in progress…":String.join("  ·  ",Arrays.stream(SessionStore.MODELS).map(m->(new File(store.models,m).length()>0?"✓ ":"○ ")+m).toArray(String[]::new))));
        var jobs=store.list();StringBuilder signature=new StringBuilder();
        for(JSONObject j:jobs)signature.append(j.optString("id")).append(j.optString("state")).append(j.optInt("progress")).append(j.optString("name"));
        signature.append(selectedId);
        if(!signature.toString().equals(listSignature)) {
            listSignature=signature.toString();sessions.removeAllViews();
            if(jobs.isEmpty())add(sessions,label("No sessions yet",14,MUTED,false),0);
            for(JSONObject j:jobs) {
                String id=j.optString("id");
                add(sessions,button(j.optString("name")+" · "+j.optString("state")+(id.equals(selectedId)?" ✓":""),false,()->{selectedId=id;refresh();}),5);
            }
        }
        boolean running=TranscriptionService.runningId!=null;
        boolean active=selectedId!=null&&selectedId.equals(TranscriptionService.runningId);
        JSONObject j=null;try{if(selectedId!=null)j=store.get(selectedId);}catch(Exception ignored){}
        if(j==null){currentStatus.setText("No session selected");progress.setProgress(0);}
        else{
            String state=j.optString("state"),error=j.optString("error");
            if(!running && (state.equals("Transcribing")||state.equals("Preparing audio")))state="Interrupted — resume available";
            currentStatus.setText(j.optString("name")+"\n"+(active?TranscriptionService.liveStatus:state)+
                (j.has("duration")?"  ·  "+SessionStore.timestamp(j.optDouble("duration")):"")+(error.isEmpty()?"":"\n"+error));
            int p=active?TranscriptionService.liveProgress:j.optInt("progress");
            progress.setIndeterminate(active&&p<0);if(p>=0)progress.setProgress(p);
        }
        boolean available=j!=null&&SessionStore.chunk(store.dir(selectedId),0).exists();
        start.setEnabled(j!=null&&!running&&!importing&&store.ready()&&!"Complete".equals(j.optString("state")));
        pause.setEnabled(active);review.setEnabled(available&&!active);
        exportMd.setEnabled(available&&!active);exportJson.setEnabled(available&&!active);delete.setEnabled(j!=null&&!active);
    }
    private void pick(int code,String mime){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType(mime).addCategory(Intent.CATEGORY_OPENABLE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i,code);
    }
    private String displayName(Uri uri){
        try(var c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(c!=null&&c.moveToFirst())return c.getString(0);
        }catch(Exception ignored){}return "Recording";
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        Uri uri=data.getData();
        if(request==IMPORT_AUDIO) {
            try {
                getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
                pendingAudio=uri;pendingName=displayName(uri);selectedAudio.setText(pendingName);
            }catch(Exception e){toast("Cannot retain file access: "+e.getMessage());}
        }else if(request==IMPORT_MODEL && importingModel!=null) {
            String model=importingModel;importingModel=null;
            if(TranscriptionService.runningId!=null||importing){toast("Pause processing before importing models");return;}
            importing=true;refresh();
            new Thread(()->{
                File target=new File(store.models,model), tmp=new File(store.models,model+".tmp");
                try(InputStream raw=getContentResolver().openInputStream(uri)){
                    if(raw==null)throw new IOException("Cannot open model");
                    var input=new PushbackInputStream(new BufferedInputStream(raw),2);
                    byte[] magic=new byte[2];int n=input.read(magic);if(n>0)input.unread(magic,0,n);
                    InputStream decoded=n==2 && (magic[0]&255)==31 && (magic[1]&255)==139?new GZIPInputStream(input):input;
                    try(var out=new FileOutputStream(tmp)) {
                        byte[] b=new byte[65536];long total=0;int len;while((len=decoded.read(b))!=-1){total+=len;if(total>1024L*1024*1024)throw new IOException("Model exceeds 1 GiB");out.write(b,0,len);}
                        if(total==0)throw new IOException("Empty model");
                        out.getFD().sync();
                    }
                    android.system.Os.rename(tmp.getPath(),target.getPath());
                    runOnUiThread(()->toast("Imported "+model));
                }catch(Exception e){runOnUiThread(()->toast("Import failed: "+e.getMessage()));}
                finally{tmp.delete();runOnUiThread(()->{importing=false;refresh();});}
            }).start();
        }else if(request==EXPORT_MD||request==EXPORT_JSON){
            String id=exportId;if(id==null)return;
            new Thread(()->{
                try(var out=getContentResolver().openOutputStream(uri,"wt")){
                    if(out==null)throw new IOException("Cannot open destination");
                    JSONObject j=store.get(id);File d=store.dir(id);
                    String content=request==EXPORT_MD?SessionStore.markdown(d,j):SessionStore.exportJson(d,j).toString(2);
                    out.write(content.getBytes(StandardCharsets.UTF_8));runOnUiThread(()->toast("Transcript exported"));
                }catch(Exception e){runOnUiThread(()->toast("Export failed: "+e.getMessage()));}
            }).start();
        }
    }
    private void deleteSession(){
        if(selectedId==null||selectedId.equals(TranscriptionService.runningId))return;
        String id=selectedId;
        new AlertDialog.Builder(this).setTitle("Delete local session?")
            .setMessage("Deletes transcript, voice embeddings and audio cache. The original recording is not deleted.")
            .setNegativeButton("Keep session",null).setPositiveButton("Delete",(d,b)->{
                if(id.equals(TranscriptionService.runningId))return;
                try {
                    deleteTree(store.dir(id));
                    if(id.equals(selectedId))selectedId=null;
                    refresh();toast("Local session deleted");
                }catch(Exception e){toast("Could not delete session: "+e.getMessage());}
            }).show();
    }
    private static void deleteTree(File file)throws IOException {
        File[] children=file.listFiles();
        if(children!=null)for(File child:children)deleteTree(child);
        if(!file.delete())throw new IOException("Could not remove "+file.getName());
    }
    private void createSession(){
        if(pendingAudio==null){toast("Choose a recording first");return;}
        try{
            String s=speakerLimit.getText().toString().trim();
            int max=s.isEmpty()?0:Integer.parseInt(s);
            if(max<0||max>30)throw new IllegalArgumentException("Enter 0–30 speakers");
            var job=store.create(pendingAudio,pendingName,vocab.getText().toString(),max);
            selectedId=job.getString("id");pendingAudio=null;pendingName=null;selectedAudio.setText("No recording chosen");
            vocab.setText("");refresh();
        }catch(Exception e){toast(e.getMessage());}
    }
    private void startSelected(){
        if(selectedId==null||TranscriptionService.runningId!=null||importing||!store.ready())return;
        startForegroundService(new Intent(this,TranscriptionService.class).putExtra("id",selectedId));
        start.setEnabled(false);
    }
    private void export(int request){
        try{
            exportId=selectedId;String name=store.get(exportId).getString("name").replaceAll("[^a-zA-Z0-9 ._-]","_");
            boolean md=request==EXPORT_MD;
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(md?"text/markdown":"application/json")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,name+(md?".md":".json")),request);
        }catch(Exception e){toast(e.getMessage());}
    }
    private void reviewSpeakers(){
        final String id=selectedId;
        try{
            File dir=store.dir(id);JSONObject names=SessionStore.aliases(dir),job=store.get(id);
            List<JSONObject> words=SessionStore.words(dir);
            var samples=new TreeMap<Integer,Double>();var counts=new TreeMap<Integer,Integer>();
            for(JSONObject w:words){
                int n=w.getInt("speaker");
                if(n>0){counts.merge(n,1,Integer::sum);if(!w.optBoolean("overlap"))samples.putIfAbsent(n,w.getDouble("start"));}
            }
            LinearLayout content=column(WHITE,16);ScrollView scroll=new ScrollView(this);scroll.addView(content);
            add(content,label("Listen to a sample, then name each voice. Names apply to the whole session.",14,MUTED,false),0);
            Map<Integer,EditText> edits=new TreeMap<>();
            for(int n:counts.keySet()){
                add(content,label("Speaker "+n+" · "+counts.get(n)+" words",16,INK,true),8);
                EditText edit=field("Name or character",android.text.InputType.TYPE_CLASS_TEXT);edit.setText(names.optString(""+n,""));edits.put(n,edit);add(content,edit,0);
                if(samples.containsKey(n))add(content,button("Listen at "+SessionStore.timestamp(samples.get(n)),false,()->play(Uri.parse(job.optString("uri")),samples.get(n))),4);
            }
            if(counts.isEmpty())add(content,label("No confident speaker assignments yet.",15,MUTED,false),8);
            StringBuilder preview=new StringBuilder();int last=-1;
            for(int i=0;i<Math.min(words.size(),150);i++){
                JSONObject w=words.get(i);int n=w.getInt("speaker");
                if(n!=last){preview.append("\n[").append(SessionStore.timestamp(w.getDouble("start"))).append("] ").append(SessionStore.speaker(names,n)).append(": ");last=n;}
                preview.append(w.getString("text")).append(' ');
            }
            add(content,label("Transcript preview",17,INK,true),14);add(content,label(preview.toString().trim(),14,INK,false),2);
            AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Review speakers").setView(scroll)
                .setPositiveButton("Save names",(d,b)->{
                    try{
                        for(var e:edits.entrySet())names.put(""+e.getKey(),e.getValue().getText().toString().trim());
                        SessionStore.write(new File(dir,"aliases.json"),names);toast("Speaker names saved");
                    }catch(Exception ex){toast(ex.getMessage());}
                }).setNegativeButton("Close",null).create();
            dialog.setOnDismissListener(d->releasePlayer());dialog.show();
        }catch(Exception e){toast("Cannot read transcript: "+e.getMessage());}
    }
    private void play(Uri audio,double seconds){
        releasePlayer();
        try{
            MediaPlayer p=new MediaPlayer();player=p;p.setDataSource(this,audio);
            p.setOnPreparedListener(mp->{if(player==mp)mp.seekTo((long)(seconds*1000),MediaPlayer.SEEK_CLOSEST);});
            p.setOnSeekCompleteListener(mp->{if(player==mp){mp.start();handler.postDelayed(()->{if(player==mp)releasePlayer();},12000);}});
            p.setOnErrorListener((mp,what,extra)->{if(player==mp)releasePlayer();toast("Cannot play sample");return true;});
            p.prepareAsync();
        }catch(Exception e){releasePlayer();toast(e.getMessage());}
    }
    private void releasePlayer(){if(player!=null){player.release();player=null;}}
    private void toast(String msg){Toast.makeText(this,msg==null?"Unexpected error":msg,Toast.LENGTH_LONG).show();}
}
