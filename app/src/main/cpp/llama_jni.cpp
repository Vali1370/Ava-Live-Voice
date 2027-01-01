#include <jni.h>
#include <llama.h>

extern "C"
JNIEXPORT jstring JNICALL
Java_ai_ava_livevoice_llm_LlamaCppRuntime_nativeVersion(JNIEnv *env, jobject /* thiz */) {
    const char *version = llama_version();
    return env->NewStringUTF(version != nullptr ? version : "unknown");
}
