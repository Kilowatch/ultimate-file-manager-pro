#include <jni.h>
#include <android/log.h>
#include <mpv/client.h>
#include <pthread.h>
#include <atomic>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <new>
#include <string>
#include <vector>

extern "C" {
// Exported by UFM's bundled libavcodec.so (FFmpeg 8.1.2) for MediaCodec HW decoding
int av_jni_set_java_vm(void *vm, void *log_ctx);
}

#define LOG_TAG "UFM_MPV_JNI"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

constexpr size_t kMaxUtf8StringBytes = 16 * 1024 * 1024; // 16 MB safety cap

JavaVM *g_jvm = nullptr;
jclass g_bridge_class = nullptr;
jmethodID g_mid_on_event = nullptr;
jmethodID g_mid_on_end_file = nullptr;
jmethodID g_mid_on_prop_string = nullptr;
jmethodID g_mid_on_log = nullptr;

// Safe UTF-8 -> UTF-16 (jchar) conversion with continuation-byte validation,
// surrogate/range clamping (<= 0x10FFFF), length cap, and OOM protection.
static jstring utf8_to_jstring(JNIEnv *env, const char *utf8) {
    if (!utf8) return nullptr;
    try {
        std::vector<jchar> utf16;
        const auto *p = reinterpret_cast<const unsigned char *>(utf8);
        size_t consumed = 0;
        while (*p && consumed < kMaxUtf8StringBytes) {
            uint32_t cp = 0xFFFD;
            if (*p < 0x80) {
                cp = *p++;
                consumed += 1;
            } else if ((*p & 0xE0) == 0xC0 && p[1] && (p[1] & 0xC0) == 0x80) {
                cp = ((*p & 0x1F) << 6) | (p[1] & 0x3F);
                p += 2;
                consumed += 2;
                if (cp < 0x80) cp = 0xFFFD; // overlong
            } else if ((*p & 0xF0) == 0xE0 && p[1] && p[2] &&
                       (p[1] & 0xC0) == 0x80 && (p[2] & 0xC0) == 0x80) {
                cp = ((*p & 0x0F) << 12) | ((p[1] & 0x3F) << 6) | (p[2] & 0x3F);
                p += 3;
                consumed += 3;
                if (cp < 0x800 || (cp >= 0xD800 && cp <= 0xDFFF)) cp = 0xFFFD;
            } else if ((*p & 0xF8) == 0xF0 && p[1] && p[2] && p[3] &&
                       (p[1] & 0xC0) == 0x80 && (p[2] & 0xC0) == 0x80 && (p[3] & 0xC0) == 0x80) {
                cp = ((*p & 0x07) << 18) | ((p[1] & 0x3F) << 12) |
                     ((p[2] & 0x3F) << 6) | (p[3] & 0x3F);
                p += 4;
                consumed += 4;
                if (cp < 0x10000 || cp > 0x10FFFF) cp = 0xFFFD;
            } else {
                ++p;
                consumed += 1;
            }

            if (cp <= 0xFFFF) {
                utf16.push_back(static_cast<jchar>(cp));
            } else {
                cp -= 0x10000;
                utf16.push_back(static_cast<jchar>(0xD800 + (cp >> 10)));
                utf16.push_back(static_cast<jchar>(0xDC00 + (cp & 0x3FF)));
            }
        }
        return env->NewString(utf16.data(), static_cast<jsize>(utf16.size()));
    } catch (const std::bad_alloc &) {
        LOGE("OOM converting UTF-8 string in mpv_jni");
        return nullptr;
    }
}

struct EventSession {
    mpv_handle *mpv = nullptr;
    std::atomic<bool> running{true};
};

struct MpvContext {
    mpv_handle *mpv = nullptr;
    jobject surface_ref = nullptr;
    EventSession *session = nullptr;
    pthread_t event_thread = 0;
    bool thread_started = false;
    bool destroying = false;
};

MpvContext g_ctx;
pthread_rwlock_t g_rwlock = PTHREAD_RWLOCK_INITIALIZER;

