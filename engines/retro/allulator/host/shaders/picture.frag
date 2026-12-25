#version 450
#extension GL_GOOGLE_include_directive : require
layout(location = 0) in vec2 at;
layout(location = 0) out vec4 color;
layout(binding = 0) uniform sampler2D picture;
layout(push_constant) uniform Look {
    vec2 source;
    vec2 target;
    int filterKind;
    float lines;
};
#include "look.glsl"

void main() { color = vec4(shown(at), 1.0); }
