#include "gpu.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <dlfcn.h>

#include "log.h"
#include "picture.frag.h"
#include "picture.vert.h"

// Every Vulkan function comes from the library that was opened: it may be another driver than the phone's own.
#define GLOBAL_FUNCTIONS(X) X(vkCreateInstance) X(vkEnumerateInstanceVersion)
#define INSTANCE_FUNCTIONS(X) \
    X(vkEnumeratePhysicalDevices) X(vkGetPhysicalDeviceProperties) X(vkGetPhysicalDeviceMemoryProperties) \
    X(vkGetPhysicalDeviceQueueFamilyProperties) X(vkGetPhysicalDeviceSurfaceSupportKHR) X(vkGetPhysicalDeviceSurfaceCapabilitiesKHR) \
    X(vkGetPhysicalDeviceSurfaceFormatsKHR) X(vkGetPhysicalDeviceSurfacePresentModesKHR) X(vkCreateAndroidSurfaceKHR) X(vkDestroySurfaceKHR) \
    X(vkCreateDevice) X(vkGetDeviceProcAddr)
#define DEVICE_FUNCTIONS(X) \
    X(vkGetDeviceQueue) X(vkDeviceWaitIdle) X(vkQueueSubmit) X(vkQueuePresentKHR) X(vkCreateSwapchainKHR) X(vkDestroySwapchainKHR) \
    X(vkGetSwapchainImagesKHR) X(vkAcquireNextImageKHR) X(vkCreateImageView) X(vkDestroyImageView) X(vkCreateRenderPass) X(vkDestroyRenderPass) \
    X(vkCreateFramebuffer) X(vkDestroyFramebuffer) X(vkCreateShaderModule) X(vkDestroyShaderModule) X(vkCreateDescriptorSetLayout) \
    X(vkCreatePipelineLayout) X(vkCreateGraphicsPipelines) X(vkDestroyPipeline) X(vkCreateDescriptorPool) X(vkAllocateDescriptorSets) \
    X(vkUpdateDescriptorSets) X(vkCreateSampler) X(vkCreateFence) X(vkWaitForFences) X(vkResetFences) X(vkCreateSemaphore) X(vkDestroySemaphore) \
    X(vkCreateCommandPool) X(vkResetCommandPool) X(vkAllocateCommandBuffers) X(vkBeginCommandBuffer) X(vkEndCommandBuffer) \
    X(vkCmdPipelineBarrier) X(vkCmdBeginRenderPass) X(vkCmdEndRenderPass) X(vkCmdBindPipeline) X(vkCmdBindDescriptorSets) X(vkCmdPushConstants) \
    X(vkCmdSetViewport) X(vkCmdSetScissor) X(vkCmdDraw) X(vkCmdCopyBufferToImage) X(vkCreateBuffer) X(vkDestroyBuffer) \
    X(vkGetBufferMemoryRequirements) X(vkBindBufferMemory) X(vkCreateImage) X(vkDestroyImage) X(vkGetImageMemoryRequirements) X(vkBindImageMemory) \
    X(vkAllocateMemory) X(vkFreeMemory) X(vkMapMemory)

namespace retro {
namespace {

#define DECLARE(name) PFN_##name name = nullptr;
PFN_vkGetInstanceProcAddr vkGetInstanceProcAddr = nullptr;
GLOBAL_FUNCTIONS(DECLARE)
INSTANCE_FUNCTIONS(DECLARE)
DEVICE_FUNCTIONS(DECLARE)
#undef DECLARE

struct Push { float source[2], target[2]; int32_t filter; float lines; };

/** A core that hangs with the GPU must not hang the window with it. */
constexpr uint64_t PATIENCE_NS = 2'000'000'000;

}  // namespace

bool Gpu::fail(const char* what, VkResult r) {
    error_ = what;
    if (r != VK_SUCCESS) error_ += " (" + std::to_string(r) + ")";
    LOGE("gpu: %s", error_.c_str());
    return false;
}

bool Gpu::load(void* handle) {
    library_ = handle ? handle : dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (!library_) return fail("Vulkan could not be opened");
    vkGetInstanceProcAddr = reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(library_, "vkGetInstanceProcAddr"));
    if (!vkGetInstanceProcAddr) return fail("Vulkan could not be opened");
#define LOAD(name) name = reinterpret_cast<PFN_##name>(vkGetInstanceProcAddr(VK_NULL_HANDLE, #name));
    GLOBAL_FUNCTIONS(LOAD)
#undef LOAD
    return vkCreateInstance || fail("Vulkan has no instance");
}

