/*
 * OGG Vorbis for the PC app, where Windows itself may have no decoder (its Web Media Extensions are
 * an optional install). The decoding is stb_vorbis.c (public domain / MIT, by Sean Barrett), built
 * into xmbatrac.dll beside the PSP music decoder; the app calls these through Java's FFM.
 */
#include "stb_vorbis.c"

#define EXPORT __declspec(dllexport)

/* Opens the OGG file in [data] (kept by the caller while open); null if it isn't Vorbis. */
EXPORT void *xmb_ogg_open(const unsigned char *data, int len) {
    int err = 0;
    return stb_vorbis_open_memory(data, len, &err, NULL);
}

/* The sample rate and channel count. */
EXPORT int xmb_ogg_rate(void *v) { return (int)stb_vorbis_get_info((stb_vorbis *)v).sample_rate; }
EXPORT int xmb_ogg_channels(void *v) { return stb_vorbis_get_info((stb_vorbis *)v).channels; }

/* Decodes up to [max] 16-bit samples (interleaved) into [out]: how many were written; 0 at the end. */
EXPORT int xmb_ogg_decode(void *v, short *out, int max) {
    stb_vorbis *s = (stb_vorbis *)v;
    int ch = stb_vorbis_get_info(s).channels;
    if (ch <= 0) return 0;
    return stb_vorbis_get_samples_short_interleaved(s, ch, out, max) * ch;
}

EXPORT void xmb_ogg_close(void *v) { if (v) stb_vorbis_close((stb_vorbis *)v); }
