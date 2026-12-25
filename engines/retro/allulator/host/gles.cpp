#include "gles.h"

#include <algorithm>

#include "log.h"
#include "look.glsl.h"

namespace retro {
namespace {

const char* const VERTEX = R"(#version 300 es
uniform vec4 area;   // the part of the texture that is the picture: its left upper corner, and from there to the right lower one
out vec2 at;
out vec2 place;
void main() {
    place = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    at = area.xy + place * area.zw;
    gl_Position = vec4(place.x * 2.0 - 1.0, 1.0 - place.y * 2.0, 0.0, 1.0);
}
)";

// The texture can be larger than the picture: what is outside it must not be blended into its edges.
const char* const HEAD = R"(#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
uniform sampler2D whole;
uniform vec4 area;
uniform vec2 source;
uniform vec2 target;
uniform int filterKind;
uniform float lines;
in vec2 place;
out vec4 color;
vec4 inside(vec2 uv) {
    vec2 half_ = 0.5 / source;
    return textureLod(whole, area.xy + clamp(uv, half_, 1.0 - half_) * area.zw, 0.0);
}
#define textureLod(picture, uv, level) inside(uv)
)";
const char* const MAIN = "void main() { color = vec4(shown(place), 1.0); }\n";

GLuint shader(GLenum kind, std::initializer_list<const char*> parts) {
    const GLuint s = glCreateShader(kind);
    glShaderSource(s, GLsizei(parts.size()), parts.begin(), nullptr);
    glCompileShader(s);
    GLint good = 0;
    glGetShaderiv(s, GL_COMPILE_STATUS, &good);
    if (good) return s;
    char why[1024] = "";
    glGetShaderInfoLog(s, sizeof(why), nullptr, why);
    LOGE("gpu: shader: %s", why);
    glDeleteShader(s);
    return 0;
}

}  // namespace

bool Gles::fail(const char* what) {
    char code[24];
    snprintf(code, sizeof(code), " (0x%x)", eglGetError());
    error_ = std::string(what) + code;
    LOGE("gpu: %s", error_.c_str());
    return false;
}

bool Gles::open(ANativeWindow* window, const retro_hw_render_callback& wanted, unsigned width, unsigned height) {
    depth_ = wanted.depth;
    stencil_ = wanted.stencil;
    upward_ = wanted.bottom_left_origin;
    display_ = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (display_ == EGL_NO_DISPLAY || !eglInitialize(display_, nullptr, nullptr)) return fail("OpenGL could not be opened");
    const EGLint need[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT, EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
    EGLint n = 0;
    if (!eglChooseConfig(display_, need, &config_, 1, &n) || !n) return fail("OpenGL has no way to draw to this screen");

    // The newest version there is: a core asks the context what it can do.
    const auto context = [&](EGLContext with) {
        for (const EGLint minor : {2, 1, 0}) {
            const EGLint version[] = {EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, minor, EGL_NONE};
            const EGLContext c = eglCreateContext(display_, config_, with, version);
            if (c != EGL_NO_CONTEXT) return c;
        }
        return EGL_NO_CONTEXT;
    };
    core_ = context(EGL_NO_CONTEXT);
    if (core_ != EGL_NO_CONTEXT) own_ = context(core_);
    if (own_ == EGL_NO_CONTEXT) return fail("OpenGL did not start");
    const EGLint tiny[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
    none_ = eglCreatePbufferSurface(display_, config_, tiny);
    if (none_ == EGL_NO_SURFACE || !eglMakeCurrent(display_, none_, none_, own_)) return fail("OpenGL did not start");
    if (!makeShader()) return false;
    if (window && !openWindow(window)) return false;

    if (!eglMakeCurrent(display_, none_, none_, core_)) return fail("OpenGL did not start");
    const auto text = [](GLenum what) { const auto* s = reinterpret_cast<const char*>(glGetString(what)); return s ? s : ""; };
    name_ = text(GL_RENDERER);
    LOGI("gpu: %s, %s", name_.c_str(), text(GL_VERSION));
    size(width, height);
    return true;
}

bool Gles::makeShader() {
    const GLuint vertex = shader(GL_VERTEX_SHADER, {VERTEX}), fragment = shader(GL_FRAGMENT_SHADER, {HEAD, look_glsl, MAIN});
    if (!vertex || !fragment) return fail("No shader");
    program_ = glCreateProgram();
    glAttachShader(program_, vertex);
    glAttachShader(program_, fragment);
    glLinkProgram(program_);
    glDeleteShader(vertex);
    glDeleteShader(fragment);
    GLint good = 0;
    glGetProgramiv(program_, GL_LINK_STATUS, &good);
    if (!good) return fail("No program for the picture");
    glUseProgram(program_);
    glUniform1i(glGetUniformLocation(program_, "whole"), 0);
    area_ = glGetUniformLocation(program_, "area");
    source_ = glGetUniformLocation(program_, "source");
    target_ = glGetUniformLocation(program_, "target");
    filter_ = glGetUniformLocation(program_, "filterKind");
    lines_ = glGetUniformLocation(program_, "lines");
    glGenVertexArrays(1, &nothing_);
    glBindVertexArray(nothing_);
    glDisable(GL_DITHER);
    return true;
}

// ---- the core's picture ----

void Gles::size(unsigned width, unsigned height) {
    if (width <= mostWidth_ && height <= mostHeight_) return;
    mostWidth_ = std::max(width, mostWidth_);
    mostHeight_ = std::max(height, mostHeight_);
    makePicture();
}

/** In the core's own context: what it has bound stays bound. */
void Gles::makePicture() {
    GLint texture = 0, buffer = 0, drawing = 0, reading = 0;
    glGetIntegerv(GL_TEXTURE_BINDING_2D, &texture);
    glGetIntegerv(GL_RENDERBUFFER_BINDING, &buffer);
    glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &drawing);
    glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &reading);
    if (picture_) glDeleteTextures(1, &picture_);
    if (behind_) glDeleteRenderbuffers(1, &behind_);
    behind_ = 0;
    if (!framebuffer_) glGenFramebuffers(1, &framebuffer_);
    glGenTextures(1, &picture_);
    glBindTexture(GL_TEXTURE_2D, picture_);
    glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, GLsizei(mostWidth_), GLsizei(mostHeight_));
    for (const GLenum way : {GL_TEXTURE_WRAP_S, GL_TEXTURE_WRAP_T}) glTexParameteri(GL_TEXTURE_2D, way, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glBindFramebuffer(GL_FRAMEBUFFER, framebuffer_);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, picture_, 0);
    if (depth_) {
        glGenRenderbuffers(1, &behind_);
        glBindRenderbuffer(GL_RENDERBUFFER, behind_);
        glRenderbufferStorage(GL_RENDERBUFFER, stencil_ ? GL_DEPTH24_STENCIL8 : GL_DEPTH_COMPONENT24, GLsizei(mostWidth_), GLsizei(mostHeight_));
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, stencil_ ? GL_DEPTH_STENCIL_ATTACHMENT : GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, behind_);
    }
    if (const GLenum state = glCheckFramebufferStatus(GL_FRAMEBUFFER); state != GL_FRAMEBUFFER_COMPLETE) LOGE("gpu: no picture of %ux%u to draw into (0x%x)", mostWidth_, mostHeight_, state);
    // the first picture is black, not what was in the memory
    const GLfloat black[] = {0, 0, 0, 1};
    glClearBufferfv(GL_COLOR, 0, black);
    glBindTexture(GL_TEXTURE_2D, GLuint(texture));
    glBindRenderbuffer(GL_RENDERBUFFER, GLuint(buffer));
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, GLuint(drawing));
    glBindFramebuffer(GL_READ_FRAMEBUFFER, GLuint(reading));
}

