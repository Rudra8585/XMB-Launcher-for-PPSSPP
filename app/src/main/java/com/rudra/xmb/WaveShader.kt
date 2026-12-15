package com.rudra.xmb

/**
 * The XMB waves' shaders, shared by the phone (WaveView, OpenGL ES) and the PC version (OpenGL), so
 * both draw exactly the same waves.
 */
object WaveShader {
    /** Columns the wave shapes are worked out at; blending across one is far below a pixel's error. */
    const val COLUMNS = 256

    const val VERTEX = """
        attribute vec2 aPos;
        uniform vec2 uRes;
        uniform float uTime;
        uniform float uBoot;
        uniform float uStyle; // 0: Waves Modern, 1: Waves Classic
        varying vec2 vUv;
        varying vec4 vRest;  // each ribbon's resting height at this column
        varying vec4 vShim;  // and the shimmer along its rim

        float settle() {
            float x = clamp((uBoot - 2.6) / 3.0, 0.0, 1.0);
            return 1.0 - (1.0 - x) * (1.0 - x);
        }

        // s = 0: the big, fast swell the lines bend into; s = 1: the resting waves.
        float curve(float x, float t, float base, float amp, float freq, float phase, float s) {
            float u = 1.0 - s;
            amp *= 1.0 + 2.4 * u;
            t -= 7.0 * u * u; // runs ahead while unsettled, so the waves race, then slow down
            phase += 1.8 * u;
            return base
                + amp * sin(x * freq + t * 0.28 + phase)
                + amp * 0.55 * sin(x * freq * 1.9 - t * 0.19 + phase * 1.7)
                + amp * 0.35 * sin(x * freq * 0.5 + t * 0.11 + phase * 0.3);
        }

        float ribbon(float x, float fi, float s) {
            return curve(x, uTime + fi * 7.0, 0.60 + fi * 0.035, 0.035 + fi * 0.008, 1.05 + fi * 0.21, fi * 2.1, s);
        }

        // Waves Classic: one edge of the PSP's own waves (system software 6.61), traced from its screen:
        // a long slow swell plus a shorter ripple, drifting at about a hundredth of the screen a second.
        // Unsettled (k > 0, at power-on) they swell and race the same way the modern ribbons do.
        // The same numbers are in the PC's processor fallback (Waves.kt, CLASSIC).
        float rim(float u, float t, float k, float c, float a, float lam, float w, float ph, float b, float lam2, float w2, float ph2) {
            return c + (1.0 + 2.4 * k) * (a * sin(6.2832 * u / lam + w * t + ph) + b * sin(6.2832 * u / lam2 + w2 * t + ph2));
        }

        float shimmer(float x, float fi) {
            return 0.55 + 0.45 * sin(x * 1.3 - uTime * 0.21 + fi * 1.9);
        }

        void main() {
            vUv = vec2(aPos.x * 0.5 + 0.5, 0.5 - aPos.y * 0.5); // y = 0 at the top
            float x = vUv.x * uRes.x / uRes.y;
            float s = settle();
            if (uStyle > 0.5) {
                // Two crossing edges up top, one long one sweeping down and two flat ones near the bottom.
                float u = vUv.x;
                float k = 1.0 - s;
                float t = uTime - 7.0 * k * k;
                vRest = vec4(
                    rim(u, t, k, 0.260, 0.085, 2.2,  0.10, -1.20, 0.015, 0.8, -0.17, 0.5),  // x, z: from the upper line
                    rim(u, t, k, 0.790, 0.080, 3.0,  0.07, -1.20, 0.012, 0.9, -0.15, 1.0),  // y, w: from the lower one
                    rim(u, t, k, 0.300, 0.075, 1.5, -0.09, -3.88, 0.012, 0.7,  0.21, 2.0),
                    rim(u, t, k, 0.885, 0.018, 1.2, -0.12,  0.40, 0.006, 0.5,  0.20, 0.0));
                vShim = vec4(rim(u, t, k, 0.905, 0.020, 1.6, 0.10, 2.50, 0.006, 0.6, -0.22, 1.3), 0.0, 0.0, 0.0);
            } else {
                vRest = vec4(ribbon(x, 0.0, s), ribbon(x, 1.0, s), ribbon(x, 2.0, s), ribbon(x, 3.0, s));
                vShim = vec4(shimmer(x, 0.0), shimmer(x, 1.0), shimmer(x, 2.0), shimmer(x, 3.0));
            }
            gl_Position = vec4(aPos, 0.0, 1.0);
        }
    """

