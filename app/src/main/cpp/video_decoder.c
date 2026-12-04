/*
 * H.264 mirror video -> hardware MediaCodec -> SurfaceView.
 *
 * Frames are rendered as soon as they decode (no A/V clock): screen mirroring is about
 * latency, and the audio path also plays as soon as it decodes, so the two stay close.
 *
 * iOS sends a keyframe only when a session starts (or the picture changes shape), so the
 * decoder must never miss one. While the app's SurfaceView is gone (app in background),
 * the codec keeps decoding onto a hidden ImageReader surface without rendering, and is
 * moved back to the real surface when it reappears: the picture continues seamlessly.
 */

#include "video_decoder.h"
#include "log_bridge.h"

#include <pthread.h>
#include <string.h>
#include <stdlib.h>
#include <stdbool.h>
#include <time.h>
#include <media/NdkMediaCodec.h>
#include <media/NdkMediaFormat.h>
#include <media/NdkImageReader.h>
#include <android/hardware_buffer.h>

#define TAG "Video"
#define LOGI(...) tvm_log(TVM_INFO, TAG, __VA_ARGS__)
#define LOGW(...) tvm_log(TVM_WARN, TAG, __VA_ARGS__)
#define LOGE(...) tvm_log(TVM_ERROR, TAG, __VA_ARGS__)

#define MAX_PARAM 512
/* Longest a frame may wait for a free decoder input slot. Dropping a frame smears the
 * picture until the next keyframe, which iOS rarely sends, so waiting is far better. */
#define INPUT_WAIT_US 250000

/* g_codec and g_window are written under g_lock but read lock-free by the drain thread,
 * so it never waits on a pusher that is itself waiting for the drain to free a buffer. */
#define LOAD(p) __atomic_load_n(&(p), __ATOMIC_ACQUIRE)
#define STORE(p, v) __atomic_store_n(&(p), (v), __ATOMIC_RELEASE)

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static AMediaCodec *g_codec = NULL;
static ANativeWindow *g_window = NULL;          /* the app's SurfaceView, or NULL */
static AImageReader *g_hidden_reader = NULL;    /* stand-in output while there is no SurfaceView */
static ANativeWindow *g_hidden_window = NULL;   /* owned by g_hidden_reader */
static pthread_t g_drain_thread;
static int g_hint_width = 0, g_hint_height = 0;
static int g_dropped = 0;
static video_size_fn g_size_fn = NULL;

static uint8_t g_sps[MAX_PARAM];
static int g_sps_len = 0;
static uint8_t g_pps[MAX_PARAM];
static int g_pps_len = 0;

void video_decoder_set_size_callback(video_size_fn fn) {
    g_size_fn = fn;
}

static int64_t now_us(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t) ts.tv_sec * 1000000 + ts.tv_nsec / 1000;
}

/* Caller holds g_lock. The hidden surface is never rendered to, so nothing consumes it. */
static ANativeWindow *hidden_window_locked(void) {
    if (g_hidden_window) return g_hidden_window;
    /* Not every TV chip accepts every format here, so try the common ones in turn. */
    static const struct { int32_t format; uint64_t usage; const char *name; } options[] = {
        {AIMAGE_FORMAT_PRIVATE, AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE, "private"},
        {AIMAGE_FORMAT_PRIVATE, AHARDWAREBUFFER_USAGE_VIDEO_ENCODE, "private/encode"},
        {AIMAGE_FORMAT_YUV_420_888, AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN, "yuv420"},
        {AIMAGE_FORMAT_RGBA_8888, AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE, "rgba"},
    };
    for (size_t i = 0; i < sizeof(options) / sizeof(options[0]); i++) {
        AImageReader *reader = NULL;
        media_status_t st = AImageReader_newWithUsage(1280, 720, options[i].format, options[i].usage, 2, &reader);
        if (st == AMEDIA_OK && AImageReader_getWindow(reader, &g_hidden_window) == AMEDIA_OK) {
            g_hidden_reader = reader;
            LOGI("hidden surface ready (%s)", options[i].name);
            return g_hidden_window;
        }
        LOGW("hidden surface %s unavailable (%d)", options[i].name, st);
        if (reader) AImageReader_delete(reader);
        g_hidden_window = NULL;
    }
    LOGE("no hidden surface: mirroring needs the app on screen when it starts");
    return NULL;
}

/* Finds the next Annex-B start code at or after pos; returns index of the NAL header byte or -1. */
static int next_nal(const uint8_t *d, int len, int pos, int *start_code_pos) {
    for (int i = pos; i + 3 < len; i++) {
        if (d[i] == 0 && d[i + 1] == 0) {
            if (d[i + 2] == 1) {
                if (start_code_pos) *start_code_pos = i;
                return i + 3;
            }
            if (d[i + 2] == 0 && d[i + 3] == 1) {
                if (start_code_pos) *start_code_pos = i;
                return i + 4;
            }
        }
    }
    return -1;
}

