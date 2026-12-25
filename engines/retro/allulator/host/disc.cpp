// Reads single blocks of a .chd disc image, for the library: it looks into an image to see which console it is for and which game it is
// (Discs.kt). The cores read theirs themselves.

#include <jni.h>
#include <libchdr/chd.h>

#include <cstdint>
#include <vector>

#include "log.h"

namespace {
struct Image {
    chd_file* file = nullptr;
    uint32_t hunk = 0, unit = 0, kept = UINT32_MAX;
    uint64_t size = 0;
    std::vector<uint8_t> data;
};
}

#define JNI(type, name) extern "C" JNIEXPORT type JNICALL Java_com_allulator_retro_ChdFile_##name

JNI(jlong, nativeOpen)(JNIEnv* e, jobject, jstring path) {
    chd_file* file = nullptr;
    const chd_error error = chd_open(retro::text(e, path).c_str(), CHD_OPEN_READ, nullptr, &file);
    if (error != CHDERR_NONE || !file) return 0;
    const chd_header* h = chd_get_header(file);
    auto* i = new Image;
    i->file = file;
    i->hunk = h->hunkbytes;
    i->size = h->logicalbytes;
    // A CD is kept in frames of 2352 bytes and 96 of subcode, a DVD in plain sectors. The older headers do not say which.
    i->unit = h->unitbytes ? h->unitbytes : h->hunkbytes % 2448 == 0 ? 2448 : 2048;
    if (!i->hunk || i->hunk > (64u << 20) || !i->unit || i->unit > i->hunk) { chd_close(file); delete i; return 0; }
    i->data.resize(i->hunk);
    return reinterpret_cast<jlong>(i);
}

JNI(jint, nativeUnit)(JNIEnv*, jobject, jlong at) { return jint(reinterpret_cast<Image*>(at)->unit); }

/** The block [index] of nativeUnit bytes, or null. */
JNI(jbyteArray, nativeRead)(JNIEnv* e, jobject, jlong at, jlong index) {
    auto* i = reinterpret_cast<Image*>(at);
    const uint64_t from = uint64_t(index) * i->unit;
    if (index < 0 || from + i->unit > i->size) return nullptr;
    const auto hunk = uint32_t(from / i->hunk);
    const auto inside = uint32_t(from % i->hunk);
    if (inside + i->unit > i->hunk) return nullptr;
    if (hunk != i->kept) {
        i->kept = UINT32_MAX;
        if (chd_read(i->file, hunk, i->data.data()) != CHDERR_NONE) return nullptr;
        i->kept = hunk;
    }
    jbyteArray out = e->NewByteArray(jsize(i->unit));
    if (out) e->SetByteArrayRegion(out, 0, jsize(i->unit), reinterpret_cast<const jbyte*>(i->data.data() + inside));
    return out;
}

JNI(void, nativeClose)(JNIEnv*, jobject, jlong at) {
    auto* i = reinterpret_cast<Image*>(at);
    chd_close(i->file);
    delete i;
}