static void *event_loop(void *arg) {
    auto *session = static_cast<EventSession *>(arg);
    JNIEnv *env = nullptr;
    if (!g_jvm || !session || !session->mpv || g_jvm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
        LOGE("Failed to attach MPV event thread to JVM");
        return nullptr;
    }

    while (session->running.load()) {
        mpv_event *event = mpv_wait_event(session->mpv, 0.5);
        if (!event || event->event_id == MPV_EVENT_NONE) {
            continue;
        }
        if (event->event_id == MPV_EVENT_SHUTDOWN) {
            break;
        }

        if (event->event_id == MPV_EVENT_PROPERTY_CHANGE) {
            auto *prop = static_cast<mpv_event_property *>(event->data);
            if (prop && prop->name && g_bridge_class && g_mid_on_prop_string) {
                jstring jName = utf8_to_jstring(env, prop->name);
                jstring jVal = nullptr;
                if (prop->format == MPV_FORMAT_STRING && prop->data) {
                    const char *str = *static_cast<const char **>(prop->data);
                    if (str) jVal = utf8_to_jstring(env, str);
                } else if (prop->format == MPV_FORMAT_FLAG && prop->data) {
                    int flag = *static_cast<int *>(prop->data);
                    jVal = utf8_to_jstring(env, flag ? "true" : "false");
                } else if (prop->format == MPV_FORMAT_INT64 && prop->data) {
                    int64_t val = *static_cast<int64_t *>(prop->data);
                    char buf[32];
                    snprintf(buf, sizeof(buf), "%lld", static_cast<long long>(val));
                    jVal = utf8_to_jstring(env, buf);
                } else if (prop->format == MPV_FORMAT_DOUBLE && prop->data) {
                    double val = *static_cast<double *>(prop->data);
                    char buf[64];
                    snprintf(buf, sizeof(buf), "%.6f", val);
                    jVal = utf8_to_jstring(env, buf);
                }
                if (jName) {
                    env->CallStaticVoidMethod(g_bridge_class, g_mid_on_prop_string, jName, jVal);
                    if (env->ExceptionCheck()) env->ExceptionClear();
                    env->DeleteLocalRef(jName);
                }
                if (jVal) env->DeleteLocalRef(jVal);
            }
        } else if (event->event_id == MPV_EVENT_LOG_MESSAGE) {
            auto *msg = static_cast<mpv_event_log_message *>(event->data);
            if (msg && g_bridge_class && g_mid_on_log) {
                jstring jPrefix = utf8_to_jstring(env, msg->prefix ? msg->prefix : "");
                jstring jLevel = utf8_to_jstring(env, msg->level ? msg->level : "");
                jstring jText = utf8_to_jstring(env, msg->text ? msg->text : "");
                if (jPrefix && jLevel && jText) {
                    env->CallStaticVoidMethod(g_bridge_class, g_mid_on_log, jPrefix, jLevel, jText);
                    if (env->ExceptionCheck()) env->ExceptionClear();
                }
                if (jPrefix) env->DeleteLocalRef(jPrefix);
                if (jLevel) env->DeleteLocalRef(jLevel);
                if (jText) env->DeleteLocalRef(jText);
            }
        } else if (event->event_id == MPV_EVENT_END_FILE) {
            auto *ef = static_cast<mpv_event_end_file *>(event->data);
            if (ef && g_bridge_class && g_mid_on_end_file) {
                env->CallStaticVoidMethod(
                    g_bridge_class,
                    g_mid_on_end_file,
                    static_cast<jint>(ef->reason),
                    static_cast<jint>(ef->error)
                );
                if (env->ExceptionCheck()) env->ExceptionClear();
            } else if (g_bridge_class && g_mid_on_event) {
                env->CallStaticVoidMethod(
                    g_bridge_class,
                    g_mid_on_event,
                    static_cast<jint>(event->event_id)
                );
                if (env->ExceptionCheck()) env->ExceptionClear();
            }
        } else {
            if (g_bridge_class && g_mid_on_event) {
                env->CallStaticVoidMethod(
                    g_bridge_class,
                    g_mid_on_event,
                    static_cast<jint>(event->event_id)
                );
                if (env->ExceptionCheck()) env->ExceptionClear();
            }
        }
    }

    g_jvm->DetachCurrentThread();
    return nullptr;
}

} // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    g_jvm = vm;
    av_jni_set_java_vm(vm, nullptr);
    JNIEnv *env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK || !env) {
        return JNI_ERR;
    }
    jclass localClass = env->FindClass("za/kilowatch/ultimatefilemanager/viewer/engine/MpvNativeBridge");
    if (!localClass || env->ExceptionCheck()) {
        LOGE("JNI_OnLoad: FindClass MpvNativeBridge failed");
        if (env->ExceptionCheck()) env->ExceptionClear();
        return JNI_ERR;
    }
    g_bridge_class = static_cast<jclass>(env->NewGlobalRef(localClass));
    env->DeleteLocalRef(localClass);
    if (!g_bridge_class) {
        LOGE("JNI_OnLoad: NewGlobalRef failed");
        return JNI_ERR;
    }

    g_mid_on_event = env->GetStaticMethodID(g_bridge_class, "onMpvEvent", "(I)V");
    if (!g_mid_on_event || env->ExceptionCheck()) {
        LOGE("JNI_OnLoad: GetStaticMethodID onMpvEvent failed");
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteGlobalRef(g_bridge_class);
        g_bridge_class = nullptr;
        return JNI_ERR;
    }
    g_mid_on_end_file = env->GetStaticMethodID(g_bridge_class, "onMpvEndFile", "(II)V");
    if (!g_mid_on_end_file || env->ExceptionCheck()) {
        LOGE("JNI_OnLoad: GetStaticMethodID onMpvEndFile failed");
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteGlobalRef(g_bridge_class);
        g_bridge_class = nullptr;
        return JNI_ERR;
    }
    g_mid_on_prop_string = env->GetStaticMethodID(
        g_bridge_class, "onMpvPropertyString", "(Ljava/lang/String;Ljava/lang/String;)V"
    );
    if (!g_mid_on_prop_string || env->ExceptionCheck()) {
        LOGE("JNI_OnLoad: GetStaticMethodID onMpvPropertyString failed");
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteGlobalRef(g_bridge_class);
        g_bridge_class = nullptr;
        return JNI_ERR;
    }
    g_mid_on_log = env->GetStaticMethodID(
        g_bridge_class, "onMpvLog", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V"
    );
    if (!g_mid_on_log || env->ExceptionCheck()) {
        LOGE("JNI_OnLoad: GetStaticMethodID onMpvLog failed");
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteGlobalRef(g_bridge_class);
        g_bridge_class = nullptr;
        return JNI_ERR;
    }
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT void JNICALL JNI_OnUnload(JavaVM *vm, void *) {
    pthread_rwlock_wrlock(&g_rwlock);
    JNIEnv *env = nullptr;
    if (vm && vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) == JNI_OK && env) {
        if (g_bridge_class) {
            env->DeleteGlobalRef(g_bridge_class);
            g_bridge_class = nullptr;
        }
    }
    pthread_rwlock_unlock(&g_rwlock);
}

