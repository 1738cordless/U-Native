#include "unative/cafe/runtime.hpp"
#include "unative/ppc/ppc_lifter_cpp.hpp"

namespace unative {

UNativeSession::UNativeSession() {
    cafe_os_.attach_wua(&archive_);
    cafe_os_.attach_gx2(&gx2_);
    gx2_.set_swap_callback([this](const Gx2State& state) {
        if (vulkan_.is_ready()) {
            vulkan_.present_frame(state);
        }
    });
}

UNativeSession::~UNativeSession() {
    vulkan_.shutdown();
}

Result<BuildSummary> UNativeSession::load_and_compile_wua(const std::string& wua_path) {
    auto open_res = archive_.open(wua_path);
    if (!open_res) {
        return Result<BuildSummary>::err(open_res.error_message);
    }

    auto rpx_bytes = archive_.read_main_rpx();
    if (!rpx_bytes) {
        return Result<BuildSummary>::err(rpx_bytes.error_message);
    }

    auto mod_res = parse_rpx_module(*rpx_bytes.value, archive_.metadata().main_rpx_path);
    if (!mod_res) {
        return Result<BuildSummary>::err(mod_res.error_message);
    }
    rpx_ = std::move(*mod_res.value);

    // Map all allocatable RPX sections into 32-bit Wii U guest memory
    memory_.reset();
    for (const auto& sec : rpx_.sections) {
        if ((sec.flags & SHF_ALLOC_ELF) && sec.vaddr != 0 && sec.size > 0) {
            const bool writable = (sec.flags & SHF_WRITE_ELF) != 0;
            const bool exec = (sec.flags & SHF_EXECINSTR_ELF) != 0;
            memory_.map_region(sec.vaddr, sec.size, writable, exec, sec.name);
            if (!sec.data.empty()) {
                memory_.write_bytes(sec.vaddr, sec.data);
            }
        }
    }

    cfg_ = analyze_rpx_cfg(rpx_);
    auto aot_report = aot_.compile_module(rpx_, cfg_);

    // Initialize Espresso CPU registers according to Cafe OS ABI
    cpu_ = {};
    cpu_.gpr[1] = GuestMemory::STACK_TOP - 64;     // Stack pointer (16-byte aligned)
    cpu_.gpr[2] = rpx_.file_info.sda2_base;        // Small Data Area 2 (r2)
    cpu_.gpr[13] = rpx_.file_info.sda_base;        // Small Data Area (r13)
    cpu_.pc = rpx_.entry_point;

    BuildSummary summary;
    summary.metadata = archive_.metadata();
    summary.analysis = cfg_.stats;
    summary.aot = aot_report;
    summary.rpx_size_bytes = rpx_bytes.value->size();
    summary.rpx_sections = rpx_.sections.size();
    summary.rpx_imports = rpx_.imports.size();
    return Result<BuildSummary>::ok(std::move(summary));
}

Result<std::string> UNativeSession::export_lifted_cpp() const {
    if (cfg_.functions.empty()) {
        return Result<std::string>::err("No analyzed RPX module loaded");
    }
    return Result<std::string>::ok(lift_rpx_to_cpp(rpx_, cfg_));
}

VoidResult UNativeSession::attach_graphics(void* native_window, const VulkanConfig& config) {
    return vulkan_.initialize(native_window, config);
}

VoidResult UNativeSession::run(uint64_t max_steps) {
    if (rpx_.entry_point == 0) {
        return VoidResult::err("No RPX entry point loaded");
    }
    stop_requested_.store(false);
    return aot_.execute(rpx_.entry_point, cpu_, memory_, cafe_os_, max_steps);
}

void UNativeSession::request_stop() {
    stop_requested_.store(true);
    cpu_.halted = true;
}

void UNativeSession::update_input(const VpadInputState& input) {
    cafe_os_.set_vpad_input(input);
}

void UNativeSession::resize_graphics(uint32_t width, uint32_t height) {
    vulkan_.resize(width, height);
}

} // namespace unative
