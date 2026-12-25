// Allulator's own part of the PS Vita core: the controllers, and what its window and its library ask for. It is built in the place of upstream's
// android/jni/input_overlay.cpp, the touch buttons of its own app (vita3k/vita3k/CMakeLists.txt). The Java side is com.allulator.vita.VitaCore.
//
// The core reads controllers through SDL. Allulator reads the real ones itself, the same for every console, and hands them on as controllers
// that exist only inside SDL: one for each player, plugged in when that player presses something for the first time, the first one at the start.

#include <android/jni/android_state.h>
#include <archive.h>

#include <cheat/functions.h>
#include <ctrl/functions.h>
#include <io/state.h>
#include <kernel/state.h>
#include <renderer/state.h>
#include <touch/functions.h>
#include <util/log.h>

#include <SDL3/SDL_gamepad.h>
#include <SDL3/SDL_init.h>
#include <SDL3/SDL_joystick.h>
#include <SDL3/SDL_system.h>
#include <jni.h>

#include "../../../host/pace.h"

#include <array>
#include <mutex>
#include <string>
#include <utility>

namespace {

struct Pad {
    SDL_JoystickID id = 0;
    SDL_Joystick *joystick = nullptr;
};

std::mutex pads_mutex;
std::array<Pad, 4> pads;

jclass core_class = nullptr;
jmethodID rumble_method = nullptr;

// Our buttons by their bit (PadView.kt, Bit), then SDL's
constexpr std::pair<int, SDL_GamepadButton> buttons_map[] = {
    { 0, SDL_GAMEPAD_BUTTON_SOUTH }, { 1, SDL_GAMEPAD_BUTTON_WEST }, { 2, SDL_GAMEPAD_BUTTON_BACK }, { 3, SDL_GAMEPAD_BUTTON_START },
    { 4, SDL_GAMEPAD_BUTTON_DPAD_UP }, { 5, SDL_GAMEPAD_BUTTON_DPAD_DOWN }, { 6, SDL_GAMEPAD_BUTTON_DPAD_LEFT }, { 7, SDL_GAMEPAD_BUTTON_DPAD_RIGHT },
    { 8, SDL_GAMEPAD_BUTTON_EAST }, { 9, SDL_GAMEPAD_BUTTON_NORTH }, { 10, SDL_GAMEPAD_BUTTON_LEFT_SHOULDER }, { 11, SDL_GAMEPAD_BUTTON_RIGHT_SHOULDER },
    { 14, SDL_GAMEPAD_BUTTON_LEFT_STICK }, { 15, SDL_GAMEPAD_BUTTON_RIGHT_STICK }
};

// On the game's thread
bool rumble(void *port, Uint16 heavy, Uint16 light) {
    auto *env = static_cast<JNIEnv *>(SDL_GetAndroidJNIEnv());
    if (!env || !core_class || !rumble_method)
        return false;
    env->CallStaticVoidMethod(core_class, rumble_method, static_cast<jint>(reinterpret_cast<intptr_t>(port)), static_cast<jint>(heavy), static_cast<jint>(light));
    if (env->ExceptionCheck())
        env->ExceptionClear();
    return true;
}

// With pads_mutex held
bool plug_in(size_t port) {
    Pad &pad = pads[port];
    if (pad.joystick)
        return true;
    if (!SDL_WasInit(SDL_INIT_GAMEPAD))
        return false;

    SDL_VirtualJoystickDesc desc;
    SDL_INIT_INTERFACE(&desc);
    desc.type = SDL_JOYSTICK_TYPE_GAMEPAD;
    desc.naxes = SDL_GAMEPAD_AXIS_COUNT;
    desc.nbuttons = SDL_GAMEPAD_BUTTON_COUNT;
    desc.name = "Allulator";
    // The core knows controllers by what they are, and two that are the same would be one
    desc.product_id = static_cast<Uint16>(port + 1);
    desc.userdata = reinterpret_cast<void *>(static_cast<intptr_t>(port));
    desc.Rumble = rumble;

    pad.id = SDL_AttachVirtualJoystick(&desc);
    pad.joystick = pad.id ? SDL_OpenJoystick(pad.id) : nullptr;
    if (pad.joystick)
        return true;
    LOG_ERROR("Controller {} could not be plugged in: {}", port + 1, SDL_GetError());
    if (pad.id)
        SDL_DetachVirtualJoystick(pad.id);
    pad = {};
    return false;
}

} // namespace

void attach_overlay_virtual_controller() {
    const std::lock_guard lock(pads_mutex);
    plug_in(0);
}

// The session ends, and SDL with it
void detach_overlay_virtual_controller() {
    {
        const std::lock_guard lock(pads_mutex);
        for (Pad &pad : pads) {
            if (pad.joystick)
                SDL_CloseJoystick(pad.joystick);
            if (pad.id)
                SDL_DetachVirtualJoystick(pad.id);
            pad = {};
        }
    }
    auto *emuenv = get_emuenv();
    auto *controller = get_app_session_controller();
    if (emuenv && controller && controller->has_active_session() && SDL_WasInit(SDL_INIT_GAMEPAD))
        refresh_controllers(emuenv->ctrl, *emuenv);
}

