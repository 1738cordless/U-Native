#include "unative/gx2/vulkan_backend.hpp"
#include "unative/gx2/latte_spirv.hpp"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <thread>
#include <unordered_map>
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
    PFN_vkGetPhysicalDeviceMemoryProperties get_mem_props = nullptr;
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
    PFN_vkCreateImageView create_image_view = nullptr;
    PFN_vkDestroyImageView destroy_image_view = nullptr;
    PFN_vkCreateRenderPass create_render_pass = nullptr;
    PFN_vkDestroyRenderPass destroy_render_pass = nullptr;
    PFN_vkCreateFramebuffer create_framebuffer = nullptr;
    PFN_vkDestroyFramebuffer destroy_framebuffer = nullptr;
    PFN_vkCreateShaderModule create_shader_module = nullptr;
    PFN_vkDestroyShaderModule destroy_shader_module = nullptr;
    PFN_vkCreatePipelineLayout create_pipeline_layout = nullptr;
    PFN_vkDestroyPipelineLayout destroy_pipeline_layout = nullptr;
    PFN_vkCreateGraphicsPipelines create_graphics_pipelines = nullptr;
    PFN_vkDestroyPipeline destroy_pipeline = nullptr;
    PFN_vkCreatePipelineCache create_pipeline_cache = nullptr;
    PFN_vkDestroyPipelineCache destroy_pipeline_cache = nullptr;
    PFN_vkGetPipelineCacheData get_pipeline_cache_data = nullptr;
    PFN_vkCreateCommandPool create_cmd_pool = nullptr;
    PFN_vkDestroyCommandPool destroy_cmd_pool = nullptr;
    PFN_vkAllocateCommandBuffers alloc_cmd_bufs = nullptr;
    PFN_vkResetCommandBuffer reset_cmd_buf = nullptr;
    PFN_vkBeginCommandBuffer begin_cmd_buf = nullptr;
    PFN_vkEndCommandBuffer end_cmd_buf = nullptr;
    PFN_vkCmdBeginRenderPass cmd_begin_render_pass = nullptr;
    PFN_vkCmdEndRenderPass cmd_end_render_pass = nullptr;
    PFN_vkCmdBindPipeline cmd_bind_pipeline = nullptr;
    PFN_vkCmdBindDescriptorSets cmd_bind_desc_sets = nullptr;
    PFN_vkCmdBindVertexBuffers cmd_bind_vertex_buffers = nullptr;
    PFN_vkCmdDraw cmd_draw = nullptr;
    PFN_vkCmdSetViewport cmd_set_viewport = nullptr;
    PFN_vkCmdSetScissor cmd_set_scissor = nullptr;
    PFN_vkCmdPipelineBarrier cmd_barrier = nullptr;
    PFN_vkCmdClearColorImage cmd_clear_color = nullptr;
    PFN_vkCmdCopyBufferToImage cmd_copy_buf_to_img = nullptr;
    PFN_vkCreateBuffer create_buffer = nullptr;
    PFN_vkDestroyBuffer destroy_buffer = nullptr;
    PFN_vkGetBufferMemoryRequirements get_buf_mem_reqs = nullptr;
    PFN_vkCreateImage create_image = nullptr;
    PFN_vkDestroyImage destroy_image = nullptr;
    PFN_vkGetImageMemoryRequirements get_img_mem_reqs = nullptr;
    PFN_vkBindImageMemory bind_img_mem = nullptr;
    PFN_vkCreateSampler create_sampler = nullptr;
    PFN_vkDestroySampler destroy_sampler = nullptr;
    PFN_vkCreateDescriptorSetLayout create_desc_layout = nullptr;
    PFN_vkDestroyDescriptorSetLayout destroy_desc_layout = nullptr;
    PFN_vkCreateDescriptorPool create_desc_pool = nullptr;
    PFN_vkDestroyDescriptorPool destroy_desc_pool = nullptr;
    PFN_vkAllocateDescriptorSets alloc_desc_sets = nullptr;
    PFN_vkFreeDescriptorSets free_desc_sets = nullptr;
    PFN_vkUpdateDescriptorSets update_desc_sets = nullptr;
    PFN_vkAllocateMemory alloc_mem = nullptr;
    PFN_vkFreeMemory free_mem = nullptr;
    PFN_vkBindBufferMemory bind_buf_mem = nullptr;
    PFN_vkMapMemory map_mem = nullptr;
    PFN_vkUnmapMemory unmap_mem = nullptr;
    PFN_vkCreateSemaphore create_sem = nullptr;
    PFN_vkDestroySemaphore destroy_sem = nullptr;
    PFN_vkCreateFence create_fence = nullptr;
    PFN_vkDestroyFence destroy_fence = nullptr;
    PFN_vkWaitForFences wait_fences = nullptr;
    PFN_vkResetFences reset_fences = nullptr;
    PFN_vkQueueSubmit queue_submit = nullptr;

    struct GpuTexture {
        VkImage image = VK_NULL_HANDLE;
        VkDeviceMemory memory = VK_NULL_HANDLE;
        VkImageView view = VK_NULL_HANDLE;
        VkDescriptorSet descs[9]{}; // Indexed by wrap_u * 3 + wrap_v (Clamp=0, Repeat=1, Mirror=2)
        uint32_t width = 0;
        uint32_t height = 0;
        uint64_t hash = 0;
        uint64_t last_used_frame = 0;
        size_t byte_size = 0;
    };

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
    std::vector<VkFramebuffer> framebuffers;
    VkImage depth_image = VK_NULL_HANDLE;
    VkDeviceMemory depth_memory = VK_NULL_HANDLE;
    VkImageView depth_view = VK_NULL_HANDLE;
    VkRenderPass render_pass = VK_NULL_HANDLE;
    VkDescriptorSetLayout desc_layout = VK_NULL_HANDLE;
    VkDescriptorPool desc_pool = VK_NULL_HANDLE;
    VkSampler samplers[9]{}; // 3x3 (Clamp, Repeat, Mirror) x (Clamp, Repeat, Mirror)
    VkPipelineLayout pipeline_layout = VK_NULL_HANDLE;
    VkPipelineCache pipeline_cache = VK_NULL_HANDLE;
    std::string pipeline_cache_path;
    VkPipeline graphics_pipeline = VK_NULL_HANDLE;
    VkPipeline additive_pipeline = VK_NULL_HANDLE;
    static constexpr uint32_t MAX_FRAMES_IN_FLIGHT = 2;
    VkBuffer vertex_buffer = VK_NULL_HANDLE;
    VkDeviceMemory vertex_memory = VK_NULL_HANDLE;
    void* vertex_mapped = nullptr;
    static constexpr size_t MAX_VB_VERTS = 131072;
    VkBuffer staging_buffer = VK_NULL_HANDLE;
    VkDeviceMemory staging_memory = VK_NULL_HANDLE;
    void* staging_mapped = nullptr;
    static constexpr size_t STAGING_SIZE = 64u * 1024u * 1024u;
    GpuTexture white_tex{};
    bool white_uploaded = false;
    std::unordered_map<uint32_t, GpuTexture> gpu_textures;
    size_t gpu_tex_bytes = 0;
    uint64_t frame_counter = 1;
    uint64_t last_synced_tex_epoch = 0;
    uint32_t frame_slot = 0;
    VkCommandPool cmd_pool = VK_NULL_HANDLE;
    VkCommandBuffer cmd_bufs[MAX_FRAMES_IN_FLIGHT]{};
    VkSemaphore img_avail[MAX_FRAMES_IN_FLIGHT]{};
    VkSemaphore render_done[MAX_FRAMES_IN_FLIGHT]{};
    VkFence in_flight[MAX_FRAMES_IN_FLIGHT]{};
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
    vk->get_mem_props    = reinterpret_cast<PFN_vkGetPhysicalDeviceMemoryProperties>(load_inst("vkGetPhysicalDeviceMemoryProperties"));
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
    vk->destroy_device            = reinterpret_cast<PFN_vkDestroyDevice>(load_dev("vkDestroyDevice"));
    vk->device_wait_idle          = reinterpret_cast<PFN_vkDeviceWaitIdle>(load_dev("vkDeviceWaitIdle"));
    vk->get_queue                 = reinterpret_cast<PFN_vkGetDeviceQueue>(load_dev("vkGetDeviceQueue"));
    vk->create_swapchain          = reinterpret_cast<PFN_vkCreateSwapchainKHR>(load_dev("vkCreateSwapchainKHR"));
    vk->destroy_swapchain         = reinterpret_cast<PFN_vkDestroySwapchainKHR>(load_dev("vkDestroySwapchainKHR"));
    vk->get_swapchain_images      = reinterpret_cast<PFN_vkGetSwapchainImagesKHR>(load_dev("vkGetSwapchainImagesKHR"));
    vk->acquire_next_image        = reinterpret_cast<PFN_vkAcquireNextImageKHR>(load_dev("vkAcquireNextImageKHR"));
    vk->queue_present             = reinterpret_cast<PFN_vkQueuePresentKHR>(load_dev("vkQueuePresentKHR"));
    vk->create_image_view         = reinterpret_cast<PFN_vkCreateImageView>(load_dev("vkCreateImageView"));
    vk->destroy_image_view        = reinterpret_cast<PFN_vkDestroyImageView>(load_dev("vkDestroyImageView"));
    vk->create_render_pass        = reinterpret_cast<PFN_vkCreateRenderPass>(load_dev("vkCreateRenderPass"));
    vk->destroy_render_pass       = reinterpret_cast<PFN_vkDestroyRenderPass>(load_dev("vkDestroyRenderPass"));
    vk->create_framebuffer        = reinterpret_cast<PFN_vkCreateFramebuffer>(load_dev("vkCreateFramebuffer"));
    vk->destroy_framebuffer       = reinterpret_cast<PFN_vkDestroyFramebuffer>(load_dev("vkDestroyFramebuffer"));
    vk->create_shader_module      = reinterpret_cast<PFN_vkCreateShaderModule>(load_dev("vkCreateShaderModule"));
    vk->destroy_shader_module     = reinterpret_cast<PFN_vkDestroyShaderModule>(load_dev("vkDestroyShaderModule"));
    vk->create_pipeline_layout    = reinterpret_cast<PFN_vkCreatePipelineLayout>(load_dev("vkCreatePipelineLayout"));
    vk->destroy_pipeline_layout   = reinterpret_cast<PFN_vkDestroyPipelineLayout>(load_dev("vkDestroyPipelineLayout"));
    vk->create_graphics_pipelines = reinterpret_cast<PFN_vkCreateGraphicsPipelines>(load_dev("vkCreateGraphicsPipelines"));
    vk->destroy_pipeline          = reinterpret_cast<PFN_vkDestroyPipeline>(load_dev("vkDestroyPipeline"));
    vk->create_pipeline_cache     = reinterpret_cast<PFN_vkCreatePipelineCache>(load_dev("vkCreatePipelineCache"));
    vk->destroy_pipeline_cache    = reinterpret_cast<PFN_vkDestroyPipelineCache>(load_dev("vkDestroyPipelineCache"));
    vk->get_pipeline_cache_data   = reinterpret_cast<PFN_vkGetPipelineCacheData>(load_dev("vkGetPipelineCacheData"));
    vk->create_cmd_pool           = reinterpret_cast<PFN_vkCreateCommandPool>(load_dev("vkCreateCommandPool"));
    vk->destroy_cmd_pool          = reinterpret_cast<PFN_vkDestroyCommandPool>(load_dev("vkDestroyCommandPool"));
    vk->alloc_cmd_bufs            = reinterpret_cast<PFN_vkAllocateCommandBuffers>(load_dev("vkAllocateCommandBuffers"));
    vk->reset_cmd_buf             = reinterpret_cast<PFN_vkResetCommandBuffer>(load_dev("vkResetCommandBuffer"));
    vk->begin_cmd_buf             = reinterpret_cast<PFN_vkBeginCommandBuffer>(load_dev("vkBeginCommandBuffer"));
    vk->end_cmd_buf               = reinterpret_cast<PFN_vkEndCommandBuffer>(load_dev("vkEndCommandBuffer"));
    vk->cmd_begin_render_pass     = reinterpret_cast<PFN_vkCmdBeginRenderPass>(load_dev("vkCmdBeginRenderPass"));
    vk->cmd_end_render_pass       = reinterpret_cast<PFN_vkCmdEndRenderPass>(load_dev("vkCmdEndRenderPass"));
    vk->cmd_bind_pipeline         = reinterpret_cast<PFN_vkCmdBindPipeline>(load_dev("vkCmdBindPipeline"));
    vk->cmd_bind_desc_sets        = reinterpret_cast<PFN_vkCmdBindDescriptorSets>(load_dev("vkCmdBindDescriptorSets"));
    vk->cmd_bind_vertex_buffers   = reinterpret_cast<PFN_vkCmdBindVertexBuffers>(load_dev("vkCmdBindVertexBuffers"));
    vk->cmd_draw                  = reinterpret_cast<PFN_vkCmdDraw>(load_dev("vkCmdDraw"));
    vk->cmd_set_viewport          = reinterpret_cast<PFN_vkCmdSetViewport>(load_dev("vkCmdSetViewport"));
    vk->cmd_set_scissor           = reinterpret_cast<PFN_vkCmdSetScissor>(load_dev("vkCmdSetScissor"));
    vk->cmd_barrier               = reinterpret_cast<PFN_vkCmdPipelineBarrier>(load_dev("vkCmdPipelineBarrier"));
    vk->cmd_clear_color           = reinterpret_cast<PFN_vkCmdClearColorImage>(load_dev("vkCmdClearColorImage"));
    vk->cmd_copy_buf_to_img       = reinterpret_cast<PFN_vkCmdCopyBufferToImage>(load_dev("vkCmdCopyBufferToImage"));
    vk->create_buffer             = reinterpret_cast<PFN_vkCreateBuffer>(load_dev("vkCreateBuffer"));
    vk->destroy_buffer            = reinterpret_cast<PFN_vkDestroyBuffer>(load_dev("vkDestroyBuffer"));
    vk->get_buf_mem_reqs          = reinterpret_cast<PFN_vkGetBufferMemoryRequirements>(load_dev("vkGetBufferMemoryRequirements"));
    vk->create_image              = reinterpret_cast<PFN_vkCreateImage>(load_dev("vkCreateImage"));
    vk->destroy_image             = reinterpret_cast<PFN_vkDestroyImage>(load_dev("vkDestroyImage"));
    vk->get_img_mem_reqs          = reinterpret_cast<PFN_vkGetImageMemoryRequirements>(load_dev("vkGetImageMemoryRequirements"));
    vk->bind_img_mem              = reinterpret_cast<PFN_vkBindImageMemory>(load_dev("vkBindImageMemory"));
    vk->create_sampler            = reinterpret_cast<PFN_vkCreateSampler>(load_dev("vkCreateSampler"));
    vk->destroy_sampler           = reinterpret_cast<PFN_vkDestroySampler>(load_dev("vkDestroySampler"));
    vk->create_desc_layout        = reinterpret_cast<PFN_vkCreateDescriptorSetLayout>(load_dev("vkCreateDescriptorSetLayout"));
    vk->destroy_desc_layout       = reinterpret_cast<PFN_vkDestroyDescriptorSetLayout>(load_dev("vkDestroyDescriptorSetLayout"));
    vk->create_desc_pool          = reinterpret_cast<PFN_vkCreateDescriptorPool>(load_dev("vkCreateDescriptorPool"));
    vk->destroy_desc_pool         = reinterpret_cast<PFN_vkDestroyDescriptorPool>(load_dev("vkDestroyDescriptorPool"));
    vk->alloc_desc_sets           = reinterpret_cast<PFN_vkAllocateDescriptorSets>(load_dev("vkAllocateDescriptorSets"));
    vk->free_desc_sets            = reinterpret_cast<PFN_vkFreeDescriptorSets>(load_dev("vkFreeDescriptorSets"));
    vk->update_desc_sets          = reinterpret_cast<PFN_vkUpdateDescriptorSets>(load_dev("vkUpdateDescriptorSets"));
    vk->alloc_mem                 = reinterpret_cast<PFN_vkAllocateMemory>(load_dev("vkAllocateMemory"));
    vk->free_mem                  = reinterpret_cast<PFN_vkFreeMemory>(load_dev("vkFreeMemory"));
    vk->bind_buf_mem              = reinterpret_cast<PFN_vkBindBufferMemory>(load_dev("vkBindBufferMemory"));
    vk->map_mem                   = reinterpret_cast<PFN_vkMapMemory>(load_dev("vkMapMemory"));
    vk->unmap_mem                 = reinterpret_cast<PFN_vkUnmapMemory>(load_dev("vkUnmapMemory"));
    vk->create_sem                = reinterpret_cast<PFN_vkCreateSemaphore>(load_dev("vkCreateSemaphore"));
    vk->destroy_sem               = reinterpret_cast<PFN_vkDestroySemaphore>(load_dev("vkDestroySemaphore"));
    vk->create_fence              = reinterpret_cast<PFN_vkCreateFence>(load_dev("vkCreateFence"));
    vk->destroy_fence             = reinterpret_cast<PFN_vkDestroyFence>(load_dev("vkDestroyFence"));
    vk->wait_fences               = reinterpret_cast<PFN_vkWaitForFences>(load_dev("vkWaitForFences"));
    vk->reset_fences              = reinterpret_cast<PFN_vkResetFences>(load_dev("vkResetFences"));
    vk->queue_submit              = reinterpret_cast<PFN_vkQueueSubmit>(load_dev("vkQueueSubmit"));
    return vk->create_swapchain && vk->get_queue && vk->queue_submit && vk->queue_present;
}

