#ifndef AUDIO_PLAYER_H
#define AUDIO_PLAYER_H

#include <stdint.h>

/* ct from AirPlay: 2 = ALAC, 4 = AAC-LC, 8 = AAC-ELD (used by screen mirroring). */
void audio_player_start(int ct);
void audio_player_push(const uint8_t *data, int len);
/* AirPlay volume in dB: -30..0, or -144 for mute. */
void audio_player_set_volume_db(float db);
void audio_player_flush(void);
void audio_player_stop(void);

#endif