    // Resting state: a diagonal gradient (dark top-left to bright bottom-right) with translucent ribbons
    // in the lower part, each with a bright rim, a soft glow and a fading sheet below it.
    //
    // uBoot (seconds since power-on, large when done) drives the opening, timed against a real PSP:
    //   0.18  a single hairline fades in across the middle (to 0.6) and splits into two that part (to 0.42);
    //         they are metal: two different weights, each catching a light that slides along it
    //   2.0   the lines take on the theme colour while a glow in that colour rises from the bottom
    //   2.45  the lines bend down into the ribbons as the black lifts (to 3.35)
    //   2.6   they are large and fast at first, slowing and shrinking to rest by about 5.6
    const val FRAGMENT = """
        precision highp float;
        varying vec2 vUv;
        varying vec4 vRest;
        varying vec4 vShim;
        uniform vec2 uRes;
        uniform float uTime;
        uniform vec3 uC0;
        uniform vec3 uC1;
        uniform vec3 uC2;
        uniform float uBright;
        uniform float uBoot;
        uniform float uStyle;

        // Waves Classic's backdrop, as on the PSP: light and clear, the theme colour at full strength in the
        // top left, paling towards the bottom right (more across than down).
        vec3 classicBack(vec2 uv) {
            vec3 base = uC1 / 0.85;
            float mx = max(max(base.r, base.g), base.b);
            vec3 tl = base * min(1.12, 0.985 / max(mx, 0.001));
            float grey = (tl.r + tl.g + tl.b) / 3.0;
            tl = clamp(grey + (tl - grey) * 1.3, 0.0, 1.0);
            vec3 mid = mix(tl, vec3(1.0), 0.16);
            vec3 br = mix(tl, vec3(1.0), 0.32);
            float g = clamp(uv.x * 0.72 + uv.y * 0.26, 0.0, 1.0);
            return g < 0.5 ? mix(tl, mid, g * 2.0) : mix(mid, br, (g - 0.5) * 2.0);
        }

        // One Waves Classic edge: how much white it lays over a point d below it. A fine bright rim that
        // brightens to the right, a soft glow and a translucent sheet hanging below.
        float classicEdge(float d, float px, float u, float strength, float sheet) {
            float core = max(px * 1.6, 0.003);
            float a = exp(-abs(d) / core) * 0.5 * (0.6 + 0.4 * u);
            a += exp(-abs(d) / 0.018) * 0.14;
            if (d > 0.0) a += exp(-d / sheet) * 0.16;
            return a * strength;
        }

        // One hairline: its own weight, strength and metal light.
        vec3 hairline(float d, float px, float width, float strength, float m, vec3 lineColor) {
            float core = exp(-abs(d) / (px * width));
            float halo = exp(-abs(d) / (px * 7.0)) * 0.25;
            return lineColor * (core + halo) * m * strength;
        }

        // One resting ribbon: rim, glow and the fading sheet below it.
        vec3 ribbon(float d, float px, float fi, float shimmer, float veil) {
            float sheet = step(0.0, d) * exp(-d * (9.0 - fi)) * 0.07;
            float rim = exp(-abs(d) / (px * (1.3 + fi * 0.4))) * 0.35 * shimmer;
            float glow = exp(-abs(d) / (px * 18.0)) * 0.07;
            return vec3(sheet * (1.0 - veil) + rim + glow);
        }

        // Brightness along a metal hairline: dim at the screen edges, with a light gliding along it.
        float metal(float u, float t, float dir, float speed, float offset, float grain) {
            float edges = smoothstep(0.0, 0.14, u) * smoothstep(1.0, 0.86, u);
            float pos = fract(offset + dir * t * speed);
            float a = (u - pos) / (0.06 + 0.02 * grain);
            float b = (u - pos + dir) / (0.06 + 0.02 * grain); // the same light wrapping around the end
            float spot = exp(-a * a) + exp(-b * b);
            float sheen = 0.5 + 0.18 * sin(u * (7.0 + 4.0 * grain) + dir * t * (1.7 + 1.3 * grain) + grain * 2.0);
            return edges * (sheen + 1.25 * spot);
        }

        void main() {
            vec2 uv = vUv;
            float aspect = uRes.x / uRes.y;
            float px = 1.0 / uRes.y;
            float bt = uBoot;

            vec3 col;
            if (uStyle > 0.5) col = classicBack(uv);
            else {
                float g = clamp(uv.x * 0.42 + uv.y * 0.78 - 0.05, 0.0, 1.0);
                col = g < 0.5 ? mix(uC0, uC1, g * 2.0) : mix(uC1, uC2, (g - 0.5) * 2.0);
                // Soft light falloff from the upper right, as on the PSP.
                col += vec3(0.05) * smoothstep(0.9, 0.0, distance(uv, vec2(0.85, 0.15)));
            }

            // Black veil with the theme-coloured glow rising from the bottom, lifting as the waves arrive.
            vec3 glowColor = mix(uC0, uC1, 0.5);
            float veil = 1.0 - smoothstep(2.75, 3.35, bt);
            float rise = smoothstep(1.9, 2.8, bt);
            vec3 dark = glowColor * rise * 0.85 * smoothstep(0.35, 1.0, uv.y);
            col = mix(col, dark, veil);

            float morph = smoothstep(2.45, 3.35, bt);
            float split = smoothstep(0.23, 0.42, bt);
            float appear = smoothstep(0.18, 0.6, bt); // out of the black, not a flash
            vec3 lineColor = mix(vec3(0.91, 0.93, 0.96), min(mix(uC1, uC2, 0.5) * 1.25, vec3(1.0)), smoothstep(2.0, 2.6, bt));

            // Ribbons 0 and 2 come from the upper line, 1 and 3 from the lower one.
            float upperY = 0.4915 - 0.0155 * split;
            float lowerY = 0.4915 + 0.0155 * split;
            float d0 = uv.y - mix(upperY, vRest.x, morph);
            float d1 = uv.y - mix(lowerY, vRest.y, morph);
            float d2 = uv.y - mix(upperY, vRest.z, morph);
            float d3 = uv.y - mix(lowerY, vRest.w, morph);

            // The two hairlines, fading out as they turn into ribbons: a finer upper one, a heavier lower one.
            float lineVis = appear * (1.0 - morph);
            if (lineVis > 0.0) {
                col += hairline(d0, px, 0.9, 0.75, metal(uv.x, bt, 1.0, 0.38, 0.05, 0.0), lineColor) * lineVis;
                col += hairline(d1, px, 1.5, 1.0, metal(uv.x, bt, 1.0, 0.29, 0.62, 1.0), lineColor) * lineVis;
            }

            // The resting ribbons, growing out of the lines.
            if (uStyle > 0.5) {
                // Waves Classic: the upper line becomes the two top edges, the lower one the three below.
                if (morph > 0.0) {
                    float d4 = uv.y - mix(lowerY, vShim.x, morph);
                    float a = classicEdge(d0, px, uv.x, 0.9, 0.12)
                        + classicEdge(d2, px, uv.x, 0.8, 0.12)
                        + classicEdge(d1, px, uv.x, 1.0, 0.10)
                        + classicEdge(d3, px, uv.x, 0.6, 0.05)
                        + classicEdge(d4, px, uv.x, 0.6, 0.05);
                    col = mix(col, vec3(1.0), clamp(a * morph, 0.0, 0.85));
                }
            } else if (morph > 0.0) {
                col += ribbon(d0, px, 0.0, vShim.x, veil) * morph;
                col += ribbon(d1, px, 1.0, vShim.y, veil) * morph;
                col += ribbon(d2, px, 2.0, vShim.z, veil) * morph * morph;
                col += ribbon(d3, px, 3.0, vShim.w, veil) * morph * morph;
            }
            gl_FragColor = vec4(min(col * mix(uBright, 1.0, veil), vec3(1.0)), 1.0);
        }
    """
}