bool Gpu::open(ANativeWindow* window, const retro_hw_render_context_negotiation_interface_vulkan* negotiation) {
    window_ = window;
    if (window_) ANativeWindow_acquire(window_);
    const VkApplicationInfo* app = negotiation && negotiation->get_application_info ? negotiation->get_application_info() : nullptr;
    if (!makeInstance(app) || !pickGpu()) return false;
    if (window_) {
        VkAndroidSurfaceCreateInfoKHR info{VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR};
        info.window = window_;
        const VkResult r = vkCreateAndroidSurfaceKHR(instance_, &info, nullptr, &surface_);
        if (r != VK_SUCCESS) return fail("The screen could not be opened", r);
    }
    if (!makeDevice(negotiation) || !makeObjects()) return false;
    if (surface_ && !makeSwapchain()) return false;

    hw_.interface_type = RETRO_HW_RENDER_INTERFACE_VULKAN;
    hw_.interface_version = RETRO_HW_RENDER_INTERFACE_VULKAN_VERSION;
    hw_.handle = this;
    hw_.instance = instance_;
    hw_.gpu = gpu_;
    hw_.device = device_;
    hw_.get_device_proc_addr = vkGetDeviceProcAddr;
    hw_.get_instance_proc_addr = vkGetInstanceProcAddr;
    hw_.queue = queue_;
    hw_.queue_index = family_;
    hw_.set_image = setImage;
    hw_.get_sync_index = syncIndex;
    hw_.get_sync_index_mask = syncMask;
    hw_.set_command_buffers = setCommands;
    hw_.wait_sync_index = waitSync;
    hw_.lock_queue = lockQueue;
    hw_.unlock_queue = unlockQueue;
    hw_.set_signal_semaphore = setSignal;
    return true;
}

