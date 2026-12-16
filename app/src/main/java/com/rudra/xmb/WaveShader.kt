package com.rudra.xmb

/**
 * The XMB waves' shaders, shared by the phone (WaveView, OpenGL ES) and the PC version (OpenGL), so
 * both draw exactly the same waves.
 *
 * uStyle: 0 Waves Modern, 1 Waves Classic, 2 Original (the PSP's soft layered background).
 * uC0..uC2 are the modern gradient (dark to light); uK0..uK5 the PSP's own backdrop for the theme
 * colour, as measured from its screen: top left, top right, bottom left and bottom middle; uO0..uO8
 * its Original background (Themes.Palette.o).
 */
object WaveShader {

    /**
     * How much slower than the PSP the power-on scene plays: every time in it (here, in IntroView and
     * the menu's arrival) is stretched by this, so it all stays in step.
     */
    const val BOOT_PACE = 1.1f

    /** Columns the wave shapes are worked out at; blending across one is far below a pixel's error. */
    const val COLUMNS = 256

    // The power-on scene, in seconds from the first light (uBoot), timed against the PSP's own
    // (system software 6.61 in PPSSPP):
    //   0.0   a bundle of eight metal hairlines fades in from black (0.42 s) with the boot message, slowly
    //         spreading apart; a grey glow rising
    //         from the bottom
    //   1.1   the lines and the glow take on the theme colour; the message fades out at 1.45
    //   1.6   a coloured haze gathers round the lines
    //   2.45  the lines burst: the waves peel off them, large and fast, lighting the screen outwards from
    //         the lines, but dim (a fifth as bright up top, three quarters at the bottom)
    //   2.95  everything brightens together to full by 3.45, as the waves settle
    //   3.5   the clock and then the menu come in (MainActivity)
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
            float x = clamp((uBoot - 2.45) / 1.0, 0.0, 1.0);
            return 1.0 - (1.0 - x) * (1.0 - x);
        }

        // How far the waves have run ahead while they burst: they speed up smoothly from their resting
        // pace, race (up to 11 times as fast) and ease back, so the motion never jumps.
        float race() {
            float x = clamp((uBoot - 2.45) / 1.0, 0.0, 1.0);
            return 5.0 * (x - sin(6.2832 * x) / 6.2832) - 5.0;
        }

        // s = 0: the big, fast swell the lines bend into; s = 1: the resting waves.
        float curve(float x, float t, float base, float amp, float freq, float phase, float s) {
            float u = 1.0 - s;
            amp *= 1.0 + 2.4 * u;
            t += race();
            phase += 1.8 * u;
            return base
                + amp * sin(x * freq + t * 0.28 + phase)
                + amp * 0.55 * sin(x * freq * 1.9 - t * 0.19 + phase * 1.7)
                + amp * 0.35 * sin(x * freq * 0.5 + t * 0.11 + phase * 0.3);
        }

        float ribbon(float x, float fi, float s) {
            // They grow straight out of the boot lines, then sink to rest lower down as they settle.
            return curve(x, uTime + fi * 7.0, mix(0.445, 0.60, s) + fi * 0.035, 0.035 + fi * 0.008, 1.05 + fi * 0.21, fi * 2.1, s);
        }

        // Waves Classic: one edge of the PSP's own waves (system software 6.61), traced from its screen:
        // a long slow swell plus a shorter ripple, drifting at about a hundredth of the screen a second.
        // Unsettled (k > 0, at power-on) they swell and race the same way the modern ribbons do.
        // The same numbers are in the PC's processor fallback (Waves.kt, CLASSIC).
        float rim(float u, float t, float k, float c, float a, float lam, float w, float ph, float b, float lam2, float w2, float ph2) {
            return c + (1.0 + 3.4 * k) * (a * sin(6.2832 * u / lam + w * t + ph) + b * sin(6.2832 * u / lam2 + w2 * t + ph2));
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
            float t = uTime + race();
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
        uniform vec3 uO0;
        uniform vec3 uO1;
        uniform vec3 uO2;
        uniform vec3 uO3;
        uniform vec3 uO4;
        uniform vec3 uO5;
        uniform vec3 uO6;
        uniform vec3 uO7;
        uniform vec3 uO8;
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

        // One Waves Classic edge: how much white it lays over a point d below it. As measured in PPSSPP,
        // each edge is crisp on one side and glows off on the other, over about a twentieth of the screen
        // (white falling by half every 1.1%), with a faint sheet beyond. [side] is the glowing side: 1 below
        // (the waves from the upper line), -1 above (those from the lower one); [widen] broadens the glow.
        float classicEdge(float d, float px, float u, float strength, float side, float widen) {
            float c = max(px * 1.3, 0.0015);
            float s = d * side;
            float a = exp(-abs(d) / c) * 0.3 * (0.8 + 0.2 * u);
            a += s >= 0.0 ? exp(-s / (0.016 * widen)) * 0.4 + exp(-s / 0.09) * 0.04 : exp(s / c) * 0.4;
            return a * strength;
        }

        // The Original background (fitted colour by colour to the PSP's screen): a backdrop blended across
        // from a fifth of the way in, and down from the top through the middle to the bottom.
        vec3 originalBack(vec2 uv) {
            float s = clamp((uv.x - 0.18) / 0.82, 0.0, 1.0);
            vec3 l = uv.y < 0.5 ? mix(uO0, uO2, uv.y / 0.5) : mix(uO2, uO4, (uv.y - 0.5) / 0.5);
            vec3 r = uv.y < 0.5 ? mix(uO1, uO3, uv.y / 0.5) : mix(uO3, uO5, (uv.y - 0.5) / 0.5);
            return mix(l, r, s);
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

        // One streak of light shooting in along a hairline from the left edge, as on the PSP: it starts at
        // [s] seconds, its head travels at half a screen a second with the line lit behind it, and it fades
        // after about a second, out of sight behind the boot message.
        float streak(float u, float t, float s) {
            float a = t - s;
            if (a <= 0.0 || a > 1.2) return 0.0;
            float x = u - 0.5 * a;
            float lit = x < 0.0 ? 0.55 + 0.45 * exp(x / 0.1) : exp(-x * x / 0.0012);
            return lit * smoothstep(0.0, 0.15, a) * (1.0 - smoothstep(0.55, 1.2, a));
        }

        // Brightness along a metal hairline: an even shine, barely drifting, and up to two streaks of light
        // (starting at [s1] and [s2] seconds; negative for none).
        float metal(float u, float t, float s1, float s2, float grain) {
            float sheen = 0.55 + 0.15 * sin(u * (7.0 + 4.0 * grain) + t * (0.3 + 0.3 * grain) + grain * 2.0);
            return 0.75 * (sheen + 0.9 * (streak(u, t, s1) + streak(u, t, s2)));
        }

        void main() {
            vec2 uv = vUv;
            float px = 1.0 / uRes.y;
            float bt = uBoot;
            bool psp = uStyle > 0.5;

            vec3 col;
            vec3 theme;
            if (uStyle > 1.5) {
                col = originalBack(uv);
                theme = mix(uK0, uK1, 0.5);
            } else if (psp) {
                col = pspBack(uv);
                theme = mix(uK0, uK1, 0.5);
            } else {
                float g = clamp(uv.x * 0.42 + uv.y * 0.78 - 0.05, 0.0, 1.0);
                col = g < 0.5 ? mix(uC0, uC1, g * 2.0) : mix(uC1, uC2, (g - 0.5) * 2.0);
                // Soft light falloff from the upper right, as on the PSP.
                col += vec3(0.05) * smoothstep(0.9, 0.0, distance(uv, vec2(0.85, 0.15)));
                theme = mix(uC0, uC1, 0.5);
            }

            // Before the burst: black, with a glow rising from the bottom, grey at first, then in the theme
            // colour. Measured: it hugs the bottom edge, a third as bright there by 2.0 s and faint a quarter up.
            float rise = sqrt(clamp(bt / 2.3, 0.0, 1.0)) * smoothstep(0.0, 0.8, bt); // eased in from black
            vec3 glowColor = mix(vec3(0.6), theme, smoothstep(0.9, 1.9, bt));
            vec3 pre = glowColor * rise * 0.34 * pow(smoothstep(0.5, 1.0, uv.y), 2.25);

            // Where the lines run, in every style: the PSP's height.
            float cy = 0.4975;

            // The burst (measured on the PSP): it lights the band round the lines first and spreads up and
            // down at about six screens a second; by 2.65 s the waves fill the screen at about a fifth of
            // full brightness at the top and three quarters at the bottom; from 2.95 s all of it brightens
            // together, reaching full at 3.45 s.
            float burst = smoothstep(0.0, 0.16, (bt - 2.47) * 6.0 - abs(uv.y - cy));
            float lift = smoothstep(2.93, 3.45, bt);
            float shade = mix(0.2 + 0.58 * uv.y * uv.y, 1.0, lift);
            float veil = 1.0 - lift;

            // The wave edges peel off the lines and spread out with the burst.
            float morph = smoothstep(2.44, 2.72, bt);
            // The lines fade in slowly from black over the first second, starting gently (a thin bright
            // line shows at even a tenth of its strength, so a quick fade looks like a pop).
            float fx = clamp(bt / 1.0, 0.0, 1.0);
            float appear = fx * fx * fx * (fx * (fx * 6.0 - 15.0) + 10.0);
            vec3 tinted = psp ? mix(theme, vec3(1.0), 0.3) : min(mix(uC1, uC2, 0.5) * 1.25, vec3(1.0));
            vec3 lineColor = mix(vec3(0.91, 0.93, 0.96), tinted, smoothstep(1.1, 1.7, bt));

            // The haze gathering round the lines just before they burst.
            float haze = smoothstep(1.6, 2.1, bt) * (1.0 - smoothstep(2.46, 2.6, bt));
            // It and the lines lie over both the black and the burst, so the lines never blink out: they
            // fade as they become the waves' edges.
            vec3 over = tinted * exp(-abs(uv.y - cy) / 0.035) * 0.3 * haze;

            // The bundle of hairlines, as measured on the PSP (heights as parts of the screen, at 2.35 s; they
            // start a fifth closer together and spread slowly). The main ones: a fine pair above the
            // middle and a heavy double line below it. Between them two faint blue-lavender ones, and
            // two faint outer ones, all fading out towards the right.
            float spread = mix(0.8, 1.0, clamp(bt / 2.35, 0.0, 1.0));
            // Ribbons 0 and 2 come from the upper main line, 1 and 3 from the lower one.
            float upperY = cy - 0.0225 * spread;
            float lowerY = cy + 0.0229 * spread;
            float d0 = uv.y - mix(upperY, vRest.x, morph);
            float d1 = uv.y - mix(lowerY, vRest.y, morph);
            float d2 = uv.y - mix(upperY, vRest.z, morph);
            float d3 = uv.y - mix(lowerY, vRest.w, morph);

            // The hairlines, fading out as they fan out into the waves.
            // Every hairline bends with the main line beside it, so the whole bundle curls into the waves'
            // edges, and is gone by 2.6 s, as on the PSP.
            float lineVis = appear * (1.0 - smoothstep(2.46, 2.6, bt));
            float shU = mix(upperY, vRest.x, morph) - upperY;
            float shL = mix(lowerY, vRest.y, morph) - lowerY;
            float shM = 0.5 * (shU + shL);
            if (lineVis > 0.0 && abs(uv.y - cy) < 0.08 + 0.6 * morph) {
                float left = smoothstep(0.7, 0.05, uv.x);
                vec3 blue = mix(vec3(0.78, 0.85, 1.0), mix(tinted, vec3(0.8, 0.7, 1.0), 0.35), smoothstep(1.1, 1.7, bt));
                vec3 h = hairline(d0, px, 0.9, 0.80, metal(uv.x, bt, 0.25, 1.9, 0.0), lineColor)
                    + hairline(uv.y - (cy - 0.0253 * spread) - shU, px, 0.8, 0.30 * left, metal(uv.x, bt, 0.55, -9.0, 0.4), lineColor)
                    + hairline(uv.y - (cy - 0.0086 * spread) - shU, px, 0.9, 0.60, metal(uv.x, bt, 0.75, -9.0, 0.7), lineColor)
                    + hairline(uv.y - (cy + 0.0005 * spread) - shM, px, 0.8, 0.45 * left, metal(uv.x, bt, 0.05, 1.0, 0.2), blue)
                    + hairline(uv.y - (cy + 0.0044 * spread) - shM, px, 0.8, 0.40 * left, metal(uv.x, bt, 0.08, 1.1, 0.9), blue)
                    + hairline(d1, px, 1.3, 1.00, metal(uv.x, bt, 0.00, 0.9, 1.0), lineColor)
                    + hairline(uv.y - (cy + 0.0275 * spread) - shL, px, 1.1, 0.80, metal(uv.x, bt, 1.10, -9.0, 0.6), lineColor)
                    + hairline(uv.y - (cy + 0.0294 * spread) - shL, px, 0.8, 0.40 * left, metal(uv.x, bt, 0.02, 1.1, 0.3), lineColor);
                over += h * lineVis;
            }

            // The waves, growing out of the lines; while they swing they shine a little more, as on the PSP.
            float swing = 1.0 + 1.2 * (1.0 - lift) * smoothstep(2.44, 2.66, bt);
            // While the screen is dim the backdrop is dimmed more than the waves, which shine out of it in
            // a pale tint of the colour, as on the PSP.
            col *= shade;
            float glowShade = mix(0.7, 1.0, lift);
            vec3 white = mix(theme * 0.45 + 0.55, vec3(1.0), lift) * glowShade;
            // and their sheets hang broader while they swing.
            float broad = 1.0 + 2.5 * (1.0 - lift) * smoothstep(2.44, 2.66, bt);
            if (uStyle > 1.5) {
                // Two see-through sheets, each adding half of the colour's measured light to the backdrop,
                // with a strip of a little more (or less) along the lower edge.
                float a1 = smoothstep(-0.003, 0.003, d0);
                float a2 = smoothstep(-0.003, 0.003, d1);
                vec3 sheet = uO6 - vec3(128.0 / 255.0);
                vec3 rim = (uO7 - vec3(128.0 / 255.0)) * (1.0 - clamp(d1 / 0.0556, 0.0, 1.0));
                vec3 add = sheet * 0.5 * (a1 + a2) + rim * a2;
                col = clamp(col + add * morph * min(swing, 1.6) * glowShade, 0.0, 1.0);
            } else if (psp) {
                // Waves Classic: the upper line becomes the two top edges, the lower one the three below.
                float d4 = uv.y - mix(lowerY, vShim.x, morph);
                float a = classicEdge(d0, px, uv.x, 0.9, 1.0, broad)
                    + classicEdge(d2, px, uv.x, 0.8, 1.0, broad)
                    + classicEdge(d1, px, uv.x, 1.0, -1.0, broad)
                    + classicEdge(d3, px, uv.x, 0.4, -1.0, 1.0)
                    + classicEdge(d4, px, uv.x, 0.4, -1.0, 1.0);
                col = mix(col, white, clamp(a * swing * morph, 0.0, 0.85));
            } else {
                col += ribbon(d0, px, 0.0, vShim.x, 0.0) * morph * swing * glowShade;
                col += ribbon(d1, px, 1.0, vShim.y, 0.0) * morph * swing * glowShade;
                col += ribbon(d2, px, 2.0, vShim.z, 0.0) * morph * morph * swing * glowShade;
                col += ribbon(d3, px, 3.0, vShim.w, 0.0) * morph * morph * swing * glowShade;
            }
            col = mix(pre, col, burst) + over;
            // The PSP's own styles keep the brightness they were measured at; Modern dims at night.
            gl_FragColor = vec4(min(col * mix(psp ? 1.0 : uBright, 1.0, veil), vec3(1.0)), 1.0);
        }
    """
}
