package com.vails.features.editor

/** Isi fungsi fx(base) tiap efek; rumusnya mengikuti GlowFx agar hasilnya serupa. */
internal object FxShaders {
    val neonglow = """
vec3 l = blur(p_radius);
return screen(base, p_color * ((l.r + l.g + l.b) / 3.0) * p_power * 2.0);
"""
    val bloom = """
return screen(base, bright(p_radius, p_threshold / 255.0) * p_power * 3.0);
"""
    val halation = """
return screen(base, bright(p_radius, p_threshold / 255.0) * p_power * 3.0 * p_color);
"""
    val streak = """
float a = radians(p_angle);
vec3 s = vec3(0.0);
for (int k = -4; k <= 4; k++) {
    float d = float(k) / 4.0 * p_length;
    s += max(at(d * cos(a), d * sin(a)) - p_threshold / 255.0, 0.0);
}
return screen(base, s / 9.0 * 3.0);
"""
    val dream = """
return screen(base, blur(p_radius) * p_power);
"""
    val clarity = """
return base + p_power * (base - blur(p_radius)) * (1.0 - abs(base * 2.0 - 1.0));
"""
    val detail = """
return base + p_power * (base - disk(p_radius));
"""
    val defocus = """
return disk(p_radius);
"""
    val bokeh = """
vec3 soft = disk(p_radius);
vec3 top = base;
for (int i = -2; i <= 2; i++) for (int j = -2; j <= 2; j++)
    if (i * i + j * j <= 4) top = max(top, at(float(i) * p_radius * 0.5, float(j) * p_radius * 0.5));
return soft + p_power * (top - soft);
"""
    val halftone = """
float a = radians(p_angle);
float s = max(3.0, floor(p_size * min(uSize.x, uSize.y) + 0.501));
vec2 q = pixel();
vec2 r = vec2(q.x * cos(a) + q.y * sin(a), q.y * cos(a) - q.x * sin(a));
float d = length(r - (floor(r / s) + 0.5) * s);
return vec3(d < sqrt(max(0.0, 1.0 - luma(base))) * s * 0.7 ? 0.0 : 1.0);
"""
    val sketch = """
float here = luma(base);
return vec3(1.0 - (abs(luma(at(p_width, 0.0)) - here) + abs(luma(at(0.0, p_width)) - here)) * p_gain);
"""
    val paper = """
vec2 q = floor(pixel() / 2.0);
float n = fract(sin((q.x * 7.0 + q.y * 131.0) * 12.9898) * 43758.5453);
return base * (1.0 - p_power + p_power * p_color) * (1.0 - p_grain * 0.4 * n);
"""
}