extern "C" JNIEXPORT jint JNICALL
Java_za_kilowatch_ultimatefilemanager_viewer_engine_MpvNativeBridge_nativeProbeInit(
    JNIEnv *, jobject
) {
    mpv_handle *probe = mpv_create();
    if (!probe) {
        LOGE("nativeProbeInit: mpv_create() returned null");
        return -999;
    }
    mpv_set_option_string(probe, "vo", "null");
    mpv_set_option_string(probe, "ao", "null");
    mpv_set_option_string(probe, "config", "no");
    const int rc = mpv_initialize(probe);
    if (rc < 0) {
        const char *err = mpv_error_string(rc);
        LOGE("nativeProbeInit: mpv_initialize failed rc=%d (%s)", rc, err ? err : "unknown");
    }
    mpv_terminate_destroy(probe);
    return static_cast<jint>(rc);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_za_kilowatch_ultimatefilemanager_viewer_engine_MpvNativeBridge_nativeCreate(
    JNIEnv *, jobject
) {
    pthread_rwlock_wrlock(&g_rwlock);
    if (g_ctx.destroying) {
        pthread_rwlock_unlock(&g_rwlock);
        return JNI_FALSE;
    }
    if (g_ctx.mpv) {
        pthread_rwlock_unlock(&g_rwlock);
        return JNI_TRUE;
    }
    g_ctx.mpv = mpv_create();
    bool ok = (g_ctx.mpv != nullptr);
    if (ok) {
        mpv_request_log_messages(g_ctx.mpv, "warn");
    }
    pthread_rwlock_unlock(&g_rwlock);
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jint JNICALL
Java_za_kilowatch_ultimatefilemanager_viewer_engine_MpvNativeBridge_nativeInit(
    JNIEnv *, jobject
) {
    pthread_rwlock_wrlock(&g_rwlock);
    if (g_ctx.destroying || !g_ctx.mpv) {
        pthread_rwlock_unlock(&g_rwlock);
        return -1;
    }
    int res = mpv_initialize(g_ctx.mpv);
    if (res >= 0 && !g_ctx.thread_started) {
        auto *session = new (std::nothrow) EventSession();
        if (session) {
            session->mpv = g_ctx.mpv;
            session->running.store(true);
            if (pthread_create(&g_ctx.event_thread, nullptr, event_loop, session) == 0) {
                g_ctx.session = session;
                g_ctx.thread_started = true;
            } else {
                delete session;
            }
        }
    }
    pthread_rwlock_unlock(&g_rwlock);
    return static_cast<jint>(res);
}

extern "C" JNIEXPORT void JNICALL
Java_za_kilowatch_ultimatefilemanager_viewer_engine_MpvNativeBridge_nativeAttachSurface(
    JNIEnv *env, jobject, jobject surface
) {
    pthread_rwlock_wrlock(&g_rwlock);
    if (g_ctx.destroying || !g_ctx.mpv) {
        pthread_rwlock_unlock(&g_rwlock);
        return;
    }
    jobject old_ref = g_ctx.surface_ref;
    jobject new_ref = surface ? env->NewGlobalRef(surface) : nullptr;
    g_ctx.surface_ref = new_ref;

    int64_t wid = new_ref ? static_cast<int64_t>(reinterpret_cast<uintptr_t>(new_ref)) : 0;
    mpv_set_property(g_ctx.mpv, "wid", MPV_FORMAT_INT64, &wid);

    if (old_ref) {
        env->DeleteGlobalRef(old_ref);
    }
    pthread_rwlock_unlock(&g_rwlock);
}

extern "C" JNIEXPORT void JNICALL
Java_za_kilowatch_ultimatefilemanager_viewer_engine_MpvNativeBridge_nativeDetachSurface(
    JNIEnv *env, jobject
) {
    pthread_rwlock_wrlock(&g_rwlock);
    if (g_ctx.mpv) {
        int64_t wid = 0;
        mpv_set_property(g_ctx.mpv, "wid", MPV_FORMAT_INT64, &wid);
    }
    if (g_ctx.surface_ref) {
        env->DeleteGlobalRef(g_ctx.surface_ref);
        g_ctx.surface_ref = nullptr;
    }
    pthread_rwlock_unlock(&g_rwlock);
}

extern "C" JNIEXPORT jint JNICALL
Java_za_kilowatch_ultimatefilemanager_viewer_engine_MpvNativeBridge_nativeCommand(
    JNIEnv *env, jobject, jobjectArray jcmd
) {
    pthread_rwlock_rdlock(&g_rwlock);
    if (g_ctx.destroying || !g_ctx.mpv || !jcmd) {
        pthread_rwlock_unlock(&g_rwlock);
        return -1;
    }
    try {
        jsize len = env->GetArrayLength(jcmd);
        std::vector<std::string> owned;
        owned.reserve(static_cast<size_t>(len));
        std::vector<const char *> args;
        args.reserve(static_cast<size_t>(len) + 1);
        for (jsize i = 0; i < len; ++i) {
            auto jstr = static_cast<jstring>(env->GetObjectArrayElement(jcmd, i));
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                pthread_rwlock_unlock(&g_rwlock);
                return -1;
            }
            const char *utf = jstr ? env->GetStringUTFChars(jstr, nullptr) : nullptr;
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                if (jstr) env->DeleteLocalRef(jstr);
                pthread_rwlock_unlock(&g_rwlock);
                return -1;
            }
            owned.emplace_back(utf ? utf : "");
            if (jstr && utf) env->ReleaseStringUTFChars(jstr, utf);
            if (jstr) env->DeleteLocalRef(jstr);
            args.push_back(owned.back().c_str());
        }
        args.push_back(nullptr);
        int res = mpv_command(g_ctx.mpv, args.data());
        pthread_rwlock_unlock(&g_rwlock);
        return static_cast<jint>(res);
    } catch (const std::bad_alloc &) {
        pthread_rwlock_unlock(&g_rwlock);
        return -1;
    }
}

