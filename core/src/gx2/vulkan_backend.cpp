#include "unative/gx2/vulkan_backend.hpp"
#include "unative/gx2/latte_spirv.hpp"

#include <algorithm>
#include <cstdio>
#include <cstring>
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
    PFN_vkCreateCommandPool create_cmd_pool = nullptr;
    PFN_vkDestroyCommandPool destroy_cmd_pool = nullptr;
    PFN_vkAllocateCommandBuffers alloc_cmd_bufs = nullptr;
    PFN_vkResetCommandBuffer reset_cmd_buf = nullptr;
    PFN_vkBeginCommandBuffer begin_cmd_buf = nullptr;
    PFN_vkEndCommandBuffer end_cmd_buf = nullptr;
    PFN_vkCmdBeginRenderPass cmd_begin_render_pass = nullptr;
    PFN_vkCmdEndRenderPass cmd_end_render_pass = nullptr;
    PFN_vkCmdBindPipeline cmd_bind_pipeline = nullptr;
    PFN_vkCmdBindVertexBuffers cmd_bind_vertex_buffers = nullptr;
    PFN_vkCmdDraw cmd_draw = nullptr;
    PFN_vkCmdSetViewport cmd_set_viewport = nullptr;
    PFN_vkCmdSetScissor cmd_set_scissor = nullptr;
    PFN_vkCmdPipelineBarrier cmd_barrier = nullptr;
    PFN_vkCmdClearColorImage cmd_clear_color = nullptr;
    PFN_vkCreateBuffer create_buffer = nullptr;
    PFN_vkDestroyBuffer destroy_buffer = nullptr;
    PFN_vkGetBufferMemoryRequirements get_buf_mem_reqs = nullptr;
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
    VkRenderPass render_pass = VK_NULL_HANDLE;
    VkPipelineLayout pipeline_layout = VK_NULL_HANDLE;
    VkPipeline graphics_pipeline = VK_NULL_HANDLE;
    VkBuffer vertex_buffer = VK_NULL_HANDLE;
    VkDeviceMemory vertex_memory = VK_NULL_HANDLE;
    void* vertex_mapped = nullptr;
    static constexpr size_t MAX_VB_VERTS = 65536;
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
    vk->create_cmd_pool           = reinterpret_cast<PFN_vkCreateCommandPool>(load_dev("vkCreateCommandPool"));
    vk->destroy_cmd_pool          = reinterpret_cast<PFN_vkDestroyCommandPool>(load_dev("vkDestroyCommandPool"));
    vk->alloc_cmd_bufs            = reinterpret_cast<PFN_vkAllocateCommandBuffers>(load_dev("vkAllocateCommandBuffers"));
    vk->reset_cmd_buf             = reinterpret_cast<PFN_vkResetCommandBuffer>(load_dev("vkResetCommandBuffer"));
    vk->begin_cmd_buf             = reinterpret_cast<PFN_vkBeginCommandBuffer>(load_dev("vkBeginCommandBuffer"));
    vk->end_cmd_buf               = reinterpret_cast<PFN_vkEndCommandBuffer>(load_dev("vkEndCommandBuffer"));
    vk->cmd_begin_render_pass     = reinterpret_cast<PFN_vkCmdBeginRenderPass>(load_dev("vkCmdBeginRenderPass"));
    vk->cmd_end_render_pass       = reinterpret_cast<PFN_vkCmdEndRenderPass>(load_dev("vkCmdEndRenderPass"));
    vk->cmd_bind_pipeline         = reinterpret_cast<PFN_vkCmdBindPipeline>(load_dev("vkCmdBindPipeline"));
    vk->cmd_bind_vertex_buffers   = reinterpret_cast<PFN_vkCmdBindVertexBuffers>(load_dev("vkCmdBindVertexBuffers"));
    vk->cmd_draw                  = reinterpret_cast<PFN_vkCmdDraw>(load_dev("vkCmdDraw"));
    vk->cmd_set_viewport          = reinterpret_cast<PFN_vkCmdSetViewport>(load_dev("vkCmdSetViewport"));
    vk->cmd_set_scissor           = reinterpret_cast<PFN_vkCmdSetScissor>(load_dev("vkCmdSetScissor"));
    vk->cmd_barrier               = reinterpret_cast<PFN_vkCmdPipelineBarrier>(load_dev("vkCmdPipelineBarrier"));
    vk->cmd_clear_color           = reinterpret_cast<PFN_vkCmdClearColorImage>(load_dev("vkCmdClearColorImage"));
    vk->create_buffer             = reinterpret_cast<PFN_vkCreateBuffer>(load_dev("vkCreateBuffer"));
    vk->destroy_buffer            = reinterpret_cast<PFN_vkDestroyBuffer>(load_dev("vkDestroyBuffer"));
    vk->get_buf_mem_reqs          = reinterpret_cast<PFN_vkGetBufferMemoryRequirements>(load_dev("vkGetBufferMemoryRequirements"));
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

    VkAttachmentReference color_ref{};
    color_ref.attachment = 0;
    color_ref.layout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;

    VkSubpassDescription subpass{};
    subpass.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
    subpass.colorAttachmentCount = 1;
    subpass.pColorAttachments = &color_ref;

    VkSubpassDependency dep{};
    dep.srcSubpass = VK_SUBPASS_EXTERNAL;
    dep.dstSubpass = 0;
    dep.srcStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    dep.dstStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    dep.dstAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;

    VkRenderPassCreateInfo rp_ci{};
    rp_ci.sType = VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO;
    rp_ci.attachmentCount = 1;
    rp_ci.pAttachments = &color_att;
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
        VkFramebufferCreateInfo fb_ci{};
        fb_ci.sType = VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO;
        fb_ci.renderPass = vk->render_pass;
        fb_ci.attachmentCount = 1;
        fb_ci.pAttachments = &vk->image_views[i];
        fb_ci.width = vk->extent.width;
        fb_ci.height = vk->extent.height;
        fb_ci.layers = 1;
        if (vk->create_framebuffer(vk->device, &fb_ci, nullptr, &vk->framebuffers[i]) != VK_SUCCESS) {
            return;
        }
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
            bind_desc.stride = 32; // vec4 pos + vec4 color
            bind_desc.inputRate = VK_VERTEX_INPUT_RATE_VERTEX;

            VkVertexInputAttributeDescription attr_desc[2]{};
            attr_desc[0] = {0, 0, VK_FORMAT_R32G32B32A32_SFLOAT, 0};
            attr_desc[1] = {1, 0, VK_FORMAT_R32G32B32A32_SFLOAT, 16};

            VkPipelineVertexInputStateCreateInfo vi_ci{};
            vi_ci.sType = VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO;
            vi_ci.vertexBindingDescriptionCount = 1;
            vi_ci.pVertexBindingDescriptions = &bind_desc;
            vi_ci.vertexAttributeDescriptionCount = 2;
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

            VkGraphicsPipelineCreateInfo gp_ci{};
            gp_ci.sType = VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO;
            gp_ci.stageCount = 2;
            gp_ci.pStages = stages;
            gp_ci.pVertexInputState = &vi_ci;
            gp_ci.pInputAssemblyState = &ia_ci;
            gp_ci.pViewportState = &vp_ci;
            gp_ci.pRasterizationState = &rs_ci;
            gp_ci.pMultisampleState = &ms_ci;
            gp_ci.pColorBlendState = &cb_ci;
            gp_ci.pDynamicState = &dyn_ci;
            gp_ci.layout = vk->pipeline_layout;
            gp_ci.renderPass = vk->render_pass;
            gp_ci.subpass = 0;

            if (vk->create_graphics_pipelines(vk->device, VK_NULL_HANDLE, 1, &gp_ci, nullptr,
                                              &vk->graphics_pipeline) == VK_SUCCESS) {
                Logger::info("Vulkan", "Created GX2->Vulkan graphics pipeline & TBDR RenderPass");
            }
        }
    }
    if (vs_mod && vk->destroy_shader_module) vk->destroy_shader_module(vk->device, vs_mod, nullptr);
    if (fs_mod && vk->destroy_shader_module) vk->destroy_shader_module(vk->device, fs_mod, nullptr);

    // Allocate persistent host-visible dynamic vertex buffer (2 MiB = 65,536 GX2 vertices/frame)
    if (vk->create_buffer && vk->get_buf_mem_reqs && vk->alloc_mem && vk->bind_buf_mem &&
        vk->map_mem && vk->get_mem_props) {
        const VkDeviceSize vb_size = AndroidVulkanImpl::MAX_VB_VERTS * sizeof(Gx2RenderVertex);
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
                    Logger::info("Vulkan", "Allocated 2 MiB dynamic GX2 vertex buffer");
                }
            }
        }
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
    app_info.applicationVersion = VK_MAKE_VERSION(0, 7, 0);
    app_info.pEngineName = "U Native GX2-Vulkan";
    app_info.engineVersion = VK_MAKE_VERSION(0, 7, 0);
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

    const auto& cc = gx2.clear_color();
    VkClearValue clear_val{};
    clear_val.color = {{cc.r, cc.g, cc.b, cc.a}};

    if (vk->render_pass != VK_NULL_HANDLE && img_idx < vk->framebuffers.size() &&
        vk->framebuffers[img_idx] != VK_NULL_HANDLE && vk->cmd_begin_render_pass && vk->cmd_end_render_pass) {
        VkRenderPassBeginInfo rp_bi{};
        rp_bi.sType = VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO;
        rp_bi.renderPass = vk->render_pass;
        rp_bi.framebuffer = vk->framebuffers[img_idx];
        rp_bi.renderArea = {{0, 0}, vk->extent};
        rp_bi.clearValueCount = 1;
        rp_bi.pClearValues = &clear_val;

        vk->cmd_begin_render_pass(vk->cmd_buf, &rp_bi, VK_SUBPASS_CONTENTS_INLINE);
        if (vk->graphics_pipeline != VK_NULL_HANDLE && vk->cmd_bind_pipeline &&
            vk->cmd_set_viewport && vk->cmd_set_scissor) {
            vk->cmd_bind_pipeline(vk->cmd_buf, VK_PIPELINE_BIND_POINT_GRAPHICS, vk->graphics_pipeline);
            VkViewport vp{};
            vp.x = 0.0f;
            vp.y = 0.0f;
            vp.width = static_cast<float>(vk->extent.width);
            vp.height = static_cast<float>(vk->extent.height);
            vp.minDepth = 0.0f;
            vp.maxDepth = 1.0f;
            vk->cmd_set_viewport(vk->cmd_buf, 0, 1, &vp);
            VkRect2D sc{{0, 0}, vk->extent};
            vk->cmd_set_scissor(vk->cmd_buf, 0, 1, &sc);

            const auto& verts = gx2.frame_vertices();
            if (!verts.empty() && vk->vertex_buffer != VK_NULL_HANDLE && vk->vertex_mapped != nullptr &&
                vk->cmd_bind_vertex_buffers && vk->cmd_draw) {
                const size_t draw_verts = std::min(verts.size(), AndroidVulkanImpl::MAX_VB_VERTS);
                std::memcpy(vk->vertex_mapped, verts.data(), draw_verts * sizeof(Gx2RenderVertex));
                VkDeviceSize zero_off = 0;
                vk->cmd_bind_vertex_buffers(vk->cmd_buf, 0, 1, &vk->vertex_buffer, &zero_off);
                vk->cmd_draw(vk->cmd_buf, static_cast<uint32_t>(draw_verts), 1, 0, 0);
            }
        }
        vk->cmd_end_render_pass(vk->cmd_buf);
    } else {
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

        vk->cmd_clear_color(vk->cmd_buf, vk->images[img_idx], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                            &clear_val.color, 1, &range);

        VkImageMemoryBarrier to_present{};
        to_present.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
        to_present.oldLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
        to_present.newLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
        to_present.image = vk->images[img_idx];
        to_present.subresourceRange = range;
        to_present.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
        vk->cmd_barrier(vk->cmd_buf, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
                        0, 0, nullptr, 0, nullptr, 1, &to_present);
    }

    vk->end_cmd_buf(vk->cmd_buf);

    VkPipelineStageFlags wait_stage = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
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
            if (vk->vertex_mapped && vk->vertex_memory && vk->unmap_mem) {
                vk->unmap_mem(vk->device, vk->vertex_memory);
                vk->vertex_mapped = nullptr;
            }
            if (vk->vertex_buffer && vk->destroy_buffer) vk->destroy_buffer(vk->device, vk->vertex_buffer, nullptr);
            if (vk->vertex_memory && vk->free_mem) vk->free_mem(vk->device, vk->vertex_memory, nullptr);
            if (vk->graphics_pipeline && vk->destroy_pipeline) vk->destroy_pipeline(vk->device, vk->graphics_pipeline, nullptr);
            if (vk->pipeline_layout && vk->destroy_pipeline_layout) vk->destroy_pipeline_layout(vk->device, vk->pipeline_layout, nullptr);
            for (auto fb : vk->framebuffers) {
                if (fb && vk->destroy_framebuffer) vk->destroy_framebuffer(vk->device, fb, nullptr);
            }
            for (auto iv : vk->image_views) {
                if (iv && vk->destroy_image_view) vk->destroy_image_view(vk->device, iv, nullptr);
            }
            if (vk->render_pass && vk->destroy_render_pass) vk->destroy_render_pass(vk->device, vk->render_pass, nullptr);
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
