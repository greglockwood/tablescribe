// SPDX-License-Identifier: Apache-2.0
#include <jni.h>
#include <tinyasr.h>
#include "sherpa-onnx/c-api/c-api.h"
#include <string>
#include <vector>
#include <memory>
#include <algorithm>
#include <stdexcept>

// Added by patches/tinyasr-explicit-phrases.patch.
extern "C" void tinyasr_file_set_phrases(tinyasr_file*,const char* phrases,float score);

namespace {
// Per-token bonus for vocabulary phrases: the highest that did not add errors to ordinary
// speech in docs/EVALUATION.md.
constexpr float PHRASE_SCORE=2.0f;

struct Engine {
    tinyasr_models* asr = nullptr;
    const SherpaOnnxOfflineSpeakerDiarization* diar = nullptr;
    const SherpaOnnxSpeakerEmbeddingExtractor* emb = nullptr;
    ~Engine() {
        if (emb) SherpaOnnxDestroySpeakerEmbeddingExtractor(emb);
        if (diar) SherpaOnnxDestroyOfflineSpeakerDiarization(diar);
        if (asr) tinyasr_free(asr);
    }
};
std::string utf(JNIEnv* env,jstring s) {
    if (!s) return "";
    const char* p=env->GetStringUTFChars(s,nullptr);
    if (!p) throw std::runtime_error("Cannot read string");
    std::string out(p); env->ReleaseStringUTFChars(s,p); return out;
}
std::string bytes(JNIEnv* env,jbyteArray array) {
    std::string out(env->GetArrayLength(array),'\0');
    env->GetByteArrayRegion(array,0,out.size(),reinterpret_cast<jbyte*>(out.data())); return out;
}
std::vector<float> pcm(JNIEnv* env,jfloatArray samples) {
    std::vector<float> v(env->GetArrayLength(samples));
    env->GetFloatArrayRegion(samples,0,v.size(),v.data()); return v;
}
void fail(JNIEnv* env,const char* error) {
    if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"),error);
}
jfloatArray array(JNIEnv* env,const std::vector<float>& v) {
    auto a=env->NewFloatArray(v.size());
    if (a && !v.empty()) env->SetFloatArrayRegion(a,0,v.size(),v.data());
    return a;
}
Engine& engine(jlong h) {
    if (!h) throw std::runtime_error("Engine is closed");
    return *reinterpret_cast<Engine*>(h);
}
}
extern "C" JNIEXPORT jlong JNICALL Java_au_com_tablescribe_app_NativeEngine_open(
    JNIEnv* env,jclass,jstring asr,jstring vad,jstring segmentation,jstring embedding) {
    try {
        auto a=utf(env,asr), v=utf(env,vad), s=utf(env,segmentation), e=utf(env,embedding);
        char err[512]={};
        auto h=std::make_unique<Engine>();
        if (tinyasr_version()!=10) throw std::runtime_error("TinyASR API v10 required; check upstream checkout");
        h->asr=tinyasr_load_file(a.c_str(),v.c_str(),err,sizeof(err));
        if (!h->asr) throw std::runtime_error(err);
        tinyasr_set_threads(h->asr,2);
        SherpaOnnxOfflineSpeakerDiarizationConfig cfg{};
        cfg.segmentation.pyannote.model=s.c_str();
        cfg.segmentation.pyannote.window_shift_ratio=0.2f;
        cfg.segmentation.num_threads=2;
        cfg.segmentation.provider="cpu";
        cfg.embedding.model=e.c_str();
        cfg.embedding.num_threads=2;
        cfg.embedding.provider="cpu";
        cfg.clustering.num_clusters=-1;
        cfg.clustering.threshold=0.5f;
        cfg.min_duration_on=0.2f;
        cfg.min_duration_off=0.3f;
        h->diar=SherpaOnnxCreateOfflineSpeakerDiarization(&cfg);
        if (!h->diar) throw std::runtime_error("Cannot load diarisation models");
        h->emb=SherpaOnnxCreateSpeakerEmbeddingExtractor(&cfg.embedding);
        if (!h->emb) throw std::runtime_error("Cannot load voice embedding model");
        return reinterpret_cast<jlong>(h.release());
    } catch(const std::exception& ex) { fail(env,ex.what()); return 0; }
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_au_com_tablescribe_app_NativeEngine_asr(
    JNIEnv* env,jclass,jlong h,jfloatArray audio,jbyteArray phrases) {
    try {
        auto& m=engine(h);
        auto a=pcm(env,audio);
        char err[512]={};
        std::unique_ptr<tinyasr_file,decltype(&tinyasr_file_free)> f(
             tinyasr_file_new(m.asr,"en",4,err,sizeof(err)),tinyasr_file_free);
        if (!f) throw std::runtime_error(err);
        tinyasr_file_set_phrases(f.get(),bytes(env,phrases).c_str(),PHRASE_SCORE);
        std::string out="[";
        auto drain=[&](){
            for(const char* p; (p=tinyasr_file_next(f.get()));) {
                std::string j(p);
                auto l=j.find('['), r=j.rfind(']');
                if(l==std::string::npos || r==std::string::npos || r<=l)
                    throw std::runtime_error("Unexpected TinyASR response");
                auto inner=j.substr(l+1,r-l-1);
                if(inner.find_first_not_of(" \r\n\t")==std::string::npos) continue;
                if(out.size()>1) out+=",";
                out+=inner;
            }
        };
        for(size_t i=0;i<a.size();i+=16000) {
            tinyasr_file_push(f.get(),a.data()+i,std::min<size_t>(16000,a.size()-i));
            drain();
        }
        tinyasr_file_finish(f.get()); drain(); out+="]";
        auto result=env->NewByteArray(out.size());
        if(result) env->SetByteArrayRegion(result,0,out.size(),reinterpret_cast<const jbyte*>(out.data()));
        return result;
    } catch(const std::exception& ex) { fail(env,ex.what()); return nullptr; }
}
extern "C" JNIEXPORT jfloatArray JNICALL Java_au_com_tablescribe_app_NativeEngine_segments(
    JNIEnv* env,jclass,jlong h,jfloatArray audio) {
    try {
        auto a=pcm(env,audio);
        auto& m=engine(h);
        std::unique_ptr<const SherpaOnnxOfflineSpeakerDiarizationResult,
            decltype(&SherpaOnnxOfflineSpeakerDiarizationDestroyResult)> r(
            SherpaOnnxOfflineSpeakerDiarizationProcess(m.diar,a.data(),a.size()),
            SherpaOnnxOfflineSpeakerDiarizationDestroyResult);
        if (!r) throw std::runtime_error("Diarisation failed");
        int n=SherpaOnnxOfflineSpeakerDiarizationResultGetNumSegments(r.get());
        if(n==0) return array(env,{});
        std::unique_ptr<const SherpaOnnxOfflineSpeakerDiarizationSegment,
            decltype(&SherpaOnnxOfflineSpeakerDiarizationDestroySegment)> seg(
            SherpaOnnxOfflineSpeakerDiarizationResultSortByStartTime(r.get()),
            SherpaOnnxOfflineSpeakerDiarizationDestroySegment);
        if(!seg) throw std::runtime_error("No diarisation segment array");
        std::vector<float> out;
        for(int i=0;i<n;++i) {
            out.push_back(seg.get()[i].start); out.push_back(seg.get()[i].end);
            out.push_back(static_cast<float>(seg.get()[i].speaker));
        }
        return array(env,out);
    } catch(const std::exception& ex) { fail(env,ex.what()); return nullptr; }
}
extern "C" JNIEXPORT jfloatArray JNICALL Java_au_com_tablescribe_app_NativeEngine_embed(
    JNIEnv* env,jclass,jlong h,jfloatArray audio) {
    try {
        auto a=pcm(env,audio);
        auto& m=engine(h);
        std::unique_ptr<const SherpaOnnxOnlineStream,decltype(&SherpaOnnxDestroyOnlineStream)> stream(
            SherpaOnnxSpeakerEmbeddingExtractorCreateStream(m.emb),SherpaOnnxDestroyOnlineStream);
        if(!stream) throw std::runtime_error("Cannot create embedding stream");
        SherpaOnnxOnlineStreamAcceptWaveform(stream.get(),16000,a.data(),a.size());
        SherpaOnnxOnlineStreamInputFinished(stream.get());
        if(!SherpaOnnxSpeakerEmbeddingExtractorIsReady(m.emb,stream.get())) return array(env,{});
        std::unique_ptr<const float,decltype(&SherpaOnnxSpeakerEmbeddingExtractorDestroyEmbedding)> v(
            SherpaOnnxSpeakerEmbeddingExtractorComputeEmbedding(m.emb,stream.get()),
            SherpaOnnxSpeakerEmbeddingExtractorDestroyEmbedding);
        if(!v) return array(env,{});
        return array(env,std::vector<float>(v.get(),v.get()+SherpaOnnxSpeakerEmbeddingExtractorDim(m.emb)));
    } catch(const std::exception& ex) { fail(env,ex.what()); return nullptr; }
}
extern "C" JNIEXPORT void JNICALL Java_au_com_tablescribe_app_NativeEngine_destroy(
    JNIEnv*,jclass,jlong h) { delete reinterpret_cast<Engine*>(h); }
