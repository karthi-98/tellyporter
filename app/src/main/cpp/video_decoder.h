#ifndef VIDEO_DECODER_H
#define VIDEO_DECODER_H

#include <stdint.h>
#include <android/native_window.h>

/* Called from the decoder thread with the visible picture size whenever it changes. */
typedef void (*video_size_fn)(int width, int height);
void video_decoder_set_size_callback(video_size_fn fn);

void video_decoder_init(void);
/* Picture size announced by the iPhone; used to configure the next decoder. */
void video_decoder_set_size_hint(int width, int height);
/* window may be NULL (surface destroyed). Takes its own reference. */
void video_decoder_set_window(ANativeWindow *window);
/* Annex-B H.264 access unit(s) from UxPlay's mirror stream (SPS/PPS prepended on keyframes). */
void video_decoder_push(const uint8_t *data, int len);
/* Drops the codec; the next keyframe recreates it. */
void video_decoder_stop(void);

#endif
