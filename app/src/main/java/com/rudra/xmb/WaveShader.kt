package com.rudra.xmb

/**
 * The XMB waves' shaders, shared by the phone (WaveView, OpenGL ES) and the PC version (OpenGL), so
 * both draw exactly the same waves.
 *
 * uStyle: 0 Waves Modern, 1 Waves Classic, 2 Original (the PSP's soft layered background).
 * uC0..uC2 are the modern gradient (dark to light); uK0..uK5 the PSP's own backdrop for the theme
 * colour, as measured from its screen (its middle gives the theme's tint); uG0..uG8 its Waves Classic
 * backdrop patch (Themes.Palette.g); uO0..uO8 its Original background (Themes.Palette.o). uEdge is where
 * Waves Classic's four edges are now (ClassicWaves.rest), or Original's two sheets (OriginalWaves.rest),
 * at ClassicWaves.SAMPLES points across.
 */
object WaveShader {

    /**
     * How much slower than the PSP the power-on scene plays: every time in it (here, in IntroView and
     * the menu's arrival) is stretched by this, so it all stays in step.
     */
    const val BOOT_PACE = 1.1f

    /**
     * The scene's clock [s] seconds after it started: slower by [BOOT_PACE]; in the PSP's own styles (1 and 2)
     * only until the lines give way, as the waves then move exactly as fast as on the PSP.
     */
    fun bootAt(s: Float, style: Int): Float {
        val slow = BootWaves.BURST * BOOT_PACE
        return if (style == 0 || s < slow) s / BOOT_PACE else BootWaves.BURST + s - slow
    }

    /** How long the scene runs on that clock: until the waves move as they always do. */
    fun bootSeconds(style: Int) = when (style) { 0 -> RACE_END; 1 -> BootWaves.CLASSIC_TO; else -> BootWaves.ORIGINAL_TO } + 0.05f

    /** Columns the wave shapes are worked out at; blending across one is far below a pixel's error. */
    const val COLUMNS = 256

    /**
     * When the lines burst open, how far behind the left edge the right one follows, and when the waves
     * have settled to their resting pace.
     */
    const val RIPPLE_START = 2.45f
    const val RIPPLE_CROSS = 0.12f
    const val RACE_END = 5.95f

    // The burst, as traced frame by frame from PPSSPP's XMB (and shared with Waves.kt):
    /** How long the edges take to swing out past their resting places and back (a damped spring). */
    const val SPRING_RATE = 9.0f   // radians a second: the first and furthest swing out peaks at 0.35 s
    const val SPRING_DAMP = 0.3f   // seconds: a third past rest at first, a tenth short at 0.7 s, then still
    /** The waves race at first: up to RACE_BOOST times their resting pace, slowing over RACE_EASE s. */
    const val RACE_BOOST = 18f
    const val RACE_EASE = 0.45f
    const val RACE_RAMP = 0.08f

