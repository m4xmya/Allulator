// The way from a core's picture to the phone's screen, whatever the core draws with: Vulkan (gpu.h) or OpenGL ES (gles.h).
#pragma once

#include <android/native_window.h>
#include <string>

#include "libretro.h"

namespace retro {

/** How the core's picture is put on the screen. */
struct Look {
    enum Filter { SMOOTH = 0, SHARP = 1, PIXELS = 2, LINES = 3 };
    int filter = SMOOTH;
    /** Width by height; 0: what the core says, below 0: the whole screen. */
    float aspect = 0;
    /** Only whole multiples of the console's own lines. */
    bool whole = false;
    /** Where the picture sits in the free space: 0 left or top, 0.5 in the middle, 1 right or bottom. */
    float placeX = 0.5f, placeY = 0.5f;
    /** The console's own number of lines in this picture, 0 when only the core knows, below 0 when it is never made larger. */
    int lines = 0;
};

/** The picture's place in the window, in pixels. */
struct Rect { float x = 0, y = 0, w = 0, h = 0; };

class Screen {
public:
    virtual ~Screen() = default;

    /** Another window, or null while there is none. What the core draws with stays. */
    virtual void window(ANativeWindow* window) = 0;
    virtual bool hasWindow() const = 0;

    /** The next picture. [pixels] is null when the core drew it with the GPU. */
    virtual void frame(const void* pixels, unsigned width, unsigned height, size_t pitch, retro_pixel_format format, float aspect, const Look& look) = 0;
    /** The last picture once more, after a change of the window or of the look. */
    virtual void again(const Look& look) = 0;
    /** Waits until the GPU has nothing left to do. */
    virtual void idle() = 0;

    Rect picture() const { return rect_; }
    const std::string& error() const { return error_; }
    const std::string& name() const { return name_; }

protected:
    /** Where the picture goes in a window of this size. */
    Rect place(const Look& look, float w, float h) const;
    /** The console's own lines, not those of a picture that the core already enlarged. */
    float lines(const Look& look) const;
    /** How many lines a tube television shows of it. */
    float tubeLines(const Look& look) const { return look.lines > 0 ? float(look.lines) : look.lines == 0 && height_ > 300 ? 240.f : float(height_); }

    std::string error_, name_;
    unsigned width_ = 0, height_ = 0;
    float aspect_ = 4.0f / 3.0f;
    Rect rect_;
};

}  // namespace retro
