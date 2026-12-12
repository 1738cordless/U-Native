#include "unative/gx2/vulkan_backend.hpp"

#include <algorithm>
#include <cstdio>
#include <vector>

#if defined(UNATIVE_ENABLE_VULKAN) && defined(__ANDROID__)
#define VK_NO_PROTOTYPES
#include <android/native_window.h>
#include <dlfcn.h>
#include <vulkan/vulkan.h>
#include <vulkan/vulkan_android.h>
#if defined(UNATIVE_HAS_ADRENOTOOLS)
#include <adrenotools/bcenabler.h>
#include <adrenotools/driver.h>
#endif
#endif

namespace unative {

#if defined(UNATIVE_ENABLE_VULKAN) && defined(__ANDROID__)
struct AndroidVulkanImpl {
    void* vk_lib = nullptr;
    bool using_custom_driver = false;

    PFN_vkGetInstanceProcAddr get_inst_proc = nullptr;
    PFN_vkCreateInstance create_instance = nullptr;
    PFN_vkDestroyInstance destroy_instance = nullptr;
    PFN_vkCreateAndroidSurfaceKHR create_surface = nullptr;
    PFN_vkDestroySurfaceKHR destroy_surface = nullptr;
    PFN_vkEnumeratePhysicalDevices enum_gpus = nullptr;
    PFN_vkGetPhysicalDeviceProperties get_gpu_props = nullptr;
    PFN_vkGetPhysicalDeviceQueueFamilyProperties get_qf_props = nullptr;
    PFN_vkGetPhysicalDeviceSurfaceSupportKHR get_surf_support = nullptr;
    PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR get_surf_caps = nullptr;
    PFN_vkCreateDevice create_device = nullptr;
    PFN_vkGetDeviceProcAddr get_dev_proc = nullptr;