static uint32_t find_mem_type(AndroidVulkanImpl* vk, uint32_t type_bits, VkMemoryPropertyFlags want) {
    VkPhysicalDeviceMemoryProperties mp{};
    vk->get_mem_props(vk->physical_device, &mp);
    for (uint32_t i = 0; i < mp.memoryTypeCount; ++i) {
        if ((type_bits & (1u << i)) && ((mp.memoryTypes[i].propertyFlags & want) == want)) {
            return i;
        }
    }
    for (uint32_t i = 0; i < mp.memoryTypeCount; ++i) {
        if (type_bits & (1u << i)) return i;
    }
    return UINT32_MAX;
}

static uint32_t sampler_slot_index(Gx2TexWrapMode wu, Gx2TexWrapMode wv) noexcept {
    const uint32_t u = static_cast<uint32_t>(wu) < 3u ? static_cast<uint32_t>(wu) : 0u;
    const uint32_t v = static_cast<uint32_t>(wv) < 3u ? static_cast<uint32_t>(wv) : 0u;
    return u * 3u + v;
}

static VkDescriptorSet get_or_alloc_desc(AndroidVulkanImpl* vk, AndroidVulkanImpl::GpuTexture& gt,
                                         Gx2TexWrapMode wu, Gx2TexWrapMode wv) {
    const uint32_t slot = sampler_slot_index(wu, wv);
    if (gt.descs[slot] != VK_NULL_HANDLE) return gt.descs[slot];
    VkSampler samp = vk->samplers[slot] ? vk->samplers[slot] : vk->samplers[0];
    if (!samp || !gt.view || !vk->desc_pool || !vk->desc_layout || !vk->alloc_desc_sets || !vk->update_desc_sets) {
        return gt.descs[0];
    }
    VkDescriptorSetAllocateInfo dsai{};
    dsai.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO;
    dsai.descriptorPool = vk->desc_pool;
    dsai.descriptorSetCount = 1;
    dsai.pSetLayouts = &vk->desc_layout;
    VkDescriptorSet ds = VK_NULL_HANDLE;
    if (vk->alloc_desc_sets(vk->device, &dsai, &ds) != VK_SUCCESS) {
        return gt.descs[0];
    }
    VkDescriptorImageInfo dii{};
    dii.sampler = samp;
    dii.imageView = gt.view;
    dii.imageLayout = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
    VkWriteDescriptorSet wds{};
    wds.sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
    wds.dstSet = ds;
    wds.dstBinding = 0;
    wds.descriptorCount = 1;
    wds.descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
    wds.pImageInfo = &dii;
    vk->update_desc_sets(vk->device, 1, &wds, 0, nullptr);
    gt.descs[slot] = ds;
    return ds;
}