extern "C" {

JNIEXPORT void JNICALL
Java_com_allulator_vita_VitaCore_bind(JNIEnv *env, jclass clazz) {
    if (core_class)
        return;
    rumble_method = env->GetStaticMethodID(clazz, "rumble", "(III)V");
    core_class = static_cast<jclass>(env->NewGlobalRef(clazz));
}

// On the game's thread, once SDL is there
JNIEXPORT void JNICALL
Java_com_allulator_vita_VitaCore_plugIn(JNIEnv *, jclass) {
    attach_overlay_virtual_controller();
}

// The sticks from -32767 to 32767, L2 and R2 from 0 to 32767
JNIEXPORT void JNICALL
Java_com_allulator_vita_VitaCore_pad(JNIEnv *, jclass, jint port, jint buttons, jint lx, jint ly, jint rx, jint ry, jint l2, jint r2) {
    if (port < 0 || port >= static_cast<jint>(pads.size()))
        return;
    const std::lock_guard lock(pads_mutex);
    const bool used = buttons || lx || ly || rx || ry || l2 || r2;
    if (!pads[port].joystick && (!used || !plug_in(port)))
        return;

    SDL_Joystick *joystick = pads[port].joystick;
    for (const auto &[bit, button] : buttons_map)
        SDL_SetJoystickVirtualButton(joystick, button, (buttons >> bit) & 1);
    const auto axis = [joystick](SDL_GamepadAxis which, int value) {
        SDL_SetJoystickVirtualAxis(joystick, which, static_cast<Sint16>(std::clamp(value, -32768, 32767)));
    };
    axis(SDL_GAMEPAD_AXIS_LEFTX, lx);
    axis(SDL_GAMEPAD_AXIS_LEFTY, ly);
    axis(SDL_GAMEPAD_AXIS_RIGHTX, rx);
    axis(SDL_GAMEPAD_AXIS_RIGHTY, ry);
    // At rest a trigger is at its lowest
    axis(SDL_GAMEPAD_AXIS_LEFT_TRIGGER, l2 * 2 - 32768);
    axis(SDL_GAMEPAD_AXIS_RIGHT_TRIGGER, r2 * 2 - 32768);
}

// Whether a finger on the picture is one on the back of the console
JNIEXPORT void JNICALL
Java_com_allulator_vita_VitaCore_back(JNIEnv *, jclass, jboolean on) {
    if (auto *emuenv = get_emuenv())
        set_rear_touchscreen(emuenv->touch, on == JNI_TRUE);
}

JNIEXPORT jint JNICALL
Java_com_allulator_vita_VitaCore_fps(JNIEnv *, jclass) {
    auto *emuenv = get_emuenv();
    return emuenv ? static_cast<jint>(emuenv->fps) : 0;
}

JNIEXPORT jboolean JNICALL
Java_com_allulator_vita_VitaCore_running(JNIEnv *, jclass) {
    auto *controller = get_app_session_controller();
    if (!controller || !controller->is_running())
        return JNI_FALSE;
    // The busy threads stay off the small cores, as with the other consoles. The process ends with the game, and this with it
    static auto *pace = new retro::Pace;
    pace->start();
    return JNI_TRUE;
}

// Only while a game runs
JNIEXPORT jstring JNICALL
Java_com_allulator_vita_VitaCore_gpu(JNIEnv *env, jclass) {
    auto *emuenv = get_emuenv();
    auto *controller = get_app_session_controller();
    if (!emuenv || !controller || !controller->is_running() || !emuenv->renderer)
        return env->NewStringUTF("");
    return env->NewStringUTF(std::string(emuenv->renderer->get_gpu_name()).c_str());
}

// Whether the game's file of cheats counts. A running game gets the ones that are in it now.
JNIEXPORT void JNICALL
Java_com_allulator_vita_VitaCore_cheats(JNIEnv *, jclass, jboolean on) {
    auto *emuenv = get_emuenv();
    auto *controller = get_app_session_controller();
    if (!emuenv)
        return;
    emuenv->cfg.enable_cheats = on == JNI_TRUE;
    if (!controller || !controller->is_running())
        return;
    const cheat::JitInvalidate invalidate_jit = [emuenv](uint32_t address, size_t size) { emuenv->kernel.invalidate_jit_cache(address, size); };
    if (on)
        cheat::reload(emuenv->cheat, emuenv->cheat_path, emuenv->io.title_id, emuenv->mem, invalidate_jit);
    cheat::set_enabled(emuenv->cheat, on == JNI_TRUE, emuenv->mem, invalidate_jit);
}

// A game that is a folder, not an archive. How many parts of it were installed: the game, an update, extra content.
JNIEXPORT jint JNICALL
Java_com_allulator_vita_VitaCore_installFolder(JNIEnv *env, jclass, jstring path) {
    auto *emuenv = get_emuenv();
    if (!emuenv)
        return 0;
    const auto installed = install_contents(*emuenv, fs::path(jstring_to_string(env, path)));
    if (installed)
        app::scan_apps(*emuenv);
    return static_cast<jint>(installed);
}

} // extern "C"