extern "C" JNIEXPORT jint JNICALL
Java_za_kilowatch_ultimatefilemanager_viewer_engine_MpvNativeBridge_nativeSetOptionString(
    JNIEnv *env, jobject, jstring jname, jstring jval
) {
    pthread_rwlock_rdlock(&g_rwlock);
    if (g_ctx.destroying || !g_ctx.mpv || !jname || !jval) {
        pthread_rwlock_unlock(&g_rwlock);
        return -1;
    }
    const char *name = env->GetStringUTFChars(jname, nullptr);
    const char *val = env->GetStringUTFChars(jval, nullptr);
    int res = (name && val) ? mpv_set_option_string(g_ctx.mpv, name, val) : -1;
    if (name) env->ReleaseStringUTFChars(jname, name);
    if (val) env->ReleaseStringUTFChars(jval, val);
    pthread_rwlock_unlock(&g_rwlock);
    return static_cast<jint>(res);
}

extern "C" JNIEXPORT jint JNICALL
Java_za_kilowatch_ultimatefilemanager_viewer_engine_MpvNativeBridge_nativeSetPropertyString(
    JNIEnv *env, jobject, jstring jname, jstring jval
) {
    pthread_rwlock_rdlock(&g_rwlock);
    if (g_ctx.destroying || !g_ctx.mpv || !jname || !jval) {
        pthread_rwlock_unlock(&g_rwlock);
        return -1;
    }
    const char *name = env->GetStringUTFChars(jname, nullptr);
    const char *val = env->GetStringUTFChars(jval, nullptr);
    int res = (name && val) ? mpv_set_property_string(g_ctx.mpv, name, val) : -1;
    if (name) env->ReleaseStringUTFChars(jname, name);
    if (val) env->ReleaseStringUTFChars(jval, val);
    pthread_rwlock_unlock(&g_rwlock);
    return static_cast<jint>(res);
}