static void destroy_gpu_texture(AndroidVulkanImpl* vk, AndroidVulkanImpl::GpuTexture& gt) {
    if (vk->desc_pool && vk->free_desc_sets) {
        for (int i = 0; i < 9; ++i) {
            if (gt.descs[i] != VK_NULL_HANDLE) {
                vk->free_desc_sets(vk->device, vk->desc_pool, 1, &gt.descs[i]);
                gt.descs[i] = VK_NULL_HANDLE;
            }
        }
    }
    if (gt.view && vk->destroy_image_view) vk->destroy_image_view(vk->device, gt.view, nullptr);
    if (gt.image && vk->destroy_image) vk->destroy_image(vk->device, gt.image, nullptr);
    if (gt.memory && vk->free_mem) vk->free_mem(vk->device, gt.memory, nullptr);
    gt = {};
}

static bool create_gpu_texture(AndroidVulkanImpl* vk, uint32_t w, uint32_t h, uint64_t hash,
                               AndroidVulkanImpl::GpuTexture& out) {
    if (!vk->create_image || !vk->get_img_mem_reqs || !vk->alloc_mem || !vk->bind_img_mem ||
        !vk->create_image_view || !vk->alloc_desc_sets || !vk->update_desc_sets ||
        !vk->desc_pool || !vk->desc_layout || !vk->samplers[0]) {
        return false;
    }
    VkImageCreateInfo ici{};
    ici.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
    ici.imageType = VK_IMAGE_TYPE_2D;
    ici.format = VK_FORMAT_R8G8B8A8_UNORM;
    ici.extent = {w, h, 1};
    ici.mipLevels = 1;
    ici.arrayLayers = 1;
    ici.samples = VK_SAMPLE_COUNT_1_BIT;
    ici.tiling = VK_IMAGE_TILING_OPTIMAL;
    ici.usage = VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
    ici.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    ici.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    if (vk->create_image(vk->device, &ici, nullptr, &out.image) != VK_SUCCESS) return false;

    VkMemoryRequirements req{};
    vk->get_img_mem_reqs(vk->device, out.image, &req);
    uint32_t mem_idx = find_mem_type(vk, req.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
    if (mem_idx == UINT32_MAX) { destroy_gpu_texture(vk, out); return false; }

    VkMemoryAllocateInfo mai{};
    mai.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
    mai.allocationSize = req.size;
    mai.memoryTypeIndex = mem_idx;
    if (vk->alloc_mem(vk->device, &mai, nullptr, &out.memory) != VK_SUCCESS) {
        destroy_gpu_texture(vk, out);
        return false;
    }
    vk->bind_img_mem(vk->device, out.image, out.memory, 0);

    VkImageViewCreateInfo ivci{};
    ivci.sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO;
    ivci.image = out.image;
    ivci.viewType = VK_IMAGE_VIEW_TYPE_2D;
    ivci.format = VK_FORMAT_R8G8B8A8_UNORM;
    ivci.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    if (vk->create_image_view(vk->device, &ivci, nullptr, &out.view) != VK_SUCCESS) {
        destroy_gpu_texture(vk, out);
        return false;
    }

    out.width = w;
    out.height = h;
    out.hash = hash;
    out.byte_size = static_cast<size_t>(req.size);
    if (get_or_alloc_desc(vk, out, Gx2TexWrapMode::ClampToEdge, Gx2TexWrapMode::ClampToEdge) == VK_NULL_HANDLE) {
        destroy_gpu_texture(vk, out);
        return false;
    }
    return true;
}

static void record_upload_texture(AndroidVulkanImpl* vk, VkCommandBuffer cmd, VkImage dst_img, uint32_t w, uint32_t h,
                                  VkDeviceSize staging_offset) {
    VkImageSubresourceRange range{VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    VkImageMemoryBarrier to_dst{};
    to_dst.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
    to_dst.oldLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    to_dst.newLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
    to_dst.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    to_dst.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    to_dst.image = dst_img;
    to_dst.subresourceRange = range;
    to_dst.dstAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
    vk->cmd_barrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                    0, 0, nullptr, 0, nullptr, 1, &to_dst);

    VkBufferImageCopy region{};
    region.bufferOffset = staging_offset;
    region.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
    region.imageExtent = {w, h, 1};
    vk->cmd_copy_buf_to_img(cmd, vk->staging_buffer, dst_img,
                            VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &region);

    VkImageMemoryBarrier to_sample{};
    to_sample.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
    to_sample.oldLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
    to_sample.newLayout = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
    to_sample.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    to_sample.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    to_sample.image = dst_img;
    to_sample.subresourceRange = range;
    to_sample.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
    to_sample.dstAccessMask = VK_ACCESS_SHADER_READ_BIT;
    vk->cmd_barrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                    0, 0, nullptr, 0, nullptr, 1, &to_sample);
}