    // The power-on scene, in seconds from the first light (uBoot), timed against the PSP's own
    // (system software 6.61 in PPSSPP):
    //   0.0   a bundle of eight metal hairlines fades in from black (0.42 s) with the boot message, slowly
    //         spreading apart; a grey glow rising
    //         from the bottom
    //   1.1   the lines and the glow take on the theme colour; the message fades out at 1.45
    //   1.6   a coloured haze gathers round the lines
    //   2.45  the lines burst open into the waves, all along them at once (the right edge a little
    //         behind): the edges fly apart, overshoot their resting places (the top one nearly to the
    //         top of the screen) at 2.9, swing back a little short at 3.35 and settle. The waves race
    //         at first and slow smoothly to their resting pace by 5.95 (RACE_END)
    //   2.5   the light spreads out from the lines over the whole screen within a few frames, dim (a fifth
    //         as bright up top, three quarters at the bottom)
    //   2.9   everything brightens together, to full by 3.5
    //   3.35  the clock and then the menu come in (IntroView.BOOT_END, MainActivity)
    const val VERTEX = """
        attribute vec2 aPos;
        uniform vec2 uRes;
        uniform float uTime;
        uniform float uBoot;
        uniform float uStyle;
        uniform vec4 uEdge[41];
        varying vec2 vUv;
        varying vec4 vRest;  // where each ribbon (Classic: edge) is at this column, 0 at the top
        varying vec4 vShim;  // and the shimmer along its rim
        varying vec2 vBoot;  // the burst here: how far the lines have become the waves, and its own time

        // The burst's own time at this column: it starts at the left edge at 2.45 s and at the right one
        // RIPPLE_CROSS seconds later (negative before then).
        float rippleTime(float u) { return uBoot - 2.45 - 0.12 * u; }

        // Where the edges are between the lines (0) and their resting places (1): a damped spring, so
        // they fly apart, overshoot by a third, swing back a little short and settle, never jumping.
        float spreadOut(float r) {
            if (r <= 0.0) return 0.0;
            return 1.0 - exp(-r / 0.3) * (cos(9.0 * r) + sin(9.0 * r) / (9.0 * 0.3));
        }

        // How far the waves have become the waves (their light): quickly, and never past it.
        float grown(float r) { return smoothstep(0.0, 0.3, r); }

        // How much larger than at rest the waves still swing: a little at first, nothing after 0.7 s.
        float swell(float r) { return 1.0 - smoothstep(0.0, 0.7, r); }

        // How far the waves have run ahead since the burst: they race at up to 18 times their resting
        // pace, reached over the first 0.08 s and fading over the next half second or so, so their
        // speed changes smoothly throughout. (The integral of the speed, 0 once settled.)
        float race() {
            float r = max(uBoot - 2.45, 0.0);
            float tp = 1.0 / (1.0 / 0.45 + 1.0 / 0.08);
            return 18.0 * (0.45 * (1.0 - exp(-r / 0.45)) - tp * (1.0 - exp(-r / tp))) - 18.0 * (0.45 - tp);
        }

        float curve(float x, float t, float base, float amp, float freq, float phase, float k) {
            amp *= 1.0 + 0.5 * k;
            phase += 0.8 * k;
            return base
                + amp * sin(x * freq + t * 0.28 + phase)
                + amp * 0.55 * sin(x * freq * 1.9 - t * 0.19 + phase * 1.7)
                + amp * 0.35 * sin(x * freq * 0.5 + t * 0.11 + phase * 0.3);
        }

        float ribbon(float x, float t, float fi, float k) {
            // They grow straight out of the boot lines, then sink to rest lower down as they settle.
            return curve(x, t + fi * 7.0, mix(0.445, 0.60, 1.0 - k) + fi * 0.035, 0.035 + fi * 0.008, 1.05 + fi * 0.21, fi * 2.1, k);
        }

        float shimmer(float x, float fi) {
            return 0.55 + 0.45 * sin(x * 1.3 - uTime * 0.21 + fi * 1.9);
        }

        void main() {
            vUv = vec2(aPos.x * 0.5 + 0.5, 0.5 - aPos.y * 0.5); // y = 0 at the top
            float x = vUv.x * uRes.x / uRes.y;
            float u = vUv.x;
            float r = rippleTime(u);
            float m = spreadOut(r);
            float k = swell(r);
            float t = uTime + race();
            vBoot = vec2(grown(r), r);
            // The two main boot lines, where the waves grow from (as in the fragment shader).
            float spread = mix(0.8, 1.0, clamp(uBoot / 2.35, 0.0, 1.0));
            float upperY = 0.4975 - 0.0225 * spread;
            float lowerY = 0.4975 + 0.0229 * spread;
            vShim = vec4(0.0);
            if (uStyle > 1.5) {
                // Original: the PSP's two sheets where they are now (OriginalWaves, BootWaves).
                float f = clamp(u, 0.0, 1.0) * 40.0;
                float i = min(floor(f), 39.0);
                int n = int(i);
                vec4 e = mix(uEdge[n], uEdge[n + 1], f - i);
                vRest = vec4(e.x, e.y, 0.0, 0.0);
            } else if (uStyle > 0.5) {
                // Waves Classic: the PSP's own edges where they are now (worked out each frame from the
                // measured cycle, ClassicWaves, or the traced power-on scene, BootWaves).
                float f = clamp(u, 0.0, 1.0) * 40.0;
                float i = min(floor(f), 39.0);
                int n = int(i);
                vec4 e = mix(uEdge[n], uEdge[n + 1], f - i);
                vRest = e;
            } else {
                vRest = vec4(mix(upperY, ribbon(x, t, 0.0, k), m), mix(lowerY, ribbon(x, t, 1.0, k), m),
                             mix(upperY, ribbon(x, t, 2.0, k), m), mix(lowerY, ribbon(x, t, 3.0, k), m));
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
        varying vec2 vBoot;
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
        uniform vec3 uG0;
        uniform vec3 uG1;
        uniform vec3 uG2;
        uniform vec3 uG3;
        uniform vec3 uG4;
        uniform vec3 uG5;
        uniform vec3 uG6;
        uniform vec3 uG7;
        uniform vec3 uG8;
        uniform float uBright;
        uniform float uBoot;
        uniform float uStyle;
        uniform vec4 uScene; // Classic and Original, powering on: BootWaves.light()

        // The Waves Classic backdrop: a smooth patch of nine colours over the screen, as fitted to the PSP's
        // (dark at the top left, lightest at the bottom right, in the measured curve).
        vec3 classicBack(vec2 uv) {
            vec3 bx = vec3((1.0 - uv.x) * (1.0 - uv.x), 2.0 * uv.x * (1.0 - uv.x), uv.x * uv.x);
            vec3 by = vec3((1.0 - uv.y) * (1.0 - uv.y), 2.0 * uv.y * (1.0 - uv.y), uv.y * uv.y);
            vec3 r0 = uG0 * bx.x + uG1 * bx.y + uG2 * bx.z;
            vec3 r1 = uG3 * bx.x + uG4 * bx.y + uG5 * bx.z;
            vec3 r2 = uG6 * bx.x + uG7 * bx.y + uG8 * bx.z;
            return clamp(r0 * by.x + r1 * by.y + r2 * by.z, 0.0, 1.0);
        }

        // One Waves Classic edge: the white light it adds at a point d below it. As measured in PPSSPP, each
        // edge is a crisp step (2 or 3 pixels) into its light, which then fades on the glowing side: by
        // [a1] halving every 0.69·[t1] of the screen, plus a fainter, longer [a2] over [t2]. [side] is the
        // glowing side: 1 below (the edges from the upper line), -1 above (the lower ones).
        float classicEdge(float d, float px, float side, float a1, float t1, float a2, float t2) {
            float s = d * side;
            float w = max(0.0013, px * 0.8);
            float crisp = smoothstep(-0.0045 - w, -0.0045 + w, s);
            float sp = max(s, 0.0);
            return crisp * (a1 * exp(-sp / t1) + a2 * exp(-sp / t2));
        }

        // One Original sheet at a point d below its edge (as parts of the screen): how much of its light
        // shows. As measured in PPSSPP: a crisp edge (about a PSP pixel), a thin rim a tenth brighter just
        // inside it, then even.
        float originalSheet(float d) {
            float r = (d - 0.0043) / 0.0022;
            return smoothstep(-0.0037, 0.0026, d) * (1.0 + 0.11 * exp(-r * r));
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
                col = classicBack(uv);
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

            // The PSP's own styles (measured): the glow in the dark is a pale tint of the colour, and the screen
            // behind the parting lines a deep, saturated one.
            float tM = max(max(theme.r, theme.g), theme.b);
            float tm = 0.8 * min(min(theme.r, theme.g), theme.b);
            vec3 rich = (theme - tm) / max(tM - tm, 0.001) * tM;
            vec3 pale = mix(rich, vec3(tM), 0.27);
            if (psp) pre = mix(vec3(0.6), pale, smoothstep(0.9, 1.9, bt)) * rise * 0.38 * pow(uv.y, 4.7);

            // Where the lines run, in every style: the PSP's height.
            float cy = 0.4975;

            // The burst (vBoot: how far the lines here have become waves, and the burst's time here).
            // The light spreads out from the lines over the whole screen in a tenth of a second, dim at
            // first (a fifth as bright up top, three quarters at the bottom, as on the PSP), and from 2.9 s
            // all of it brightens together, reaching full at 3.5 s.
            float rt = vBoot.y;
            float morph = vBoot.x;
            float burst = smoothstep(-0.05, 0.4, (bt - 2.47) * 5.0 - abs(uv.y - cy));
            float lift = smoothstep(2.9, 3.5, bt);
            float shade = mix(0.2 + 0.58 * uv.y * uv.y, 1.0, lift);
            float veil = 1.0 - lift;
            // The lines fade in slowly from black over the first second, starting gently (a thin bright
            // line shows at even a tenth of its strength, so a quick fade looks like a pop).
            float fx = clamp(bt / 1.0, 0.0, 1.0);
            float appear = fx * fx * fx * (fx * (fx * 6.0 - 15.0) + 10.0);
            vec3 tinted = psp ? mix(theme, vec3(1.0), 0.3) : min(mix(uC1, uC2, 0.5) * 1.25, vec3(1.0));
            vec3 lineColor = mix(vec3(0.91, 0.93, 0.96), tinted, smoothstep(1.1, 1.7, bt));

            // The haze gathering round the lines, gone as they burst.
            float haze = psp ? 0.0 : smoothstep(1.6, 2.1, bt) * (1.0 - smoothstep(0.0, 0.3, rt));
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
            float d0 = uv.y - vRest.x;
            float d1 = uv.y - vRest.y;
            float d2 = uv.y - vRest.z;
            float d3 = uv.y - vRest.w;

            // The hairlines, fading out as they fan out into the waves.
            // Every hairline bends with the main line beside it, so the whole bundle flies apart into the
            // waves' edges, gone as they near their resting places.
            float lineVis = appear * (1.0 - smoothstep(0.05, 0.4, rt));
            float shU = vRest.x - upperY;
            float shL = vRest.y - lowerY;
            if (uStyle > 1.5) {
                // Original's lines stay where they are, and fade.
                d0 = uv.y - upperY; d1 = uv.y - lowerY; shU = 0.0; shL = 0.0;
                lineVis = appear * (1.0 - smoothstep(2.2, 2.38, bt));
            } else if (psp) {
                lineVis = appear * (1.0 - smoothstep(2.35, 2.58, bt));
            }
            float shM = 0.5 * (shU + shL);
            if (lineVis > 0.0 && abs(uv.y - cy) < 0.11 + 0.6 * morph) {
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

            if (psp) {
                // The PSP's own styles, as traced from its screen. uScene.x: how far the finished scene has come in.
                float in1 = uScene.x;
                // Before it: the glow from the bottom, which in Classic rises as the lines part, and the haze,
                // which swells out of the lines over the screen and dissolves.
                vec3 dim = uStyle > 1.5 ? pre * (1.0 - uScene.w) : mix(pre, rich * 0.92 * (0.04 + 0.22 * uv.y + 0.74 * uv.y * uv.y * uv.y), uScene.w);
                float dy = abs(uv.y - cy);
                float wide = smoothstep(2.2, 2.3, bt);
                float hz = uScene.y * smoothstep(1.6, 2.1, bt) * mix(exp(-dy / 0.035), exp(-dy * dy / (uScene.z * uScene.z)), wide);
                float dx = (uv.x - 0.5) / 0.55;
                hz *= mix(exp(-dx * dx), 1.0, uStyle > 1.5 ? 0.35 : smoothstep(2.0, 2.3, bt));
                over += mix(pale, rich, wide * 0.7) * hz;
                vec3 light;
                if (uStyle > 1.5) {
                    // Two see-through sheets with crisp edges that sway past each other, each adding light to
                    // the backdrop: together the colour's measured light under both (uO6 + uO7), the stronger
                    // sheet three fifths of it and the fainter two fifths, as measured; and further under
                    // each edge it gains a second, softer light (uO8) that follows the edge's shape.
                    float e0 = uv.y - vRest.x;
                    float e1 = uv.y - vRest.y;
                    float a1 = originalSheet(e0);
                    float a2 = originalSheet(e1);
                    vec3 none = vec3(128.0 / 255.0);
                    vec3 both = (uO6 - none) + (uO7 - none);
                    vec3 glow = (uO8 - none) * (0.6 * smoothstep(0.04, 0.28, e0) + 0.4 * smoothstep(0.04, 0.28, e1));
                    light = clamp(col + both * (0.6 * a1 + 0.4 * a2) + glow, 0.0, 1.0);
                    col = light * in1 + dim * (1.0 - in1) + over;
                } else {
                    // Waves Classic: the upper line becomes the two top edges, glowing downwards, the lower one
                    // the two below, glowing upwards. Their light adds to the backdrop (and saturates), as
                    // measured; the lower ones a little dimmer towards the right. (In the dark they look grey.)
                    float fadeR = smoothstep(0.65, 1.0, uv.x);
                    float born = smoothstep(2.3, 2.5, bt);
                    float a = classicEdge(d0, px, 1.0, 0.18, 0.032, 0.0, 1.0)
                        + classicEdge(d2, px, 1.0, 0.18, 0.034, 0.0, 1.0)
                        + classicEdge(d1, px, -1.0, 0.25 * (1.0 - 0.3 * fadeR), 0.024, 0.0, 1.0)
                        + classicEdge(d3, px, -1.0, 0.17 * (1.0 - 0.15 * fadeR), 0.0173, 0.034 * (1.0 - 0.15 * fadeR), 0.101);
                    col = col * in1 + dim * (1.0 - in1) + over * (1.0 - in1) + vec3(a * born);
                }
                gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
                return;
            }

            // The waves, growing out of the lines; while they swing they shine a little more, as on the PSP.
            float swing = 1.0 + 0.8 * (1.0 - lift) * smoothstep(0.0, 0.4, rt);
            // While the screen is dim the backdrop is dimmed more than the waves, which shine out of it in
            // a pale tint of the colour, as on the PSP.
            col *= shade;
            vec3 bare = col; // the backdrop alone: what the waves add to it shows over the black too
            float glowShade = mix(0.7, 1.0, lift);
            vec3 white = mix(theme * 0.45 + 0.55, vec3(1.0), lift) * glowShade;
            col += ribbon(d0, px, 0.0, vShim.x, 0.0) * morph * swing * glowShade;
            col += ribbon(d1, px, 1.0, vShim.y, 0.0) * morph * swing * glowShade;
            col += ribbon(d2, px, 2.0, vShim.z, 0.0) * morph * morph * swing * glowShade;
            col += ribbon(d3, px, 3.0, vShim.w, 0.0) * morph * morph * swing * glowShade;
            col = mix(pre + max(col - bare, vec3(0.0)), col, burst) + over;
            // (The PSP's own styles keep the brightness they were measured at; Modern dims at night.)
            gl_FragColor = vec4(min(col * mix(uBright, 1.0, veil), vec3(1.0)), 1.0);
        }
    """
}
