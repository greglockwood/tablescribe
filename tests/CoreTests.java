package au.com.tablescribe.app;
import java.util.*;
import java.io.*;

public final class CoreTests {
    static void check(boolean b,String message){if(!b)throw new AssertionError(message);}
    static SpeakerMatcher.Voice v(int id,float... f){return new SpeakerMatcher.Voice(id,f);}
    static void libraryNames(){
        check(Names.folder("Curse of Strahd: Part 2!",List.of()).equals("curse-of-strahd-part-2"),"folder name is filename safe");
        check(Names.folder("../..",List.of()).equals("untitled"),"folder name without letters");
        check(Names.folder("Café Ünder",List.of()).equals("café-ünder"),"letters of any alphabet");
        check(Names.folder("a".repeat(200),List.of()).length()==Names.MAX_LENGTH,"folder name length");
        check(Names.folder("Strahd",List.of("STRAHD","strahd-2")).equals("strahd-3"),"folder name is unique");
        String longName="a".repeat(200),taken=Names.folder(longName,List.of());
        String second=Names.folder(longName,List.of(taken));
        check(second.endsWith("-2")&&second.length()<=Names.MAX_LENGTH,"suffix within length limit");
        check(Names.file("  NPCs / Places?  ").equals("NPCs Places"),"list name keeps case and spaces");
        check(Names.file("..hidden").equals("hidden"),"no leading dots");
        check(Names.file("///").isEmpty(),"nothing usable");
    }
    static void vocabulary(){
        check(Vocabulary.terms("Feywild; Shadar-kai,Aarakocra\n Anthony Swiftstride ;;\r\nfeywild")
            .equals(List.of("Feywild","Shadar-kai","Aarakocra","Anthony Swiftstride")),"term splitting and duplicates");
        check(Vocabulary.terms(" \n ; , ").isEmpty(),"blank text has no terms");
        check(Vocabulary.combine(List.of("Strahd\nBarovia","barovia; Ireena","")).equals("Strahd; Barovia; Ireena"),"combined vocabulary");
        check(Vocabulary.combine(List.of()).isEmpty(),"nothing to combine");
    }
    public static void main(String[] args)throws Exception{
        var matcher=new SpeakerMatcher(2);
        var first=matcher.match(List.of(v(0,1,0,0),v(1,0,1,0)));
        check(first.get(0).speaker()==1&&first.get(1).speaker()==2,"initial IDs");
        // A local label permutation must preserve global IDs.
        var next=matcher.match(List.of(v(0,0.05f,1,0),v(1,1,0.05f,0)));
        check(next.get(0).speaker()==2&&next.get(1).speaker()==1,"local ID permutations");
        var unfamiliar=matcher.match(List.of(v(0,0,0,1)));
        check(unfamiliar.get(0).speaker()==0,"speaker cap shall not force a wrong match");
        var empty=matcher.match(List.of(v(0)));
        check(empty.get(0).speaker()==0,"short speech unassigned");
        var restored=new SpeakerMatcher(2);
        for(var x:matcher.centroids.entrySet())restored.restore(x.getKey(),x.getValue().clone(),matcher.counts.get(x.getKey()));
        check(restored.match(List.of(v(7,0,1,0))).get(7).speaker()==2,"resume identity");
        var spans=List.of(new SpeakerMatcher.Span(0,3,0),new SpeakerMatcher.Span(2,4,1));
        var clean=SpeakerMatcher.cleanVoice(new float[4*16000],spans,0);
        check(clean.length>16000&&clean.length<2*16000,"overlap removed from voiceprint");
        var label=SpeakerMatcher.label(0.5,1,spans,first);
        check(label.speaker()==1&&!label.overlap(),"speaker match");
        label=SpeakerMatcher.label(2.2,2.8,spans,first);
        check(label.speaker()==0&&label.overlap(),"ambiguous overlap");
        label=SpeakerMatcher.label(5,6,spans,first);
        check(label.speaker()==0,"silence unassigned");
        check(!SpeakerMatcher.owns(59.8,60.2,0,60,false)&&SpeakerMatcher.owns(59.8,60.2,60,120,false),"midpoint boundary assigned once");
        check(SpeakerMatcher.owns(119.9,120,60,120,true),"final token");
        List<Short> out=new ArrayList<>();var resampler=new PcmResampler(48000,out::add);
        for(int n=0;n<48000;n++)resampler.push(0.25);
        resampler.finish();check(out.size()==16000,"48k sample count");check(Math.abs(out.get(0)-8192)<=1,"resampled gain");
        out.clear();resampler=new PcmResampler(44100,out::add);
        for(int n=0;n<44100;n++)resampler.push(0.5);
        resampler.finish();check(out.size()==16000,"44.1k sample count");
        out.clear();resampler=new PcmResampler(8000,out::add);
        for(int n=0;n<8000;n++)resampler.push(0.5);
        resampler.finish();check(out.size()==16000,"8k sample count");
        libraryNames();
        vocabulary();
        System.out.println("All core checks passed.");
    }
}