// ---- the window ----

bool Gles::openWindow(ANativeWindow* window) {
    window_ = window;
    ANativeWindow_acquire(window_);
    surface_ = eglCreateWindowSurface(display_, config_, window_, nullptr);
    if (surface_ == EGL_NO_SURFACE) return fail("The screen could not be opened");
    if (!eglMakeCurrent(display_, surface_, surface_, own_)) return fail("The screen could not be opened");
    // The host's own clock paces the game: a queue of pictures would only make them late.
    eglSwapInterval(display_, 0);
    EGLint w = 0, h = 0;
    eglQuerySurface(display_, surface_, EGL_WIDTH, &w);
    eglQuerySurface(display_, surface_, EGL_HEIGHT, &h);
    LOGI("gpu: screen %dx%d", w, h);
    return true;
}

void Gles::coreTurn() { eglMakeCurrent(display_, none_, none_, core_); }

void Gles::window(ANativeWindow* window) {
    if (surface_ != EGL_NO_SURFACE) {
        eglMakeCurrent(display_, none_, none_, own_);
        eglDestroySurface(display_, surface_);
        surface_ = EGL_NO_SURFACE;
    }
    if (window_) ANativeWindow_release(window_);
    window_ = nullptr;
    if (window) openWindow(window);
    coreTurn();
}

void Gles::idle() { if (core_ != EGL_NO_CONTEXT) glFinish(); }

// ---- a picture ----

void Gles::frame(const void* pixels, unsigned width, unsigned height, size_t, retro_pixel_format, float aspect, const Look& look) {
    if (pixels || !width || !height) return;   // such a core has no other pixels
    width_ = std::min(width, mostWidth_);
    height_ = std::min(height, mostHeight_);
    aspect_ = aspect;
    show(look);
}

void Gles::again(const Look& look) { if (width_ && height_) show(look); }

void Gles::show(const Look& look) {
    if (surface_ == EGL_NO_SURFACE) return;
    const GLsync drawn = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
    glFlush();
    if (!eglMakeCurrent(display_, surface_, surface_, own_)) { fail("The screen is gone"); coreTurn(); return; }
    glWaitSync(drawn, 0, GL_TIMEOUT_IGNORED);
    glDeleteSync(drawn);

    EGLint w = 0, h = 0;
    eglQuerySurface(display_, surface_, EGL_WIDTH, &w);
    eglQuerySurface(display_, surface_, EGL_HEIGHT, &h);
    rect_ = place(look, float(std::max(w, 1)), float(std::max(h, 1)));
    glViewport(0, 0, w, h);
    glClearColor(0, 0, 0, 1);
    glClear(GL_COLOR_BUFFER_BIT);
    glViewport(GLint(rect_.x), GLint(float(h) - rect_.y - rect_.h), GLsizei(rect_.w), GLsizei(rect_.h));
    const float right = float(width_) / float(mostWidth_), far = float(height_) / float(mostHeight_);
    if (upward_) glUniform4f(area_, 0, far, right, -far); else glUniform4f(area_, 0, 0, right, far);
    glUniform2f(source_, float(width_), float(height_));
    glUniform2f(target_, rect_.w, rect_.h);
    glUniform1i(filter_, look.filter);
    glUniform1f(lines_, tubeLines(look));
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, picture_);
    const GLint blend = look.filter == Look::PIXELS ? GL_NEAREST : GL_LINEAR;
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, blend);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, blend);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glBindTexture(GL_TEXTURE_2D, 0);   // a texture that is bound here would not see what the core draws next
    if (!eglSwapBuffers(display_, surface_)) LOGW("gpu: a picture was not shown (0x%x)", eglGetError());
    coreTurn();
}

}  // namespace retro
