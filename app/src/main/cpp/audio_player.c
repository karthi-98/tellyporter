/*
 * AirPlay audio -> MediaCodec AAC decoder -> AAudio output.
 *
 * Mirroring sends AAC-ELD (44.1 kHz stereo, 480 samples per frame). AAC-LC is also
 * handled. ALAC (audio-only AirPlay from the Music app) is not decoded yet.
 */

#include "audio_player.h"

#include <pthread.h>
#include <string.h>
#include <stdbool.h>
#include <math.h>
#include "log_bridge.h"
#include <media/NdkMediaCodec.h>
#include <media/NdkMediaFormat.h>
#include <aaudio/AAudio.h>

#define TAG "Audio"
#define LOGI(...) tvm_log(TVM_INFO, TAG, __VA_ARGS__)
#define LOGW(...) tvm_log(TVM_WARN, TAG, __VA_ARGS__)
#define LOGE(...) tvm_log(TVM_ERROR, TAG, __VA_ARGS__)

#define SAMPLE_RATE 44100
#define CHANNELS 2

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static AMediaCodec *g_codec = NULL;
static AAudioStream *g_stream = NULL;
static pthread_t g_drain_thread;
static int g_ct = 0;
static float g_gain = 1.0f;

static void *drain_loop(void *arg) {
    AMediaCodec *codec = (AMediaCodec *) arg;
    AMediaCodecBufferInfo info;
    while (true) {
        pthread_mutex_lock(&g_lock);
        bool mine = g_codec == codec;
        AAudioStream *stream = g_stream;
        float gain = g_gain;
        pthread_mutex_unlock(&g_lock);
        if (!mine) break;

        ssize_t idx = AMediaCodec_dequeueOutputBuffer(codec, &info, 10000);
        if (idx < 0) continue;
        size_t cap = 0;
        uint8_t *buf = AMediaCodec_getOutputBuffer(codec, (size_t) idx, &cap);
        if (buf && info.size > 0 && stream) {
            int16_t *pcm = (int16_t *) (buf + info.offset);
            int samples = info.size / (int) sizeof(int16_t);
            if (gain < 0.999f) {
                for (int i = 0; i < samples; i++) pcm[i] = (int16_t) lrintf((float) pcm[i] * gain);
            }
            /* Short timeout: if the device falls behind, drop rather than build up latency. */
            AAudioStream_write(stream, pcm, samples / CHANNELS, 20 * 1000000LL);
        }
        AMediaCodec_releaseOutputBuffer(codec, (size_t) idx, false);
    }
    return NULL;
}

