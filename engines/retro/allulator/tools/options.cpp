// Every setting of a console's core, as the core itself tells it: assets/retro/options_<console>.json. For the cores whose source is no
// plain list (tools/options.py reads those that are). It runs on a phone, with the core's library:
//
//   aarch64-linux-android33-clang++ -std=c++17 -static-libstdc++ -I ../host/libretro options.cpp -o options
//   adb push options lib<core>.so /data/local/tmp/ && adb shell /data/local/tmp/options /data/local/tmp/lib<core>.so > options_<console>.json
#include <dlfcn.h>
#include <unistd.h>

#include <cstdio>
#include <cstring>
#include <string>

#include "libretro.h"

namespace {

int count = 0;

std::string quoted(const char* text) {
    std::string s = "\"";
    for (const char* c = text ? text : ""; *c; c++) {
        if (*c == '"' || *c == '\\') s += '\\', s += *c;
        else if (*c == '\n') s += "\\n";
        else if (static_cast<unsigned char>(*c) >= 32) s += *c;
    }
    return s + '"';
}

const char* first(const char* a, const char* b) { return a && *a ? a : b ? b : ""; }

void print(const char* key, const char* title, const char* info, const char* group, const retro_core_option_value* values, const char* usual) {
    if (!values[0].value) return;
    printf("%s {\n  \"key\": %s,\n  \"title\": %s,\n  \"info\": %s,\n  \"group\": %s,\n  \"values\": [", count++ ? ",\n" : "", quoted(key).c_str(), quoted(title).c_str(), quoted(info).c_str(), quoted(group).c_str());
    bool there = false;
    for (int i = 0; i < RETRO_NUM_CORE_OPTION_VALUES_MAX && values[i].value; i++) {
        printf("%s\n   {\n    \"value\": %s,\n    \"label\": %s\n   }", i ? "," : "", quoted(values[i].value).c_str(), quoted(first(values[i].label, values[i].value)).c_str());
        there |= usual && !strcmp(usual, values[i].value);
    }
    if (usual && !there) fprintf(stderr, "%s: the usual value %s is not one of the values\n", key, usual);
    printf("\n  ],\n  \"default\": %s\n }", quoted(there ? usual : values[0].value).c_str());
}

bool environment(unsigned command, void* data) {
    switch (command) {
        case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION: *static_cast<unsigned*>(data) = 2; return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL: data = static_cast<retro_core_options_v2_intl*>(data)->us; [[fallthrough]];
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2:
            if (count) return true;   // some tell them again when more is known
            for (auto* o = static_cast<retro_core_options_v2*>(data)->definitions; o && o->key; o++)
                print(o->key, first(o->desc_categorized, o->desc), first(o->info_categorized, o->info), o->category_key, o->values, o->default_value);
            return true;
        case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
        case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY: *static_cast<const char**>(data) = "/data/local/tmp"; return true;
        case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: return true;
        default: return false;
    }
}

}  // namespace

int main(int n, char** args) {
    void* core = n > 1 ? dlopen(args[1], RTLD_NOW) : nullptr;
    if (!core) { fprintf(stderr, "%s\n", n > 1 ? dlerror() : "Which core?"); return 1; }
    printf("[\n");
    reinterpret_cast<void (*)(retro_environment_t)>(dlsym(core, "retro_set_environment"))(environment);
    if (!count) reinterpret_cast<void (*)()>(dlsym(core, "retro_init"))();
    if (!count) reinterpret_cast<bool (*)(const retro_game_info*)>(dlsym(core, "retro_load_game"))(nullptr);   // melonDS DS tells them only here
    printf("\n]\n");
    fprintf(stderr, "%d settings\n", count);
    fflush(stdout);
    _exit(count ? 0 : 1);
}