/* Scans an access unit: stores SPS/PPS (with start codes), reports whether it has an IDR
 * slice and whether the SPS changed. */
static void scan_access_unit(const uint8_t *d, int len, bool *has_idr, bool *sps_changed) {
    *has_idr = false;
    *sps_changed = false;
    int sc = 0;
    int hdr = next_nal(d, len, 0, &sc);
    while (hdr >= 0 && hdr < len) {
        int next_sc = len;
        int next_hdr = next_nal(d, len, hdr, &next_sc);
        if (next_hdr < 0) next_sc = len;
        int type = d[hdr] & 0x1f;
        int nal_len = next_sc - sc; /* including start code */
        if (type == 7 && nal_len <= MAX_PARAM) {
            if (nal_len != g_sps_len || memcmp(g_sps, d + sc, nal_len) != 0) {
                *sps_changed = g_sps_len != 0;
                memcpy(g_sps, d + sc, nal_len);
                g_sps_len = nal_len;
            }
        } else if (type == 8 && nal_len <= MAX_PARAM) {
            memcpy(g_pps, d + sc, nal_len);
            g_pps_len = nal_len;
        } else if (type == 5) {
            *has_idr = true;
        }
        if (next_hdr < 0) break;
        sc = next_sc;
        hdr = next_hdr;
    }
}

static void *drain_loop(void *arg) {
    /* Each drain thread serves exactly one codec and exits once that codec is detached. */
    AMediaCodec *codec = (AMediaCodec *) arg;
    AMediaCodecBufferInfo info;
    while (true) {
        if (LOAD(g_codec) != codec) break;
        bool visible = LOAD(g_window) != NULL;

        /* The codec is only deleted after this thread is joined, so it stays valid here. */
        ssize_t idx = AMediaCodec_dequeueOutputBuffer(codec, &info, 10000);
        if (idx >= 0) {
            AMediaCodec_releaseOutputBuffer(codec, (size_t) idx, visible && info.size > 0);
        } else if (idx == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED) {
            AMediaFormat *fmt = AMediaCodec_getOutputFormat(codec);
            int32_t w = 0, h = 0, l = 0, t = 0, r = -1, b = -1;
            AMediaFormat_getInt32(fmt, AMEDIAFORMAT_KEY_WIDTH, &w);
            AMediaFormat_getInt32(fmt, AMEDIAFORMAT_KEY_HEIGHT, &h);
            /* The visible area is the crop rectangle when the decoder reports one. */
            if (AMediaFormat_getInt32(fmt, "crop-left", &l) && AMediaFormat_getInt32(fmt, "crop-right", &r) &&
                AMediaFormat_getInt32(fmt, "crop-top", &t) && AMediaFormat_getInt32(fmt, "crop-bottom", &b)) {
                w = r - l + 1;
                h = b - t + 1;
            }
            AMediaFormat_delete(fmt);
            LOGI("picture %dx%d", w, h);
            if (g_size_fn && w > 0 && h > 0) g_size_fn(w, h);
        }
    }
    return NULL;
}

/* Caller holds g_lock. */
static void release_codec_locked(void) {
    if (!g_codec) return;
    /* Detach first so no other caller can see or release this codec while we wait. */
    AMediaCodec *codec = g_codec;
    pthread_t drain = g_drain_thread;
    STORE(g_codec, NULL);
    pthread_mutex_unlock(&g_lock);
    pthread_join(drain, NULL);
    AMediaCodec_stop(codec);
    AMediaCodec_delete(codec);
    pthread_mutex_lock(&g_lock);
    LOGI("decoder released");
}