    PFN_vkDestroyDevice destroy_device = nullptr;
    PFN_vkDeviceWaitIdle device_wait_idle = nullptr;
    PFN_vkGetDeviceQueue get_queue = nullptr;
    PFN_vkCreateSwapchainKHR create_swapchain = nullptr;
    PFN_vkDestroySwapchainKHR destroy_swapchain = nullptr;
    PFN_vkGetSwapchainImagesKHR get_swapchain_images = nullptr;
    PFN_vkAcquireNextImageKHR acquire_next_image = nullptr;
    PFN_vkQueuePresentKHR queue_present = nullptr;
    PFN_vkCreateCommandPool create_cmd_pool = nullptr;
    PFN_vkDestroyCommandPool destroy_cmd_pool = nullptr;
    PFN_vkAllocateCommandBuffers alloc_cmd_bufs = nullptr;
    PFN_vkResetCommandBuffer reset_cmd_buf = nullptr;
    PFN_vkBeginCommandBuffer begin_cmd_buf = nullptr;
    PFN_vkEndCommandBuffer end_cmd_buf = nullptr;
    PFN_vkCmdPipelineBarrier cmd_barrier = nullptr;
    PFN_vkCmdClearColorImage cmd_clear_color = nullptr;
    PFN_vkCreateSemaphore create_sem = nullptr;
    PFN_vkDestroySemaphore destroy_sem = nullptr;
    PFN_vkCreateFence create_fence = nullptr;
    PFN_vkDestroyFence destroy_fence = nullptr;
    PFN_vkWaitForFences wait_fences = nullptr;
    PFN_vkResetFences reset_fences = nullptr;
    PFN_vkQueueSubmit queue_submit = nullptr;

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
    VkCommandPool cmd_pool = VK_NULL_HANDLE;
    VkCommandBuffer cmd_buf = VK_NULL_HANDLE;
    VkSemaphore img_avail = VK_NULL_HANDLE;
    VkSemaphore render_done = VK_NULL_HANDLE;
    VkFence in_flight = VK_NULL_HANDLE;
};

static bool load_instance_dispatch(AndroidVulkanImpl* vk) {
    auto load_inst = [&](const char* name) {
        return vk->get_inst_proc(vk->instance, name);
    };
    vk->destroy_instance = reinterpret_cast<PFN_vkDestroyInstance>(load_inst("vkDestroyInstance"));
    vk->create_surface   = reinterpret_cast<PFN_vkCreateAndroidSurfaceKHR>(load_inst("vkCreateAndroidSurfaceKHR"));
    vk->destroy_surface  = reinterpret_cast<PFN_vkDestroySurfaceKHR>(load_inst("vkDestroySurfaceKHR"));
    vk->enum_gpus        = reinterpret_cast<PFN_vkEnumeratePhysicalDevices>(load_inst("vkEnumeratePhysicalDevices"));
    vk->get_gpu_props    = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties>(load_inst("vkGetPhysicalDeviceProperties"));
    vk->get_qf_props     = reinterpret_cast<PFN_vkGetPhysicalDeviceQueueFamilyProperties>(load_inst("vkGetPhysicalDeviceQueueFamilyProperties"));
    vk->get_surf_support = reinterpret_cast<PFN_vkGetPhysicalDeviceSurfaceSupportKHR>(load_inst("vkGetPhysicalDeviceSurfaceSupportKHR"));
    vk->get_surf_caps    = reinterpret_cast<PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR>(load_inst("vkGetPhysicalDeviceSurfaceCapabilitiesKHR"));
    vk->create_device    = reinterpret_cast<PFN_vkCreateDevice>(load_inst("vkCreateDevice"));
    vk->get_dev_proc     = reinterpret_cast<PFN_vkGetDeviceProcAddr>(load_inst("vkGetDeviceProcAddr"));
    return vk->create_surface && vk->enum_gpus && vk->get_gpu_props && vk->create_device && vk->get_dev_proc;
}

static bool load_device_dispatch(AndroidVulkanImpl* vk) {
    auto load_dev = [&](const char* name) {
        return vk->get_dev_proc(vk->device, name);
    };
    vk->destroy_device       = reinterpret_cast<PFN_vkDestroyDevice>(load_dev("vkDestroyDevice"));
    vk->device_wait_idle     = reinterpret_cast<PFN_vkDeviceWaitIdle>(load_dev("vkDeviceWaitIdle"));
    vk->get_queue            = reinterpret_cast<PFN_vkGetDeviceQueue>(load_dev("vkGetDeviceQueue"));
    vk->create_swapchain     = reinterpret_cast<PFN_vkCreateSwapchainKHR>(load_dev("vkCreateSwapchainKHR"));
    vk->destroy_swapchain    = reinterpret_cast<PFN_vkDestroySwapchainKHR>(load_dev("vkDestroySwapchainKHR"));
    vk->get_swapchain_images = reinterpret_cast<PFN_vkGetSwapchainImagesKHR>(load_dev("vkGetSwapchainImagesKHR"));
    vk->acquire_next_image   = reinterpret_cast<PFN_vkAcquireNextImageKHR>(load_dev("vkAcquireNextImageKHR"));
    vk->queue_present        = reinterpret_cast<PFN_vkQueuePresentKHR>(load_dev("vkQueuePresentKHR"));
    vk->create_cmd_pool      = reinterpret_cast<PFN_vkCreateCommandPool>(load_dev("vkCreateCommandPool"));
    vk->destroy_cmd_pool     = reinterpret_cast<PFN_vkDestroyCommandPool>(load_dev("vkDestroyCommandPool"));
    vk->alloc_cmd_bufs       = reinterpret_cast<PFN_vkAllocateCommandBuffers>(load_dev("vkAllocateCommandBuffers"));
    vk->reset_cmd_buf        = reinterpret_cast<PFN_vkResetCommandBuffer>(load_dev("vkResetCommandBuffer"));
    vk->begin_cmd_buf        = reinterpret_cast<PFN_vkBeginCommandBuffer>(load_dev("vkBeginCommandBuffer"));
    vk->end_cmd_buf          = reinterpret_cast<PFN_vkEndCommandBuffer>(load_dev("vkEndCommandBuffer"));
    vk->cmd_barrier          = reinterpret_cast<PFN_vkCmdPipelineBarrier>(load_dev("vkCmdPipelineBarrier"));
    vk->cmd_clear_color      = reinterpret_cast<PFN_vkCmdClearColorImage>(load_dev("vkCmdClearColorImage"));
    vk->create_sem           = reinterpret_cast<PFN_vkCreateSemaphore>(load_dev("vkCreateSemaphore"));
    vk->destroy_sem          = reinterpret_cast<PFN_vkDestroySemaphore>(load_dev("vkDestroySemaphore"));
    vk->create_fence         = reinterpret_cast<PFN_vkCreateFence>(load_dev("vkCreateFence"));
    vk->destroy_fence        = reinterpret_cast<PFN_vkDestroyFence>(load_dev("vkDestroyFence"));
    vk->wait_fences          = reinterpret_cast<PFN_vkWaitForFences>(load_dev("vkWaitForFences"));
    vk->reset_fences         = reinterpret_cast<PFN_vkResetFences>(load_dev("vkResetFences"));
    vk->queue_submit         = reinterpret_cast<PFN_vkQueueSubmit>(load_dev("vkQueueSubmit"));
    return vk->create_swapchain && vk->get_queue && vk->queue_submit && vk->queue_present;
}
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

