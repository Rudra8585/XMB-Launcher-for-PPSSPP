// The phone's ATRAC3 / ATRAC3+ decoders (app/src/main/cpp/at3_standalone) as a Windows DLL with a
// plain C interface, for the PC app to play a game's SND0.AT3 (called through Java's foreign functions).
#include <cstdint>
#include <cmath>
#include "at3_decoders.h"

namespace {
struct Decoder {
	bool plus;
	int channels;
	ATRAC3Context *a3 = nullptr;
	ATRAC3PContext *a3p = nullptr;
	float left[4096];
	float right[4096];
};

inline int16_t toPcm(float f) {
	int v = (int)lrintf(f * 32767.0f);
	if (v > 32767) v = 32767;
	if (v < -32768) v = -32768;
	return (int16_t)v;
}
}  // namespace

extern "C" __declspec(dllexport) void *xmb_atrac_open(int plus, int channels, int blockAlign, const uint8_t *extra, int extraLen) {
	auto *d = new Decoder();
	d->plus = plus != 0;
	d->channels = channels;
	int align = blockAlign;
	if (d->plus) d->a3p = atrac3p_alloc(channels, &align);
	else d->a3 = atrac3_alloc(channels, &align, extra, extraLen);
	if (!d->a3 && !d->a3p) { delete d; return nullptr; }
	return d;
}

// Decodes one frame into interleaved 16-bit PCM (room for [cap] samples per channel).
// Returns the number of samples per channel, or < 0.
extern "C" __declspec(dllexport) int xmb_atrac_decode(void *handle, const uint8_t *frame, int length, int16_t *out, int cap) {
	auto *d = (Decoder *)handle;
	if (!d) return -1;
	float *planes[2] = {d->left, d->right};
	int samples = 0;
	int ret = d->plus ? atrac3p_decode_frame(d->a3p, planes, &samples, frame, length)
	                  : atrac3_decode_frame(d->a3, planes, &samples, frame, length);
	if (ret < 0) return ret;
	if (samples > cap) samples = cap;
	for (int i = 0; i < samples; i++) {
		out[i * d->channels] = toPcm(d->left[i]);
		if (d->channels == 2) out[i * 2 + 1] = toPcm(d->right[i]);
	}
	return samples;
}

extern "C" __declspec(dllexport) void xmb_atrac_close(void *handle) {
	auto *d = (Decoder *)handle;
	if (!d) return;
	if (d->a3) atrac3_free(d->a3);
	if (d->a3p) atrac3p_free(d->a3p);
	delete d;
}
