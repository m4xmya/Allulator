#include "screen.h"

#include <algorithm>
#include <cmath>

namespace retro {

float Screen::lines(const Look& look) const {
    if (look.lines > 0) return float(look.lines);
    if (look.lines == 0 && height_ > 300) for (const unsigned n : {240u, 224u, 272u}) if (height_ % n == 0) return float(n);
    return float(std::max(height_, 1u));
}

Rect Screen::place(const Look& look, float w, float h) const {
    const float aspect = look.aspect < 0 ? w / h : look.aspect > 0 ? look.aspect : aspect_ > 0 ? aspect_ : float(width_) / float(std::max(height_, 1u));
    Rect r;
    r.h = std::min(h, w / aspect);
    if (look.whole && look.aspect >= 0 && height_) {
        const float times = std::floor(r.h / lines(look));
        if (times >= 1) r.h = times * lines(look);
    }
    r.w = std::min(w, r.h * aspect);
    r.w = std::round(r.w);
    r.h = std::round(r.h);
    r.x = std::round((w - r.w) * std::clamp(look.placeX, 0.f, 1.f));
    r.y = std::round((h - r.h) * std::clamp(look.placeY, 0.f, 1.f));
    return r;
}

}  // namespace retro
