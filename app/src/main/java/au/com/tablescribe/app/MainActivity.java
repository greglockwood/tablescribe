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

public final class MainActivity extends ScreenActivity {
    private static final int IMPORT_AUDIO=20, IMPORT_MODEL=30, EXPORT_MD=40, EXPORT_JSON=41, PICK_FOLDER=50, PICK_SESSION=60;
    private SessionStore store;
    private LinearLayout page, modelSection, newSession;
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
    private Library library;
    private String campaignId;
    /** Ticked vocabulary lists, or null to use the campaign's default. */
    private ArrayList<String> chosenLists;
    private String extraWords="", maxSpeakers="0";
    private final Runnable ticker=new Runnable() {
        @Override public void run(){ refresh();handler.postDelayed(this,900); }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store=new SessionStore(this);
        if(state!=null) {
            selectedId=state.getString("selected"); importingModel=state.getString("model");
            exportId=state.getString("exportId"); pendingName=state.getString("pendingName");
            campaignId=state.getString("campaign");chosenLists=state.getStringArrayList("lists");
            extraWords=state.getString("extraWords","");maxSpeakers=state.getString("maxSpeakers","0");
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
        rememberTyped();b.putString("campaign",campaignId);b.putStringArrayList("lists",chosenLists);
        b.putString("extraWords",extraWords);b.putString("maxSpeakers",maxSpeakers);
    }
    @Override protected void onResume(){super.onResume();showNewSession();handler.removeCallbacks(ticker);handler.post(ticker);}
    @Override protected void onPause(){rememberTyped();handler.removeCallbacks(ticker);super.onPause();}
    @Override protected void onDestroy(){handler.removeCallbacks(ticker);releasePlayer();super.onDestroy();}
    private void build(){
        page=page();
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
        newSession=column(WHITE,16);add(page,newSession,16);
        var library=column(WHITE,16);add(page,library,16);add(library,label("Library",19,INK,true),0);
        add(library,button("Campaigns and sessions",false,()->openScreen(CampaignsActivity.class)),8);
        add(library,button("Vocabulary lists",false,()->openScreen(VocabularyActivity.class)),8);
        add(library,button("Choose TableScribe folder",false,()->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),PICK_FOLDER)),8);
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
        if(result!=RESULT_OK||data==null)return;
        if(request==PICK_SESSION){selectedId=data.getStringExtra("id");return;}
        if(data.getData()==null)return;
        Uri uri=data.getData();
        if(request==PICK_FOLDER) {
            attempt(()->{Library.choose(this,uri);Library.open(this).adopt(store);showNewSession();});
        }else if(request==IMPORT_AUDIO) {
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
            .setMessage("Deletes transcript, voice embeddings, audio cache and its files in your TableScribe folder. The original recording is not deleted.")
            .setNegativeButton("Keep session",null).setPositiveButton("Delete",(d,b)->{
                if(id.equals(TranscriptionService.runningId))return;
                attempt(()->{
                    if(library!=null)library.unpublish(store.get(id));
                    store.delete(id);
                    if(id.equals(selectedId))selectedId=null;
                    refresh();toast("Local session deleted");
                });
            }).show();
    }
    private void openScreen(Class<?> screen){
        if(library==null){toast("Choose a TableScribe folder first");return;}
        startActivityForResult(new Intent(this,screen),PICK_SESSION);
    }
    private void rememberTyped(){
        if(vocab!=null)extraWords=vocab.getText().toString();
        if(speakerLimit!=null)maxSpeakers=speakerLimit.getText().toString();
    }
    private void showNewSession(){
        rememberTyped();vocab=null;speakerLimit=null;
        library=Library.open(this);
        newSession.removeAllViews();add(newSession,label("New session",19,INK,true),0);
        if(library==null){
            add(newSession,label("Choose a TableScribe folder below, such as Documents/TableScribe, to keep campaigns, vocabulary lists and transcripts.",14,MUTED,false),6);
            return;
        }
        attempt(this::showSessionForm);
    }
    private void showSessionForm()throws Exception{
        JSONObject campaigns=library.campaigns();
        var ids=new ArrayList<String>();campaigns.keys().forEachRemaining(ids::add);
        if(!ids.contains(campaignId)){campaignId=ids.get(0);chosenLists=null;}
        var names=ids.stream().map(id->campaigns.optJSONObject(id).optString("name",id)).toArray(String[]::new);
        add(newSession,button("Campaign: "+names[ids.indexOf(campaignId)],false,()->
            new AlertDialog.Builder(this).setTitle("Campaign").setItems(names,(d,which)->{
                campaignId=ids.get(which);chosenLists=null;showNewSession();
            }).show()),8);
        choose=button("Choose a recording",false,()->pick(IMPORT_AUDIO,"audio/*"));add(newSession,choose,8);
        selectedAudio=label(pendingName==null?"No recording chosen":pendingName,14,MUTED,false);add(newSession,selectedAudio,4);
        var lists=library.listNames();
        if(chosenLists==null)chosenLists=defaultLists(lists);
        chosenLists.retainAll(lists);
        add(newSession,label("Vocabulary lists",15,INK,true),8);
        if(lists.isEmpty())add(newSession,label("None yet. Add one under Vocabulary lists.",14,MUTED,false),0);
        for(String list:lists){
            var box=new CheckBox(this);box.setText(list);box.setTextColor(INK);box.setChecked(chosenLists.contains(list));
            box.setOnCheckedChangeListener((view,checked)->{if(checked)chosenLists.add(list);else chosenLists.remove(list);});
            add(newSession,box,0);
        }
        vocab=field("Extra words for this session only (optional)",MULTILINE|UNCORRECTED);vocab.setText(extraWords);add(newSession,vocab,8);
        speakerLimit=field("Maximum speakers (0 = automatic)",android.text.InputType.TYPE_CLASS_NUMBER);speakerLimit.setText(maxSpeakers);add(newSession,speakerLimit,6);
        add(newSession,button("Create session",true,this::createSession),12);
    }
    /** The lists used by the campaign's latest session, or else the only list there is. */
    private ArrayList<String> defaultLists(List<String> lists){
        for(JSONObject job:store.list()){
            JSONArray used=job.optJSONArray("vocabularyLists");
            if(!campaignId.equals(job.optString("campaign"))||used==null)continue;
            var out=new ArrayList<String>();
            for(int i=0;i<used.length();i++)out.add(used.optString(i));
            return out;
        }
        return new ArrayList<>(lists.size()==1?lists:List.of());
    }
    private void createSession(){
        if(pendingAudio==null){toast("Choose a recording first");return;}
        attempt(()->{
            rememberTyped();
            String s=maxSpeakers.trim();
            int max=s.isEmpty()?0:Integer.parseInt(s);
            if(max<0||max>30)throw new IllegalArgumentException("Enter 0–30 speakers");
            var texts=new ArrayList<String>();
            for(String list:chosenLists)texts.add(library.readList(list));
            texts.addAll(Library.characterNames(library.campaigns().getJSONObject(campaignId)));
            texts.add(extraWords);
            var job=store.create(pendingAudio,pendingName,Vocabulary.combine(texts),max);
            job.put("campaign",campaignId).put("vocabularyLists",new JSONArray(chosenLists));
            store.save(job);library.publish(store,job);
            selectedId=job.getString("id");pendingAudio=null;pendingName=null;
            extraWords="";chosenLists=null;vocab=null;showNewSession();refresh();
        });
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
                        SessionStore.write(new File(dir,"aliases.json"),names);
                        if(library!=null)library.publish(store,store.get(id));toast("Speaker names saved");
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
}