extern "C" JNIEXPORT jstring JNICALL
Java_za_kilowatch_ultimatefilemanager_viewer_engine_MpvNativeBridge_nativeGetPropertyString(
    JNIEnv *env, jobject, jstring jname
) {
    pthread_rwlock_rdlock(&g_rwlock);
    if (g_ctx.destroying || !g_ctx.mpv || !jname) {
        pthread_rwlock_unlock(&g_rwlock);
        return nullptr;
    }
    const char *name = env->GetStringUTFChars(jname, nullptr);
    char *val = name ? mpv_get_property_string(g_ctx.mpv, name) : nullptr;
    if (name) env->ReleaseStringUTFChars(jname, name);
    jstring result = val ? utf8_to_jstring(env, val) : nullptr;
    if (val) mpv_free(val);
    pthread_rwlock_unlock(&g_rwlock);
    return result;
}

extern "C" JNIEXPORT jint JNICALL
Java_za_kilowatch_ultimatefilemanager_viewer_engine_MpvNativeBridge_nativeObserveProperty(
    JNIEnv *env, jobject, jstring jname, jint format
) {
    pthread_rwlock_rdlock(&g_rwlock);
    if (g_ctx.destroying || !g_ctx.mpv || !jname) {
        pthread_rwlock_unlock(&g_rwlock);
        return -1;
    }
    const char *name = env->GetStringUTFChars(jname, nullptr);
    int res = name ? mpv_observe_property(g_ctx.mpv, 0, name, static_cast<mpv_format>(format)) : -1;
    if (name) env->ReleaseStringUTFChars(jname, name);
    pthread_rwlock_unlock(&g_rwlock);
    return static_cast<jint>(res);
}

extern "C" JNIEXPORT void JNICALL
Java_za_kilowatch_ultimatefilemanager_viewer_engine_MpvNativeBridge_nativeDestroy(
    JNIEnv *env, jobject
) {
    pthread_rwlock_wrlock(&g_rwlock);
    if (g_ctx.destroying || !g_ctx.mpv) {
        pthread_rwlock_unlock(&g_rwlock);
        return;
    }
    g_ctx.destroying = true;
    mpv_handle *handle = g_ctx.mpv;
    g_ctx.mpv = nullptr;
    EventSession *session = g_ctx.session;
    g_ctx.session = nullptr;
    if (session) {
        session->running.store(false);
    }
    bool join_thread = g_ctx.thread_started && !pthread_equal(pthread_self(), g_ctx.event_thread);
    pthread_t thread_to_join = g_ctx.event_thread;
    g_ctx.thread_started = false;
    jobject old_surface = g_ctx.surface_ref;
    g_ctx.surface_ref = nullptr;
    mpv_wakeup(handle);
    pthread_rwlock_unlock(&g_rwlock);

    if (join_thread) {
        pthread_join(thread_to_join, nullptr);
    }
    delete session;

    mpv_terminate_destroy(handle);
    if (old_surface) {
        env->DeleteGlobalRef(old_surface);
    }

    pthread_rwlock_wrlock(&g_rwlock);
    g_ctx.destroying = false;
    pthread_rwlock_unlock(&g_rwlock);
}
