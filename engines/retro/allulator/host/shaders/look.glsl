// How the picture is made as large as the screen: for Vulkan (picture.frag) and OpenGL ES (gles.cpp), which name before it
//   sampler2D picture;  vec2 source (the picture's size in its own pixels), target (and on the screen);
//   int filterKind;  float lines (the console's own number of lines)

// Blends only where two pixels of the source meet, over one pixel of the screen: even edges at any size, and nothing is blurred.
vec2 sharp(vec2 uv) {
    vec2 pixel = uv * source;
    vec2 scale = max(target / source, vec2(1.0));
    vec2 inside = fract(pixel);
    vec2 region = 0.5 - 0.5 / scale;
    vec2 middle = inside - 0.5;
    vec2 blend = (middle - clamp(middle, -region, region)) * scale + 0.5;
    return (floor(pixel) + blend) / source;
}

vec3 shown(vec2 at) {
    if (filterKind == 1) return textureLod(picture, sharp(at), 0.0).rgb;
    if (filterKind != 3) return textureLod(picture, at, 0.0).rgb;
    vec3 c = textureLod(picture, sharp(at), 0.0).rgb;
    // the dark gap between two lines of a tube television; bright lines are wider
    float line = abs(fract(at.y * lines) - 0.5) * 2.0;
    float light = dot(c, vec3(0.299, 0.587, 0.114));
    float gap = mix(0.55, 0.25, light) * smoothstep(0.35, 1.0, line);
    return min(c * (1.0 - gap) * 1.18, vec3(1.0));
}
