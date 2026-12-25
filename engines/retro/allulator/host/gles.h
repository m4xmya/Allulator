// A console game's picture with OpenGL ES, for a core that draws with nothing else. The core has a context of its own and draws into a texture;
// a second one, which shares it, puts the texture on the screen. So neither sees the other's state, and the core never notices that the
// window went away.
#pragma once

#include <EGL/egl.h>
#include <GLES3/gl32.h>

#include "screen.h"

namespace retro {

class Gles final : public Screen {
public:
    /** The contexts, and a picture for the core to draw into, this large at most. The core's context is the thread's own from here on. */
    bool open(ANativeWindow* window, const retro_hw_render_callback& wanted, unsigned width, unsigned height);
    /** The core says that its pictures can be larger now. */
    void size(unsigned width, unsigned height);

    uintptr_t framebuffer() const { return framebuffer_; }
    static retro_proc_address_t function(const char* name) { return eglGetProcAddress(name); }

    void window(ANativeWindow* window) override;
    bool hasWindow() const override { return surface_ != EGL_NO_SURFACE; }
    void frame(const void* pixels, unsigned width, unsigned height, size_t pitch, retro_pixel_format format, float aspect, const Look& look) override;
    void again(const Look& look) override;
    void idle() override;

private:
    bool fail(const char* what);
    bool openWindow(ANativeWindow* window);
    bool makeShader();
    void makePicture();
    void coreTurn();
    void show(const Look& look);

    EGLDisplay display_ = EGL_NO_DISPLAY;
    EGLConfig config_ = nullptr;
    EGLContext core_ = EGL_NO_CONTEXT, own_ = EGL_NO_CONTEXT;
    EGLSurface none_ = EGL_NO_SURFACE, surface_ = EGL_NO_SURFACE;
    ANativeWindow* window_ = nullptr;

    // the core's
    bool depth_ = false, stencil_ = false, upward_ = true;
    GLuint framebuffer_ = 0, picture_ = 0, behind_ = 0;
    unsigned mostWidth_ = 0, mostHeight_ = 0;

    // the screen's
    GLuint program_ = 0, nothing_ = 0;
    GLint area_ = -1, source_ = -1, target_ = -1, filter_ = -1, lines_ = -1;
};

}  // namespace retro
