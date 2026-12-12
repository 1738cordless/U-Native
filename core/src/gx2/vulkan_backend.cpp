#include "unative/gx2/vulkan_backend.hpp"

#include <algorithm>
#include <cstdio>
#include <vector>

#if defined(UNATIVE_ENABLE_VULKAN) && defined(__ANDROID__)
#include <android/native_window.h>
#include <dlfcn.h>
#include <vulkan/vulkan.h>
#include <vulkan/vulkan_android.h>
#endif

namespace unative {

#if defined(UNATIVE_ENABLE_VULKAN) && defined(__ANDROID__)
struct AndroidVulkanImpl {
    void* driver_lib = nullptr;
    VkInstance instance = VK_NULL_HANDLE;
    VkSurfaceKHR surface = VK_NULL_HANDLE;
    VkPhysicalDevice physical_device = VK_NULL_HANDLE;
    VkDevice device = VK_NULL_HANDLE;
    VkQueue graphics_queue = VK_NULL_HANDLE;
    uint32_t queue_family = 0;
    VkSwapchainKHR swapchain = VK_NULL_HANDLE;
    VkFormat swapchain_format = VK_FORMAT_R8G8B8A8_UNORM;
    VkExtent2D extent{1280, 720};
    std::vector<VkImage> images;
    std::vector<VkImageView> image_views;
    VkCommandPool cmd_pool = VK_NULL_HANDLE;
    VkCommandBuffer cmd_buf = VK_NULL_HANDLE;
    VkSemaphore img_avail = VK_NULL_HANDLE;
    VkSemaphore render_done = VK_NULL_HANDLE;
    VkFence in_flight = VK_NULL_HANDLE;
};
#endif

VulkanBackend::VulkanBackend() = default;
VulkanBackend::~VulkanBackend() { shutdown(); }

VoidResult VulkanBackend::initialize(void* native_window, const VulkanConfig& config) {
    shutdown();
    config_ = config;

#if defined(UNATIVE_ENABLE_VULKAN) && defined(__ANDROID__)
    if (!native_window) {
        ready_ = true;
        device_name_ = "Android Headless";
        driver_info_ = "No ANativeWindow attached";
        return VoidResult::ok();
    }

    auto* vk = new AndroidVulkanImpl();
    impl_ = vk;

    // Optional custom GPU driver (e.g., Mesa Turnip libvulkan_freedreno.so)
    if (!config.custom_driver_path.empty()) {
        vk->driver_lib = dlopen(config.custom_driver_path.c_str(), RTLD_NOW | RTLD_LOCAL);
        if (vk->driver_lib) {
            driver_info_ = "Custom Driver: " + config.custom_driver_path;
            Logger::info("Vulkan", "Loaded custom GPU driver: " + config.custom_driver_path);
        } else {
            Logger::warn("Vulkan", "Failed to load custom driver, falling back to system Vulkan");
        }
    }

    VkApplicationInfo app_info{};
    app_info.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    app_info.pApplicationName = "U Native";
    app_info.applicationVersion = VK_MAKE_VERSION(0, 1, 0);
    app_info.pEngineName = "U Native GX2-Vulkan";
    app_info.engineVersion = VK_MAKE_VERSION(0, 1, 0);
    app_info.apiVersion = VK_API_VERSION_1_1;

    const char* extensions[] = {
        VK_KHR_SURFACE_EXTENSION_NAME,
        VK_KHR_ANDROID_SURFACE_EXTENSION_NAME,
    };
    VkInstanceCreateInfo inst_ci{};
    inst_ci.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    inst_ci.pApplicationInfo = &app_info;
    inst_ci.enabledExtensionCount = 2;
    inst_ci.ppEnabledExtensionNames = extensions;

    if (vkCreateInstance(&inst_ci, nullptr, &vk->instance) != VK_SUCCESS) {
        shutdown();
        return VoidResult::err("vkCreateInstance failed");
    }

    VkAndroidSurfaceCreateInfoKHR surf_ci{};
    surf_ci.sType = VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR;
    surf_ci.window = static_cast<ANativeWindow*>(native_window);
    if (vkCreateAndroidSurfaceKHR(vk->instance, &surf_ci, nullptr, &vk->surface) != VK_SUCCESS) {
        shutdown();
        return VoidResult::err("vkCreateAndroidSurfaceKHR failed");
    }

    uint32_t gpu_count = 0;
    vkEnumeratePhysicalDevices(vk->instance, &gpu_count, nullptr);
    if (gpu_count == 0) {
        shutdown();
        return VoidResult::err("No Vulkan-compatible GPU found");
    }
    std::vector<VkPhysicalDevice> gpus(gpu_count);
    vkEnumeratePhysicalDevices(vk->instance, &gpu_count, gpus.data());
    vk->physical_device = gpus[0];

    VkPhysicalDeviceProperties props{};
    vkGetPhysicalDeviceProperties(vk->physical_device, &props);
    device_name_ = props.deviceName;
    if (driver_info_.empty() || driver_info_ == "U Native Diagnostic Backend") {
        driver_info_ = "Vulkan " + std::to_string(VK_API_VERSION_MAJOR(props.apiVersion)) + "." +
                       std::to_string(VK_API_VERSION_MINOR(props.apiVersion));
    }

    uint32_t qf_count = 0;
    vkGetPhysicalDeviceQueueFamilyProperties(vk->physical_device, &qf_count, nullptr);
    std::vector<VkQueueFamilyProperties> qfs(qf_count);
    vkGetPhysicalDeviceQueueFamilyProperties(vk->physical_device, &qf_count, qfs.data());
    bool found_qf = false;
    for (uint32_t i = 0; i < qf_count; ++i) {
        VkBool32 present = VK_FALSE;
        vkGetPhysicalDeviceSurfaceSupportKHR(vk->physical_device, i, vk->surface, &present);
        if ((qfs[i].queueFlags & VK_QUEUE_GRAPHICS_BIT) && present) {
            vk->queue_family = i;
            found_qf = true;
            break;
        }
    }
    if (!found_qf) {
        shutdown();
        return VoidResult::err("No Vulkan graphics+present queue family found");
    }

    float priority = 1.0f;
    VkDeviceQueueCreateInfo q_ci{};
    q_ci.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO;
    q_ci.queueFamilyIndex = vk->queue_family;
    q_ci.queueCount = 1;
    q_ci.pQueuePriorities = &priority;

    const char* dev_exts[] = {VK_KHR_SWAPCHAIN_EXTENSION_NAME};
    VkDeviceCreateInfo dev_ci{};
    dev_ci.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO;
    dev_ci.queueCreateInfoCount = 1;
    dev_ci.pQueueCreateInfos = &q_ci;
    dev_ci.enabledExtensionCount = 1;
    dev_ci.ppEnabledExtensionNames = dev_exts;

    if (vkCreateDevice(vk->physical_device, &dev_ci, nullptr, &vk->device) != VK_SUCCESS) {
        shutdown();
        return VoidResult::err("vkCreateDevice failed");
    }
    vkGetDeviceQueue(vk->device, vk->queue_family, 0, &vk->graphics_queue);

    VkSurfaceCapabilitiesKHR caps{};
    vkGetPhysicalDeviceSurfaceCapabilitiesKHR(vk->physical_device, vk->surface, &caps);
    vk->extent = (caps.currentExtent.width != UINT32_MAX)
                     ? caps.currentExtent
                     : VkExtent2D{config.width, config.height};

    VkSwapchainCreateInfoKHR sc_ci{};
    sc_ci.sType = VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR;
    sc_ci.surface = vk->surface;
    sc_ci.minImageCount = std::max(2u, caps.minImageCount);
    sc_ci.imageFormat = vk->swapchain_format;
    sc_ci.imageColorSpace = VK_COLOR_SPACE_SRGB_NONLINEAR_KHR;
    sc_ci.imageExtent = vk->extent;
    sc_ci.imageArrayLayers = 1;
    sc_ci.imageUsage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
    sc_ci.imageSharingMode = VK_SHARING_MODE_EXCLUSIVE;
    sc_ci.preTransform = caps.currentTransform;
    sc_ci.compositeAlpha = VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR;
    sc_ci.presentMode = config.vsync ? VK_PRESENT_MODE_FIFO_KHR : VK_PRESENT_MODE_IMMEDIATE_KHR;
    sc_ci.clipped = VK_TRUE;

    if (vkCreateSwapchainKHR(vk->device, &sc_ci, nullptr, &vk->swapchain) != VK_SUCCESS) {
        shutdown();
        return VoidResult::err("vkCreateSwapchainKHR failed");
    }

    uint32_t img_count = 0;
    vkGetSwapchainImagesKHR(vk->device, vk->swapchain, &img_count, nullptr);
    vk->images.resize(img_count);
    vkGetSwapchainImagesKHR(vk->device, vk->swapchain, &img_count, vk->images.data());

    VkCommandPoolCreateInfo cp_ci{};
    cp_ci.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO;
    cp_ci.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
    cp_ci.queueFamilyIndex = vk->queue_family;
    vkCreateCommandPool(vk->device, &cp_ci, nullptr, &vk->cmd_pool);

    VkCommandBufferAllocateInfo cb_ai{};
    cb_ai.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO;
    cb_ai.commandPool = vk->cmd_pool;
    cb_ai.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
    cb_ai.commandBufferCount = 1;
    vkAllocateCommandBuffers(vk->device, &cb_ai, &vk->cmd_buf);

    VkSemaphoreCreateInfo sem_ci{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
    vkCreateSemaphore(vk->device, &sem_ci, nullptr, &vk->img_avail);
    vkCreateSemaphore(vk->device, &sem_ci, nullptr, &vk->render_done);

    VkFenceCreateInfo fence_ci{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO, nullptr, VK_FENCE_CREATE_SIGNALED_BIT};
    vkCreateFence(vk->device, &fence_ci, nullptr, &vk->in_flight);

    ready_ = true;
    Logger::info("Vulkan", "Initialized on GPU: " + device_name_ + " (" + driver_info_ + ")");
    return VoidResult::ok();
#else
    (void)native_window;
    ready_ = true;
    device_name_ = "Headless Diagnostic Backend";
    driver_info_ = "Software / Unit Test Mode";
    return VoidResult::ok();
#endif
}

void VulkanBackend::present_frame(const Gx2State& gx2) {
    if (!ready_) return;
#if defined(UNATIVE_ENABLE_VULKAN) && defined(__ANDROID__)
    auto* vk = static_cast<AndroidVulkanImpl*>(impl_);
    if (!vk || vk->swapchain == VK_NULL_HANDLE) return;

    vkWaitForFences(vk->device, 1, &vk->in_flight, VK_TRUE, UINT64_MAX);
    vkResetFences(vk->device, 1, &vk->in_flight);

    uint32_t img_idx = 0;
    if (vkAcquireNextImageKHR(vk->device, vk->swapchain, UINT64_MAX, vk->img_avail, VK_NULL_HANDLE, &img_idx) != VK_SUCCESS) {
        return;
    }

    vkResetCommandBuffer(vk->cmd_buf, 0);
    VkCommandBufferBeginInfo bi{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
    vkBeginCommandBuffer(vk->cmd_buf, &bi);

    VkImageSubresourceRange range{VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    VkImageMemoryBarrier to_clear{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
    to_clear.oldLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    to_clear.newLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
    to_clear.image = vk->images[img_idx];
    to_clear.subresourceRange = range;
    to_clear.dstAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
    vkCmdPipelineBarrier(vk->cmd_buf, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                         0, 0, nullptr, 0, nullptr, 1, &to_clear);

    const auto& cc = gx2.clear_color();
    VkClearColorValue clear_val{{cc.r, cc.g, cc.b, cc.a}};
    vkCmdClearColorImage(vk->cmd_buf, vk->images[img_idx], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &clear_val, 1, &range);

    VkImageMemoryBarrier to_present{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
    to_present.oldLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
    to_present.newLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
    to_present.image = vk->images[img_idx];
    to_present.subresourceRange = range;
    to_present.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
    vkCmdPipelineBarrier(vk->cmd_buf, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
                         0, 0, nullptr, 0, nullptr, 1, &to_present);

    vkEndCommandBuffer(vk->cmd_buf);

    VkPipelineStageFlags wait_stage = VK_PIPELINE_STAGE_TRANSFER_BIT;
    VkSubmitInfo si{VK_STRUCTURE_TYPE_SUBMIT_INFO};
    si.waitSemaphoreCount = 1;
    si.pWaitSemaphores = &vk->img_avail;
    si.pWaitDstStageMask = &wait_stage;
    si.commandBufferCount = 1;
    si.pCommandBuffers = &vk->cmd_buf;
    si.signalSemaphoreCount = 1;
    si.pSignalSemaphores = &vk->render_done;
    vkQueueSubmit(vk->graphics_queue, 1, &si, vk->in_flight);

    VkPresentInfoKHR pi{VK_STRUCTURE_TYPE_PRESENT_INFO_KHR};
    pi.waitSemaphoreCount = 1;
    pi.pWaitSemaphores = &vk->render_done;
    pi.swapchainCount = 1;
    pi.pSwapchains = &vk->swapchain;
    pi.pImageIndices = &img_idx;
    vkQueuePresentKHR(vk->graphics_queue, &pi);
#else
    (void)gx2;
#endif
}

void VulkanBackend::resize(uint32_t width, uint32_t height) {
    config_.width = width;
    config_.height = height;
}

void VulkanBackend::shutdown() {
#if defined(UNATIVE_ENABLE_VULKAN) && defined(__ANDROID__)
    if (auto* vk = static_cast<AndroidVulkanImpl*>(impl_)) {
        if (vk->device != VK_NULL_HANDLE) {
            vkDeviceWaitIdle(vk->device);
            if (vk->in_flight) vkDestroyFence(vk->device, vk->in_flight, nullptr);
            if (vk->render_done) vkDestroySemaphore(vk->device, vk->render_done, nullptr);
            if (vk->img_avail) vkDestroySemaphore(vk->device, vk->img_avail, nullptr);
            if (vk->cmd_pool) vkDestroyCommandPool(vk->device, vk->cmd_pool, nullptr);
            if (vk->swapchain) vkDestroySwapchainKHR(vk->device, vk->swapchain, nullptr);
            vkDestroyDevice(vk->device, nullptr);
        }
        if (vk->surface != VK_NULL_HANDLE) vkDestroySurfaceKHR(vk->instance, vk->surface, nullptr);
        if (vk->instance != VK_NULL_HANDLE) vkDestroyInstance(vk->instance, nullptr);
        if (vk->driver_lib) dlclose(vk->driver_lib);
        delete vk;
        impl_ = nullptr;
    }
#endif
    ready_ = false;
}

} // namespace unative