/* Caller holds g_lock. */
static bool create_codec_locked(void) {
    ANativeWindow *out = g_window ? g_window : hidden_window_locked();
    if (!out || g_sps_len == 0 || g_pps_len == 0) return false;

    AMediaCodec *codec = AMediaCodec_createDecoderByType("video/avc");
    if (!codec) {
        LOGE("this TV has no H.264 decoder");
        return false;
    }
    int w = g_hint_width > 0 ? g_hint_width : 1920;
    int h = g_hint_height > 0 ? g_hint_height : 1080;
    AMediaFormat *fmt = AMediaFormat_new();
    AMediaFormat_setString(fmt, AMEDIAFORMAT_KEY_MIME, "video/avc");
    AMediaFormat_setInt32(fmt, AMEDIAFORMAT_KEY_WIDTH, w);
    AMediaFormat_setInt32(fmt, AMEDIAFORMAT_KEY_HEIGHT, h);
    AMediaFormat_setInt32(fmt, AMEDIAFORMAT_KEY_MAX_INPUT_SIZE, 2 * 1024 * 1024);
    AMediaFormat_setBuffer(fmt, "csd-0", g_sps, g_sps_len);
    AMediaFormat_setBuffer(fmt, "csd-1", g_pps, g_pps_len);
    AMediaFormat_setInt32(fmt, "low-latency", 1);   /* Android 11+, ignored before */
    AMediaFormat_setInt32(fmt, "priority", 0);      /* realtime */

    media_status_t st = AMediaCodec_configure(codec, fmt, out, NULL, 0);
    AMediaFormat_delete(fmt);
    if (st != AMEDIA_OK) {
        LOGE("decoder configure failed (%d) for %dx%d", st, w, h);
        AMediaCodec_delete(codec);
        return false;
    }
    st = AMediaCodec_start(codec);
    if (st != AMEDIA_OK) {
        LOGE("decoder start failed (%d)", st);
        AMediaCodec_delete(codec);
        return false;
    }
    STORE(g_codec, codec);
    g_dropped = 0;
    pthread_create(&g_drain_thread, NULL, drain_loop, codec);
    LOGI("decoder started %dx%d (%s)", w, h, g_window ? "on screen" : "hidden");
    return true;
}

void video_decoder_init(void) {
    pthread_mutex_lock(&g_lock);
    g_sps_len = 0;
    g_pps_len = 0;
    hidden_window_locked();
    pthread_mutex_unlock(&g_lock);
}

void video_decoder_set_size_hint(int width, int height) {
    pthread_mutex_lock(&g_lock);
    g_hint_width = width;
    g_hint_height = height;
    pthread_mutex_unlock(&g_lock);
}

void video_decoder_set_window(ANativeWindow *window) {
    pthread_mutex_lock(&g_lock);
    if (window == g_window) {
        pthread_mutex_unlock(&g_lock);
        return;
    }
    if (window) ANativeWindow_acquire(window);
    ANativeWindow *old = g_window;
    STORE(g_window, window);

    if (g_codec) {
        ANativeWindow *target = window ? window : hidden_window_locked();
        if (target && AMediaCodec_setOutputSurface(g_codec, target) == AMEDIA_OK) {
            LOGI("picture moved %s", window ? "on screen" : "to hidden surface");
        } else {
            /* Without a working surface switch the stream must restart at the next keyframe. */
            LOGW("surface switch failed; waiting for next keyframe");
            release_codec_locked();
        }
    }
    if (old) ANativeWindow_release(old);
    pthread_mutex_unlock(&g_lock);
}

void video_decoder_push(const uint8_t *data, int len) {
    if (!data || len <= 0) return;
    pthread_mutex_lock(&g_lock);

    bool has_idr = false, sps_changed = false;
    scan_access_unit(data, len, &has_idr, &sps_changed);

    if (sps_changed && g_codec) {
        /* Rotation or resolution change: start a fresh decoder for the new stream. */
        LOGI("stream shape changed; restarting decoder");
        release_codec_locked();
    }
    if (!g_codec) {
        if (!has_idr || !create_codec_locked()) {
            pthread_mutex_unlock(&g_lock);
            return;
        }
    }

    ssize_t idx = -1;
    for (int64_t waited = 0; idx < 0 && waited < INPUT_WAIT_US; waited += 10000) {
        idx = AMediaCodec_dequeueInputBuffer(g_codec, 10000);
        if (idx < 0 && idx != AMEDIACODEC_INFO_TRY_AGAIN_LATER) break;
    }
    if (idx < 0) {
        if ((g_dropped++ % 30) == 0) LOGW("decoder stalled, dropped %d frames (%zd)", g_dropped, idx);
        pthread_mutex_unlock(&g_lock);
        return;
    }
    size_t cap = 0;
    uint8_t *buf = AMediaCodec_getInputBuffer(g_codec, (size_t) idx, &cap);
    if (!buf || (size_t) len > cap) {
        LOGW("frame too large (%d > %zu)", len, cap);
        AMediaCodec_queueInputBuffer(g_codec, (size_t) idx, 0, 0, 0, 0);
        pthread_mutex_unlock(&g_lock);
        return;
    }
    memcpy(buf, data, (size_t) len);
    AMediaCodec_queueInputBuffer(g_codec, (size_t) idx, 0, (size_t) len, (uint64_t) now_us(), 0);
    pthread_mutex_unlock(&g_lock);
}

void video_decoder_stop(void) {
    pthread_mutex_lock(&g_lock);
    release_codec_locked();
    g_sps_len = 0;
    g_pps_len = 0;
    g_hint_width = 0;
    g_hint_height = 0;
    pthread_mutex_unlock(&g_lock);
}
