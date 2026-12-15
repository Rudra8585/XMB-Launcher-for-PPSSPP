package com.rudra.xmb

/**
 * The XMB waves' shaders, shared by the phone (WaveView, OpenGL ES) and the PC version (OpenGL), so
 * both draw exactly the same waves.
 *
 * uStyle: 0 Waves Modern, 1 Waves Classic, 2 Original (the PSP's soft layered background).
 * uC0..uC2 are the modern gradient (dark to light); uK0..uK5 the PSP's own backdrop for the theme
 * colour, as measured from its screen: top left, top right, bottom left and bottom middle.
 */
object WaveShader {
    /** Columns the wave shapes are worked out at; blending across one is far below a pixel's error. */
    const val COLUMNS = 256

    // The power-on scene, in seconds from the first light (uBoot), timed against the PSP's own
    // (system software 6.61 in PPSSPP):
    //   0.0   a bundle of eight metal hairlines and the boot message fade in across the middle, slowly
    //         spreading apart; a grey glow rising
    //         from the bottom
    //   1.1   the lines and the glow take on the theme colour; the message fades out at 1.45
    //   1.6   a coloured haze gathers round the lines
    //   2.45  the lines burst into the waves, large and fast, as the black lifts (2.4 to 3.6)
    //   3.65  the waves have settled; the clock and then the menu come in (MainActivity)
    const val VERTEX = """
        attribute vec2 aPos;
        uniform vec2 uRes;
        uniform float uTime;
        uniform float uBoot;
        uniform float uStyle;
        varying vec2 vUv;
        varying vec4 vRest;  // each ribbon's resting height at this column
        varying vec4 vShim;  // and the shimmer along its rim

        float settle() {
            float x = clamp((uBoot - 2.45) / 1.25, 0.0, 1.0);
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
            float u = vUv.x;
            float k = 1.0 - s;
            float t = uTime - 7.0 * k * k;
            if (uStyle > 1.5) {
                // Original: two soft layers, nearly parallel, swaying slowly over half a minute or so.
                // The same numbers are in Waves.kt (ORIGINAL).
                float e1 = rim(u, t, k, 0.600, 0.130, 2.4, 0.16, 0.6, 0.050, 1.1, -0.23, 1.9);
                float e2 = e1 + 0.045 + 0.025 * sin(6.2832 * u / 1.6 + 0.12 * t + 2.4);
                vRest = vec4(e1, e2, e1, e2);
                vShim = vec4(0.0);
            } else if (uStyle > 0.5) {
                // Two crossing edges up top, one long one sweeping down and two flat ones near the bottom.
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
        uniform vec3 uK0;
        uniform vec3 uK1;
        uniform vec3 uK2;
        uniform vec3 uK3;
        uniform vec3 uK4;
        uniform vec3 uK5;
        uniform float uBright;
        uniform float uBoot;
        uniform float uStyle;

        // The PSP's backdrop for the theme colour (Classic and Original): its four measured colours,
        // blended across and down the screen.
        vec3 pspBack(vec2 uv) {
            // Measured on the PSP: every row runs from dark at the left to light at the right in an S, that
            // drifts a little to the right lower down; the rows' ends darken from the top to the middle
            // and on to the bottom.
            float y = uv.y;
            float s = smoothstep(0.15 * y, 0.15 * y + 0.82, uv.x);
            vec3 top = mix(uK0, uK1, s);
            vec3 mid = mix(uK2, uK3, s);
            vec3 bot = mix(uK4, uK5, s);
            return y < 0.56 ? mix(top, mid, clamp((y - 0.03) / 0.53, 0.0, 1.0)) : mix(mid, bot, (y - 0.56) / 0.42);
        }

        // One Waves Classic edge: how much white it lays over a point d below it. A fine bright rim that
        // brightens to the right, a soft glow and a translucent sheet hanging below.
        float classicEdge(float d, float px, float u, float strength, float sheet) {
            float core = max(px * 1.6, 0.003);
            float a = exp(-abs(d) / core) * 0.5 * (0.6 + 0.4 * u);
            // Measured: across the screen the PSP's waves add only about 5% white, so the glow and the
            // sheet are faint.
            a += exp(-abs(d) / 0.018) * 0.08;
            if (d > 0.0) a += exp(-d / sheet) * 0.05;
            return a * strength;
        }

        // One Original layer: white that starts softly at its edge and thickens further down.
        float originalLayer(float d) {
            return smoothstep(-0.006, 0.006, d) * (0.14 + 0.33 * clamp(d / 0.6, 0.0, 1.0));
        }

        // One hairline: its own weight, strength and metal light.
        vec3 hairline(float d, float px, float width, float strength, float m, vec3 lineColor) {
            float core = exp(-abs(d) / (px * width));
            float halo = exp(-abs(d) / (px * 7.0)) * 0.12;
            return lineColor * (core + halo) * m * strength;
        }

        // One resting ribbon: rim, glow and the fading sheet below it.
        vec3 ribbon(float d, float px, float fi, float shimmer, float veil) {
            float sheet = step(0.0, d) * exp(-d * (9.0 - fi)) * 0.07;
            float rim = exp(-abs(d) / (px * (1.3 + fi * 0.4))) * 0.35 * shimmer;
            float glow = exp(-abs(d) / (px * 18.0)) * 0.07;
            return vec3(sheet * (1.0 - veil) + rim + glow);
        }

        // Brightness along a metal hairline: edge to edge as on the PSP, with a long streak of light gliding
        // along it that calms to an even shine by the time the colour has come in.
        float metal(float u, float t, float dir, float speed, float offset, float grain) {
            float pos = fract(offset + dir * t * speed);
            float a = (u - pos) / (0.11 + 0.04 * grain);
            float b = (u - pos + dir) / (0.11 + 0.04 * grain); // the same light wrapping around the end
            float spot = (exp(-a * a) + exp(-b * b)) * (1.0 - smoothstep(1.2, 2.0, t));
            float sheen = 0.55 + 0.15 * sin(u * (7.0 + 4.0 * grain) + dir * t * (1.7 + 1.3 * grain) + grain * 2.0);
            return 0.75 * (sheen + 0.8 * spot);
        }

        void main() {
            vec2 uv = vUv;
            float px = 1.0 / uRes.y;
            float bt = uBoot;
            bool psp = uStyle > 0.5;

            vec3 col;
            vec3 theme;
            if (psp) {
                col = pspBack(uv);
                theme = mix(uK0, uK1, 0.5);
            } else {
                float g = clamp(uv.x * 0.42 + uv.y * 0.78 - 0.05, 0.0, 1.0);
                col = g < 0.5 ? mix(uC0, uC1, g * 2.0) : mix(uC1, uC2, (g - 0.5) * 2.0);
                // Soft light falloff from the upper right, as on the PSP.
                col += vec3(0.05) * smoothstep(0.9, 0.0, distance(uv, vec2(0.85, 0.15)));
                theme = mix(uC0, uC1, 0.5);
            }

            // Black veil with a glow rising from the bottom: grey at first, then in the theme colour.
            // The black lifts from the bottom up: clear there by 2.9 s, at the top by 3.45 s (measured).
            float veil = 1.0 - smoothstep(mix(2.75, 2.38, uv.y * uv.y), mix(3.45, 2.9, uv.y * uv.y * uv.y), bt);
            float rise = sqrt(clamp(bt / 2.3, 0.0, 1.0));
            vec3 glowColor = mix(vec3(0.6), theme, smoothstep(0.9, 1.9, bt));
            // Measured: it hugs the bottom edge, a third as bright there by 2.0 s and faint a quarter up.
            vec3 dark = glowColor * rise * 0.34 * pow(smoothstep(0.5, 1.0, uv.y), 2.25);
            col = mix(col, dark, veil);

            float morph = smoothstep(2.45, 2.9, bt);
            float appear = smoothstep(0.0, 0.15, bt); // out of the black, not a flash
            vec3 tinted = psp ? mix(theme, vec3(1.0), 0.3) : min(mix(uC1, uC2, 0.5) * 1.25, vec3(1.0));
            vec3 lineColor = mix(vec3(0.91, 0.93, 0.96), tinted, smoothstep(1.1, 1.7, bt));

            // The haze gathering round the lines just before they burst.
            float haze = smoothstep(1.6, 2.1, bt) * (1.0 - morph);
            col += tinted * exp(-abs(uv.y - 0.4975) / 0.035) * 0.3 * haze;

            // The bundle of hairlines, as measured on the PSP (heights as parts of the screen, at 2.35 s; they
            // start a fifth closer together and spread slowly). The main ones: a fine pair above the
            // middle and a heavy double line below it. Between them two faint blue-lavender ones, and
            // two faint outer ones, all fading out towards the right.
            float spread = mix(0.8, 1.0, clamp(bt / 2.35, 0.0, 1.0));
            float cy = 0.4975;
            // Ribbons 0 and 2 come from the upper main line, 1 and 3 from the lower one.
            float upperY = cy - 0.0225 * spread;
            float lowerY = cy + 0.0229 * spread;
            float d0 = uv.y - mix(upperY, vRest.x, morph);
            float d1 = uv.y - mix(lowerY, vRest.y, morph);
            float d2 = uv.y - mix(upperY, vRest.z, morph);
            float d3 = uv.y - mix(lowerY, vRest.w, morph);

            // The hairlines, fading out as they turn into ribbons.
            float lineVis = appear * (1.0 - morph);
            if (lineVis > 0.0 && abs(uv.y - cy) < 0.08) {
                float left = smoothstep(0.7, 0.05, uv.x);
                vec3 blue = mix(vec3(0.78, 0.85, 1.0), mix(tinted, vec3(0.8, 0.7, 1.0), 0.35), smoothstep(1.1, 1.7, bt));
                vec3 h = hairline(d0, px, 0.9, 0.80, metal(uv.x, bt, 1.0, 0.38, 0.05, 0.0), lineColor)
                    + hairline(uv.y - (cy - 0.0253 * spread), px, 0.8, 0.30 * left, metal(uv.x, bt, 1.0, 0.45, 0.71, 0.4), lineColor)
                    + hairline(uv.y - (cy - 0.0086 * spread), px, 0.9, 0.60, metal(uv.x, bt, 1.0, 0.33, 0.37, 0.7), lineColor)
                    + hairline(uv.y - (cy + 0.0005 * spread), px, 0.8, 0.45 * left, metal(uv.x, bt, 1.0, 0.52, 0.18, 0.2), blue)
                    + hairline(uv.y - (cy + 0.0044 * spread), px, 0.8, 0.40 * left, metal(uv.x, bt, 1.0, 0.47, 0.55, 0.9), blue)
                    + hairline(d1, px, 1.3, 1.00, metal(uv.x, bt, 1.0, 0.29, 0.62, 1.0), lineColor)
                    + hairline(uv.y - (cy + 0.0275 * spread), px, 1.1, 0.80, metal(uv.x, bt, 1.0, 0.26, 0.90, 0.6), lineColor)
                    + hairline(uv.y - (cy + 0.0294 * spread), px, 0.8, 0.40 * left, metal(uv.x, bt, 1.0, 0.36, 0.27, 0.3), lineColor);
                col += h * lineVis;
            }

            // The resting waves, growing out of the lines.
            if (uStyle > 1.5) {
                if (morph > 0.0) {
                    float a1 = originalLayer(d0);
                    float a2 = originalLayer(d1);
                    col = mix(col, vec3(1.0), (1.0 - (1.0 - a1) * (1.0 - a2)) * morph);
                }
            } else if (psp) {
                // Waves Classic: the upper line becomes the two top edges, the lower one the three below.
                if (morph > 0.0) {
                    float d4 = uv.y - mix(lowerY, vShim.x, morph);
                    float a = classicEdge(d0, px, uv.x, 0.9, 0.12)
                        + classicEdge(d2, px, uv.x, 0.8, 0.12)
                        + classicEdge(d1, px, uv.x, 1.0, 0.10)
                        + classicEdge(d3, px, uv.x, 0.4, 0.05)
                        + classicEdge(d4, px, uv.x, 0.4, 0.05);
                    col = mix(col, vec3(1.0), clamp(a * morph, 0.0, 0.85));
                }
            } else if (morph > 0.0) {
                col += ribbon(d0, px, 0.0, vShim.x, veil) * morph;
                col += ribbon(d1, px, 1.0, vShim.y, veil) * morph;
                col += ribbon(d2, px, 2.0, vShim.z, veil) * morph * morph;
                col += ribbon(d3, px, 3.0, vShim.w, veil) * morph * morph;
            }
            // The PSP's own styles keep the brightness they were measured at; Modern dims at night.
            gl_FragColor = vec4(min(col * mix(psp ? 1.0 : uBright, 1.0, veil), vec3(1.0)), 1.0);
        }
    """
}