    // 1. Open Vulkan via libadrenotools (custom Turnip .zip driver) with automatic System fallback
#if defined(UNATIVE_HAS_ADRENOTOOLS)
    const bool has_custom = !config.custom_driver_dir.empty() && !config.custom_driver_lib.empty();
    if (!config.hook_lib_dir.empty() && has_custom) {
        int flags = ADRENOTOOLS_DRIVER_CUSTOM;
        if (!config.cache_dir.empty()) flags |= ADRENOTOOLS_DRIVER_FILE_REDIRECT;

        std::string driver_dir_slash = config.custom_driver_dir;
        if (!driver_dir_slash.empty() && driver_dir_slash.back() != '/') driver_dir_slash.push_back('/');
        std::string hook_dir_slash = config.hook_lib_dir;
        if (!hook_dir_slash.empty() && hook_dir_slash.back() != '/') hook_dir_slash.push_back('/');
        std::string redirect_dir = config.cache_dir;
        if (!redirect_dir.empty() && redirect_dir.back() != '/') redirect_dir.push_back('/');

        vk->vk_lib = adrenotools_open_libvulkan(
            RTLD_NOW,
            flags,
            nullptr,
            hook_dir_slash.c_str(),
            driver_dir_slash.c_str(),
            config.custom_driver_lib.c_str(),
            redirect_dir.empty() ? nullptr : redirect_dir.c_str(),
            nullptr
        );
        if (vk->vk_lib) {
            vk->using_custom_driver = true;
            Logger::info("Vulkan", "Loaded custom Adreno/Turnip driver via libadrenotools: " + config.custom_driver_lib);
        } else {
            Logger::warn("Vulkan", "libadrenotools failed to open custom driver; falling back to System libvulkan.so");
        }
    }
#endif

    if (!vk->vk_lib) {
        vk->vk_lib = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
        if (!vk->vk_lib) {
            shutdown();
            return VoidResult::err("Failed to dlopen libvulkan.so");
        }
    }

