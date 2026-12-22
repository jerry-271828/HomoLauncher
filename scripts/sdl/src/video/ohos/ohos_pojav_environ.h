/*
 * PojavLauncher shared-state ABI, adapted from the Harmomeow SDL OHOS driver.
 * The layout mirrors PojavLauncher app's environ/environ.h (aarch64).
 */
#ifndef OHOS_POJAV_ENVIRON_H
#define OHOS_POJAV_ENVIRON_H

#include <stddef.h>
#include <stdint.h>
#include <stdatomic.h>

#ifdef __cplusplus
extern "C" {
#endif

#define POJAV_RING_CAPACITY 8000

enum {
    POJAV_EV_CHAR = 1000,
    POJAV_EV_CHAR_MODS = 1001,
    POJAV_EV_CURSOR_ENTER = 1002,
    POJAV_EV_KEY = 1005,
    POJAV_EV_MOUSE_BUTTON = 1006,
    POJAV_EV_SCROLL = 1007,

    POJAV_STATE_BYTES = 0x27248
};

typedef struct {
    int type;
    int i1;
    int i2;
    int i3;
    int i4;
} PojavInputEvent;

typedef void (*PojavInvokeCharFn)(void *window, unsigned int codepoint);
typedef void (*PojavInvokeCharModsFn)(void *window, unsigned int codepoint, int mods);
typedef void (*PojavInvokeCursorEnterFn)(void *window, int entered);
typedef void (*PojavInvokeCursorPosFn)(void *window, double xpos, double ypos);
typedef void (*PojavInvokeKeyFn)(void *window, int key, int scancode, int action, int mods);
typedef void (*PojavInvokeMouseButtonFn)(void *window, int button, int action, int mods);
typedef void (*PojavInvokeScrollFn)(void *window, double xoffset, double yoffset);

typedef struct {
    unsigned char buttons[15];
    float axes[6];
} PojavGamepadState;

struct pojav_environ_s {
    /* 0x000 */ void *pojavWindow;
    /* 0x008 */ void *mainWindowBundle;
    /* 0x010 */ int config_renderer;
    /* 0x014 */ unsigned char force_vsync;
    /* 0x018 */ atomic_size_t eventCounter;
    /* 0x020 */ PojavInputEvent events[POJAV_RING_CAPACITY];
    /* 0x27120 */ size_t outEventIndex;
    /* 0x27128 */ size_t outTargetIndex;
    /* 0x27130 */ size_t inEventIndex;
    /* 0x27138 */ size_t inEventCount;
    /* 0x27140 */ double cursorX;
    /* 0x27148 */ double cursorY;
    /* 0x27150 */ double cLastX;
    /* 0x27158 */ double cLastY;
    /* 0x27160 */ void *method_accessAndroidClipboard;
    /* 0x27168 */ void *method_onGrabStateChanged;
    /* 0x27170 */ void *method_onDirectInputEnable;
    /* 0x27178 */ void *method_glftSetWindowAttrib;
    /* 0x27180 */ void *method_internalWindowSizeChanged;
    /* 0x27188 */ void *method_internalChangeMonitorSize;
    /* 0x27190 */ void *bridgeClazz;
    /* 0x27198 */ void *vmGlfwClass;
    /* 0x271a0 */ unsigned char isGrabbing;
    /* 0x271a8 */ unsigned char *keyDownBuffer;
    /* 0x271b0 */ unsigned char *mouseDownBuffer;
    /* 0x271b8 */ void *runtimeJavaVMPtr;
    /* 0x271c0 */ void *glfwThreadVmEnv;
    /* 0x271c8 */ void *dalvikJavaVMPtr;
    /* 0x271d0 */ int64_t showingWindow;
    /* 0x271d8 */ unsigned char isInputReady;
    /* 0x271d9 */ unsigned char isCursorEntered;
    /* 0x271da */ unsigned char isUseStackQueueCall;
    /* 0x271db */ unsigned char shouldUpdateMouse;
    /* 0x271dc */ unsigned char shouldUpdateMonitorSize;
    /* 0x271dd */ unsigned char monitorSizeConsumed;
    /* 0x271e0 */ int savedWidth;
    /* 0x271e4 */ int savedHeight;
    /* 0x271e8 */ PojavGamepadState gamepadState;
    /* 0x27210 */ PojavInvokeCharFn GLFW_invoke_Char;
    /* 0x27218 */ PojavInvokeCharModsFn GLFW_invoke_CharMods;
    /* 0x27220 */ PojavInvokeCursorEnterFn GLFW_invoke_CursorEnter;
    /* 0x27228 */ PojavInvokeCursorPosFn GLFW_invoke_CursorPos;
    /* 0x27230 */ PojavInvokeKeyFn GLFW_invoke_Key;
    /* 0x27238 */ PojavInvokeMouseButtonFn GLFW_invoke_MouseButton;
    /* 0x27240 */ PojavInvokeScrollFn GLFW_invoke_Scroll;
};

typedef char ohos_pojav_environ_size_check[sizeof(struct pojav_environ_s) == POJAV_STATE_BYTES ? 1 : -1];
typedef char ohos_pojav_environ_grab_check[offsetof(struct pojav_environ_s, isGrabbing) == 0x271a0 ? 1 : -1];
typedef char ohos_pojav_environ_size_offset_check[offsetof(struct pojav_environ_s, savedWidth) == 0x271e0 ? 1 : -1];
typedef char ohos_pojav_environ_callback_check[offsetof(struct pojav_environ_s, GLFW_invoke_Char) == 0x27210 ? 1 : -1];

#ifdef __cplusplus
}
#endif

#endif