static void build_render_pass_and_pipeline(AndroidVulkanImpl* vk) {
    if (!vk->create_render_pass || !vk->create_image_view || !vk->create_framebuffer) return;

    // Adreno TBDR-friendly single-subpass RenderPass (LOAD_OP_CLEAR -> STORE_OP_STORE -> PRESENT_SRC_KHR)
    VkAttachmentDescription color_att{};
    color_att.format = vk->swapchain_format;
    color_att.samples = VK_SAMPLE_COUNT_1_BIT;
    color_att.loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR;
    color_att.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
    color_att.stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE;
    color_att.stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
    color_att.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    color_att.finalLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;

    // Create hardware D32_SFLOAT depth buffer for 3D Z-buffering (SM3DW, MK8) while preserving 2D painter's order (z<=z)
    bool has_depth = false;
    if (vk->create_image && vk->get_img_mem_reqs && vk->alloc_mem && vk->bind_img_mem && vk->create_image_view) {
        VkImageCreateInfo ici{};
        ici.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
        ici.imageType = VK_IMAGE_TYPE_2D;
        ici.format = VK_FORMAT_D32_SFLOAT;
        ici.extent = {vk->extent.width, vk->extent.height, 1};
        ici.mipLevels = 1;
        ici.arrayLayers = 1;
        ici.samples = VK_SAMPLE_COUNT_1_BIT;
        ici.tiling = VK_IMAGE_TILING_OPTIMAL;
        ici.usage = VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT;
        ici.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
        ici.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
        if (vk->create_image(vk->device, &ici, nullptr, &vk->depth_image) == VK_SUCCESS) {
            VkMemoryRequirements dreq{};
            vk->get_img_mem_reqs(vk->device, vk->depth_image, &dreq);
            const uint32_t dmem_idx = find_mem_type(vk, dreq.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            if (dmem_idx != UINT32_MAX) {
                VkMemoryAllocateInfo dmai{};
                dmai.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
                dmai.allocationSize = dreq.size;
                dmai.memoryTypeIndex = dmem_idx;
                if (vk->alloc_mem(vk->device, &dmai, nullptr, &vk->depth_memory) == VK_SUCCESS) {
                    vk->bind_img_mem(vk->device, vk->depth_image, vk->depth_memory, 0);
                    VkImageViewCreateInfo div{};
                    div.sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO;
                    div.image = vk->depth_image;
                    div.viewType = VK_IMAGE_VIEW_TYPE_2D;
                    div.format = VK_FORMAT_D32_SFLOAT;
                    div.subresourceRange = {VK_IMAGE_ASPECT_DEPTH_BIT, 0, 1, 0, 1};
                    if (vk->create_image_view(vk->device, &div, nullptr, &vk->depth_view) == VK_SUCCESS) {
                        has_depth = true;
                    }
                }
            }
        }
    }

    VkAttachmentDescription depth_att{};
    depth_att.format = VK_FORMAT_D32_SFLOAT;
    depth_att.samples = VK_SAMPLE_COUNT_1_BIT;
    depth_att.loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR;
    depth_att.storeOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
    depth_att.stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE;
    depth_att.stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
    depth_att.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    depth_att.finalLayout = VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL;

    VkAttachmentDescription attachments[2] = {color_att, depth_att};

    VkAttachmentReference color_ref{};
    color_ref.attachment = 0;
    color_ref.layout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;

    VkAttachmentReference depth_ref{};
    depth_ref.attachment = 1;
    depth_ref.layout = VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL;

    VkSubpassDescription subpass{};
    subpass.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
    subpass.colorAttachmentCount = 1;
    subpass.pColorAttachments = &color_ref;
    subpass.pDepthStencilAttachment = has_depth ? &depth_ref : nullptr;

    VkSubpassDependency dep{};
    dep.srcSubpass = VK_SUBPASS_EXTERNAL;
    dep.dstSubpass = 0;
    dep.srcStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT |
                       (has_depth ? VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT : 0u);
    dep.dstStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT |
                       (has_depth ? VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT : 0u);
    dep.dstAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT |
                        (has_depth ? VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT : 0u);

    VkRenderPassCreateInfo rp_ci{};
    rp_ci.sType = VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO;
    rp_ci.attachmentCount = has_depth ? 2u : 1u;
    rp_ci.pAttachments = attachments;
    rp_ci.subpassCount = 1;
    rp_ci.pSubpasses = &subpass;
    rp_ci.dependencyCount = 1;
    rp_ci.pDependencies = &dep;

    if (vk->create_render_pass(vk->device, &rp_ci, nullptr, &vk->render_pass) != VK_SUCCESS) {
        return;
    }

    vk->image_views.resize(vk->images.size(), VK_NULL_HANDLE);
    vk->framebuffers.resize(vk->images.size(), VK_NULL_HANDLE);
    for (size_t i = 0; i < vk->images.size(); ++i) {
        VkImageViewCreateInfo iv_ci{};
        iv_ci.sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO;
        iv_ci.image = vk->images[i];
        iv_ci.viewType = VK_IMAGE_VIEW_TYPE_2D;
        iv_ci.format = vk->swapchain_format;
        iv_ci.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        if (vk->create_image_view(vk->device, &iv_ci, nullptr, &vk->image_views[i]) != VK_SUCCESS) {
            return;
        }
        VkImageView fb_atts[2] = {vk->image_views[i], vk->depth_view};
        VkFramebufferCreateInfo fb_ci{};
        fb_ci.sType = VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO;
        fb_ci.renderPass = vk->render_pass;
        fb_ci.attachmentCount = has_depth ? 2u : 1u;
        fb_ci.pAttachments = fb_atts;
        fb_ci.width = vk->extent.width;
        fb_ci.height = vk->extent.height;
        fb_ci.layers = 1;
        if (vk->create_framebuffer(vk->device, &fb_ci, nullptr, &vk->framebuffers[i]) != VK_SUCCESS) {
            return;
        }
    }

    // Create 3x3 Sampler matrix (Clamp / Repeat / MirroredRepeat) + DescriptorSetLayout + DescriptorPool
    if (vk->create_sampler && vk->create_desc_layout && vk->create_desc_pool) {
        const VkSamplerAddressMode modes[3] = {
            VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
            VK_SAMPLER_ADDRESS_MODE_REPEAT,
            VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT,
        };
        for (int u = 0; u < 3; ++u) {
            for (int v = 0; v < 3; ++v) {
                VkSamplerCreateInfo sci{};
                sci.sType = VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO;
                sci.magFilter = VK_FILTER_LINEAR;
                sci.minFilter = VK_FILTER_LINEAR;
                sci.mipmapMode = VK_SAMPLER_MIPMAP_MODE_LINEAR;
                sci.addressModeU = modes[u];
                sci.addressModeV = modes[v];
                sci.addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
                sci.maxAnisotropy = 1.0f;
                vk->create_sampler(vk->device, &sci, nullptr, &vk->samplers[u * 3 + v]);
            }
        }

        VkDescriptorSetLayoutBinding dslb{};
        dslb.binding = 0;
        dslb.descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
        dslb.descriptorCount = 1;
        dslb.stageFlags = VK_SHADER_STAGE_FRAGMENT_BIT;
        VkDescriptorSetLayoutCreateInfo dsl_ci{};
        dsl_ci.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO;
        dsl_ci.bindingCount = 1;
        dsl_ci.pBindings = &dslb;
        vk->create_desc_layout(vk->device, &dsl_ci, nullptr, &vk->desc_layout);

        VkDescriptorPoolSize dps{};
        dps.type = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
        dps.descriptorCount = 2048;
        VkDescriptorPoolCreateInfo dp_ci{};
        dp_ci.sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO;
        dp_ci.flags = VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT;
        dp_ci.maxSets = 2048;
        dp_ci.poolSizeCount = 1;
        dp_ci.pPoolSizes = &dps;
        vk->create_desc_pool(vk->device, &dp_ci, nullptr, &vk->desc_pool);
    }

    // Build default SPIR-V graphics pipeline from LatteToSpirvCompiler
    if (!vk->create_shader_module || !vk->create_pipeline_layout || !vk->create_graphics_pipelines) {
        return;
    }
    const auto vs_spv = LatteToSpirvCompiler::create_fullscreen_passthrough(LatteShaderStage::Vertex);
    const auto fs_spv = LatteToSpirvCompiler::create_fullscreen_passthrough(LatteShaderStage::Fragment);

    VkShaderModule vs_mod = VK_NULL_HANDLE;
    VkShaderModule fs_mod = VK_NULL_HANDLE;
    VkShaderModuleCreateInfo vs_ci{};
    vs_ci.sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO;
    vs_ci.codeSize = vs_spv.words.size() * sizeof(uint32_t);
    vs_ci.pCode = vs_spv.words.data();
    VkShaderModuleCreateInfo fs_ci{};
    fs_ci.sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO;
    fs_ci.codeSize = fs_spv.words.size() * sizeof(uint32_t);
    fs_ci.pCode = fs_spv.words.data();

    if (vk->create_shader_module(vk->device, &vs_ci, nullptr, &vs_mod) == VK_SUCCESS &&
        vk->create_shader_module(vk->device, &fs_ci, nullptr, &fs_mod) == VK_SUCCESS) {
        VkPipelineLayoutCreateInfo pl_ci{};
        pl_ci.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO;
        if (vk->desc_layout != VK_NULL_HANDLE) {
            pl_ci.setLayoutCount = 1;
            pl_ci.pSetLayouts = &vk->desc_layout;
        }
        if (vk->create_pipeline_layout(vk->device, &pl_ci, nullptr, &vk->pipeline_layout) == VK_SUCCESS) {
            VkPipelineShaderStageCreateInfo stages[2]{};
            stages[0].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
            stages[0].stage = VK_SHADER_STAGE_VERTEX_BIT;
            stages[0].module = vs_mod;
            stages[0].pName = "main";
            stages[1].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
            stages[1].stage = VK_SHADER_STAGE_FRAGMENT_BIT;
            stages[1].module = fs_mod;
            stages[1].pName = "main";

            VkVertexInputBindingDescription bind_desc{};
            bind_desc.binding = 0;
            bind_desc.stride = sizeof(Gx2RenderVertex); // 40 bytes: vec4 pos + vec4 color + vec2 uv
            bind_desc.inputRate = VK_VERTEX_INPUT_RATE_VERTEX;

            VkVertexInputAttributeDescription attr_desc[3]{};
            attr_desc[0] = {0, 0, VK_FORMAT_R32G32B32A32_SFLOAT, 0};
            attr_desc[1] = {1, 0, VK_FORMAT_R32G32B32A32_SFLOAT, 16};
            attr_desc[2] = {2, 0, VK_FORMAT_R32G32_SFLOAT, 32};

            VkPipelineVertexInputStateCreateInfo vi_ci{};
            vi_ci.sType = VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO;
            vi_ci.vertexBindingDescriptionCount = 1;
            vi_ci.pVertexBindingDescriptions = &bind_desc;
            vi_ci.vertexAttributeDescriptionCount = 3;
            vi_ci.pVertexAttributeDescriptions = attr_desc;

            VkPipelineInputAssemblyStateCreateInfo ia_ci{};
            ia_ci.sType = VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO;
            ia_ci.topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;

            VkPipelineViewportStateCreateInfo vp_ci{};
            vp_ci.sType = VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO;
            vp_ci.viewportCount = 1;
            vp_ci.scissorCount = 1;

            VkPipelineRasterizationStateCreateInfo rs_ci{};
            rs_ci.sType = VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO;
            rs_ci.polygonMode = VK_POLYGON_MODE_FILL;
            rs_ci.cullMode = VK_CULL_MODE_NONE;
            rs_ci.frontFace = VK_FRONT_FACE_COUNTER_CLOCKWISE;
            rs_ci.lineWidth = 1.0f;

            VkPipelineMultisampleStateCreateInfo ms_ci{};
            ms_ci.sType = VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO;
            ms_ci.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;

            VkPipelineColorBlendAttachmentState cb_att{};
            cb_att.blendEnable = VK_TRUE;
            cb_att.srcColorBlendFactor = VK_BLEND_FACTOR_SRC_ALPHA;
            cb_att.dstColorBlendFactor = VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
            cb_att.colorBlendOp = VK_BLEND_OP_ADD;
            cb_att.srcAlphaBlendFactor = VK_BLEND_FACTOR_ONE;
            cb_att.dstAlphaBlendFactor = VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
            cb_att.alphaBlendOp = VK_BLEND_OP_ADD;
            cb_att.colorWriteMask = VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT |
                                    VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT;
            VkPipelineColorBlendStateCreateInfo cb_ci{};
            cb_ci.sType = VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO;
            cb_ci.attachmentCount = 1;
            cb_ci.pAttachments = &cb_att;

            VkDynamicState dyn_states[] = {VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR};
            VkPipelineDynamicStateCreateInfo dyn_ci{};
            dyn_ci.sType = VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO;
            dyn_ci.dynamicStateCount = 2;
            dyn_ci.pDynamicStates = dyn_states;

            VkPipelineDepthStencilStateCreateInfo ds_ci{};
            ds_ci.sType = VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO;
            ds_ci.depthTestEnable = has_depth ? VK_TRUE : VK_FALSE;
            ds_ci.depthWriteEnable = has_depth ? VK_TRUE : VK_FALSE;
            ds_ci.depthCompareOp = VK_COMPARE_OP_LESS_OR_EQUAL;

            VkGraphicsPipelineCreateInfo gp_ci{};
            gp_ci.sType = VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO;
            gp_ci.stageCount = 2;
            gp_ci.pStages = stages;
            gp_ci.pVertexInputState = &vi_ci;
            gp_ci.pInputAssemblyState = &ia_ci;
            gp_ci.pViewportState = &vp_ci;
            gp_ci.pRasterizationState = &rs_ci;
            gp_ci.pMultisampleState = &ms_ci;
            gp_ci.pDepthStencilState = has_depth ? &ds_ci : nullptr;
            gp_ci.pColorBlendState = &cb_ci;
            gp_ci.pDynamicState = &dyn_ci;
            gp_ci.layout = vk->pipeline_layout;
            gp_ci.renderPass = vk->render_pass;
            gp_ci.subpass = 0;

            // Load or create persistent VkPipelineCache for instant Adreno/Turnip pipeline warm-up
            if (vk->create_pipeline_cache) {
                std::vector<uint8_t> cached_blob;
                if (!vk->pipeline_cache_path.empty()) {
                    std::ifstream in(vk->pipeline_cache_path, std::ios::binary | std::ios::ate);
                    if (in.is_open()) {
                        const std::streamoff sz = in.tellg();
                        if (sz > 0 && sz <= 16 * 1024 * 1024) {
                            cached_blob.resize(static_cast<size_t>(sz));
                            in.seekg(0, std::ios::beg);
                            in.read(reinterpret_cast<char*>(cached_blob.data()), sz);
                        }
                    }
                }
                VkPipelineCacheCreateInfo pcci{};
                pcci.sType = VK_STRUCTURE_TYPE_PIPELINE_CACHE_CREATE_INFO;
                pcci.initialDataSize = cached_blob.size();
                pcci.pInitialData = cached_blob.empty() ? nullptr : cached_blob.data();
                vk->create_pipeline_cache(vk->device, &pcci, nullptr, &vk->pipeline_cache);
            }

            if (vk->create_graphics_pipelines(vk->device, vk->pipeline_cache, 1, &gp_ci, nullptr,
                                              &vk->graphics_pipeline) == VK_SUCCESS) {
                Logger::info("Vulkan", has_depth
                    ? "Created GX2->Vulkan graphics pipeline & TBDR RenderPass (with D32_SFLOAT Z-buffer + VkPipelineCache)"
                    : "Created GX2->Vulkan graphics pipeline & TBDR RenderPass");
            }
            // Secondary additive-blending pipeline for GX2 lens flares, bloom, and glow sprites (depth test on, depth write off)
            ds_ci.depthWriteEnable = VK_FALSE;
            cb_att.srcColorBlendFactor = VK_BLEND_FACTOR_SRC_ALPHA;
            cb_att.dstColorBlendFactor = VK_BLEND_FACTOR_ONE;
            cb_att.srcAlphaBlendFactor = VK_BLEND_FACTOR_ONE;
            cb_att.dstAlphaBlendFactor = VK_BLEND_FACTOR_ONE;
            vk->create_graphics_pipelines(vk->device, vk->pipeline_cache, 1, &gp_ci, nullptr,
                                          &vk->additive_pipeline);
        }
    }
    if (vs_mod && vk->destroy_shader_module) vk->destroy_shader_module(vk->device, vs_mod, nullptr);
    if (fs_mod && vk->destroy_shader_module) vk->destroy_shader_module(vk->device, fs_mod, nullptr);

    // Allocate persistent host-visible double-buffered dynamic vertex buffer (2 frames in flight)
    if (vk->create_buffer && vk->get_buf_mem_reqs && vk->alloc_mem && vk->bind_buf_mem &&
        vk->map_mem && vk->get_mem_props) {
        const VkDeviceSize vb_size = AndroidVulkanImpl::MAX_FRAMES_IN_FLIGHT *
                                     AndroidVulkanImpl::MAX_VB_VERTS * sizeof(Gx2RenderVertex);
        VkBufferCreateInfo bci{};
        bci.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO;
        bci.size = vb_size;
        bci.usage = VK_BUFFER_USAGE_VERTEX_BUFFER_BIT;
        bci.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
        if (vk->create_buffer(vk->device, &bci, nullptr, &vk->vertex_buffer) == VK_SUCCESS) {
            VkMemoryRequirements req{};
            vk->get_buf_mem_reqs(vk->device, vk->vertex_buffer, &req);
            VkPhysicalDeviceMemoryProperties mp{};
            vk->get_mem_props(vk->physical_device, &mp);
            const VkMemoryPropertyFlags want =
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;
            uint32_t mem_idx = UINT32_MAX;
            for (uint32_t i = 0; i < mp.memoryTypeCount; ++i) {
                if ((req.memoryTypeBits & (1u << i)) && ((mp.memoryTypes[i].propertyFlags & want) == want)) {
                    mem_idx = i;
                    break;
                }
            }
            if (mem_idx != UINT32_MAX) {
                VkMemoryAllocateInfo mai{};
                mai.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
                mai.allocationSize = req.size;
                mai.memoryTypeIndex = mem_idx;
                if (vk->alloc_mem(vk->device, &mai, nullptr, &vk->vertex_memory) == VK_SUCCESS) {
                    vk->bind_buf_mem(vk->device, vk->vertex_buffer, vk->vertex_memory, 0);
                    vk->map_mem(vk->device, vk->vertex_memory, 0, vb_size, 0, &vk->vertex_mapped);
                    Logger::info("Vulkan", "Allocated dynamic GX2 vertex buffer");
                }
            }
        }

        // Allocate 32 MiB host-visible staging buffer for streaming GX2 2D textures into VRAM
        VkBufferCreateInfo sbci{};
        sbci.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO;
        sbci.size = AndroidVulkanImpl::STAGING_SIZE;
        sbci.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT;
        sbci.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
        if (vk->create_buffer(vk->device, &sbci, nullptr, &vk->staging_buffer) == VK_SUCCESS) {
            VkMemoryRequirements sreq{};
            vk->get_buf_mem_reqs(vk->device, vk->staging_buffer, &sreq);
            const uint32_t smem_idx = find_mem_type(
                vk, sreq.memoryTypeBits,
                VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
            if (smem_idx != UINT32_MAX) {
                VkMemoryAllocateInfo smai{};
                smai.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
                smai.allocationSize = sreq.size;
                smai.memoryTypeIndex = smem_idx;
                if (vk->alloc_mem(vk->device, &smai, nullptr, &vk->staging_memory) == VK_SUCCESS) {
                    vk->bind_buf_mem(vk->device, vk->staging_buffer, vk->staging_memory, 0);
                    vk->map_mem(vk->device, vk->staging_memory, 0, AndroidVulkanImpl::STAGING_SIZE, 0,
                                &vk->staging_mapped);
                }
            }
        }
        create_gpu_texture(vk, 1, 1, 1, vk->white_tex);
    }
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
    app_info.applicationVersion = VK_MAKE_VERSION(0, 13, 0);
    app_info.pEngineName = "U Native GX2-Vulkan";
    app_info.engineVersion = VK_MAKE_VERSION(0, 13, 0);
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
        if (vk->using_custom_driver) {
            Logger::warn("Vulkan", "Custom driver failed vkCreateDevice; falling back to System Vulkan");
            VulkanConfig fallback_cfg = config;
            fallback_cfg.custom_driver_dir.clear();
            fallback_cfg.custom_driver_lib.clear();
            fallback_cfg.patch_bcn_textures = false;
            return initialize(native_window, fallback_cfg);
        }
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
    // Always request IDENTITY preTransform so Android SurfaceFlinger handles display panel rotation
    // (critical on portrait-native OLED handhelds like Retroid Pocket 5 where currentTransform is ROTATE_90!).
    VkSurfaceTransformFlagBitsKHR pre_transform =
        (caps.supportedTransforms & VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR)
            ? VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR
            : caps.currentTransform;

    if (caps.currentExtent.width != UINT32_MAX && caps.currentExtent.width > 0 && caps.currentExtent.height > 0) {
        vk->extent = caps.currentExtent;
    } else {
        vk->extent = VkExtent2D{config.width, config.height};
    }
    // If SurfaceFlinger reported portrait currentExtent while we use IDENTITY in a landscape Activity, swap to landscape
    if (pre_transform == VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR &&
        vk->extent.width < vk->extent.height &&
        config.width >= config.height) {
        std::swap(vk->extent.width, vk->extent.height);
    }
    vk->extent.width = std::clamp(vk->extent.width, caps.minImageExtent.width, caps.maxImageExtent.width);
    vk->extent.height = std::clamp(vk->extent.height, caps.minImageExtent.height, caps.maxImageExtent.height);

    uint32_t desired_imgs = std::max(2u, caps.minImageCount);
    if (caps.maxImageCount > 0 && desired_imgs > caps.maxImageCount) {
        desired_imgs = caps.maxImageCount;
    }
    VkCompositeAlphaFlagBitsKHR comp_alpha = VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR;
    if (caps.supportedCompositeAlpha & VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR) {
        comp_alpha = VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR;
    }

    VkSwapchainCreateInfoKHR sc_ci{};
    sc_ci.sType = VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR;
    sc_ci.surface = vk->surface;
    sc_ci.minImageCount = desired_imgs;
    sc_ci.imageFormat = vk->swapchain_format;
    sc_ci.imageColorSpace = VK_COLOR_SPACE_SRGB_NONLINEAR_KHR;
    sc_ci.imageExtent = vk->extent;
    sc_ci.imageArrayLayers = 1;
    sc_ci.imageUsage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
    sc_ci.imageSharingMode = VK_SHARING_MODE_EXCLUSIVE;
    sc_ci.preTransform = pre_transform;
    sc_ci.compositeAlpha = comp_alpha;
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

    if (!config.cache_dir.empty()) {
        vk->pipeline_cache_path = config.cache_dir + "/unative_vk_pipeline.cache";
    }
    build_render_pass_and_pipeline(vk);

    VkCommandPoolCreateInfo cp_ci{};
    cp_ci.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO;
    cp_ci.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
    cp_ci.queueFamilyIndex = vk->queue_family;
    vk->create_cmd_pool(vk->device, &cp_ci, nullptr, &vk->cmd_pool);

    VkCommandBufferAllocateInfo cb_ai{};
    cb_ai.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO;
    cb_ai.commandPool = vk->cmd_pool;
    cb_ai.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
    cb_ai.commandBufferCount = AndroidVulkanImpl::MAX_FRAMES_IN_FLIGHT;
    vk->alloc_cmd_bufs(vk->device, &cb_ai, vk->cmd_bufs);

    VkSemaphoreCreateInfo sem_ci{};
    sem_ci.sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO;
    VkFenceCreateInfo fence_ci{};
    fence_ci.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO;
    fence_ci.flags = VK_FENCE_CREATE_SIGNALED_BIT;
    for (uint32_t fi = 0; fi < AndroidVulkanImpl::MAX_FRAMES_IN_FLIGHT; ++fi) {
        vk->create_sem(vk->device, &sem_ci, nullptr, &vk->img_avail[fi]);
        vk->create_sem(vk->device, &sem_ci, nullptr, &vk->render_done[fi]);
        vk->create_fence(vk->device, &fence_ci, nullptr, &vk->in_flight[fi]);
    }

    ready_ = true;
    current_fps_.store(0.0f, std::memory_order_relaxed);
    generated_frames_.store(0, std::memory_order_relaxed);
    presented_since_sample_ = 0;
    last_fps_sample_ns_ = 0;
    last_real_frame_ns_ = 0;
    prev_frame_verts_.clear();
    prev_frame_batches_.clear();
    Logger::info("Vulkan", "Initialized GPU: " + device_name_ + " (" + driver_info_ +
                           ", FG=" + std::to_string(config.frame_gen_mode) +
                           ", Cap=" + std::to_string(config.fps_cap) + ")");
    return VoidResult::ok();
#else
    (void)native_window;
    ready_ = true;
    current_fps_.store(0.0f, std::memory_order_relaxed);
    generated_frames_.store(0, std::memory_order_relaxed);
    presented_since_sample_ = 0;
    last_fps_sample_ns_ = 0;
    last_real_frame_ns_ = 0;
    prev_frame_verts_.clear();
    prev_frame_batches_.clear();
    device_name_ = "Headless Diagnostic Backend";
    driver_info_ = "Software / Unit Test Mode";
    return VoidResult::ok();
#endif
}

namespace {
uint64_t steady_now_ns() noexcept {
    return static_cast<uint64_t>(
        std::chrono::duration_cast<std::chrono::nanoseconds>(
            std::chrono::steady_clock::now().time_since_epoch()).count());
}

bool can_interpolate_frames(const std::vector<Gx2RenderVertex>& prev_v,
                            const std::vector<Gx2FrameDrawBatch>& prev_b,
                            const std::vector<Gx2RenderVertex>& cur_v,
                            const std::vector<Gx2FrameDrawBatch>& cur_b) noexcept {
    if (prev_v.empty() || prev_v.size() != cur_v.size() || prev_b.size() != cur_b.size()) return false;
    for (size_t i = 0; i < cur_b.size(); ++i) {
        if (prev_b[i].tex_image_va != cur_b[i].tex_image_va ||
            prev_b[i].vertex_count != cur_b[i].vertex_count) {
            return false;
        }
    }
    return true;
}

void build_midpoint_vertices(const std::vector<Gx2RenderVertex>& prev_v,
                             const std::vector<Gx2RenderVertex>& cur_v,
                             std::vector<Gx2RenderVertex>& out) {
    out.resize(cur_v.size());
    for (size_t i = 0; i < cur_v.size(); ++i) {
        const auto& a = prev_v[i];
        const auto& b = cur_v[i];
        // Avoid smearing across large scene cuts / camera teleports
        const bool cut = (std::abs(b.pos[0] - a.pos[0]) > 0.45f) || (std::abs(b.pos[1] - a.pos[1]) > 0.45f);
        if (cut) {
            out[i] = b;
            continue;
        }
        Gx2RenderVertex m{};
        for (int k = 0; k < 4; ++k) {
            m.pos[k]   = 0.5f * (a.pos[k] + b.pos[k]);
            m.color[k] = 0.5f * (a.color[k] + b.color[k]);
        }
        m.uv[0] = 0.5f * (a.uv[0] + b.uv[0]);
        m.uv[1] = 0.5f * (a.uv[1] + b.uv[1]);
        out[i] = m;
    }
}
} // namespace

void VulkanBackend::present_frame(const Gx2State& gx2) {
    if (!ready_) return;

    const uint64_t now_ns = steady_now_ns();
    // Apply optional FPS cap (30 / 60 FPS; 0 = Native, 999 = Unlocked)
    if (config_.fps_cap > 0 && config_.fps_cap < 900 && last_real_frame_ns_ != 0) {
        const uint64_t target_ns = 1'000'000'000ull / static_cast<uint64_t>(config_.fps_cap);
        if (now_ns < last_real_frame_ns_ + target_ns) {
            const uint64_t wait_ns = (last_real_frame_ns_ + target_ns) - now_ns;
            if (wait_ns <= 100'000'000ull) {
                std::this_thread::sleep_for(std::chrono::nanoseconds(wait_ns));
            }
        }
    }
    const uint64_t frame_start_ns = steady_now_ns();
    const uint64_t real_dt_ns = (last_real_frame_ns_ != 0 && frame_start_ns > last_real_frame_ns_)
                                    ? (frame_start_ns - last_real_frame_ns_)
                                    : 0;
    last_real_frame_ns_ = frame_start_ns;

    // Decide whether to synthesize an intermediate frame (v1 clean-room vertex/temporal Frame Generation)
    bool want_gen_frame = false;
    if (config_.frame_gen_mode != 0 &&
        can_interpolate_frames(prev_frame_verts_, prev_frame_batches_, gx2.frame_vertices(), gx2.frame_batches())) {
        if (config_.frame_gen_mode == 1) {
            // 2x Frame Gen: synthesize an intermediate midpoint frame between every consecutive rendered frame
            want_gen_frame = true;
        } else {
            // Adaptive 60 / Adaptive 120: synthesize an intermediate frame whenever native cadence is below target
            const float target = (config_.frame_gen_target_fps > 0)
                                     ? static_cast<float>(config_.frame_gen_target_fps)
                                     : (config_.frame_gen_mode == 3 ? 120.0f : 60.0f);
            const float native_fps = (real_dt_ns > 0) ? (1.0e9f / static_cast<float>(real_dt_ns)) : 0.0f;
            if (native_fps > 1.0f && native_fps < target * 0.92f) {
                want_gen_frame = true;
            }
        }
    }

    auto record_presented = [&]() {
        presented_since_sample_++;
        const uint64_t t = steady_now_ns();
        if (last_fps_sample_ns_ == 0) {
            last_fps_sample_ns_ = t;
        } else if (t - last_fps_sample_ns_ >= 500'000'000ull) {
            const double sec = static_cast<double>(t - last_fps_sample_ns_) / 1.0e9;
            current_fps_.store(static_cast<float>(static_cast<double>(presented_since_sample_) / sec),
                               std::memory_order_relaxed);
            presented_since_sample_ = 0;
            last_fps_sample_ns_ = t;
        }
    };

#if defined(UNATIVE_ENABLE_VULKAN) && defined(__ANDROID__)
    auto* vk = static_cast<AndroidVulkanImpl*>(impl_);
    if (!vk || vk->swapchain == VK_NULL_HANDLE) return;

    auto submit_one = [&](const std::vector<Gx2RenderVertex>& verts,
                          const std::vector<Gx2FrameDrawBatch>& batches,
                          bool upload_textures) {
        const uint32_t slot = vk->frame_slot;
        const uint32_t other_slot = (slot + 1u) % AndroidVulkanImpl::MAX_FRAMES_IN_FLIGHT;
        VkCommandBuffer cmd = vk->cmd_bufs[slot];
        VkFence fence = vk->in_flight[slot];
        VkSemaphore sem_acq = vk->img_avail[slot];
        VkSemaphore sem_done = vk->render_done[slot];

        // Use finite timeouts (100ms) and NEVER reset the fence before acquire_next_image succeeds,
        // otherwise VK_SUBOPTIMAL_KHR / VK_ERROR_OUT_OF_DATE_KHR leaves in_flight unsignaled forever!
        constexpr uint64_t WAIT_TIMEOUT_NS = 100'000'000ull;
        if (vk->wait_fences(vk->device, 1, &fence, VK_TRUE, WAIT_TIMEOUT_NS) != VK_SUCCESS) {
            return;
        }

        uint32_t img_idx = 0;
        const VkResult acq_res = vk->acquire_next_image(
            vk->device, vk->swapchain, WAIT_TIMEOUT_NS, sem_acq, VK_NULL_HANDLE, &img_idx);
        if (acq_res != VK_SUCCESS && acq_res != VK_SUBOPTIMAL_KHR) {
            return;
        }
        vk->reset_fences(vk->device, 1, &fence);
        vk->frame_slot = other_slot;

        vk->reset_cmd_buf(cmd, 0);
        VkCommandBufferBeginInfo bi{};
        bi.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
        bi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        vk->begin_cmd_buf(cmd, &bi);

        const auto& cc = gx2.clear_color();
        VkClearValue clear_val{};
        clear_val.color = {{cc.r, cc.g, cc.b, cc.a}};

        // Fast-path: only scan & upload textures when Gx2State decoded/updated a texture (or white_tex not uploaded yet)!
        vk->frame_counter++;
        const uint64_t cur_tex_epoch = gx2.texture_decode_epoch();
        const bool need_tex_sync = upload_textures &&
            (!vk->white_uploaded || cur_tex_epoch != vk->last_synced_tex_epoch);
        if (need_tex_sync && vk->staging_buffer != VK_NULL_HANDLE && vk->staging_mapped != nullptr &&
            vk->cmd_copy_buf_to_img && vk->cmd_barrier) {
            // Drain the other in-flight frame before touching shared staging_buffer or evicting VRAM textures
            if (vk->in_flight[other_slot] != VK_NULL_HANDLE) {
                vk->wait_fences(vk->device, 1, &vk->in_flight[other_slot], VK_TRUE, WAIT_TIMEOUT_NS);
            }
            for (const auto& batch : batches) {
                if (batch.tex_image_va == 0) continue;
                if (auto it = vk->gpu_textures.find(batch.tex_image_va); it != vk->gpu_textures.end()) {
                    it->second.last_used_frame = vk->frame_counter;
                }
            }
            constexpr size_t MAX_GPU_TEX_BYTES = 384u * 1024u * 1024u;
            size_t stage_off = 0;
            bool all_synced = true;
            if (!vk->white_uploaded && vk->white_tex.image != VK_NULL_HANDLE) {
                const uint8_t white_px[4] = {255, 255, 255, 255};
                std::memcpy(static_cast<uint8_t*>(vk->staging_mapped) + stage_off, white_px, 4);
                record_upload_texture(vk, cmd, vk->white_tex.image, 1, 1, stage_off);
                stage_off += 16;
                vk->white_uploaded = true;
            }
            for (const auto& batch : batches) {
                if (batch.tex_image_va == 0) continue;
                auto it = vk->gpu_textures.find(batch.tex_image_va);
                if (it != vk->gpu_textures.end() && it->second.hash == batch.tex_hash) {
                    it->second.last_used_frame = vk->frame_counter;
                    continue;
                }
                const auto* cpu_tex = gx2.find_decoded_texture(batch.tex_image_va);
                if (!cpu_tex || cpu_tex->rgba.empty()) continue;
                const size_t bytes = cpu_tex->rgba.size();
                if (stage_off + bytes > AndroidVulkanImpl::STAGING_SIZE) {
                    all_synced = false;
                    continue;
                }

                if (it != vk->gpu_textures.end()) {
                    if (it->second.width == cpu_tex->width && it->second.height == cpu_tex->height) {
                        std::memcpy(static_cast<uint8_t*>(vk->staging_mapped) + stage_off, cpu_tex->rgba.data(), bytes);
                        record_upload_texture(vk, cmd, it->second.image, cpu_tex->width, cpu_tex->height, stage_off);
                        it->second.hash = cpu_tex->hash;
                        it->second.last_used_frame = vk->frame_counter;
                        stage_off = (stage_off + bytes + 15u) & ~size_t(15);
                        continue;
                    }
                }
                // True LRU VRAM eviction — safe because BOTH in-flight fences are signaled!
                while (!vk->gpu_textures.empty() &&
                       (vk->gpu_textures.size() >= 800 || vk->gpu_tex_bytes + bytes > MAX_GPU_TEX_BYTES)) {
                    auto victim = vk->gpu_textures.end();
                    uint64_t oldest = UINT64_MAX;
                    for (auto vit = vk->gpu_textures.begin(); vit != vk->gpu_textures.end(); ++vit) {
                        if (vit->first == batch.tex_image_va) continue;
                        if (vit->second.last_used_frame < vk->frame_counter && vit->second.last_used_frame < oldest) {
                            oldest = vit->second.last_used_frame;
                            victim = vit;
                        }
                    }
                    if (victim == vk->gpu_textures.end()) break;
                    vk->gpu_tex_bytes -= std::min(vk->gpu_tex_bytes, victim->second.byte_size);
                    destroy_gpu_texture(vk, victim->second);
                    vk->gpu_textures.erase(victim);
                }
                it = vk->gpu_textures.find(batch.tex_image_va);
                if (vk->gpu_textures.size() >= 900) continue;
                AndroidVulkanImpl::GpuTexture gt{};
                if (create_gpu_texture(vk, cpu_tex->width, cpu_tex->height, cpu_tex->hash, gt)) {
                    gt.last_used_frame = vk->frame_counter;
                    std::memcpy(static_cast<uint8_t*>(vk->staging_mapped) + stage_off, cpu_tex->rgba.data(), bytes);
                    record_upload_texture(vk, cmd, gt.image, gt.width, gt.height, stage_off);
                    stage_off = (stage_off + bytes + 15u) & ~size_t(15);
                    if (it != vk->gpu_textures.end()) {
                        vk->gpu_tex_bytes -= std::min(vk->gpu_tex_bytes, it->second.byte_size);
                        destroy_gpu_texture(vk, it->second);
                    }
                    vk->gpu_tex_bytes += gt.byte_size;
                    vk->gpu_textures[batch.tex_image_va] = gt;
                }
            }
            if (all_synced) {
                vk->last_synced_tex_epoch = cur_tex_epoch;
            }
        }

        if (vk->render_pass != VK_NULL_HANDLE && img_idx < vk->framebuffers.size() &&
            vk->framebuffers[img_idx] != VK_NULL_HANDLE && vk->cmd_begin_render_pass && vk->cmd_end_render_pass) {
            VkClearValue clear_vals[2]{};
            clear_vals[0] = clear_val;
            clear_vals[1].depthStencil = {1.0f, 0u};
            VkRenderPassBeginInfo rp_bi{};
            rp_bi.sType = VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO;
            rp_bi.renderPass = vk->render_pass;
            rp_bi.framebuffer = vk->framebuffers[img_idx];
            rp_bi.renderArea = {{0, 0}, vk->extent};
            rp_bi.clearValueCount = (vk->depth_view != VK_NULL_HANDLE) ? 2u : 1u;
            rp_bi.pClearValues = clear_vals;

            vk->cmd_begin_render_pass(cmd, &rp_bi, VK_SUBPASS_CONTENTS_INLINE);
            if (vk->graphics_pipeline != VK_NULL_HANDLE && vk->cmd_bind_pipeline &&
                vk->cmd_set_viewport && vk->cmd_set_scissor) {
                vk->cmd_bind_pipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, vk->graphics_pipeline);
                VkViewport vp{};
                vp.x = 0.0f;
                vp.y = 0.0f;
                vp.width = static_cast<float>(vk->extent.width);
                vp.height = static_cast<float>(vk->extent.height);
                vp.minDepth = 0.0f;
                vp.maxDepth = 1.0f;
                vk->cmd_set_viewport(cmd, 0, 1, &vp);
                VkRect2D sc{{0, 0}, vk->extent};
                vk->cmd_set_scissor(cmd, 0, 1, &sc);

                if (!verts.empty() && vk->vertex_buffer != VK_NULL_HANDLE && vk->vertex_mapped != nullptr &&
                    vk->cmd_bind_vertex_buffers && vk->cmd_draw) {
                    const size_t draw_verts = std::min(verts.size(), AndroidVulkanImpl::MAX_VB_VERTS);
                    const VkDeviceSize vb_byte_off =
                        static_cast<VkDeviceSize>(slot) * AndroidVulkanImpl::MAX_VB_VERTS * sizeof(Gx2RenderVertex);
                    std::memcpy(static_cast<uint8_t*>(vk->vertex_mapped) + vb_byte_off,
                                verts.data(), draw_verts * sizeof(Gx2RenderVertex));
                    vk->cmd_bind_vertex_buffers(cmd, 0, 1, &vk->vertex_buffer, &vb_byte_off);

                    VkDescriptorSet bound_ds = VK_NULL_HANDLE;
                    VkPipeline bound_pipe = vk->graphics_pipeline;
                    uint32_t last_tex_va = UINT32_MAX;
                    Gx2TexWrapMode last_wu = Gx2TexWrapMode::ClampToEdge;
                    Gx2TexWrapMode last_wv = Gx2TexWrapMode::ClampToEdge;
                    if (!batches.empty() && vk->cmd_bind_desc_sets && vk->white_tex.descs[0] != VK_NULL_HANDLE) {
                        for (const auto& b : batches) {
                            if (b.first_vertex >= draw_verts || b.vertex_count == 0) continue;
                            const uint32_t cnt = static_cast<uint32_t>(
                                std::min<size_t>(b.vertex_count, draw_verts - b.first_vertex));
                            VkPipeline want_pipe = (b.additive && vk->additive_pipeline != VK_NULL_HANDLE)
                                ? vk->additive_pipeline
                                : vk->graphics_pipeline;
                            if (want_pipe != bound_pipe) {
                                vk->cmd_bind_pipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, want_pipe);
                                bound_pipe = want_pipe;
                            }
                            if (b.tex_image_va != last_tex_va || b.wrap_u != last_wu || b.wrap_v != last_wv) {
                                VkDescriptorSet ds = vk->white_tex.descs[0];
                                if (b.tex_image_va != 0) {
                                    if (auto it = vk->gpu_textures.find(b.tex_image_va); it != vk->gpu_textures.end()) {
                                        it->second.last_used_frame = vk->frame_counter;
                                        VkDescriptorSet t_ds = get_or_alloc_desc(vk, it->second, b.wrap_u, b.wrap_v);
                                        if (t_ds != VK_NULL_HANDLE) ds = t_ds;
                                    }
                                }
                                if (ds != bound_ds) {
                                    vk->cmd_bind_desc_sets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS,
                                                           vk->pipeline_layout, 0, 1, &ds, 0, nullptr);
                                    bound_ds = ds;
                                }
                                last_tex_va = b.tex_image_va;
                                last_wu = b.wrap_u;
                                last_wv = b.wrap_v;
                            }
                            vk->cmd_draw(cmd, cnt, 1, b.first_vertex, 0);
                        }
                    } else {
                        if (vk->cmd_bind_desc_sets && vk->white_tex.descs[0] != VK_NULL_HANDLE) {
                            vk->cmd_bind_desc_sets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS,
                                                   vk->pipeline_layout, 0, 1, &vk->white_tex.descs[0], 0, nullptr);
                        }
                        vk->cmd_draw(cmd, static_cast<uint32_t>(draw_verts), 1, 0, 0);
                    }
                }
            }
            vk->cmd_end_render_pass(cmd);
        } else {
            VkImageSubresourceRange range{VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
            VkImageMemoryBarrier to_clear{};
            to_clear.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
            to_clear.oldLayout = VK_IMAGE_LAYOUT_UNDEFINED;
            to_clear.newLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
            to_clear.image = vk->images[img_idx];
            to_clear.subresourceRange = range;
            to_clear.dstAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
            vk->cmd_barrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                            0, 0, nullptr, 0, nullptr, 1, &to_clear);

            vk->cmd_clear_color(cmd, vk->images[img_idx], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                                &clear_val.color, 1, &range);

            VkImageMemoryBarrier to_present{};
            to_present.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
            to_present.oldLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
            to_present.newLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
            to_present.image = vk->images[img_idx];
            to_present.subresourceRange = range;
            to_present.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
            vk->cmd_barrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
                            0, 0, nullptr, 0, nullptr, 1, &to_present);
        }

        vk->end_cmd_buf(cmd);

        VkPipelineStageFlags wait_stage = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
        VkSubmitInfo si{};
        si.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
        si.waitSemaphoreCount = 1;
        si.pWaitSemaphores = &sem_acq;
        si.pWaitDstStageMask = &wait_stage;
        si.commandBufferCount = 1;
        si.pCommandBuffers = &cmd;
        si.signalSemaphoreCount = 1;
        si.pSignalSemaphores = &sem_done;
        vk->queue_submit(vk->graphics_queue, 1, &si, fence);

        VkPresentInfoKHR pi{};
        pi.sType = VK_STRUCTURE_TYPE_PRESENT_INFO_KHR;
        pi.waitSemaphoreCount = 1;
        pi.pWaitSemaphores = &sem_done;
        pi.swapchainCount = 1;
        pi.pSwapchains = &vk->swapchain;
        pi.pImageIndices = &img_idx;
        vk->queue_present(vk->graphics_queue, &pi);
        record_presented();
    };

    if (want_gen_frame) {
        std::vector<Gx2RenderVertex> mid_verts;
        build_midpoint_vertices(prev_frame_verts_, gx2.frame_vertices(), mid_verts);
        submit_one(mid_verts, gx2.frame_batches(), true);
        generated_frames_.fetch_add(1, std::memory_order_relaxed);
        submit_one(gx2.frame_vertices(), gx2.frame_batches(), false);
    } else {
        submit_one(gx2.frame_vertices(), gx2.frame_batches(), true);
    }
