#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include "tinyasr.h"

static void throw_runtime(JNIEnv *env, const char *msg) {
    jclass cls = (*env)->FindClass(env, "java/lang/RuntimeException");
    if (cls != NULL) {
        (*env)->ThrowNew(env, cls, (msg && msg[0]) ? msg : "tinyasr error");
    }
}

JNIEXPORT jlong JNICALL
Java_com_vox_stt_engine_TinyAsrEngine_nativeLoad(
        JNIEnv *env, jobject thiz, jstring asr_path, jstring vad_path, jint threads) {
    (void) thiz;
    if (asr_path == NULL || vad_path == NULL) {
        throw_runtime(env, "Model paths must not be null");
        return 0;
    }

    const char *c_asr = (*env)->GetStringUTFChars(env, asr_path, NULL);
    const char *c_vad = (*env)->GetStringUTFChars(env, vad_path, NULL);
    char err[512] = {0};

    tinyasr_models *m = tinyasr_load_file(c_asr, c_vad, err, sizeof(err));

    (*env)->ReleaseStringUTFChars(env, asr_path, c_asr);
    (*env)->ReleaseStringUTFChars(env, vad_path, c_vad);

    if (m == NULL) {
        throw_runtime(env, err[0] ? err : "Failed to load TinyASR model");
        return 0;
    }

    if (threads > 0) {
        tinyasr_set_threads(m, (uint32_t) threads);
    }
    return (jlong) (uintptr_t) m;
}

JNIEXPORT void JNICALL
Java_com_vox_stt_engine_TinyAsrEngine_nativeFree(
        JNIEnv *env, jobject thiz, jlong handle) {
    (void) env;
    (void) thiz;
    if (handle != 0) {
        tinyasr_free((tinyasr_models *) (uintptr_t) handle);
    }
}

JNIEXPORT jint JNICALL
Java_com_vox_stt_engine_TinyAsrEngine_nativeLangCount(
        JNIEnv *env, jobject thiz, jlong handle) {
    (void) env;
    (void) thiz;
    if (handle == 0) return 0;
    return (jint) tinyasr_lang_count((const tinyasr_models *) (uintptr_t) handle);
}

JNIEXPORT jstring JNICALL
Java_com_vox_stt_engine_TinyAsrEngine_nativeLang(
        JNIEnv *env, jobject thiz, jlong handle, jint index) {
    (void) thiz;
    if (handle == 0 || index < 0) return NULL;
    const char *lang = tinyasr_lang((const tinyasr_models *) (uintptr_t) handle, (uint32_t) index);
    return lang ? (*env)->NewStringUTF(env, lang) : NULL;
}

JNIEXPORT jlong JNICALL
Java_com_vox_stt_engine_TinyAsrEngine_nativeSessionNew(
        JNIEnv *env, jobject thiz, jlong model_handle, jstring lang, jint beam, jboolean low_cpu) {
    (void) thiz;
    if (model_handle == 0 || lang == NULL) {
        throw_runtime(env, "Invalid model handle or language");
        return 0;
    }

    const char *c_lang = (*env)->GetStringUTFChars(env, lang, NULL);
    char err[512] = {0};

    tinyasr_session *s = tinyasr_session_new(
            (const tinyasr_models *) (uintptr_t) model_handle,
            c_lang,
            NULL,
            beam > 0 ? (uint32_t) beam : 4,
            low_cpu ? 1 : 0,
            err,
            sizeof(err));

    (*env)->ReleaseStringUTFChars(env, lang, c_lang);

    if (s == NULL) {
        throw_runtime(env, err[0] ? err : "Failed to create TinyASR session");
        return 0;
    }
    return (jlong) (uintptr_t) s;
}

JNIEXPORT jstring JNICALL
Java_com_vox_stt_engine_TinyAsrEngine_nativeSessionPush(
        JNIEnv *env, jobject thiz, jlong session_handle, jfloatArray pcm, jint length) {
    (void) thiz;
    if (session_handle == 0 || pcm == NULL || length <= 0) return NULL;

    jfloat *samples = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (samples == NULL) return NULL;

    const char *json = tinyasr_session_push(
            (tinyasr_session *) (uintptr_t) session_handle,
            samples,
            (size_t) length);

    (*env)->ReleaseFloatArrayElements(env, pcm, samples, JNI_ABORT);
    return json ? (*env)->NewStringUTF(env, json) : NULL;
}

JNIEXPORT jstring JNICALL
Java_com_vox_stt_engine_TinyAsrEngine_nativeSessionFinish(
        JNIEnv *env, jobject thiz, jlong session_handle) {
    (void) thiz;
    if (session_handle == 0) return NULL;
    const char *json = tinyasr_session_finish((tinyasr_session *) (uintptr_t) session_handle);
    return json ? (*env)->NewStringUTF(env, json) : NULL;
}

JNIEXPORT void JNICALL
Java_com_vox_stt_engine_TinyAsrEngine_nativeSessionFree(
        JNIEnv *env, jobject thiz, jlong session_handle) {
    (void) env;
    (void) thiz;
    if (session_handle != 0) {
        tinyasr_session_free((tinyasr_session *) (uintptr_t) session_handle);
    }
}
