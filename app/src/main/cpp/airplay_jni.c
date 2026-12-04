/*
 * JNI bridge: runs UxPlay's AirPlay server (lib/raop.c) inside the app and routes its
 * callbacks to the hardware video decoder, the audio player and Kotlin (NativeBridge).
 *
 * The lifecycle mirrors uxplay.cpp's main(): dnssd_init -> raop_init/raop_init2 ->
 * raop_start_httpd -> raop_set_dnssd -> dnssd_register_*. A small watchdog thread
 * replaces UxPlay's GLib main loop: it restarts the HTTP server when a client vanishes.
 */

#include <jni.h>
#include <pthread.h>
#include <string.h>
#include <stdlib.h>
#include <stdio.h>
#include <stdbool.h>
#include <unistd.h>
#include <stdarg.h>
#include <android/log.h>
#include <android/native_window_jni.h>

#include "raop.h"
#include "dnssd.h"
#include "logger.h"
#include "android_dnssd.h"
#include "video_decoder.h"
#include "audio_player.h"
#include "log_bridge.h"

#define TAG "Receiver"
#define LOGI(...) tvm_log(TVM_INFO, TAG, __VA_ARGS__)
#define LOGW(...) tvm_log(TVM_WARN, TAG, __VA_ARGS__)
#define LOGE(...) tvm_log(TVM_ERROR, TAG, __VA_ARGS__)

#define AIRPLAY_PORT 7000
#define MISSED_FEEDBACK_LIMIT 15   /* seconds of client silence before resetting */

/* ------------------------------------------------------------------ JNI plumbing */

static JavaVM *g_vm = NULL;
static jclass g_bridge = NULL;
static jmethodID m_on_register, m_on_unregister, m_on_client, m_on_connections,
        m_on_mirror_started, m_on_mirror_stopped, m_on_pin, m_on_lost, m_on_video_size, m_on_log;
static volatile bool g_audio_enabled = true;
static pthread_key_t g_detach_key;

static void detach_thread(void *unused) {
    (void) unused;
    if (g_vm) (*g_vm)->DetachCurrentThread(g_vm);
}

static JNIEnv *get_env(void) {
    JNIEnv *env = NULL;
    if ((*g_vm)->GetEnv(g_vm, (void **) &env, JNI_VERSION_1_6) == JNI_OK) return env;
    if ((*g_vm)->AttachCurrentThread(g_vm, &env, NULL) != JNI_OK) return NULL;
    /* Detach automatically when this native thread exits. */
    pthread_setspecific(g_detach_key, (void *) 1);
    return env;
}

static jstring new_string(JNIEnv *env, const char *s) {
    return (*env)->NewStringUTF(env, s ? s : "");
}

static void clear_exception(JNIEnv *env) {
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionDescribe(env);
        (*env)->ExceptionClear(env);
    }
}

JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void) reserved;
    g_vm = vm;
    pthread_key_create(&g_detach_key, detach_thread);
    JNIEnv *env;
    if ((*vm)->GetEnv(vm, (void **) &env, JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass local = (*env)->FindClass(env, "com/laddder/tellyporter/receiver/NativeBridge");
    if (!local) return JNI_ERR;
    g_bridge = (*env)->NewGlobalRef(env, local);
    m_on_register = (*env)->GetStaticMethodID(env, g_bridge, "onRegisterService",
            "(ILjava/lang/String;I[Ljava/lang/String;[Ljava/lang/String;)V");
    m_on_unregister = (*env)->GetStaticMethodID(env, g_bridge, "onUnregisterService", "(I)V");
    m_on_client = (*env)->GetStaticMethodID(env, g_bridge, "onClientConnecting",
            "(Ljava/lang/String;Ljava/lang/String;)V");
    m_on_connections = (*env)->GetStaticMethodID(env, g_bridge, "onConnectionCount", "(I)V");
    m_on_mirror_started = (*env)->GetStaticMethodID(env, g_bridge, "onMirrorStarted", "(II)V");
    m_on_mirror_stopped = (*env)->GetStaticMethodID(env, g_bridge, "onMirrorStopped", "()V");
    m_on_pin = (*env)->GetStaticMethodID(env, g_bridge, "onShowPin", "(Ljava/lang/String;)V");
    m_on_lost = (*env)->GetStaticMethodID(env, g_bridge, "onConnectionLost", "()V");
    m_on_video_size = (*env)->GetStaticMethodID(env, g_bridge, "onVideoSize", "(II)V");
    m_on_log = (*env)->GetStaticMethodID(env, g_bridge, "onLog", "(ILjava/lang/String;Ljava/lang/String;)V");
    if (!m_on_register || !m_on_unregister || !m_on_client || !m_on_connections ||
        !m_on_mirror_started || !m_on_mirror_stopped || !m_on_pin || !m_on_lost || !m_on_video_size ||
        !m_on_log) {
        clear_exception(env);
        return JNI_ERR;
    }
    return JNI_VERSION_1_6;
}

/* ------------------------------------------------------------------ logging */

void tvm_log(int level, const char *tag, const char *fmt, ...) {
    char msg[512];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(msg, sizeof(msg), fmt, ap);
    va_end(ap);

    int prio = level >= TVM_ERROR ? ANDROID_LOG_ERROR
             : level == TVM_WARN ? ANDROID_LOG_WARN
             : level == TVM_INFO ? ANDROID_LOG_INFO : ANDROID_LOG_DEBUG;
    char full_tag[48];
    snprintf(full_tag, sizeof(full_tag), "TellyPorter.%s", tag);
    __android_log_print(prio, full_tag, "%s", msg);

    if (level < TVM_INFO || !g_vm || !g_bridge || !m_on_log) return;
    JNIEnv *env = get_env();
    if (!env) return;
    jstring jtag = (*env)->NewStringUTF(env, tag);
    jstring jmsg = (*env)->NewStringUTF(env, msg);
    if (jtag && jmsg) (*env)->CallStaticVoidMethod(env, g_bridge, m_on_log, level, jtag, jmsg);
    clear_exception(env);
    if (jtag) (*env)->DeleteLocalRef(env, jtag);
    if (jmsg) (*env)->DeleteLocalRef(env, jmsg);
}

/* ------------------------------------------------------------------ dnssd -> Kotlin */

static void dnssd_register_cb(int service, const char *name, unsigned short port,
                              int count, const char **keys, const char **values) {
    JNIEnv *env = get_env();
    if (!env) return;
    jclass str_cls = (*env)->FindClass(env, "java/lang/String");
    jobjectArray jkeys = (*env)->NewObjectArray(env, count, str_cls, NULL);
    jobjectArray jvals = (*env)->NewObjectArray(env, count, str_cls, NULL);
    for (int i = 0; i < count; i++) {
        jstring k = new_string(env, keys[i]);
        jstring v = new_string(env, values[i]);
        (*env)->SetObjectArrayElement(env, jkeys, i, k);
        (*env)->SetObjectArrayElement(env, jvals, i, v);
        (*env)->DeleteLocalRef(env, k);
        (*env)->DeleteLocalRef(env, v);
    }
    jstring jname = new_string(env, name);
    (*env)->CallStaticVoidMethod(env, g_bridge, m_on_register, service, jname, (jint) port, jkeys, jvals);
    clear_exception(env);
    (*env)->DeleteLocalRef(env, jname);
    (*env)->DeleteLocalRef(env, jkeys);
    (*env)->DeleteLocalRef(env, jvals);
    (*env)->DeleteLocalRef(env, str_cls);
}

static void dnssd_unregister_cb(int service) {
    JNIEnv *env = get_env();
    if (!env) return;
    (*env)->CallStaticVoidMethod(env, g_bridge, m_on_unregister, service);
    clear_exception(env);
}

static void notify_void(jmethodID m) {
    JNIEnv *env = get_env();
    if (!env) return;
    (*env)->CallStaticVoidMethod(env, g_bridge, m);
    clear_exception(env);
}

static void video_size_cb(int width, int height) {
    JNIEnv *env = get_env();
    if (!env) return;
    (*env)->CallStaticVoidMethod(env, g_bridge, m_on_video_size, (jint) width, (jint) height);
    clear_exception(env);
}

/* ------------------------------------------------------------------ server state */

static pthread_mutex_t g_state_lock = PTHREAD_MUTEX_INITIALIZER;
static raop_t *g_raop = NULL;
static dnssd_t *g_dnssd = NULL;
static unsigned short g_port = 0;
static int g_open_connections = 0;
static volatile int g_missed_feedback = 0;
static volatile bool g_reset_requested = false;
static volatile bool g_mirroring = false;
static double g_client_volume = 0.0;   /* AirPlay dB */
static char g_clients_file[512] = {0};

static pthread_t g_watchdog;
static volatile bool g_watchdog_running = false;

static void mirror_stopped(void) {
    if (g_mirroring) {
        g_mirroring = false;
        video_decoder_stop();
        notify_void(m_on_mirror_stopped);
    }
}

/* ------------------------------------------------------------------ raop callbacks */

static void cb_conn_init(void *cls) {
    (void) cls;
    int n = __sync_add_and_fetch(&g_open_connections, 1);
    LOGI("open connections: %d", n);
    JNIEnv *env = get_env();
    if (env) {
        (*env)->CallStaticVoidMethod(env, g_bridge, m_on_connections, n);
        clear_exception(env);
    }
}

static void cb_conn_destroy(void *cls) {
    (void) cls;
    int n = __sync_sub_and_fetch(&g_open_connections, 1);
    if (n < 0) { g_open_connections = 0; n = 0; }
    LOGI("open connections: %d", n);
    if (n == 0) {
        audio_player_stop();
        mirror_stopped();
    }
    JNIEnv *env = get_env();
    if (env) {
        (*env)->CallStaticVoidMethod(env, g_bridge, m_on_connections, n);
        clear_exception(env);
    }
}

static void cb_conn_feedback(void *cls) {
    (void) cls;
    g_missed_feedback = 0;
}

static void cb_conn_reset(void *cls, int reason) {
    (void) cls;
    LOGW("connection reset requested (reason %d)", reason);
    g_reset_requested = true;
}

static void cb_video_reset(void *cls, reset_type_t type) {
    (void) cls;
    LOGI("video reset (type %d)", (int) type);
    if (type != RESET_TYPE_ON_VIDEO_PLAY) {
        mirror_stopped();
    }
}

static int cb_video_set_codec_and_size(void *cls, video_codec_t codec, unsigned short width_source,
                                       unsigned short height_source, unsigned short x_offset,
                                       unsigned short y_offset, unsigned short width, unsigned short height) {
    (void) cls; (void) x_offset; (void) y_offset; (void) width_source; (void) height_source;
    if (codec == VIDEO_CODEC_H265) {
        LOGE("H.265 stream offered but only H.264 is supported");
        return -1;
    }
    LOGI("iPhone picture %ux%u", width, height);
    video_decoder_set_size_hint(width, height);
    g_mirroring = true;
    JNIEnv *env = get_env();
    if (env) {
        (*env)->CallStaticVoidMethod(env, g_bridge, m_on_mirror_started, (jint) width, (jint) height);
        clear_exception(env);
    }
    return 0;
}

static void cb_video_process(void *cls, raop_ntp_t *ntp, video_decode_struct *data) {
    (void) cls; (void) ntp;
    if (data->is_h265) return;
    if (!g_mirroring) {
        /* Some iOS versions start sending before announcing the size. */
        g_mirroring = true;
        JNIEnv *env = get_env();
        if (env) {
            (*env)->CallStaticVoidMethod(env, g_bridge, m_on_mirror_started, 0, 0);
            clear_exception(env);
        }
    }
    video_decoder_push(data->data, data->data_len);
}

static void cb_audio_process(void *cls, raop_ntp_t *ntp, audio_decode_struct *data) {
    (void) cls; (void) ntp;
    if (g_audio_enabled) audio_player_push(data->data, data->data_len);
}

static void cb_audio_get_format(void *cls, unsigned char *ct, unsigned short *spf, bool *using_screen,
                                bool *is_media, uint64_t *audio_format) {
    (void) cls; (void) spf; (void) is_media; (void) audio_format;
    LOGI("audio format ct=%d screen=%d", (int) *ct, (int) *using_screen);
    if (g_audio_enabled) audio_player_start((int) *ct);
}

static void cb_audio_flush(void *cls) { (void) cls; audio_player_flush(); }
static void cb_video_flush(void *cls) { (void) cls; }
static void cb_video_pause(void *cls) { (void) cls; }
static void cb_video_resume(void *cls) { (void) cls; }

static double cb_audio_set_client_volume(void *cls) {
    (void) cls;
    return g_client_volume;
}

static void cb_audio_set_volume(void *cls, float volume) {
    (void) cls;
    g_client_volume = volume;
    audio_player_set_volume_db(volume);
}

static void cb_report_client_request(void *cls, char *deviceid, char *model, char *name, bool *admit) {
    (void) cls;
    LOGI("connection request from %s (%s) id=%s", name ? name : "?", model ? model : "?", deviceid ? deviceid : "-");
    *admit = true;
    JNIEnv *env = get_env();
    if (env) {
        jstring jn = new_string(env, name);
        jstring jm = new_string(env, model);
        (*env)->CallStaticVoidMethod(env, g_bridge, m_on_client, jn, jm);
        clear_exception(env);
        (*env)->DeleteLocalRef(env, jn);
        (*env)->DeleteLocalRef(env, jm);
    }
}

static void cb_display_pin(void *cls, char *pin) {
    (void) cls;
    LOGI("show PIN on screen");
    JNIEnv *env = get_env();
    if (env) {
        jstring jp = new_string(env, pin);
        (*env)->CallStaticVoidMethod(env, g_bridge, m_on_pin, jp);
        clear_exception(env);
        (*env)->DeleteLocalRef(env, jp);
    }
}

static int g_pin_mode = 0;   /* 0 = open, 1 = on-screen PIN */

static const char *cb_passwd(void *cls, int *len) {
    (void) cls;
    *len = g_pin_mode == 1 ? -2 : 0;   /* -2: PIN is used instead of a password */
    return NULL;
}

/* Clients that already entered the PIN are remembered (one public key per line). */
static void cb_register_client(void *cls, const char *device_id, const char *pk_str, const char *name) {
    (void) cls;
    if (!g_clients_file[0] || !pk_str) return;
    FILE *f = fopen(g_clients_file, "a");
    if (!f) return;
    fprintf(f, "%s\n", pk_str);
    fclose(f);
    LOGI("remembered client %s (%s)", name ? name : "?", device_id ? device_id : "-");
}

static bool cb_check_register(void *cls, const char *pk_str) {
    (void) cls;
    if (!g_clients_file[0] || !pk_str) return false;
    FILE *f = fopen(g_clients_file, "r");
    if (!f) return false;
    char line[256];
    bool found = false;
    while (fgets(line, sizeof(line), f)) {
        line[strcspn(line, "\r\n")] = 0;
        if (strcmp(line, pk_str) == 0) { found = true; break; }
    }
    fclose(f);
    return found;
}

static void cb_log(void *cls, int level, const char *msg) {
    (void) cls;
    int lvl = level <= LOGGER_ERR ? TVM_ERROR
            : level == LOGGER_WARNING ? TVM_WARN
            : level <= LOGGER_INFO ? TVM_INFO : TVM_DEBUG;
    tvm_log(lvl, "AirPlay", "%s", msg);
}

/* ------------------------------------------------------------------ unused callbacks
 * Not every raop call site checks for NULL (the HLS "video URL" handlers do not), so every
 * callback is registered. Video-URL playback (HLS) is not advertised and is not supported. */

static void cb_export_dacp(void *cls, const char *active_remote, const char *dacp_id) {
    (void) cls; (void) active_remote; (void) dacp_id;
}
static void cb_audio_set_metadata(void *cls, const void *buffer, int buflen) {
    (void) cls; (void) buffer; (void) buflen;
}
static void cb_audio_set_coverart(void *cls, const void *buffer, int buflen) {
    (void) cls; (void) buffer; (void) buflen;
}
static void cb_audio_stop_coverart_rendering(void *cls) { (void) cls; }
static void cb_audio_set_progress(void *cls, uint32_t *start, uint32_t *curr, uint32_t *end) {
    (void) cls; (void) start; (void) curr; (void) end;
}
static void cb_audio_remote_control_id(void *cls, const char *dacp_id, const char *active_remote_header) {
    (void) cls; (void) dacp_id; (void) active_remote_header;
}
static void cb_mirror_video_running(void *cls, bool is_running) {
    (void) cls;
    LOGI("mirror video %s", is_running ? "running" : "stopped");
}
static void cb_get_custom_profile(void *cls, const char **custom_profile) {
    (void) cls;
    if (custom_profile) *custom_profile = NULL;
}
static void cb_on_video_play(void *cls, const char *location, const float start_position) {
    (void) cls; (void) start_position;
    LOGW("video-link playback is not supported (%s)", location ? location : "");
}
static void cb_on_video_scrub(void *cls, const float position) { (void) cls; (void) position; }
static void cb_on_video_rate(void *cls, const float rate) { (void) cls; (void) rate; }
static void cb_on_video_stop(void *cls) { (void) cls; }
static void cb_on_video_acquire_playback_info(void *cls, playback_info_t *info) {
    (void) cls;
    if (!info) return;
    /* "Nothing playing": the handler then ends the video-link session cleanly. */
    info->duration = -1.0;
    info->position = -1.0;
    info->rate = 0.0f;
    info->ready_to_play = false;
    info->num_loaded_time_ranges = 0;
    info->num_seekable_time_ranges = 0;
}
static float cb_on_video_playlist_remove(void *cls) {
    (void) cls;
    return 0.0f;
}

/* ------------------------------------------------------------------ watchdog */

static void restart_httpd(void) {
    pthread_mutex_lock(&g_state_lock);
    if (g_raop) {
        LOGI("restarting AirPlay server after lost client");
        audio_player_stop();
        mirror_stopped();
        raop_stop_httpd(g_raop);
        raop_remove_known_connections(g_raop);
        unsigned short port = g_port;
        if (raop_start_httpd(g_raop, &port) == 1) {
            g_port = port;
            raop_set_port(g_raop, port);
        } else {
            LOGE("could not restart AirPlay server");
        }
        g_open_connections = 0;
    }
    pthread_mutex_unlock(&g_state_lock);
    notify_void(m_on_lost);
}

static void *watchdog_loop(void *arg) {
    (void) arg;
    int ticks = 0;
    while (g_watchdog_running) {
        usleep(100 * 1000);
        if (g_reset_requested) {
            g_reset_requested = false;
            g_missed_feedback = 0;
            restart_httpd();
            continue;
        }
        if (++ticks < 10) continue;   /* the feedback check runs once a second */
        ticks = 0;
        if (g_open_connections > 0) {
            if (g_missed_feedback > MISSED_FEEDBACK_LIMIT) {
                LOGW("no client heartbeat for %d s", g_missed_feedback);
                g_missed_feedback = 0;
                restart_httpd();
            } else {
                g_missed_feedback++;
            }
        } else {
            g_missed_feedback = 0;
        }
    }
    return NULL;
}

/* ------------------------------------------------------------------ helpers */

static int parse_mac(const char *s, char out[6]) {
    unsigned int b[6];
    if (sscanf(s, "%x:%x:%x:%x:%x:%x", &b[0], &b[1], &b[2], &b[3], &b[4], &b[5]) != 6) return -1;
    for (int i = 0; i < 6; i++) out[i] = (char) b[i];
    return 0;
}

static void stop_locked(void) {
    if (g_dnssd) {
        dnssd_unregister_raop(g_dnssd);
        dnssd_unregister_airplay(g_dnssd);
    }
    if (g_raop) {
        raop_destroy(g_raop);   /* stops the HTTP server and all sessions */
        g_raop = NULL;
    }
    if (g_dnssd) {
        dnssd_destroy(g_dnssd);
        g_dnssd = NULL;
    }
    audio_player_stop();
    video_decoder_stop();
    g_mirroring = false;
    g_open_connections = 0;
}

/* ------------------------------------------------------------------ JNI entry points */

/*
 * Starts the receiver. Returns the TCP port on success, a negative value on failure.
 * requirePin: the first time an iPhone connects it must enter a PIN shown on the TV.
 */
JNIEXPORT jint JNICALL
Java_com_laddder_tellyporter_receiver_NativeBridge_nativeStart(JNIEnv *env, jclass clazz,
        jstring jname, jstring jmac, jstring jkeyfile, jstring jclients,
        jint width, jint height, jint fps, jboolean requirePin) {
    (void) clazz;
    pthread_mutex_lock(&g_state_lock);
    if (g_raop) {
        pthread_mutex_unlock(&g_state_lock);
        return g_port;
    }

    const char *name = (*env)->GetStringUTFChars(env, jname, NULL);
    const char *mac = (*env)->GetStringUTFChars(env, jmac, NULL);
    const char *keyfile = (*env)->GetStringUTFChars(env, jkeyfile, NULL);
    const char *clients = (*env)->GetStringUTFChars(env, jclients, NULL);
    strncpy(g_clients_file, clients, sizeof(g_clients_file) - 1);

    int result = -1;
    char hw[6];
    int err = 0;
    g_pin_mode = requirePin ? 1 : 0;

    android_dnssd_set_callbacks(dnssd_register_cb, dnssd_unregister_cb);
    video_decoder_set_size_callback(video_size_cb);
    video_decoder_init();

    if (parse_mac(mac, hw) != 0) {
        LOGE("bad device id %s", mac);
        result = -2;
        goto done;
    }

    g_dnssd = dnssd_init(name, (int) strlen(name), hw, 6, (unsigned char) g_pin_mode, &err);
    if (!g_dnssd || err) {
        LOGE("dnssd_init failed: %d", err);
        result = -3;
        goto done;
    }
    /* Same advertised feature set as uxplay.cpp's start_dnssd() with its defaults:
     * mirroring + audio, no HLS (bits 0, 4), no H.265 (bit 42). Bit 27 (legacy pairing)
     * is on only in PIN mode, exactly as UxPlay's -pin option does. */
    static const int features_on[] = {1, 2, 5, 6, 7, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19,
                                      20, 21, 22, 25, 28, 30};
    static const int features_off[] = {0, 3, 4, 8, 23, 24, 26, 29, 31, 42};
    for (size_t i = 0; i < sizeof(features_on) / sizeof(int); i++) dnssd_set_airplay_features(g_dnssd, features_on[i], 1);
    for (size_t i = 0; i < sizeof(features_off) / sizeof(int); i++) dnssd_set_airplay_features(g_dnssd, features_off[i], 0);
    dnssd_set_airplay_features(g_dnssd, 27, g_pin_mode);

    raop_callbacks_t cbs;
    memset(&cbs, 0, sizeof(cbs));
    cbs.conn_init = cb_conn_init;
    cbs.conn_destroy = cb_conn_destroy;
    cbs.conn_reset = cb_conn_reset;
    cbs.conn_feedback = cb_conn_feedback;
    cbs.audio_process = cb_audio_process;
    cbs.video_process = cb_video_process;
    cbs.audio_flush = cb_audio_flush;
    cbs.video_flush = cb_video_flush;
    cbs.video_pause = cb_video_pause;
    cbs.video_resume = cb_video_resume;
    cbs.audio_set_client_volume = cb_audio_set_client_volume;
    cbs.audio_set_volume = cb_audio_set_volume;
    cbs.audio_get_format = cb_audio_get_format;
    cbs.report_client_request = cb_report_client_request;
    cbs.display_pin = cb_display_pin;
    cbs.register_client = cb_register_client;
    cbs.check_register = cb_check_register;
    cbs.passwd = cb_passwd;
    cbs.video_reset = cb_video_reset;
    cbs.video_set_codec_and_size = cb_video_set_codec_and_size;
    cbs.export_dacp = cb_export_dacp;
    cbs.audio_set_metadata = cb_audio_set_metadata;
    cbs.audio_set_coverart = cb_audio_set_coverart;
    cbs.audio_stop_coverart_rendering = cb_audio_stop_coverart_rendering;
    cbs.audio_set_progress = cb_audio_set_progress;
    cbs.audio_remote_control_id = cb_audio_remote_control_id;
    cbs.mirror_video_running = cb_mirror_video_running;
    cbs.get_custom_profile = cb_get_custom_profile;
    cbs.on_video_play = cb_on_video_play;
    cbs.on_video_scrub = cb_on_video_scrub;
    cbs.on_video_rate = cb_on_video_rate;
    cbs.on_video_stop = cb_on_video_stop;
    cbs.on_video_acquire_playback_info = cb_on_video_acquire_playback_info;
    cbs.on_video_playlist_remove = cb_on_video_playlist_remove;

    g_raop = raop_init(&cbs);
    if (!g_raop) {
        LOGE("raop_init failed");
        result = -4;
        goto done;
    }
    raop_set_log_callback(g_raop, cb_log, NULL);
    raop_set_log_level(g_raop, LOGGER_INFO);
    if (raop_init2(g_raop, 1 /* nohold: a new iPhone may take over */, mac, keyfile)) {
        LOGE("raop_init2 failed");
        free(g_raop);
        g_raop = NULL;
        result = -5;
        goto done;
    }

    raop_set_plist(g_raop, "width", width);
    raop_set_plist(g_raop, "height", height);
    /* refreshRate keeps UxPlay's default (60); only the iPhone's frame-rate cap changes. */
    raop_set_plist(g_raop, "maxFPS", fps);
    /* PIN mode: UxPlay picks a fresh random 4-digit PIN for each pairing (raop->pin stays 0). */

    unsigned short udp[3] = {0, 0, 0};
    unsigned short tcp[2] = {0, AIRPLAY_PORT};
    raop_set_udp_ports(g_raop, udp);
    raop_set_tcp_ports(g_raop, tcp);

    unsigned short port = AIRPLAY_PORT;
    if (raop_start_httpd(g_raop, &port) != 1) {
        LOGW("port %d busy, using a dynamic port", AIRPLAY_PORT);
        port = 0;
        if (raop_start_httpd(g_raop, &port) != 1) {
            LOGE("could not start AirPlay server");
            raop_destroy(g_raop);
            g_raop = NULL;
            result = -6;
            goto done;
        }
    }
    raop_set_port(g_raop, port);
    g_port = port;
    raop_set_dnssd(g_raop, g_dnssd);

    if (dnssd_register_raop(g_dnssd, port) || dnssd_register_airplay(g_dnssd, port)) {
        LOGE("service registration failed");
        stop_locked();
        result = -7;
        goto done;
    }

    g_watchdog_running = true;
    pthread_create(&g_watchdog, NULL, watchdog_loop, NULL);
    LOGI("AirPlay receiver \"%s\" running on port %u", name, port);
    result = port;

done:
    if (result < 0 && g_dnssd && !g_raop) {
        dnssd_destroy(g_dnssd);
        g_dnssd = NULL;
    }
    pthread_mutex_unlock(&g_state_lock);
    (*env)->ReleaseStringUTFChars(env, jname, name);
    (*env)->ReleaseStringUTFChars(env, jmac, mac);
    (*env)->ReleaseStringUTFChars(env, jkeyfile, keyfile);
    (*env)->ReleaseStringUTFChars(env, jclients, clients);
    return result;
}

JNIEXPORT void JNICALL
Java_com_laddder_tellyporter_receiver_NativeBridge_nativeStop(JNIEnv *env, jclass clazz) {
    (void) env; (void) clazz;
    if (g_watchdog_running) {
        g_watchdog_running = false;
        pthread_join(g_watchdog, NULL);
    }
    pthread_mutex_lock(&g_state_lock);
    stop_locked();
    pthread_mutex_unlock(&g_state_lock);
    LOGI("AirPlay receiver stopped");
}

JNIEXPORT void JNICALL
Java_com_laddder_tellyporter_receiver_NativeBridge_nativeSetAudioEnabled(JNIEnv *env, jclass clazz, jboolean enabled) {
    (void) env; (void) clazz;
    g_audio_enabled = enabled;
    if (!enabled) audio_player_stop();
}

JNIEXPORT void JNICALL
Java_com_laddder_tellyporter_receiver_NativeBridge_nativeSetSurface(JNIEnv *env, jclass clazz, jobject surface) {
    (void) clazz;
    if (surface) {
        ANativeWindow *window = ANativeWindow_fromSurface(env, surface);
        video_decoder_set_window(window);
        if (window) ANativeWindow_release(window);   /* the decoder holds its own reference */
    } else {
        video_decoder_set_window(NULL);
    }
}
