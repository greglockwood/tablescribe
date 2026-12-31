package au.com.tablescribe.app;

import android.content.Context;
import android.net.Uri;
import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

final class SessionStore {
    static final String[] MODELS={"asr.tzf","vad.onnx","segmentation.onnx","embedding.onnx"};
    final File root,models;
    SessionStore(Context c) {
        root=new File(c.getFilesDir(),"sessions");root.mkdirs();
        models=new File(c.getFilesDir(),"models");models.mkdirs();
    }
    File dir(String id) {
        if(!id.matches("[0-9a-f-]{36}")) throw new IllegalArgumentException("Invalid session id");
        return new File(root,id);
    }
    JSONObject create(Uri uri,String name,String vocab,int expected) throws Exception {
        String id=UUID.randomUUID().toString(); File d=dir(id);
        if(!d.mkdir()) throw new IOException("Cannot create session");
        var j=new JSONObject().put("id",id).put("uri",uri.toString()).put("name",name)
            .put("vocabulary",vocab).put("maxSpeakers",expected).put("state","Ready")
            .put("progress",0).put("created",System.currentTimeMillis());
        save(j); return j;
    }
    JSONObject get(String id) throws Exception { return read(new File(dir(id),"session.json")); }
    void save(JSONObject job) throws Exception { write(new File(dir(job.getString("id")),"session.json"),job); }
    List<JSONObject> list() {
        var out=new ArrayList<JSONObject>();
        File[] dirs=root.listFiles(File::isDirectory);
        if(dirs!=null) for(File d:dirs) try { out.add(get(d.getName())); } catch(Exception ignored){}
        out.sort(Comparator.comparingLong((JSONObject j)->j.optLong("created")).reversed());
        return out;
    }
    void delete(String id) throws IOException { deleteTree(dir(id)); }
    private static void deleteTree(File file) throws IOException {
        File[] children=file.listFiles();
        if(children!=null)for(File child:children)deleteTree(child);
        if(!file.delete())throw new IOException("Could not remove "+file.getName());
    }
    static JSONObject read(File file) throws Exception {
        return new JSONObject(new String(new AtomicFile(file).readFully(),StandardCharsets.UTF_8));
    }
    static void write(File file,JSONObject j) throws Exception {
        AtomicFile a=new AtomicFile(file); FileOutputStream out=a.startWrite();
        try { out.write(j.toString().getBytes(StandardCharsets.UTF_8)); a.finishWrite(out); }
        catch(Exception e) { a.failWrite(out); throw e; }
    }
    static File chunk(File dir,int i) { return new File(dir,String.format(Locale.ROOT,"chunk-%05d.json",i)); }
    static List<JSONObject> chunks(File d) throws Exception {
        var list=new ArrayList<JSONObject>();
        for(int i=0;chunk(d,i).exists() || new File(chunk(d,i).getPath()+".bak").exists();i++) {
            JSONObject j=read(chunk(d,i)); if(j.getInt("index")!=i) throw new IOException("Invalid checkpoint");
            list.add(j);
        }
        return list;
    }
    static JSONObject aliases(File d) throws Exception {
        File f=new File(d,"aliases.json"); return f.exists()?read(f):new JSONObject();
    }
    static JSONArray centroids(SpeakerMatcher matcher) throws Exception {
        var a=new JSONArray();
        for(var e:matcher.centroids.entrySet()) {
            var v=new JSONArray(); for(float x:e.getValue()) v.put((double)x);
            a.put(new JSONObject().put("id",e.getKey()).put("count",matcher.counts.get(e.getKey())).put("vector",v));
        }
        return a;
    }
    static void restore(SpeakerMatcher matcher,JSONArray a) throws Exception {
        for(int i=0;i<a.length();i++) {
            JSONObject j=a.getJSONObject(i);JSONArray a2=j.getJSONArray("vector");float[] v=new float[a2.length()];
            for(int k=0;k<v.length;k++) v[k]=(float)a2.getDouble(k);
            matcher.restore(j.getInt("id"),v,j.getInt("count"));
        }
    }
    boolean ready() { for(String m:MODELS) if(new File(models,m).length()==0)return false; return true; }
    String fingerprints() throws Exception {
        var result=new StringBuilder();
        for(String m:MODELS) {
            var digest=MessageDigest.getInstance("SHA-256");
            try(var in=new BufferedInputStream(new FileInputStream(new File(models,m)))) {
                byte[] b=new byte[65536]; int n;while((n=in.read(b))!=-1) digest.update(b,0,n);
            }
            result.append(m).append(':');
            for(byte v:digest.digest()) result.append(String.format(Locale.ROOT,"%02x",v&255));
            result.append(';');
        }
        return result.toString();
    }
    static String speaker(JSONObject aliases,int id) {
        if(id==0) return "Unassigned";
        String name=aliases.optString(Integer.toString(id),"").trim();
        return name.isEmpty()?"Speaker "+id:name;
    }
    static String timestamp(double seconds) {
        long s=Math.max(0,(long)seconds);
        return String.format(Locale.ROOT,"%02d:%02d:%02d",s/3600,(s/60)%60,s%60);
    }
    static List<JSONObject> words(File d) throws Exception {
        var out=new ArrayList<JSONObject>();
        for(JSONObject chunk:chunks(d)) {
            JSONArray array=chunk.getJSONArray("words");
            for(int i=0;i<array.length();i++) out.add(array.getJSONObject(i));
        }
        out.sort(Comparator.comparingDouble(w->w.optDouble("start")));
        return out;
    }
    static String markdown(File d,JSONObject j) throws Exception {
        var names=aliases(d);var out=new StringBuilder("# ").append(j.getString("name")).append("\n\n");
        if(!j.getString("state").equals("Complete")) out.append("Partial transcript — processing not complete.\n\n");
        int previous=-1;boolean prevOverlap=false;double lastEnd=-100,turnStart=-100;
        for(JSONObject w:words(d)) {
            int id=w.getInt("speaker");double start=w.getDouble("start"),end=w.getDouble("end");
            boolean overlap=w.optBoolean("overlap");
            if(id!=previous || overlap!=prevOverlap || start-lastEnd>2 || start-turnStart>45) {
                out.append("\n\n**[").append(timestamp(start)).append("] ").append(speaker(names,id));
                if(overlap)out.append(" (overlap)");
                out.append(":** "); previous=id;prevOverlap=overlap;turnStart=start;
            } else if(!w.optBoolean("join")) out.append(' ');
            out.append(w.getString("text"));lastEnd=end;
        }
        return out.append('\n').toString();
    }
    static JSONObject exportJson(File d,JSONObject session) throws Exception {
        // Deliberately omit device-private URI, voice vectors and model paths.
        var a=new JSONArray();for(JSONObject w:words(d))a.put(w);
        return new JSONObject().put("formatVersion",1).put("name",session.getString("name"))
            .put("complete",session.getString("state").equals("Complete")).put("speakers",aliases(d)).put("words",a);
    }
}