static AAudioStream *open_stream(void) {
    AAudioStreamBuilder *b = NULL;
    if (AAudio_createStreamBuilder(&b) != AAUDIO_OK) return NULL;
    AAudioStreamBuilder_setSampleRate(b, SAMPLE_RATE);
    AAudioStreamBuilder_setChannelCount(b, CHANNELS);
    AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setPerformanceMode(b, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setDirection(b, AAUDIO_DIRECTION_OUTPUT);
    AAudioStream *s = NULL;
    aaudio_result_t r = AAudioStreamBuilder_openStream(b, &s);
    AAudioStreamBuilder_delete(b);
    if (r != AAUDIO_OK) {
        LOGE("AAudio open failed: %s", AAudio_convertResultToText(r));
        return NULL;
    }
    AAudioStream_requestStart(s);
    return s;
}

/* Caller holds g_lock. Detaches everything, then joins and frees outside the lock. */
static void release_locked(void) {
    AMediaCodec *codec = g_codec;
    AAudioStream *stream = g_stream;
    pthread_t drain = g_drain_thread;
    g_codec = NULL;
    g_stream = NULL;
    g_ct = 0;
    if (!codec && !stream) return;
    pthread_mutex_unlock(&g_lock);
    if (codec) {
        pthread_join(drain, NULL);
        AMediaCodec_stop(codec);
        AMediaCodec_delete(codec);
    }
    if (stream) {
        AAudioStream_requestStop(stream);
        AAudioStream_close(stream);
    }
    pthread_mutex_lock(&g_lock);
    LOGI("audio stopped");
}

void audio_player_start(int ct) {
    pthread_mutex_lock(&g_lock);
    if (g_codec && g_ct == ct) {
        pthread_mutex_unlock(&g_lock);
        return;
    }
    release_locked();

    /* AudioSpecificConfig for 44.1 kHz stereo (same codec_data UxPlay hands GStreamer). */
    static const uint8_t asc_eld[] = {0xF8, 0xE8, 0x50, 0x00};
    static const uint8_t asc_lc[] = {0x12, 0x10};
    const uint8_t *asc;
    size_t asc_len;
    if (ct == 8) {
        asc = asc_eld; asc_len = sizeof(asc_eld);
    } else if (ct == 4) {
        asc = asc_lc; asc_len = sizeof(asc_lc);
    } else {
        LOGW("audio type ct=%d not supported yet (ALAC); playing video only", ct);
        pthread_mutex_unlock(&g_lock);
        return;
    }

    AMediaCodec *codec = AMediaCodec_createDecoderByType("audio/mp4a-latm");
    if (!codec) {
        LOGE("no AAC decoder");
        pthread_mutex_unlock(&g_lock);
        return;
    }
    AMediaFormat *fmt = AMediaFormat_new();
    AMediaFormat_setString(fmt, AMEDIAFORMAT_KEY_MIME, "audio/mp4a-latm");
    AMediaFormat_setInt32(fmt, AMEDIAFORMAT_KEY_SAMPLE_RATE, SAMPLE_RATE);
    AMediaFormat_setInt32(fmt, AMEDIAFORMAT_KEY_CHANNEL_COUNT, CHANNELS);
    AMediaFormat_setInt32(fmt, AMEDIAFORMAT_KEY_IS_ADTS, 0);
    AMediaFormat_setBuffer(fmt, "csd-0", asc, asc_len);
    media_status_t st = AMediaCodec_configure(codec, fmt, NULL, NULL, 0);
    AMediaFormat_delete(fmt);
    if (st != AMEDIA_OK || AMediaCodec_start(codec) != AMEDIA_OK) {
        LOGE("AAC decoder setup failed: %d", st);
        AMediaCodec_delete(codec);
        pthread_mutex_unlock(&g_lock);
        return;
    }

    g_stream = open_stream();
    g_codec = codec;
    g_ct = ct;
    pthread_create(&g_drain_thread, NULL, drain_loop, codec);
    LOGI("audio started (ct=%d)", ct);
    pthread_mutex_unlock(&g_lock);
}

void audio_player_push(const uint8_t *data, int len) {
    if (!data || len <= 0) return;
    pthread_mutex_lock(&g_lock);
    if (!g_codec) {
        pthread_mutex_unlock(&g_lock);
        return;
    }
    ssize_t idx = AMediaCodec_dequeueInputBuffer(g_codec, 5000);
    if (idx >= 0) {
        size_t cap = 0;
        uint8_t *buf = AMediaCodec_getInputBuffer(g_codec, (size_t) idx, &cap);
        size_t n = (size_t) len <= cap ? (size_t) len : 0;
        if (buf && n) memcpy(buf, data, n);
        AMediaCodec_queueInputBuffer(g_codec, (size_t) idx, 0, n, 0, 0);
    }
    pthread_mutex_unlock(&g_lock);
}

void audio_player_set_volume_db(float db) {
    float gain;
    if (db <= -30.0f) {
        gain = 0.0f;  /* includes the -144 dB "mute" signal */
    } else if (db >= 0.0f) {
        gain = 1.0f;
    } else {
        /* AirPlay's slider maps linearly onto -30..0 dB; use the same perceptual curve. */
        float frac = (30.0f + db) / 30.0f;
        gain = frac * frac;
    }
    pthread_mutex_lock(&g_lock);
    g_gain = gain;
    pthread_mutex_unlock(&g_lock);
}

void audio_player_flush(void) {
    pthread_mutex_lock(&g_lock);
    if (g_codec) AMediaCodec_flush(g_codec);
    pthread_mutex_unlock(&g_lock);
}

void audio_player_stop(void) {
    pthread_mutex_lock(&g_lock);
    release_locked();
    pthread_mutex_unlock(&g_lock);
}