#else
    if (want_gen_frame) {
        std::vector<Gx2RenderVertex> mid_verts;
        build_midpoint_vertices(prev_frame_verts_, gx2.frame_vertices(), mid_verts);
        (void)mid_verts;
        generated_frames_.fetch_add(1, std::memory_order_relaxed);
        record_presented();
    }
    record_presented();
#endif

    // Snapshot vertices for next frame's temporal Frame Generation pass when enabled
    if (config_.frame_gen_mode != 0) {
        prev_frame_verts_ = gx2.frame_vertices();
        prev_frame_batches_ = gx2.frame_batches();
    }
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
            for (auto& [_, gt] : vk->gpu_textures) destroy_gpu_texture(vk, gt);
            vk->gpu_textures.clear();
            destroy_gpu_texture(vk, vk->white_tex);
            vk->white_uploaded = false;
            if (vk->staging_mapped && vk->staging_memory && vk->unmap_mem) {
                vk->unmap_mem(vk->device, vk->staging_memory);
                vk->staging_mapped = nullptr;
            }
            if (vk->staging_buffer && vk->destroy_buffer) vk->destroy_buffer(vk->device, vk->staging_buffer, nullptr);
            if (vk->staging_memory && vk->free_mem) vk->free_mem(vk->device, vk->staging_memory, nullptr);
            if (vk->desc_pool && vk->destroy_desc_pool) vk->destroy_desc_pool(vk->device, vk->desc_pool, nullptr);
            if (vk->desc_layout && vk->destroy_desc_layout) vk->destroy_desc_layout(vk->device, vk->desc_layout, nullptr);
            if (vk->destroy_sampler) {
                for (int i = 0; i < 9; ++i) {
                    if (vk->samplers[i]) vk->destroy_sampler(vk->device, vk->samplers[i], nullptr);
                }
            }
            if (vk->vertex_mapped && vk->vertex_memory && vk->unmap_mem) {
                vk->unmap_mem(vk->device, vk->vertex_memory);
                vk->vertex_mapped = nullptr;
            }
            if (vk->vertex_buffer && vk->destroy_buffer) vk->destroy_buffer(vk->device, vk->vertex_buffer, nullptr);
            if (vk->vertex_memory && vk->free_mem) vk->free_mem(vk->device, vk->vertex_memory, nullptr);
            if (vk->pipeline_cache && vk->get_pipeline_cache_data && !vk->pipeline_cache_path.empty()) {
                size_t blob_sz = 0;
                if (vk->get_pipeline_cache_data(vk->device, vk->pipeline_cache, &blob_sz, nullptr) == VK_SUCCESS &&
                    blob_sz > 0 && blob_sz <= 16u * 1024u * 1024u) {
                    std::vector<uint8_t> blob(blob_sz);
                    if (vk->get_pipeline_cache_data(vk->device, vk->pipeline_cache, &blob_sz, blob.data()) == VK_SUCCESS) {
                        std::ofstream out(vk->pipeline_cache_path, std::ios::binary | std::ios::trunc);
                        if (out.is_open()) {
                            out.write(reinterpret_cast<const char*>(blob.data()), static_cast<std::streamsize>(blob_sz));
                        }
                    }
                }
            }
            if (vk->pipeline_cache && vk->destroy_pipeline_cache) vk->destroy_pipeline_cache(vk->device, vk->pipeline_cache, nullptr);
            if (vk->additive_pipeline && vk->destroy_pipeline) vk->destroy_pipeline(vk->device, vk->additive_pipeline, nullptr);
            if (vk->graphics_pipeline && vk->destroy_pipeline) vk->destroy_pipeline(vk->device, vk->graphics_pipeline, nullptr);
            if (vk->pipeline_layout && vk->destroy_pipeline_layout) vk->destroy_pipeline_layout(vk->device, vk->pipeline_layout, nullptr);
            for (auto fb : vk->framebuffers) {
                if (fb && vk->destroy_framebuffer) vk->destroy_framebuffer(vk->device, fb, nullptr);
            }
            for (auto iv : vk->image_views) {
                if (iv && vk->destroy_image_view) vk->destroy_image_view(vk->device, iv, nullptr);
            }
            if (vk->depth_view && vk->destroy_image_view) vk->destroy_image_view(vk->device, vk->depth_view, nullptr);
            if (vk->depth_image && vk->destroy_image) vk->destroy_image(vk->device, vk->depth_image, nullptr);
            if (vk->depth_memory && vk->free_mem) vk->free_mem(vk->device, vk->depth_memory, nullptr);
            if (vk->render_pass && vk->destroy_render_pass) vk->destroy_render_pass(vk->device, vk->render_pass, nullptr);
            for (uint32_t fi = 0; fi < AndroidVulkanImpl::MAX_FRAMES_IN_FLIGHT; ++fi) {
                if (vk->in_flight[fi] && vk->destroy_fence) vk->destroy_fence(vk->device, vk->in_flight[fi], nullptr);
                if (vk->render_done[fi] && vk->destroy_sem) vk->destroy_sem(vk->device, vk->render_done[fi], nullptr);
                if (vk->img_avail[fi] && vk->destroy_sem) vk->destroy_sem(vk->device, vk->img_avail[fi], nullptr);
            }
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
    prev_frame_verts_.clear();
    prev_frame_batches_.clear();
    current_fps_.store(0.0f, std::memory_order_relaxed);
    ready_ = false;
}

} // namespace unative
