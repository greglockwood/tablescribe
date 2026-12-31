package au.com.tablescribe.app;

import android.content.Context;
import android.media.*;
import android.net.Uri;
import java.io.*;
import java.nio.*;
import java.util.function.BooleanSupplier;

final class AudioDecoder {
    interface Progress { void update(long processedUs,long durationUs); }
    private static void open(MediaExtractor extractor,Context context,Uri uri) throws IOException {
        try {
            extractor.setDataSource(context,uri,null);
        } catch (IOException | SecurityException e) {
            throw new IOException("Cannot open the audio file. It may have been moved or deleted, or it is not audio.",e);
        }
    }

    static void decode(Context context,Uri uri,File output,BooleanSupplier cancelled,Progress progress) throws IOException {
        MediaExtractor ex=new MediaExtractor();
        MediaCodec codec=null;
        try (var out=new BufferedOutputStream(new FileOutputStream(output),256*1024)) {
            open(ex,context,uri);
            MediaFormat source=null;
            for(int i=0;i<ex.getTrackCount();i++) {
                MediaFormat f=ex.getTrackFormat(i);
                if(f.getString(MediaFormat.KEY_MIME).startsWith("audio/")) {
                    source=f; ex.selectTrack(i); break;
                }
            }
            if(source==null) throw new IOException("No supported audio track");
            long duration=source.containsKey(MediaFormat.KEY_DURATION)?source.getLong(MediaFormat.KEY_DURATION):0;
            requireSpace(output,duration);
            codec=MediaCodec.createDecoderByType(source.getString(MediaFormat.KEY_MIME));
            codec.configure(source,null,null,0); codec.start();
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            int rate=source.getInteger(MediaFormat.KEY_SAMPLE_RATE), channels=source.getInteger(MediaFormat.KEY_CHANNEL_COUNT), encoding=AudioFormat.ENCODING_PCM_16BIT;
            PcmResampler sampler=null;
            boolean inputDone=false, outputDone=false;
            long lastUpdate=-1;
            while(!outputDone) {
                if(cancelled.getAsBoolean()) throw new InterruptedIOException("Paused");
                if(!inputDone) {
                    int index=codec.dequeueInputBuffer(10000);
                    if(index>=0) {
                        ByteBuffer b=codec.getInputBuffer(index);
                        if(b==null) throw new IOException("Missing codec input buffer");
                        b.clear(); int n=ex.readSampleData(b,0);
                        if(n<0) { codec.queueInputBuffer(index,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone=true; }
                        else { codec.queueInputBuffer(index,0,n,ex.getSampleTime(),0); ex.advance(); }
                    }
                }
                int index=codec.dequeueOutputBuffer(info,10000);
                if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat f=codec.getOutputFormat();
                    int newRate=f.getInteger(MediaFormat.KEY_SAMPLE_RATE), newChannels=f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if(sampler!=null && newRate!=rate) throw new IOException("Sample rate changed during recording");
                    rate=newRate; channels=newChannels;
                    encoding=f.containsKey(MediaFormat.KEY_PCM_ENCODING)?f.getInteger(MediaFormat.KEY_PCM_ENCODING):AudioFormat.ENCODING_PCM_16BIT;
                } else if(index>=0) {
                    try {
                        if(info.size>0 && (info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0) {
                            if(sampler==null) sampler=new PcmResampler(rate,s->{out.write(s&255);out.write((s>>>8)&255);});
                            ByteBuffer b=codec.getOutputBuffer(index);
                            if(b==null) throw new IOException("Missing codec output buffer");
                            b.position(info.offset); b.limit(info.offset+info.size); b=b.slice().order(ByteOrder.nativeOrder());
                            int size=encoding==AudioFormat.ENCODING_PCM_FLOAT?4:2;
                            if(encoding!=AudioFormat.ENCODING_PCM_FLOAT && encoding!=AudioFormat.ENCODING_PCM_16BIT)
                                throw new IOException("Unsupported decoded PCM encoding "+encoding);
                            if(channels<=0 || b.remaining()%(channels*size)!=0) throw new IOException("Invalid PCM frame");
                            while(b.remaining()>=channels*size) {
                                double mix=0;
                                for(int c=0;c<channels;c++) mix+=size==4?b.getFloat():b.getShort()/32768.0;
                                sampler.push(mix/channels);
                            }
                            if(info.presentationTimeUs-lastUpdate>=500000) {
                                progress.update(info.presentationTimeUs,duration); lastUpdate=info.presentationTimeUs;
                            }
                        }
                        outputDone=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
                    } finally { codec.releaseOutputBuffer(index,false); }
                }
            }
            if(sampler!=null) sampler.finish();
        } finally { if(codec!=null) codec.release(); ex.release(); }
        if(output.length()==0) throw new IOException("No decoded audio");
    }
    /** Better to fail now than after decoding for minutes and filling the phone's storage. */
    private static void requireSpace(File output,long durationUs) throws IOException {
        long needed=durationUs/1000*Recording.BYTES_PER_SECOND/1000+RecorderService.RESERVED_BYTES;
        if(output.getParentFile().getUsableSpace()<needed)
            throw new IOException("Not enough free storage. This recording needs about "+needed/1_000_000+" MB while it is transcribed.");
    }
    static float[] read(RandomAccessFile f,long begin,long end) throws IOException {
        int n=Math.toIntExact(end-begin); byte[] b=new byte[n*2]; f.seek(begin*2);f.readFully(b);
        var bb=ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);float[] out=new float[n];
        for(int i=0;i<n;i++) out[i]=bb.getShort()/32768f;
        return out;
    }
}