bool Gpu::makeInstance(const VkApplicationInfo* wanted) {
    VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
    if (wanted) app = *wanted;
    uint32_t most = VK_API_VERSION_1_0;
    if (vkEnumerateInstanceVersion) vkEnumerateInstanceVersion(&most);
    app.apiVersion = std::min(std::max<uint32_t>(app.apiVersion, VK_API_VERSION_1_1), most);
    const char* extensions[] = {VK_KHR_SURFACE_EXTENSION_NAME, VK_KHR_ANDROID_SURFACE_EXTENSION_NAME};
    VkInstanceCreateInfo info{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
    info.pApplicationInfo = &app;
    info.enabledExtensionCount = 2;
    info.ppEnabledExtensionNames = extensions;
    const VkResult r = vkCreateInstance(&info, nullptr, &instance_);
    if (r != VK_SUCCESS) return fail("The GPU driver did not start", r);
#define LOAD(name) name = reinterpret_cast<PFN_##name>(vkGetInstanceProcAddr(instance_, #name)); if (!name) return fail("The GPU driver has no " #name);
    INSTANCE_FUNCTIONS(LOAD)
#undef LOAD
    return true;
}

bool Gpu::pickGpu() {
    uint32_t n = 0;
    vkEnumeratePhysicalDevices(instance_, &n, nullptr);
    std::vector<VkPhysicalDevice> all(n);
    if (n) vkEnumeratePhysicalDevices(instance_, &n, all.data());
    if (!n) return fail("The GPU driver found no GPU");
    gpu_ = all[0];
    return true;
}

bool Gpu::ownDevice(retro_vulkan_context* context) {
    uint32_t n = 0;
    vkGetPhysicalDeviceQueueFamilyProperties(gpu_, &n, nullptr);
    std::vector<VkQueueFamilyProperties> families(n);
    vkGetPhysicalDeviceQueueFamilyProperties(gpu_, &n, families.data());
    uint32_t family = n;
    for (uint32_t i = 0; i < n && family == n; i++) {
        VkBool32 shows = VK_TRUE;
        if (surface_) vkGetPhysicalDeviceSurfaceSupportKHR(gpu_, i, surface_, &shows);
        if ((families[i].queueFlags & VK_QUEUE_GRAPHICS_BIT) && shows) family = i;
    }
    if (family == n) return fail("The GPU has no queue that draws to the screen");
    const float priority = 1;
    VkDeviceQueueCreateInfo queue{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
    queue.queueFamilyIndex = family;
    queue.queueCount = 1;
    queue.pQueuePriorities = &priority;
    const char* extensions[] = {VK_KHR_SWAPCHAIN_EXTENSION_NAME};
    VkDeviceCreateInfo info{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};
    info.queueCreateInfoCount = 1;
    info.pQueueCreateInfos = &queue;
    info.enabledExtensionCount = 1;
    info.ppEnabledExtensionNames = extensions;
    const VkResult r = vkCreateDevice(gpu_, &info, nullptr, &context->device);
    if (r != VK_SUCCESS) return fail("The GPU could not be opened", r);
    context->gpu = gpu_;
    auto getQueue = reinterpret_cast<PFN_vkGetDeviceQueue>(vkGetDeviceProcAddr(context->device, "vkGetDeviceQueue"));
    getQueue(context->device, family, 0, &context->queue);
    context->queue_family_index = family;
    context->presentation_queue = context->queue;
    context->presentation_queue_family_index = family;
    return true;
}

bool Gpu::makeDevice(const retro_hw_render_context_negotiation_interface_vulkan* negotiation) {
    retro_vulkan_context context{};
    if (negotiation && negotiation->create_device) {
        const char* extensions[] = {VK_KHR_SWAPCHAIN_EXTENSION_NAME};
        const VkPhysicalDeviceFeatures none{};
        if (!negotiation->create_device(&context, instance_, gpu_, surface_, vkGetInstanceProcAddr, extensions, 1, nullptr, 0, &none))
            return fail("The game's graphics could not start on this GPU");
    } else if (!ownDevice(&context)) {
        return false;
    }
    gpu_ = context.gpu;
    device_ = context.device;
    queue_ = context.queue;
    family_ = context.queue_family_index;
    presentQueue_ = context.presentation_queue ? context.presentation_queue : queue_;
    presentFamily_ = context.presentation_queue ? context.presentation_queue_family_index : family_;
    VkPhysicalDeviceProperties about{};
    vkGetPhysicalDeviceProperties(gpu_, &about);
    vkGetPhysicalDeviceMemoryProperties(gpu_, &memory_);
    name_ = about.deviceName;
    LOGI("gpu: %s, Vulkan %u.%u.%u, driver %x", about.deviceName, VK_API_VERSION_MAJOR(about.apiVersion), VK_API_VERSION_MINOR(about.apiVersion),
         VK_API_VERSION_PATCH(about.apiVersion), about.driverVersion);
#define LOAD(name) name = reinterpret_cast<PFN_##name>(vkGetDeviceProcAddr(device_, #name)); if (!name) return fail("The GPU driver has no " #name);
    DEVICE_FUNCTIONS(LOAD)
#undef LOAD
    return true;
}

bool Gpu::makeObjects() {
    VkDescriptorSetLayoutBinding binding{};
    binding.descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
    binding.descriptorCount = 1;
    binding.stageFlags = VK_SHADER_STAGE_FRAGMENT_BIT;
    VkDescriptorSetLayoutCreateInfo set{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};
    set.bindingCount = 1;
    set.pBindings = &binding;
    VkResult r = vkCreateDescriptorSetLayout(device_, &set, nullptr, &setLayout_);
    if (r != VK_SUCCESS) return fail("No descriptor layout", r);

    const VkPushConstantRange push{VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(Push)};
    VkPipelineLayoutCreateInfo layout{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
    layout.setLayoutCount = 1;
    layout.pSetLayouts = &setLayout_;
    layout.pushConstantRangeCount = 1;
    layout.pPushConstantRanges = &push;
    if ((r = vkCreatePipelineLayout(device_, &layout, nullptr, &layout_)) != VK_SUCCESS) return fail("No pipeline layout", r);

    const VkDescriptorPoolSize size{VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, FRAMES};
    VkDescriptorPoolCreateInfo pool{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};
    pool.maxSets = FRAMES;
    pool.poolSizeCount = 1;
    pool.pPoolSizes = &size;
    if ((r = vkCreateDescriptorPool(device_, &pool, nullptr, &pool_)) != VK_SUCCESS) return fail("No descriptor pool", r);

    VkSamplerCreateInfo sampler{VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO};
    sampler.addressModeU = sampler.addressModeV = sampler.addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    sampler.magFilter = sampler.minFilter = VK_FILTER_LINEAR;
    if ((r = vkCreateSampler(device_, &sampler, nullptr, &linear_)) != VK_SUCCESS) return fail("No sampler", r);
    sampler.magFilter = sampler.minFilter = VK_FILTER_NEAREST;
    if ((r = vkCreateSampler(device_, &sampler, nullptr, &nearest_)) != VK_SUCCESS) return fail("No sampler", r);

    for (Frame& f : frames_) {
        VkFenceCreateInfo fence{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
        fence.flags = VK_FENCE_CREATE_SIGNALED_BIT;
        if ((r = vkCreateFence(device_, &fence, nullptr, &f.fence)) != VK_SUCCESS) return fail("No fence", r);
        const VkSemaphoreCreateInfo semaphore{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
        if ((r = vkCreateSemaphore(device_, &semaphore, nullptr, &f.acquired)) != VK_SUCCESS) return fail("No semaphore", r);
        VkCommandPoolCreateInfo commands{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
        commands.queueFamilyIndex = family_;
        if ((r = vkCreateCommandPool(device_, &commands, nullptr, &f.pool)) != VK_SUCCESS) return fail("No command pool", r);
        VkCommandBufferAllocateInfo buffer{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
        buffer.commandPool = f.pool;
        buffer.commandBufferCount = 1;
        if ((r = vkAllocateCommandBuffers(device_, &buffer, &f.commands)) != VK_SUCCESS) return fail("No command buffer", r);
        VkDescriptorSetAllocateInfo sets{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};
        sets.descriptorPool = pool_;
        sets.descriptorSetCount = 1;
        sets.pSetLayouts = &setLayout_;
        if ((r = vkAllocateDescriptorSets(device_, &sets, &f.set)) != VK_SUCCESS) return fail("No descriptor set", r);
    }
    return true;
}

bool Gpu::makePipeline(VkFormat format) {
    if (pipeline_ && pipelineFormat_ == format) return true;
    if (pipeline_) { vkDestroyPipeline(device_, pipeline_, nullptr); pipeline_ = VK_NULL_HANDLE; }
    if (pass_) { vkDestroyRenderPass(device_, pass_, nullptr); pass_ = VK_NULL_HANDLE; }

    VkAttachmentDescription color{};
    color.format = format;
    color.samples = VK_SAMPLE_COUNT_1_BIT;
    color.loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR;
    color.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
    color.stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE;
    color.stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
    color.finalLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
    const VkAttachmentReference ref{0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
    VkSubpassDescription sub{};
    sub.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
    sub.colorAttachmentCount = 1;
    sub.pColorAttachments = &ref;
    VkSubpassDependency wait{};
    wait.srcSubpass = VK_SUBPASS_EXTERNAL;
    wait.srcStageMask = wait.dstStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    wait.dstAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
    VkRenderPassCreateInfo pass{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO};
    pass.attachmentCount = 1;
    pass.pAttachments = &color;
    pass.subpassCount = 1;
    pass.pSubpasses = &sub;
    pass.dependencyCount = 1;
    pass.pDependencies = &wait;
    VkResult r = vkCreateRenderPass(device_, &pass, nullptr, &pass_);
    if (r != VK_SUCCESS) return fail("No render pass", r);

    VkShaderModule modules[2]{};
    VkShaderModuleCreateInfo code{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
    code.codeSize = sizeof(picture_vert);
    code.pCode = picture_vert;
    if ((r = vkCreateShaderModule(device_, &code, nullptr, &modules[0])) != VK_SUCCESS) return fail("No shader", r);
    code.codeSize = sizeof(picture_frag);
    code.pCode = picture_frag;
    if ((r = vkCreateShaderModule(device_, &code, nullptr, &modules[1])) != VK_SUCCESS) return fail("No shader", r);
    VkPipelineShaderStageCreateInfo stages[2]{};
    for (int i = 0; i < 2; i++) {
        stages[i].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
        stages[i].stage = i ? VK_SHADER_STAGE_FRAGMENT_BIT : VK_SHADER_STAGE_VERTEX_BIT;
        stages[i].module = modules[i];
        stages[i].pName = "main";
    }
    const VkPipelineVertexInputStateCreateInfo vertex{VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
    VkPipelineInputAssemblyStateCreateInfo assembly{VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO};
    assembly.topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;
    VkPipelineViewportStateCreateInfo viewport{VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO};
    viewport.viewportCount = viewport.scissorCount = 1;
    VkPipelineRasterizationStateCreateInfo raster{VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO};
    raster.cullMode = VK_CULL_MODE_NONE;
    raster.lineWidth = 1;
    VkPipelineMultisampleStateCreateInfo samples{VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO};
    samples.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;
    VkPipelineColorBlendAttachmentState blend{};
    blend.colorWriteMask = 0xF;
    VkPipelineColorBlendStateCreateInfo blending{VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO};
    blending.attachmentCount = 1;
    blending.pAttachments = &blend;
    const VkDynamicState moving[] = {VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR};
    VkPipelineDynamicStateCreateInfo dynamic{VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO};
    dynamic.dynamicStateCount = 2;
    dynamic.pDynamicStates = moving;
    VkGraphicsPipelineCreateInfo info{VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO};
    info.stageCount = 2;
    info.pStages = stages;
    info.pVertexInputState = &vertex;
    info.pInputAssemblyState = &assembly;
    info.pViewportState = &viewport;
    info.pRasterizationState = &raster;
    info.pMultisampleState = &samples;
    info.pColorBlendState = &blending;
    info.pDynamicState = &dynamic;
    info.layout = layout_;
    info.renderPass = pass_;
    r = vkCreateGraphicsPipelines(device_, VK_NULL_HANDLE, 1, &info, nullptr, &pipeline_);
    for (VkShaderModule m : modules) vkDestroyShaderModule(device_, m, nullptr);
    if (r != VK_SUCCESS) return fail("No pipeline", r);
    pipelineFormat_ = format;
    return true;
}

// ---- the window ----

bool Gpu::makeSwapchain() {
    VkSurfaceCapabilitiesKHR can{};
    VkResult r = vkGetPhysicalDeviceSurfaceCapabilitiesKHR(gpu_, surface_, &can);
    if (r != VK_SUCCESS) return fail("The screen cannot be drawn to", r);
    uint32_t n = 0;
    vkGetPhysicalDeviceSurfaceFormatsKHR(gpu_, surface_, &n, nullptr);
    std::vector<VkSurfaceFormatKHR> formats(n);
    vkGetPhysicalDeviceSurfaceFormatsKHR(gpu_, surface_, &n, formats.data());
    if (!n) return fail("The screen has no colour format");
    VkSurfaceFormatKHR format = formats[0];
    for (const VkSurfaceFormatKHR& f : formats)
        if ((f.format == VK_FORMAT_R8G8B8A8_UNORM || f.format == VK_FORMAT_B8G8R8A8_UNORM) && f.colorSpace == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR) { format = f; break; }
    vkGetPhysicalDeviceSurfacePresentModesKHR(gpu_, surface_, &n, nullptr);
    std::vector<VkPresentModeKHR> modes(n);
    vkGetPhysicalDeviceSurfacePresentModesKHR(gpu_, surface_, &n, modes.data());
    // The host's own clock paces the game: the newest picture is what the screen should take, and a queue would only make it late.
    const VkPresentModeKHR mode = std::find(modes.begin(), modes.end(), VK_PRESENT_MODE_MAILBOX_KHR) != modes.end() ? VK_PRESENT_MODE_MAILBOX_KHR : VK_PRESENT_MODE_FIFO_KHR;

    extent_ = can.currentExtent;
    if (extent_.width == UINT32_MAX) extent_ = {uint32_t(ANativeWindow_getWidth(window_)), uint32_t(ANativeWindow_getHeight(window_))};
    if (!extent_.width || !extent_.height) return fail("The window has no size yet");
    uint32_t count = std::max(can.minImageCount + 1, 3u);
    if (can.maxImageCount) count = std::min(count, can.maxImageCount);

    VkSwapchainCreateInfoKHR info{VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR};
    info.surface = surface_;
    info.minImageCount = count;
    info.imageFormat = format.format;
    info.imageColorSpace = format.colorSpace;
    info.imageExtent = extent_;
    info.imageArrayLayers = 1;
    info.imageUsage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
    const uint32_t families[] = {family_, presentFamily_};
    if (family_ != presentFamily_) {
        info.imageSharingMode = VK_SHARING_MODE_CONCURRENT;
        info.queueFamilyIndexCount = 2;
        info.pQueueFamilyIndices = families;
    }
    // Android turns the picture itself then. The window's own size is the one that is drawn.
    info.preTransform = (can.supportedTransforms & VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR) ? VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR : can.currentTransform;
    info.compositeAlpha = (can.supportedCompositeAlpha & VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR) ? VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR : VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR;
    info.presentMode = mode;
    info.clipped = VK_TRUE;
    if ((r = vkCreateSwapchainKHR(device_, &info, nullptr, &swapchain_)) != VK_SUCCESS) return fail("The screen could not be opened", r);
    format_ = format.format;
    if (!makePipeline(format_)) return false;

    vkGetSwapchainImagesKHR(device_, swapchain_, &n, nullptr);
    images_.resize(n);
    vkGetSwapchainImagesKHR(device_, swapchain_, &n, images_.data());
    views_.resize(n);
    framebuffers_.resize(n);
    rendered_.resize(n);
    for (uint32_t i = 0; i < n; i++) {
        VkImageViewCreateInfo view{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
        view.image = images_[i];
        view.viewType = VK_IMAGE_VIEW_TYPE_2D;
        view.format = format_;
        view.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        if ((r = vkCreateImageView(device_, &view, nullptr, &views_[i])) != VK_SUCCESS) return fail("No view of the screen", r);
        VkFramebufferCreateInfo buffer{VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO};
        buffer.renderPass = pass_;
        buffer.attachmentCount = 1;
        buffer.pAttachments = &views_[i];
        buffer.width = extent_.width;
        buffer.height = extent_.height;
        buffer.layers = 1;
        if ((r = vkCreateFramebuffer(device_, &buffer, nullptr, &framebuffers_[i])) != VK_SUCCESS) return fail("No framebuffer", r);
        const VkSemaphoreCreateInfo semaphore{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
        if ((r = vkCreateSemaphore(device_, &semaphore, nullptr, &rendered_[i])) != VK_SUCCESS) return fail("No semaphore", r);
    }
    LOGI("gpu: screen %ux%u, %u pictures, %s", extent_.width, extent_.height, n, mode == VK_PRESENT_MODE_MAILBOX_KHR ? "newest first" : "in order");
    return true;
}

void Gpu::dropSwapchain() {
    if (!device_) return;
    idle();
    for (VkFramebuffer f : framebuffers_) if (f) vkDestroyFramebuffer(device_, f, nullptr);
    for (VkImageView v : views_) if (v) vkDestroyImageView(device_, v, nullptr);
    for (VkSemaphore s : rendered_) if (s) vkDestroySemaphore(device_, s, nullptr);
    framebuffers_.clear();
    views_.clear();
    rendered_.clear();
    images_.clear();
    if (swapchain_) vkDestroySwapchainKHR(device_, swapchain_, nullptr);
    swapchain_ = VK_NULL_HANDLE;
}

void Gpu::window(ANativeWindow* window) {
    dropSwapchain();
    if (surface_) { vkDestroySurfaceKHR(instance_, surface_, nullptr); surface_ = VK_NULL_HANDLE; }
    if (window_) ANativeWindow_release(window_);
    window_ = window;
    if (!window_) return;
    ANativeWindow_acquire(window_);
    VkAndroidSurfaceCreateInfoKHR info{VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR};
    info.window = window_;
    const VkResult r = vkCreateAndroidSurfaceKHR(instance_, &info, nullptr, &surface_);
    if (r != VK_SUCCESS) { fail("The screen could not be opened", r); return; }
    if (!makeSwapchain()) dropSwapchain();
}

void Gpu::idle() {
    if (!device_) return;
    std::lock_guard<std::mutex> lock(queueLock_);
    vkDeviceWaitIdle(device_);
}

// ---- a picture ----

uint32_t Gpu::memoryType(uint32_t bits, VkMemoryPropertyFlags want) const {
    for (uint32_t i = 0; i < memory_.memoryTypeCount; i++)
        if ((bits & (1u << i)) && (memory_.memoryTypes[i].propertyFlags & want) == want) return i;
    return UINT32_MAX;
}

Rect Gpu::place(const Look& look) const {
    const float w = float(extent_.width), h = float(extent_.height);
    const float aspect = look.aspect < 0 ? w / h : look.aspect > 0 ? look.aspect : aspect_ > 0 ? aspect_ : float(width_) / float(std::max(height_, 1u));
    Rect r;
    r.h = std::min(h, w / aspect);
    // The console's lines, not those of a picture that the core already enlarged.
    if (look.whole && look.aspect >= 0 && height_) {
        const float lines = height_ > 300 && height_ % 240 == 0 ? 240 : height_ > 300 && height_ % 224 == 0 ? 224 : height_ > 300 && height_ % 272 == 0 ? 272 : float(height_);
        const float times = std::floor(r.h / lines);
        if (times >= 1) r.h = times * lines;
    }
    r.w = std::min(w, r.h * aspect);
    r.w = std::round(r.w);
    r.h = std::round(r.h);
    r.x = std::round((w - r.w) * std::clamp(look.placeX, 0.f, 1.f));
    r.y = std::round((h - r.h) * std::clamp(look.placeY, 0.f, 1.f));
    return r;
}

void Gpu::frame(const void* pixels, unsigned width, unsigned height, size_t pitch, retro_pixel_format format, float aspect, const Look& look) {
    if (!width || !height) return;
    width_ = width;
    height_ = height;
    aspect_ = aspect;
    software_ = pixels != nullptr;
    present(software_, pixels, pitch, format, look);
}

void Gpu::again(const Look& look) {
    if (width_ && height_) present(false, nullptr, 0, RETRO_PIXEL_FORMAT_UNKNOWN, look);
}

bool Gpu::uploadTo(Frame& f, const void* pixels, size_t pitch, retro_pixel_format format) {
    const size_t size = size_t(width_) * height_ * 4;
    VkResult r;
    if (f.stagingSize < size) {
        if (f.staging) { vkDestroyBuffer(device_, f.staging, nullptr); vkFreeMemory(device_, f.stagingMemory, nullptr); f.stagingSize = 0; f.staging = VK_NULL_HANDLE; f.stagingMemory = VK_NULL_HANDLE; }
        VkBufferCreateInfo info{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
        info.size = size;
        info.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT;
        if ((r = vkCreateBuffer(device_, &info, nullptr, &f.staging)) != VK_SUCCESS) return fail("No buffer for the picture", r);
        VkMemoryRequirements need;
        vkGetBufferMemoryRequirements(device_, f.staging, &need);
        VkMemoryAllocateInfo memory{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
        memory.allocationSize = need.size;
        memory.memoryTypeIndex = memoryType(need.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        if ((r = vkAllocateMemory(device_, &memory, nullptr, &f.stagingMemory)) != VK_SUCCESS) return fail("No memory for the picture", r);
        vkBindBufferMemory(device_, f.staging, f.stagingMemory, 0);
        if ((r = vkMapMemory(device_, f.stagingMemory, 0, VK_WHOLE_SIZE, 0, &f.mapped)) != VK_SUCCESS) return fail("No memory for the picture", r);
        f.stagingSize = size;
    }
    if (textureWidth_ != width_ || textureHeight_ != height_) {
        idle();
        if (textureView_) vkDestroyImageView(device_, textureView_, nullptr);
        if (texture_) vkDestroyImage(device_, texture_, nullptr);
        if (textureMemory_) vkFreeMemory(device_, textureMemory_, nullptr);
        textureView_ = VK_NULL_HANDLE;
        texture_ = VK_NULL_HANDLE;
        textureMemory_ = VK_NULL_HANDLE;
        textureWidth_ = textureHeight_ = 0;
        VkImageCreateInfo info{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
        info.imageType = VK_IMAGE_TYPE_2D;
        info.format = VK_FORMAT_B8G8R8A8_UNORM;
        info.extent = {width_, height_, 1};
        info.mipLevels = info.arrayLayers = 1;
        info.samples = VK_SAMPLE_COUNT_1_BIT;
        info.usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
        if ((r = vkCreateImage(device_, &info, nullptr, &texture_)) != VK_SUCCESS) return fail("No image for the picture", r);
        VkMemoryRequirements need;
        vkGetImageMemoryRequirements(device_, texture_, &need);
        VkMemoryAllocateInfo memory{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
        memory.allocationSize = need.size;
        memory.memoryTypeIndex = memoryType(need.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        if ((r = vkAllocateMemory(device_, &memory, nullptr, &textureMemory_)) != VK_SUCCESS) return fail("No memory for the picture", r);
        vkBindImageMemory(device_, texture_, textureMemory_, 0);
        VkImageViewCreateInfo view{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
        view.image = texture_;
        view.viewType = VK_IMAGE_VIEW_TYPE_2D;
        view.format = info.format;
        view.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        if ((r = vkCreateImageView(device_, &view, nullptr, &textureView_)) != VK_SUCCESS) return fail("No view of the picture", r);
        textureWidth_ = width_;
        textureHeight_ = height_;
    }
    auto* out = static_cast<uint32_t*>(f.mapped);
    for (unsigned y = 0; y < height_; y++, out += width_) {
        const auto* line = static_cast<const uint8_t*>(pixels) + y * pitch;
        if (format == RETRO_PIXEL_FORMAT_XRGB8888) {
            memcpy(out, line, width_ * 4);
        } else {
            const auto* in = reinterpret_cast<const uint16_t*>(line);
            const bool six = format == RETRO_PIXEL_FORMAT_RGB565;
            for (unsigned x = 0; x < width_; x++) {
                const uint32_t p = in[x], r5 = (p >> (six ? 11 : 10)) & 31, b5 = p & 31, g = six ? ((p >> 5) & 63) << 2 | ((p >> 5) & 63) >> 4 : ((p >> 5) & 31) << 3 | ((p >> 5) & 31) >> 2;
                out[x] = (r5 << 3 | r5 >> 2) << 16 | g << 8 | (b5 << 3 | b5 >> 2);
            }
        }
    }
    VkImageMemoryBarrier barrier{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
    barrier.dstAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
    barrier.newLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
    barrier.srcQueueFamilyIndex = barrier.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    barrier.image = texture_;
    barrier.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    vkCmdPipelineBarrier(f.commands, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, nullptr, 0, nullptr, 1, &barrier);
    VkBufferImageCopy copy{};
    copy.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
    copy.imageExtent = {width_, height_, 1};
    vkCmdCopyBufferToImage(f.commands, f.staging, texture_, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &copy);
    barrier.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
    barrier.dstAccessMask = VK_ACCESS_SHADER_READ_BIT;
    barrier.oldLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
    barrier.newLayout = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
    vkCmdPipelineBarrier(f.commands, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, 0, 0, nullptr, 0, nullptr, 1, &barrier);
    return true;
}

void Gpu::waitFrame(unsigned index) {
    vkWaitForFences(device_, 1, &frames_[index].fence, VK_TRUE, PATIENCE_NS);
}

void Gpu::present(bool upload, const void* pixels, size_t pitch, retro_pixel_format format, const Look& look) {
    const unsigned index = index_.load();
    Frame& f = frames_[index];
    retro_vulkan_image image{};
    std::vector<VkSemaphore> waits;
    std::vector<VkCommandBuffer> commands;
    VkSemaphore signal;
    {
        std::lock_guard<std::mutex> lock(imageLock_);
        if (hasImage_) image = image_;
        waits.swap(waits_);
        commands.swap(commands_);
        signal = signal_;
        signal_ = VK_NULL_HANDLE;
    }
    const bool show = swapchain_ != VK_NULL_HANDLE && (software_ || image.image_view);
    if (!show && waits.empty() && commands.empty() && !signal) return;

    waitFrame(index);
    uint32_t target = 0;
    bool acquired = false;
    if (show) {
        VkResult r = vkAcquireNextImageKHR(device_, swapchain_, PATIENCE_NS, f.acquired, VK_NULL_HANDLE, &target);
        if (r == VK_ERROR_OUT_OF_DATE_KHR) {
            dropSwapchain();
            if (!makeSwapchain()) dropSwapchain();
            else r = vkAcquireNextImageKHR(device_, swapchain_, PATIENCE_NS, f.acquired, VK_NULL_HANDLE, &target);
        }
        acquired = r == VK_SUCCESS || r == VK_SUBOPTIMAL_KHR;
    }

    vkResetCommandPool(device_, f.pool, 0);
    VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
    begin.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    vkBeginCommandBuffer(f.commands, &begin);
    if (upload && !uploadTo(f, pixels, pitch, format)) software_ = false;
    if (acquired) {
        // What the core drew has to be there before it is read. It is in the queue already, before these commands.
        VkMemoryBarrier drawn{VK_STRUCTURE_TYPE_MEMORY_BARRIER};
        drawn.srcAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_TRANSFER_WRITE_BIT | VK_ACCESS_SHADER_WRITE_BIT;
        drawn.dstAccessMask = VK_ACCESS_SHADER_READ_BIT;
        vkCmdPipelineBarrier(f.commands, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                             VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, 0, 1, &drawn, 0, nullptr, 0, nullptr);
        rect_ = place(look);
        VkDescriptorImageInfo texture{};
        texture.sampler = look.filter == Look::PIXELS ? nearest_ : linear_;
        texture.imageView = software_ ? textureView_ : image.image_view;
        texture.imageLayout = software_ ? VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL : image.image_layout;
        VkWriteDescriptorSet write{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};
        write.dstSet = f.set;
        write.descriptorCount = 1;
        write.descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
        write.pImageInfo = &texture;
        vkUpdateDescriptorSets(device_, 1, &write, 0, nullptr);

        const VkClearValue black{};
        VkRenderPassBeginInfo pass{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO};
        pass.renderPass = pass_;
        pass.framebuffer = framebuffers_[target];
        pass.renderArea.extent = extent_;
        pass.clearValueCount = 1;
        pass.pClearValues = &black;
        vkCmdBeginRenderPass(f.commands, &pass, VK_SUBPASS_CONTENTS_INLINE);
        vkCmdBindPipeline(f.commands, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline_);
        vkCmdBindDescriptorSets(f.commands, VK_PIPELINE_BIND_POINT_GRAPHICS, layout_, 0, 1, &f.set, 0, nullptr);
        const VkViewport viewport{rect_.x, rect_.y, rect_.w, rect_.h, 0, 1};
        const VkRect2D scissor{{0, 0}, extent_};
        vkCmdSetViewport(f.commands, 0, 1, &viewport);
        vkCmdSetScissor(f.commands, 0, 1, &scissor);
        const Push push{{float(width_), float(height_)}, {rect_.w, rect_.h}, look.filter, height_ > 300 ? 240.f : float(height_)};
        vkCmdPushConstants(f.commands, layout_, VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(push), &push);
        vkCmdDraw(f.commands, 4, 1, 0, 0);
        vkCmdEndRenderPass(f.commands);
    }
    vkEndCommandBuffer(f.commands);

    if (acquired) waits.push_back(f.acquired);
    const std::vector<VkPipelineStageFlags> stages(waits.size(), VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT);
    commands.push_back(f.commands);
    std::vector<VkSemaphore> signals;
    if (acquired) signals.push_back(rendered_[target]);
    if (signal) signals.push_back(signal);
    VkSubmitInfo submit{VK_STRUCTURE_TYPE_SUBMIT_INFO};
    submit.waitSemaphoreCount = uint32_t(waits.size());
    submit.pWaitSemaphores = waits.data();
    submit.pWaitDstStageMask = stages.data();
    submit.commandBufferCount = uint32_t(commands.size());
    submit.pCommandBuffers = commands.data();
    submit.signalSemaphoreCount = uint32_t(signals.size());
    submit.pSignalSemaphores = signals.data();
    vkResetFences(device_, 1, &f.fence);
    VkResult shown = VK_SUCCESS;
    {
        std::lock_guard<std::mutex> lock(queueLock_);
        const VkResult r = vkQueueSubmit(queue_, 1, &submit, f.fence);
        if (r != VK_SUCCESS) {
            fail("The GPU stopped", r);
            return;
        }
        if (acquired) {
            VkPresentInfoKHR info{VK_STRUCTURE_TYPE_PRESENT_INFO_KHR};
            info.waitSemaphoreCount = 1;
            info.pWaitSemaphores = &rendered_[target];
            info.swapchainCount = 1;
            info.pSwapchains = &swapchain_;
            info.pImageIndices = &target;
            shown = vkQueuePresentKHR(presentQueue_, &info);
        }
    }
    // The next turn's buffers are free before the core is told that it is their turn.
    const unsigned next = (index + 1) % FRAMES;
    waitFrame(next);
    index_.store(next);
    if (shown == VK_ERROR_OUT_OF_DATE_KHR) {
        dropSwapchain();
        if (!makeSwapchain()) dropSwapchain();
    }
}

// ---- what the core calls, from any of its threads ----

void Gpu::setImage(void* self, const retro_vulkan_image* image, uint32_t count, const VkSemaphore* semaphores, uint32_t) {
    auto* g = static_cast<Gpu*>(self);
    std::lock_guard<std::mutex> lock(g->imageLock_);
    g->hasImage_ = image != nullptr;
    if (image) g->image_ = *image;
    g->waits_.assign(semaphores, semaphores + (semaphores ? count : 0));
}

uint32_t Gpu::syncIndex(void* self) { return static_cast<Gpu*>(self)->index_.load(); }
uint32_t Gpu::syncMask(void*) { return (1u << FRAMES) - 1; }

void Gpu::setCommands(void* self, uint32_t count, const VkCommandBuffer* commands) {
    auto* g = static_cast<Gpu*>(self);
    std::lock_guard<std::mutex> lock(g->imageLock_);
    g->commands_.assign(commands, commands + count);
}

void Gpu::waitSync(void* self) {
    auto* g = static_cast<Gpu*>(self);
    g->waitFrame(g->index_.load());
}

void Gpu::lockQueue(void* self) { static_cast<Gpu*>(self)->queueLock_.lock(); }
void Gpu::unlockQueue(void* self) { static_cast<Gpu*>(self)->queueLock_.unlock(); }

void Gpu::setSignal(void* self, VkSemaphore semaphore) {
    auto* g = static_cast<Gpu*>(self);
    std::lock_guard<std::mutex> lock(g->imageLock_);
    g->signal_ = semaphore;
}

}  // namespace retro
