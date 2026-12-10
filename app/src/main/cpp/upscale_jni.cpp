// A small CPU runner for Real-ESRGAN's compact network (SRVGGNetCompact, "realesr-animevideov3"):
// 3x3 convolutions with PReLU, a pixel shuffle to 4x, plus the input enlarged by nearest neighbour.
// Weights come from assets/upscale/realesr-animevideov3.bin (see the header layout in load()).
// The image is done in horizontal strips with enough overlap that every output row is exact,
// so memory stays small; each layer's rows are split over a few threads.

#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <thread>
#include <vector>

namespace {

typedef float v4 __attribute__((vector_size(16)));

struct Layer {
    int in = 0, out = 0;
    bool prelu = false;
    std::vector<float> w;     // [ky][kx][in][outPadded]
    std::vector<float> bias;  // [outPadded]
    std::vector<float> slope; // [outPadded]
    int outPad = 0;           // out rounded up to 16
};

struct Net {
    std::vector<Layer> layers;
};

float half(uint16_t h) {
    uint32_t s = (h & 0x8000u) << 16, e = (h >> 10) & 0x1f, m = h & 0x3ff, f;
    if (e == 0) {
        if (m == 0) f = s;
        else { // subnormal
            e = 127 - 15 + 1;
            while (!(m & 0x400)) { m <<= 1; e--; }
            m &= 0x3ff;
            f = s | (e << 23) | (m << 13);
        }
    } else if (e == 31) f = s | 0x7f800000u | (m << 13);
    else f = s | ((e - 15 + 127) << 23) | (m << 13);
    float out;
    memcpy(&out, &f, 4);
    return out;
}

Net* load(const uint8_t* p, size_t n) {
    // "XSR1", u32 layers; per layer u32 in, out, prelu, then fp16 weights [ky][kx][in][out], bias, slopes.
    if (n < 8 || memcmp(p, "XSR1", 4) != 0) return nullptr;
    size_t at = 4;
    auto u32 = [&](uint32_t& v) { if (at + 4 > n) return false; memcpy(&v, p + at, 4); at += 4; return true; };
    auto f16 = [&](float& v) { if (at + 2 > n) return false; uint16_t h; memcpy(&h, p + at, 2); at += 2; v = half(h); return true; };
    uint32_t count;
    if (!u32(count) || count == 0 || count > 64) return nullptr;
    auto* net = new Net();
    for (uint32_t i = 0; i < count; i++) {
        uint32_t in, out, pr;
        if (!u32(in) || !u32(out) || !u32(pr) || in > 256 || out > 256) { delete net; return nullptr; }
        Layer L;
        L.in = (int) in; L.out = (int) out; L.prelu = pr != 0;
        L.outPad = (L.out + 15) / 16 * 16;
        L.w.assign((size_t) 9 * L.in * L.outPad, 0.f);
        L.bias.assign(L.outPad, 0.f);
        L.slope.assign(L.outPad, 1.f);
        for (int k = 0; k < 9; k++)
            for (int c = 0; c < L.in; c++)
                for (int o = 0; o < L.out; o++)
                    if (!f16(L.w[((size_t) k * L.in + c) * L.outPad + o])) { delete net; return nullptr; }
        for (int o = 0; o < L.out; o++) if (!f16(L.bias[o])) { delete net; return nullptr; }
        if (L.prelu) for (int o = 0; o < L.out; o++) if (!f16(L.slope[o])) { delete net; return nullptr; }
        net->layers.push_back(std::move(L));
    }
    return net;
}

// One 3x3 convolution (zero padded) of src (h x w x L.in, row-major, channels last) into dst
// (h x w x L.outPad), rows [y0, y1). 4 pixels at a time share each weight load.
void convRows(const Layer& L, const float* src, float* dst, int w, int h, int y0, int y1) {
    const int in = L.in, op = L.outPad, blocks = op / 16;
    for (int y = y0; y < y1; y++) {
        for (int x0 = 0; x0 < w; x0 += 4) {
            const int px = std::min(4, w - x0);
            for (int b = 0; b < blocks; b++) {
                v4 acc[4][4];
                for (int q = 0; q < 4; q++) {
                    v4 bv;
                    memcpy(&bv, &L.bias[b * 16 + q * 4], 16);
                    for (int p = 0; p < 4; p++) acc[p][q] = bv;
                }
                for (int ky = 0; ky < 3; ky++) {
                    const int sy = y + ky - 1;
                    if (sy < 0 || sy >= h) continue;
                    for (int kx = 0; kx < 3; kx++) {
                        const float* wrow = &L.w[((size_t) (ky * 3 + kx) * in) * op + b * 16];
                        const float* s[4];
                        bool ok[4];
                        for (int p = 0; p < 4; p++) {
                            const int sx = x0 + p + kx - 1;
                            ok[p] = p < px && sx >= 0 && sx < w;
                            s[p] = ok[p] ? src + ((size_t) sy * w + sx) * in : nullptr;
                        }
                        if (ok[0] && ok[1] && ok[2] && ok[3]) {
                            // The usual case, away from the edges: no checks in the inner loop.
                            const float *s0 = s[0], *s1 = s[1], *s2 = s[2], *s3 = s[3];
                            for (int c = 0; c < in; c++) {
                                const float* wc = wrow + (size_t) c * op;
                                v4 w0, w1, w2, w3;
                                memcpy(&w0, wc, 16); memcpy(&w1, wc + 4, 16); memcpy(&w2, wc + 8, 16); memcpy(&w3, wc + 12, 16);
                                const float a0 = s0[c], a1 = s1[c], a2 = s2[c], a3 = s3[c];
                                acc[0][0] += w0 * a0; acc[0][1] += w1 * a0; acc[0][2] += w2 * a0; acc[0][3] += w3 * a0;
                                acc[1][0] += w0 * a1; acc[1][1] += w1 * a1; acc[1][2] += w2 * a1; acc[1][3] += w3 * a1;
                                acc[2][0] += w0 * a2; acc[2][1] += w1 * a2; acc[2][2] += w2 * a2; acc[2][3] += w3 * a2;
                                acc[3][0] += w0 * a3; acc[3][1] += w1 * a3; acc[3][2] += w2 * a3; acc[3][3] += w3 * a3;
                            }
                            continue;
                        }
                        for (int c = 0; c < in; c++) {
                            const float* wc = wrow + (size_t) c * op;
                            v4 w0, w1, w2, w3;
                            memcpy(&w0, wc, 16); memcpy(&w1, wc + 4, 16); memcpy(&w2, wc + 8, 16); memcpy(&w3, wc + 12, 16);
                            for (int p = 0; p < 4; p++) {
                                if (!ok[p]) continue;
                                const float v = s[p][c];
                                acc[p][0] += w0 * v; acc[p][1] += w1 * v; acc[p][2] += w2 * v; acc[p][3] += w3 * v;
                            }
                        }
                    }
                }
                for (int p = 0; p < px; p++) {
                    float* d = dst + ((size_t) y * w + x0 + p) * op + b * 16;
                    for (int q = 0; q < 4; q++) {
                        v4 v = acc[p][q];
                        if (L.prelu) {
                            v4 sl;
                            memcpy(&sl, &L.slope[b * 16 + q * 4], 16);
                            for (int i = 0; i < 4; i++) if (v[i] < 0) v[i] *= sl[i];
                        }
                        memcpy(d + q * 4, &v, 16);
                    }
                }
            }
        }
    }
}

// Runs the network on rgb (h x w x 3, 0..1) and writes 4x rgb into out at rows [keep0, keep1) of the input.
bool runStrip(const Net& net, const std::vector<float>& rgb, int w, int h, int keep0, int keep1,
              std::vector<float>& out, int threads, const std::atomic<bool>& cancel) {
    size_t maxC = 3;
    for (auto& L : net.layers) maxC = std::max(maxC, (size_t) L.outPad);
    std::vector<float> a((size_t) w * h * maxC), b((size_t) w * h * maxC);
    // Input with its channel count as the first layer expects (3).
    memcpy(a.data(), rgb.data(), (size_t) w * h * 3 * sizeof(float));
    for (size_t li = 0; li < net.layers.size(); li++) {
        if (cancel.load()) return false;
        const Layer& L = net.layers[li];
        // The input of a layer is packed with the previous layer's padded channel count.
        if (li > 0 && net.layers[li - 1].outPad != L.in) {
            const int pp = net.layers[li - 1].outPad;
            for (size_t i = 0; i < (size_t) w * h; i++) memmove(&a[i * L.in], &a[i * pp], L.in * sizeof(float));
        }
        std::vector<std::thread> pool;
        const int n = std::max(1, std::min(threads, h));
        for (int t = 0; t < n; t++) {
            const int r0 = h * t / n, r1 = h * (t + 1) / n;
            pool.emplace_back([&, r0, r1] { convRows(L, a.data(), b.data(), w, h, r0, r1); });
        }
        for (auto& th : pool) th.join();
        std::swap(a, b);
    }
    // Pixel shuffle: channel c*16 + dy*4 + dx is colour c at (4y+dy, 4x+dx); then add the input enlarged.
    const int op = net.layers.back().outPad, W = w * 4;
    for (int y = keep0; y < keep1; y++)
        for (int x = 0; x < w; x++) {
            const float* s = &a[((size_t) y * w + x) * op];
            const float* base = &rgb[((size_t) y * w + x) * 3];
            for (int dy = 0; dy < 4; dy++)
                for (int dx = 0; dx < 4; dx++) {
                    float* d = &out[((size_t) ((y - keep0) * 4 + dy) * W + x * 4 + dx) * 3];
                    for (int c = 0; c < 3; c++) d[c] = s[c * 16 + dy * 4 + dx] + base[c];
                }
        }
    return true;
}

constexpr int HALO = 20; // 18 layers of 3x3 need 18 rows of context; a little more to be safe
constexpr int STRIP = 96; // a whole ICON0 in one go
std::atomic<bool> gCancel{false};

// Enlarges w x h ARGB pixels (alpha ignored) into out, (4w) x (4h) with alpha 255; false if cancelled.
bool upscaleArgb(const Net& net, const uint32_t* px, int w, int h, int threads, uint32_t* result) {
    const int W = w * 4;
    for (int y0 = 0; y0 < h; y0 += STRIP) {
        const int y1 = std::min(h, y0 + STRIP);
        const int s0 = std::max(0, y0 - HALO), s1 = std::min(h, y1 + HALO), sh = s1 - s0;
        std::vector<float> rgb((size_t) w * sh * 3);
        for (int y = 0; y < sh; y++)
            for (int x = 0; x < w; x++) {
                const uint32_t c = px[(size_t) (s0 + y) * w + x];
                float* d = &rgb[((size_t) y * w + x) * 3];
                d[0] = ((c >> 16) & 0xff) / 255.f; d[1] = ((c >> 8) & 0xff) / 255.f; d[2] = (c & 0xff) / 255.f;
            }
        std::vector<float> out((size_t) W * (y1 - y0) * 4 * 3);
        if (!runStrip(net, rgb, w, sh, y0 - s0, y1 - s0, out, threads, gCancel)) return false;
        for (int y = 0; y < (y1 - y0) * 4; y++)
            for (int x = 0; x < W; x++) {
                const float* s = &out[((size_t) y * W + x) * 3];
                auto ch = [](float v) { return (uint32_t) std::lround(std::min(1.f, std::max(0.f, v)) * 255.f); };
                result[(size_t) (y0 * 4 + y) * W + x] = 0xff000000u | (ch(s[0]) << 16) | (ch(s[1]) << 8) | ch(s[2]);
            }
    }
    return true;
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_rudra_xmb_media_Upscaler_nativeLoad(JNIEnv* env, jclass, jbyteArray data) {
    jsize n = env->GetArrayLength(data);
    std::vector<uint8_t> buf(n);
    env->GetByteArrayRegion(data, 0, n, reinterpret_cast<jbyte*>(buf.data()));
    return reinterpret_cast<jlong>(load(buf.data(), buf.size()));
}

JNIEXPORT void JNICALL
Java_com_rudra_xmb_media_Upscaler_nativeFree(JNIEnv*, jclass, jlong handle) {
    delete reinterpret_cast<Net*>(handle);
}

JNIEXPORT void JNICALL
Java_com_rudra_xmb_media_Upscaler_nativeCancel(JNIEnv*, jclass, jboolean on) {
    gCancel.store(on);
}

// pixels: w*h ARGB (alpha ignored). Returns (4w)*(4h) ARGB with alpha 255, or null if cancelled.
JNIEXPORT jintArray JNICALL
Java_com_rudra_xmb_media_Upscaler_nativeRun(JNIEnv* env, jclass, jlong handle, jintArray pixels, jint w, jint h, jint threads) {
    auto* net = reinterpret_cast<Net*>(handle);
    if (!net || w <= 0 || h <= 0 || (size_t) w * h > 2048u * 2048u) return nullptr;
    std::vector<jint> px((size_t) w * h);
    env->GetIntArrayRegion(pixels, 0, w * h, px.data());
    const int W = w * 4;
    std::vector<jint> result((size_t) W * h * 4);
    if (!upscaleArgb(*net, reinterpret_cast<const uint32_t*>(px.data()), w, h, threads, reinterpret_cast<uint32_t*>(result.data()))) return nullptr;
    jintArray arr = env->NewIntArray(W * h * 4);
    if (arr) env->SetIntArrayRegion(arr, 0, W * h * 4, result.data());
    return arr;
}

} // extern "C"
