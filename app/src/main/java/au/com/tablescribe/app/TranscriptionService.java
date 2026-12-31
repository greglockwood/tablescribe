package au.com.tablescribe.app;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class TranscriptionService extends Service {
    static final String CHANNEL="processing";
    static volatile String runningId=null;
    static volatile String liveStatus="";
    static volatile int liveProgress=0;
    private final AtomicBoolean paused=new AtomicBoolean();
    private Thread worker;
    private PowerManager.WakeLock wake;
    private static final int RATE=16000, CORE=60*RATE, PAD=5*RATE;

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(CHANNEL,"Transcription progress",NotificationManager.IMPORTANCE_LOW));
    }
    private Notification notification(String message,int pct) {
        var open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        var pause=PendingIntent.getService(this,1,new Intent(this,TranscriptionService.class).setAction("pause"),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("TableScribe").setContentText(message).setContentIntent(open).setOnlyAlertOnce(true)
            .setOngoing(true).setProgress(100,pct,pct<0).addAction(android.R.drawable.ic_media_pause,"Pause",pause).build();
    }
    private void status(String text,int progress) {
        liveStatus=text; liveProgress=progress;
        getSystemService(NotificationManager.class).notify(7,notification(text,progress));
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if(intent==null) { stopSelf(); return START_NOT_STICKY; }
        if("pause".equals(intent.getAction())) { if(runningId==null){stopSelf();return START_NOT_STICKY;} paused.set(true); status("Pausing at the next safe checkpoint…",liveProgress); return START_NOT_STICKY; }
        if(worker!=null && worker.isAlive()) return START_NOT_STICKY;
        String id=intent.getStringExtra("id");
        if(id==null) {stopSelf();return START_NOT_STICKY;}
        paused.set(false);runningId=id;
        startForeground(7,notification("Preparing session…",-1));
        wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"TableScribe:processing");
        wake.acquire(6*60*60*1000L);
        worker=new Thread(()->{
            try { process(id); publish(id); }
            finally {
                if(wake!=null && wake.isHeld())wake.release();
                runningId=null;
                new Handler(Looper.getMainLooper()).post(()->{stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();});
            }
        },"session-worker");
        worker.start(); return START_NOT_STICKY;
    }
    private void publish(String id) {
        var store=new SessionStore(this);
        var library=Library.open(this);
        if(library==null)return;
        try { library.publish(store,store.get(id)); }
        catch(Exception e) {
            // The transcript is safe in private storage, so report this without failing the session.
            try { store.save(store.get(id).put("error","Could not copy to your TableScribe folder: "+e.getMessage())); }
            catch(Exception saving) { android.util.Log.w("TableScribe","Cannot record publish failure",saving); }
        }
    }
    private void process(String id) {
        var store=new SessionStore(this);
        JSONObject job=null;
        try {
            job=store.get(id); File dir=store.dir(id);
            if("Complete".equals(job.optString("state")))return;
            if(!store.ready())throw new IOException("Import all four model files first");
            // Prevent incompatible speaker centroids after model changes.
            String hashes=store.fingerprints();
            if(job.has("modelHashes")&&!hashes.equals(job.getString("modelHashes")))
                throw new IOException("The models have changed. Restore the original files or create a new session.");
            job.put("modelHashes",hashes).put("state","Preparing audio").put("error","");store.save(job);
            File pcm=new File(dir,"audio.pcm"), tmp=new File(dir,"audio.pcm.incomplete");
            if(!pcm.exists()) {
                status("Decoding recording…",-1);
                if(tmp.exists()&&!tmp.delete())throw new IOException("Cannot remove incomplete audio");
                try {
                    AudioDecoder.decode(this,Uri.parse(job.getString("uri")),tmp,paused::get,
                        (a,b)->status("Decoding "+SessionStore.timestamp(a/1e6),b>0?(int)Math.min(15,15.0*a/b):-1));
                    if(paused.get())throw new InterruptedIOException("Paused");
                    if(!tmp.renameTo(pcm))throw new IOException("Cannot commit decoded audio");
                } finally { if(tmp.exists())tmp.delete(); }
            }
            long total=pcm.length()/2;
            if(total==0 || pcm.length()%2!=0)throw new IOException("Invalid PCM cache");
            job.put("duration",total/(double)RATE).put("state","Transcribing");store.save(job);
            var matcher=new SpeakerMatcher(job.optInt("maxSpeakers",0));
            List<JSONObject> existing=SessionStore.chunks(dir);
            if(!existing.isEmpty())SessionStore.restore(matcher,existing.get(existing.size()-1).getJSONArray("centroids"));
            int blocks=(int)((total+CORE-1)/CORE);
            if(existing.size()>blocks)throw new IOException("Unexpected checkpoints");
            try(var engine=new NativeEngine(store.models);var file=new RandomAccessFile(pcm,"r")){
                for(int i=existing.size();i<blocks;i++) {
                    if(paused.get())throw new InterruptedIOException("Paused");
                    long start=(long)i*CORE,end=Math.min(total,start+CORE);
                    long left=Math.max(0,start-PAD),right=Math.min(total,end+PAD);
                    float[] audio=AudioDecoder.read(file,left,right);
                    int pct=15+(int)(85L*i/blocks);
                    status("Transcribing "+SessionStore.timestamp(start/(double)RATE)+" / "+SessionStore.timestamp(total/(double)RATE),pct);
                    JSONArray asr=engine.transcribe(audio,job.optString("vocabulary"));
                    if(paused.get())throw new InterruptedIOException("Paused");
                    status("Identifying speakers · part "+(i+1)+" of "+blocks,pct);
                    var spans=new ArrayList<SpeakerMatcher.Span>();var labels=new TreeSet<Integer>();
                    float[] diar=engine.diarise(audio);
                    for(int k=0;k+2<diar.length;k+=3) {
                        double a=diar[k], b=diar[k+1]; int label=(int)diar[k+2];
                        if(!Double.isFinite(a)||!Double.isFinite(b)||b<=a||label<0)continue;
                        spans.add(new SpeakerMatcher.Span(Math.max(0,a),Math.min(audio.length/(double)RATE,b),label));labels.add(label);
                    }
                    var voices=new ArrayList<SpeakerMatcher.Voice>();
                    for(int l:labels) {
                        if(paused.get())throw new InterruptedIOException("Paused");
                        float[] clean=SpeakerMatcher.cleanVoice(audio,spans,l);
                        voices.add(new SpeakerMatcher.Voice(l,clean.length==0?new float[0]:engine.embedding(clean)));
                    }
                    Map<Integer,SpeakerMatcher.Match> matches=matcher.match(voices);
                    var out=new JSONArray();
                    for(int n=0;n<asr.length();n++) {
                        JSONObject w=asr.getJSONObject(n);String text=w.getString("text");
                        if(text.trim().isEmpty())continue;
                        double a=w.getDouble("start"), b=w.getDouble("end");
                        if(!Double.isFinite(a)||!Double.isFinite(b)||b<a||b<0)continue;
                        double absA=Math.max(0,a+left/(double)RATE),absB=Math.min(total/(double)RATE,b+left/(double)RATE);
                        if(absB<absA||!SpeakerMatcher.owns(absA,absB,start/(double)RATE,end/(double)RATE,i+1==blocks))continue;
                        var label=SpeakerMatcher.label(a,b,spans,matches);
                        out.put(new JSONObject().put("text",text).put("start",absA).put("end",absB)
                            .put("speaker",label.speaker()).put("overlap",label.overlap()).put("join",w.optBoolean("join")));
                    }
                    // Atomic chunk: words and matching state advance together.
                    SessionStore.write(SessionStore.chunk(dir,i),new JSONObject().put("index",i)
                        .put("start",start/(double)RATE).put("end",end/(double)RATE)
                        .put("centroids",SessionStore.centroids(matcher)).put("words",out));
                    job.put("progress",15+(int)(85L*(i+1)/blocks));store.save(job);
                }
            }
            job.put("state","Complete").put("progress",100);store.save(job);
            // Normalised PCM is no longer needed; original recording stays untouched.
            pcm.delete();status("Transcript complete",100);
        } catch(InterruptedIOException e) {
            if(job!=null) try {job.put("state","Paused").put("error","");store.save(job);}catch(Exception ignored){}
        } catch(Exception | LinkageError e) {
            if(job!=null)try{job.put("state","Failed").put("error",String.valueOf(e.getMessage()));store.save(job);}catch(Exception ignored){}
            status("Processing failed. Open app for details.",-1);
        }
    }
    @Override public void onTimeout(int startId,int fgsType) {
        // Android 15 foreground-service limit: stop promptly; last chunk is durable.
        paused.set(true);
        stopSelf();
    }
    @Override public void onDestroy() { paused.set(true); super.onDestroy(); }
    @Override public IBinder onBind(Intent i){return null;}
}
