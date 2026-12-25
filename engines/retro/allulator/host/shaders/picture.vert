#version 450
// The picture's rectangle is the viewport: four corners are enough.
layout(location = 0) out vec2 at;
void main() {
    at = vec2(gl_VertexIndex & 1, gl_VertexIndex >> 1);
    gl_Position = vec4(at * 2.0 - 1.0, 0.0, 1.0);
}
