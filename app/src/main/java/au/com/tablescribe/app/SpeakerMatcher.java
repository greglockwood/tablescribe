package au.com.tablescribe.app;

import java.util.*;

/** Platform-independent, session-wide matching. IDs 1+, 0 = unassigned. */
final class SpeakerMatcher {
    static final int RATE=16000;
    static final double MATCH_THRESHOLD=0.62; // starting value; tune on recordings
    record Span(double start,double end,int speaker) {}
    record Voice(int local,float[] vector) {}
    record Match(int speaker,double similarity) {}
    record Label(int speaker,boolean overlap) {}
    record Candidate(int local,int global,double score) {}
    final TreeMap<Integer,float[]> centroids=new TreeMap<>();
    final TreeMap<Integer,Integer> counts=new TreeMap<>();
    final int maxSpeakers;
    SpeakerMatcher(int maxSpeakers) { this.maxSpeakers=maxSpeakers; }
    void restore(int id,float[] vector,int count) {
        if (id<=0 || count<=0 || !normalise(vector)) throw new IllegalArgumentException("Invalid centroid");
        centroids.put(id,vector); counts.put(id,count);
    }
    static boolean normalise(float[] a) {
        double sum=0;
        for(float x:a) { if(!Float.isFinite(x)) return false; sum+=(double)x*x; }
        if(sum<1e-12) return false;
        double norm=Math.sqrt(sum);
        for(int i=0;i<a.length;i++) a[i]/=norm;
        return true;
    }
    static double cosine(float[] x,float[] y) {
        if(x.length!=y.length || x.length==0) return -1;
        double s=0;
        for(int i=0;i<x.length;i++) s+=(double)x[i]*y[i];
        return Math.max(-1,Math.min(1,s));
    }
    Map<Integer,Match> match(List<Voice> voices) {
        var result=new HashMap<Integer,Match>();
        var clean=new TreeMap<Integer,float[]>();
        for(Voice voice:voices) {
            float[] v=voice.vector().clone();
            if(normalise(v)) clean.put(voice.local(),v);
            else result.put(voice.local(),new Match(0,-1));
        }
        var edges=new ArrayList<Candidate>();
        for(var l:clean.entrySet()) for(var g:centroids.entrySet()) {
            double sim=cosine(l.getValue(),g.getValue());
            if(sim>=MATCH_THRESHOLD) edges.add(new Candidate(l.getKey(),g.getKey(),sim));
        }
        // One-to-one across local speakers; strongest evidence first.
        edges.sort(Comparator.comparingDouble(Candidate::score).reversed()
            .thenComparingInt(Candidate::local).thenComparingInt(Candidate::global));
        var used=new HashSet<Integer>();
        for(Candidate c:edges) {
            if(result.containsKey(c.local()) || used.contains(c.global())) continue;
            result.put(c.local(),new Match(c.global(),c.score())); used.add(c.global());
        }
        for(var e:clean.entrySet()) {
            int local=e.getKey(); float[] v=e.getValue();
            Match m=result.get(local);
            if(m==null) {
                if(maxSpeakers>0 && centroids.size()>=maxSpeakers) {
                    result.put(local,new Match(0,-1)); continue;
                }
                int id=centroids.isEmpty()?1:centroids.lastKey()+1;
                centroids.put(id,v); counts.put(id,1);
                result.put(local,new Match(id,1)); continue;
            }
            int id=m.speaker();
            float[] centroid=centroids.get(id);
            int weight=Math.min(counts.get(id),10); // adapt without drifting too fast
            for(int i=0;i<v.length;i++) centroid[i]=centroid[i]*weight+v[i];
            normalise(centroid); counts.put(id,counts.get(id)+1);
        }
        return result;
    }
    static double intersection(double a,double b,double c,double d) {
        return Math.max(0,Math.min(b,d)-Math.max(a,c));
    }
    /** Gather at most 12 s of clean speech, avoiding overlaps and span edges. */
    static float[] cleanVoice(float[] audio,List<Span> spans,int speaker) {
        var ranges=new ArrayList<double[]>();
        for(Span s:spans) {
            if(s.speaker()!=speaker) continue;
            var clear=new ArrayList<double[]>();
            double lo=Math.max(0,s.start()+0.08), hi=Math.min(audio.length/(double)RATE,s.end()-0.08);
            if(hi<=lo) continue;
            clear.add(new double[]{lo,hi});
            for(Span other:spans) {
                if(other.speaker()==speaker) continue;
                var next=new ArrayList<double[]>();
                for(double[] x:clear) {
                    if(intersection(x[0],x[1],other.start(),other.end())<=0) next.add(x);
                    else {
                        if(other.start()>x[0]) next.add(new double[]{x[0],other.start()});
                        if(other.end()<x[1]) next.add(new double[]{other.end(),x[1]});
                    }
                }
                clear=next;
            }
            ranges.addAll(clear);
        }
        ranges.sort(Comparator.comparingDouble((double[] r)->r[1]-r[0]).reversed());
        float[] out=new float[12*RATE]; int n=0;
        for(double[] r:ranges) {
            int from=(int)Math.ceil(r[0]*RATE), to=(int)Math.floor(r[1]*RATE);
            if(to-from<RATE/2) continue;
            int len=Math.min(to-from,out.length-n);
            System.arraycopy(audio,from,out,n,len); n+=len;
            if(n==out.length) break;
        }
        return n<RATE*1.5?new float[0]:Arrays.copyOf(out,n);
    }
    static Label label(double start,double end,List<Span> spans,Map<Integer,Match> matches) {
        // Small point-like tokens still have a meaningful interval for matching.
        end=Math.max(end,start+0.02);
        var score=new TreeMap<Integer,Double>();
        boolean overlap=false;
        for(int i=0;i<spans.size();i++) {
            Span a=spans.get(i);
            double hit=intersection(start,end,a.start(),a.end());
            if(hit<=0) continue;
            score.merge(a.speaker(),hit,Double::sum);
            for(int j=i+1;j<spans.size();j++) {
                Span b=spans.get(j);
                if(a.speaker()!=b.speaker() && intersection(Math.max(start,a.start()),Math.min(end,a.end()),b.start(),b.end())>0.02)
                    overlap=true;
            }
        }
        int best=-1; double top=0, second=0;
        for(var e:score.entrySet()) {
            if(e.getValue()>top) { second=top; best=e.getKey(); top=e.getValue(); }
            else second=Math.max(second,e.getValue());
        }
        if(top<(end-start)*0.25 || (second>0 && top-second<(end-start)*0.12))
            return new Label(0,overlap);
        return new Label(matches.getOrDefault(best,new Match(0,-1)).speaker(),overlap);
    }
    static boolean owns(double start,double end,double blockStart,double blockEnd,boolean last) {
        double midpoint=(start+end)/2;
        return midpoint>=blockStart && (midpoint<blockEnd || last && midpoint<=blockEnd);
    }
}