    vk->get_inst_proc = reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(vk->vk_lib, "vkGetInstanceProcAddr"));
    if (!vk->get_inst_proc) {
        shutdown();
        return VoidResult::err("vkGetInstanceProcAddr not found in Vulkan library");
    }
    vk->create_instance = reinterpret_cast<PFN_vkCreateInstance>(vk->get_inst_proc(VK_NULL_HANDLE, "vkCreateInstance"));
    if (!vk->create_instance) {
        shutdown();
        return VoidResult::err("vkCreateInstance not found in Vulkan library");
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

    if (vk->create_instance(&inst_ci, nullptr, &vk->instance) != VK_SUCCESS) {
        // Safe fallback for experimental drivers (e.g. early Adreno 722 Turnip builds): retry System Vulkan!
        if (vk->using_custom_driver) {
            Logger::warn("Vulkan", "Custom Turnip driver failed vkCreateInstance (common on early Adreno 722 builds); retrying System Vulkan");
            VulkanConfig fallback_cfg = config;
            fallback_cfg.custom_driver_dir.clear();
            fallback_cfg.custom_driver_lib.clear();
            fallback_cfg.patch_bcn_textures = false;
            return initialize(native_window, fallback_cfg);
        }
        shutdown();
        return VoidResult::err("vkCreateInstance failed");
    }

    if (!load_instance_dispatch(vk)) {
        shutdown();
        return VoidResult::err("Failed to resolve Vulkan instance functions");
    }

    VkAndroidSurfaceCreateInfoKHR surf_ci{};
    surf_ci.sType = VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR;
    surf_ci.window = static_cast<ANativeWindow*>(native_window);
    if (vk->create_surface(vk->instance, &surf_ci, nullptr, &vk->surface) != VK_SUCCESS) {
        shutdown();
        return VoidResult::err("vkCreateAndroidSurfaceKHR failed");
    }

    uint32_t gpu_count = 0;
    vk->enum_gpus(vk->instance, &gpu_count, nullptr);
    if (gpu_count == 0) {
        shutdown();
        return VoidResult::err("No Vulkan-compatible GPU found");
    }
    std::vector<VkPhysicalDevice> gpus(gpu_count);
    vk->enum_gpus(vk->instance, &gpu_count, gpus.data());
    vk->physical_device = gpus[0];

    VkPhysicalDeviceProperties props{};
    vk->get_gpu_props(vk->physical_device, &props);
    device_name_ = props.deviceName;

#if defined(UNATIVE_HAS_ADRENOTOOLS)
    if (config.patch_bcn_textures) {
        const auto bcn = adrenotools_get_bcn_type(
            VK_API_VERSION_MAJOR(props.driverVersion),
            VK_API_VERSION_MINOR(props.driverVersion),
            props.vendorID
        );
        if (bcn == ADRENOTOOLS_BCN_PATCH) {
            auto fmt_fn = reinterpret_cast<void*>(vk->get_inst_proc(vk->instance, "vkGetPhysicalDeviceFormatProperties"));
            if (fmt_fn && adrenotools_patch_bcn(fmt_fn)) {
                Logger::info("Vulkan", "Applied libadrenotools BCeNabler patch for Wii U BC1-BC7 textures");
            }
        }
    }
#endif
    char drv_buf[128];
    std::snprintf(drv_buf, sizeof(drv_buf), "%s | Vulkan %u.%u.%u | drv 0x%08X",
                  vk->using_custom_driver ? config.custom_driver_lib.c_str() : "System",
                  VK_API_VERSION_MAJOR(props.apiVersion),
                  VK_API_VERSION_MINOR(props.apiVersion),
                  VK_API_VERSION_PATCH(props.apiVersion),
                  props.driverVersion);
    driver_info_ = drv_buf;

    uint32_t qf_count = 0;
    vk->get_qf_props(vk->physical_device, &qf_count, nullptr);
    std::vector<VkQueueFamilyProperties> qfs(qf_count);
    vk->get_qf_props(vk->physical_device, &qf_count, qfs.data());
    bool found_qf = false;
    for (uint32_t i = 0; i < qf_count; ++i) {
        VkBool32 present = VK_FALSE;
        vk->get_surf_support(vk->physical_device, i, vk->surface, &present);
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

    if (vk->create_device(vk->physical_device, &dev_ci, nullptr, &vk->device) != VK_SUCCESS) {
        shutdown();
        return VoidResult::err("vkCreateDevice failed");
    }
    if (!load_device_dispatch(vk)) {
        shutdown();
        return VoidResult::err("Failed to resolve Vulkan device functions");
    }
    vk->get_queue(vk->device, vk->queue_family, 0, &vk->graphics_queue);

    VkSurfaceCapabilitiesKHR caps{};
    vk->get_surf_caps(vk->physical_device, vk->surface, &caps);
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

    if (vk->create_swapchain(vk->device, &sc_ci, nullptr, &vk->swapchain) != VK_SUCCESS) {
        shutdown();
        return VoidResult::err("vkCreateSwapchainKHR failed");
    }

    uint32_t img_count = 0;
    vk->get_swapchain_images(vk->device, vk->swapchain, &img_count, nullptr);
    vk->images.resize(img_count);
    vk->get_swapchain_images(vk->device, vk->swapchain, &img_count, vk->images.data());

    VkCommandPoolCreateInfo cp_ci{};
    cp_ci.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO;
    cp_ci.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
    cp_ci.queueFamilyIndex = vk->queue_family;
    vk->create_cmd_pool(vk->device, &cp_ci, nullptr, &vk->cmd_pool);

    VkCommandBufferAllocateInfo cb_ai{};
    cb_ai.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO;
    cb_ai.commandPool = vk->cmd_pool;
    cb_ai.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
    cb_ai.commandBufferCount = 1;
    vk->alloc_cmd_bufs(vk->device, &cb_ai, &vk->cmd_buf);

    VkSemaphoreCreateInfo sem_ci{};
    sem_ci.sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO;
    vk->create_sem(vk->device, &sem_ci, nullptr, &vk->img_avail);
    vk->create_sem(vk->device, &sem_ci, nullptr, &vk->render_done);

    VkFenceCreateInfo fence_ci{};
    fence_ci.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO;
    fence_ci.flags = VK_FENCE_CREATE_SIGNALED_BIT;
    vk->create_fence(vk->device, &fence_ci, nullptr, &vk->in_flight);

    ready_ = true;
    Logger::info("Vulkan", "Initialized GPU: " + device_name_ + " (" + driver_info_ + ")");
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

    vk->wait_fences(vk->device, 1, &vk->in_flight, VK_TRUE, UINT64_MAX);
    vk->reset_fences(vk->device, 1, &vk->in_flight);

    uint32_t img_idx = 0;
    if (vk->acquire_next_image(vk->device, vk->swapchain, UINT64_MAX, vk->img_avail, VK_NULL_HANDLE, &img_idx) != VK_SUCCESS) {
        return;
    }

    vk->reset_cmd_buf(vk->cmd_buf, 0);
    VkCommandBufferBeginInfo bi{};
    bi.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
    vk->begin_cmd_buf(vk->cmd_buf, &bi);

    VkImageSubresourceRange range{VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    VkImageMemoryBarrier to_clear{};
    to_clear.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
    to_clear.oldLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    to_clear.newLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
    to_clear.image = vk->images[img_idx];
    to_clear.subresourceRange = range;
    to_clear.dstAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
    vk->cmd_barrier(vk->cmd_buf, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                    0, 0, nullptr, 0, nullptr, 1, &to_clear);

    const auto& cc = gx2.clear_color();
    VkClearColorValue clear_val{{cc.r, cc.g, cc.b, cc.a}};
    vk->cmd_clear_color(vk->cmd_buf, vk->images[img_idx], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &clear_val, 1, &range);

    VkImageMemoryBarrier to_present{};
    to_present.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
    to_present.oldLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
    to_present.newLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
    to_present.image = vk->images[img_idx];
    to_present.subresourceRange = range;
    to_present.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
    vk->cmd_barrier(vk->cmd_buf, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
                    0, 0, nullptr, 0, nullptr, 1, &to_present);

    vk->end_cmd_buf(vk->cmd_buf);

    VkPipelineStageFlags wait_stage = VK_PIPELINE_STAGE_TRANSFER_BIT;
    VkSubmitInfo si{};
    si.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
    si.waitSemaphoreCount = 1;
    si.pWaitSemaphores = &vk->img_avail;
    si.pWaitDstStageMask = &wait_stage;
    si.commandBufferCount = 1;
    si.pCommandBuffers = &vk->cmd_buf;
    si.signalSemaphoreCount = 1;
    si.pSignalSemaphores = &vk->render_done;
    vk->queue_submit(vk->graphics_queue, 1, &si, vk->in_flight);

    VkPresentInfoKHR pi{};
    pi.sType = VK_STRUCTURE_TYPE_PRESENT_INFO_KHR;
    pi.waitSemaphoreCount = 1;
    pi.pWaitSemaphores = &vk->render_done;
    pi.swapchainCount = 1;
    pi.pSwapchains = &vk->swapchain;
    pi.pImageIndices = &img_idx;
    vk->queue_present(vk->graphics_queue, &pi);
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
            if (vk->device_wait_idle) vk->device_wait_idle(vk->device);
            if (vk->in_flight && vk->destroy_fence) vk->destroy_fence(vk->device, vk->in_flight, nullptr);
            if (vk->render_done && vk->destroy_sem) vk->destroy_sem(vk->device, vk->render_done, nullptr);
            if (vk->img_avail && vk->destroy_sem) vk->destroy_sem(vk->device, vk->img_avail, nullptr);
            if (vk->cmd_pool && vk->destroy_cmd_pool) vk->destroy_cmd_pool(vk->device, vk->cmd_pool, nullptr);
            if (vk->swapchain && vk->destroy_swapchain) vk->destroy_swapchain(vk->device, vk->swapchain, nullptr);
            if (vk->destroy_device) vk->destroy_device(vk->device, nullptr);
        }
        if (vk->surface != VK_NULL_HANDLE && vk->destroy_surface) vk->destroy_surface(vk->instance, vk->surface, nullptr);
        if (vk->instance != VK_NULL_HANDLE && vk->destroy_instance) vk->destroy_instance(vk->instance, nullptr);
        if (vk->vk_lib) dlclose(vk->vk_lib);
        delete vk;
        impl_ = nullptr;
    }
#endif
    ready_ = false;
}

} // namespace unative
