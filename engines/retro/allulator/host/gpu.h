// The picture of a console game: the Vulkan device it is drawn with, and the way from the core's image to the phone's screen.
#pragma once

#include <android/native_window.h>
#include <atomic>
#include <mutex>
#include <string>
#include <vector>

#define VK_NO_PROTOTYPES
#define VK_USE_PLATFORM_ANDROID_KHR
#include "libretro.h"
#include "libretro_vulkan.h"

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
};

/** The picture's place in the window, in pixels. */
struct Rect { float x = 0, y = 0, w = 0, h = 0; };

class Gpu {
public:
    /** @param handle an open libvulkan (adrenotools), or null for the phone's own */
    bool load(void* handle);

    /** The device: made by the core when it draws with Vulkan ([negotiation]), else by the host. */
    bool open(ANativeWindow* window, const retro_hw_render_context_negotiation_interface_vulkan* negotiation);

    /** What a core that draws with Vulkan gets from the host. */
    const retro_hw_render_interface_vulkan* interface() const { return &hw_; }

    /** Another window, or null while there is none. The device stays. */
    void window(ANativeWindow* window);
    bool hasWindow() const { return swapchain_ != VK_NULL_HANDLE; }

    /** The next picture. [pixels] is null when the core drew it into the image it named (set_image). */
    void frame(const void* pixels, unsigned width, unsigned height, size_t pitch, retro_pixel_format format, float aspect, const Look& look);
    /** The last picture once more, after a change of the window or of the look. */
    void again(const Look& look);

    Rect picture() const { return rect_; }
    void idle();

    const std::string& error() const { return error_; }
    const std::string& name() const { return name_; }

private:
    static constexpr unsigned FRAMES = 3;

    struct Frame {
        VkFence fence = VK_NULL_HANDLE;
        VkSemaphore acquired = VK_NULL_HANDLE;
        VkCommandPool pool = VK_NULL_HANDLE;
        VkCommandBuffer commands = VK_NULL_HANDLE;
        VkDescriptorSet set = VK_NULL_HANDLE;
        // the core's own pixels, on their way to the texture
        VkBuffer staging = VK_NULL_HANDLE;
        VkDeviceMemory stagingMemory = VK_NULL_HANDLE;
        void* mapped = nullptr;
        size_t stagingSize = 0;
    };

    bool fail(const char* what, VkResult r = VK_SUCCESS);
    bool makeInstance(const VkApplicationInfo* app);
    bool pickGpu();
    bool makeDevice(const retro_hw_render_context_negotiation_interface_vulkan* negotiation);
    bool ownDevice(retro_vulkan_context* context);
    bool makeObjects();
    bool makeSwapchain();
    void dropSwapchain();
    bool makePipeline(VkFormat format);
    void present(bool upload, const void* pixels, size_t pitch, retro_pixel_format format, const Look& look);
    bool uploadTo(Frame& f, const void* pixels, size_t pitch, retro_pixel_format format);
    uint32_t memoryType(uint32_t bits, VkMemoryPropertyFlags want) const;
    Rect place(const Look& look) const;
    void waitFrame(unsigned index);

    // retro_hw_render_interface_vulkan
    static void setImage(void* self, const retro_vulkan_image* image, uint32_t count, const VkSemaphore* semaphores, uint32_t family);
    static uint32_t syncIndex(void* self);
    static uint32_t syncMask(void* self);
    static void setCommands(void* self, uint32_t count, const VkCommandBuffer* commands);
    static void waitSync(void* self);
    static void lockQueue(void* self);
    static void unlockQueue(void* self);
    static void setSignal(void* self, VkSemaphore semaphore);

    void* library_ = nullptr;
    std::string error_, name_;
    ANativeWindow* window_ = nullptr;

    VkInstance instance_ = VK_NULL_HANDLE;
    VkPhysicalDevice gpu_ = VK_NULL_HANDLE;
    VkPhysicalDeviceMemoryProperties memory_{};
    VkDevice device_ = VK_NULL_HANDLE;
    VkQueue queue_ = VK_NULL_HANDLE, presentQueue_ = VK_NULL_HANDLE;
    uint32_t family_ = 0, presentFamily_ = 0;
    std::mutex queueLock_;

    VkSurfaceKHR surface_ = VK_NULL_HANDLE;
    VkSwapchainKHR swapchain_ = VK_NULL_HANDLE;
    VkFormat format_ = VK_FORMAT_UNDEFINED;
    VkExtent2D extent_{};
    std::vector<VkImage> images_;
    std::vector<VkImageView> views_;
    std::vector<VkFramebuffer> framebuffers_;
    std::vector<VkSemaphore> rendered_;

    VkRenderPass pass_ = VK_NULL_HANDLE;
    VkDescriptorSetLayout setLayout_ = VK_NULL_HANDLE;
    VkPipelineLayout layout_ = VK_NULL_HANDLE;
    VkPipeline pipeline_ = VK_NULL_HANDLE;
    VkFormat pipelineFormat_ = VK_FORMAT_UNDEFINED;
    VkDescriptorPool pool_ = VK_NULL_HANDLE;
    VkSampler linear_ = VK_NULL_HANDLE, nearest_ = VK_NULL_HANDLE;
    Frame frames_[FRAMES];
    std::atomic<unsigned> index_{0};

    // the core's own pixels
    VkImage texture_ = VK_NULL_HANDLE;
    VkDeviceMemory textureMemory_ = VK_NULL_HANDLE;
    VkImageView textureView_ = VK_NULL_HANDLE;
    unsigned textureWidth_ = 0, textureHeight_ = 0;

    // the picture that is shown
    std::mutex imageLock_;
    retro_vulkan_image image_{};
    bool hasImage_ = false;
    std::vector<VkSemaphore> waits_;
    std::vector<VkCommandBuffer> commands_;
    VkSemaphore signal_ = VK_NULL_HANDLE;
    bool software_ = false;
    unsigned width_ = 0, height_ = 0;
    float aspect_ = 4.0f / 3.0f;
    Rect rect_;

    retro_hw_render_interface_vulkan hw_{};
};

}  // namespace retro
