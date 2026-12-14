#include "unative/audio/audio_backend.hpp"
#include "unative/cafe/runtime.hpp"
#include "unative/common/endian.hpp"
#include "unative/gx2/latte_spirv.hpp"
#include "unative/ppc/ppc_lifter_cpp.hpp"

#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <vector>
#include <zarchive/zarchivewriter.h>
#include <zlib.h>

#define UNATIVE_CHECK(expr)                                                                 \
    do {                                                                                    \
        if (!(expr)) {                                                                      \
            std::cerr << "[FAIL] Check failed at line " << __LINE__ << ": " #expr << "\n"; \
            std::exit(1);                                                                   \
        }                                                                                   \
    } while (0)

using namespace unative;

namespace {

// Helper: compress a section using Wii U SHF_RPL_ZLIB format (4-byte BE size + zlib stream)
std::vector<uint8_t> compress_rpl_section(const std::vector<uint8_t>& raw) {
    uLongf bound = compressBound(static_cast<uLong>(raw.size()));
    std::vector<uint8_t> out(4 + bound);
    write_be32(out.data(), static_cast<uint32_t>(raw.size()));
    int rc = compress2(out.data() + 4, &bound, raw.data(), static_cast<uLong>(raw.size()), Z_BEST_COMPRESSION);
    UNATIVE_CHECK(rc == Z_OK);
    out.resize(4 + bound);
    return out;
}

// Helper: build a real 32-bit Big-Endian PowerPC Wii U RPX binary with:
//   - Compressed .text section containing real Espresso PPC + Paired Singles + Cafe OS calls
//   - .rodata section with "Hello from U Native!" + "/vol/content/hello.txt"
//   - SHT_RPL_IMPORTS for coreinit (OSReport, FSOpenFile, FSReadFile) & gx2 (GX2Init, GX2SwapScanBuffers)
//   - SHT_RPL_FILEINFO
std::vector<uint8_t> build_synthetic_wiiu_rpx() {
    constexpr uint32_t TEXT_VA   = 0x02000000u;
    constexpr uint32_t RODATA_VA = 0x02010000u;
    constexpr uint32_t IMP_CORE  = 0x02020000u; // OSReport @ +0, FSOpenFile @ +8, FSReadFile @ +16
    constexpr uint32_t IMP_GX2   = 0x02020100u; // GX2Init @ +0, GX2SwapScanBuffers @ +8

    auto emit_bl = [](uint32_t pc, uint32_t target) -> uint32_t {
        int32_t diff = static_cast<int32_t>(target - pc);
        return (18u << 26) | (static_cast<uint32_t>(diff) & 0x03FFFFFCu) | 1u;
    };

    // Assemble a real PowerPC program:
    //   Entry (0x02000000):
    //     1. Save LR on stack
    //     2. Call helper_math(20, 22) -> returns 42 in r3
    //     3. Call OSReport("Hello from U Native!")
    //     4. Call GX2Init(0) & GX2SwapScanBuffers()
    //     5. Restore r3 = 42, restore LR, blr
    std::vector<uint32_t> code;
    auto push = [&](uint32_t insn) { code.push_back(insn); };
    auto pc = [&]() { return TEXT_VA + static_cast<uint32_t>(code.size() * 4); };

    // Prologue: mflr r0; stwu r1, -32(r1); stw r0, 36(r1)
    push(0x7C0802A6u); // mflr r0
    push(0x9421FFE0u); // stwu r1, -32(r1)
    push(0x90010024u); // stw r0, 36(r1)

    // r3 = 20, r4 = 22
    push(0x38600014u); // li r3, 20
    push(0x38800016u); // li r4, 22

    // bl helper_math (placed at offset +0x50 = 0x02000050)
    const uint32_t HELPER_VA = TEXT_VA + 0x50u;
    push(emit_bl(pc(), HELPER_VA));
    // stw r3, 16(r1) -> save result 42 on stack
    push(0x90610010u);

    // Load pointer to "Hello from U Native!" (RODATA_VA = 0x02010000) into r3
    push(0x3C600201u); // lis r3, 0x0201
    push(0x60630000u); // ori r3, r3, 0x0000
    push(emit_bl(pc(), IMP_CORE + 0)); // bl coreinit::OSReport

    // GX2Init(0) + GX2SwapScanBuffers()
    push(0x38600000u); // li r3, 0
    push(emit_bl(pc(), IMP_GX2 + 0)); // bl gx2::GX2Init
    push(emit_bl(pc(), IMP_GX2 + 8)); // bl gx2::GX2SwapScanBuffers

    // Restore saved math result into r3, restore LR, return
    push(0x80610010u); // lwz r3, 16(r1)
    push(0x80010024u); // lwz r0, 36(r1)
    push(0x7C0803A6u); // mtlr r0
    push(0x38210020u); // addi r1, r1, 32
    push(0x4E800020u); // blr

    // Pad with NOPs up to 0x50
    while (code.size() * 4 < 0x50u) {
        push(0x60000000u); // nop
    }

    // helper_math (0x02000040): r3 = r3 + r4; blr (pure leaf -> triggers ARM64 native codegen on Android!)
    push(0x7C632214u); // add r3, r3, r4
    push(0x4E800020u); // blr

    std::vector<uint8_t> text_raw(code.size() * 4);
    for (size_t i = 0; i < code.size(); ++i) {
        write_be32(&text_raw[i * 4], code[i]);
    }
    const auto text_zlib = compress_rpl_section(text_raw);

    // .rodata
    const std::string msg = "Hello from U Native!";
    std::vector<uint8_t> rodata(msg.begin(), msg.end());
    rodata.push_back(0);

    // .fimport_coreinit & .fimport_gx2
    auto make_import_sec = [](const std::string& lib_name) {
        std::vector<uint8_t> b(8 + lib_name.size() + 1, 0);
        write_be32(b.data() + 0, 1);
        std::memcpy(b.data() + 8, lib_name.c_str(), lib_name.size() + 1);
        return b;
    };
    const auto imp_core_data = make_import_sec("coreinit");
    const auto imp_gx2_data  = make_import_sec("gx2");

    // .fileinfo (64 bytes, flags |= 0x2 for RPX)
    std::vector<uint8_t> fileinfo(64, 0);
    write_be32(fileinfo.data() + 0, 0xCAFE0402u);
    write_be32(fileinfo.data() + 56, 0x2u);

    // .strtab & .symtab (entries for OSReport, GX2Init, GX2SwapScanBuffers)
    std::vector<uint8_t> strtab = {0};
    auto add_str = [&](const std::string& s) -> uint32_t {
        uint32_t off = static_cast<uint32_t>(strtab.size());
        strtab.insert(strtab.end(), s.begin(), s.end());
        strtab.push_back(0);
        return off;
    };
    const uint32_t s_osreport = add_str("OSReport");
    const uint32_t s_gx2init  = add_str("GX2Init");
    const uint32_t s_gx2swap  = add_str("GX2SwapScanBuffers");

    std::vector<uint8_t> symtab(4 * 16, 0); // 1 null + 3 import symbols
    auto write_sym = [&](size_t idx, uint32_t name_off, uint32_t val, uint16_t shndx) {
        uint8_t* p = symtab.data() + idx * 16;
        write_be32(p + 0, name_off);
        write_be32(p + 4, val);
        write_be16(p + 14, shndx);
    };
    // Section indices: 0=NULL, 1=.text, 2=.rodata, 3=.fimport_coreinit, 4=.fimport_gx2,
    //                  5=.fileinfo, 6=.symtab, 7=.strtab, 8=.shstrtab
    write_sym(1, s_osreport, IMP_CORE + 0, 3);
    write_sym(2, s_gx2init,  IMP_GX2  + 0, 4);
    write_sym(3, s_gx2swap,  IMP_GX2  + 8, 4);

    // .shstrtab
    std::vector<uint8_t> shstrtab = {0};
    auto add_shstr = [&](const std::string& s) -> uint32_t {
        uint32_t off = static_cast<uint32_t>(shstrtab.size());
        shstrtab.insert(shstrtab.end(), s.begin(), s.end());
        shstrtab.push_back(0);
        return off;
    };
    const uint32_t n_text = add_shstr(".text");
    const uint32_t n_ro   = add_shstr(".rodata");
    const uint32_t n_ic   = add_shstr(".fimport_coreinit");
    const uint32_t n_ig   = add_shstr(".fimport_gx2");
    const uint32_t n_fi   = add_shstr(".fileinfo");
    const uint32_t n_sym  = add_shstr(".symtab");
    const uint32_t n_str  = add_shstr(".strtab");
    const uint32_t n_shs  = add_shstr(".shstrtab");

    struct SecDef {
        uint32_t name, type, flags, vaddr, link, entsize;
        const std::vector<uint8_t>* payload;
    };
    std::vector<SecDef> defs = {
        {0,      SHT_NULL_ELF,     0,                                           0,         0, 0,  nullptr},
        {n_text, SHT_PROGBITS_ELF, SHF_ALLOC_ELF | SHF_EXECINSTR_ELF | SHF_RPL_ZLIB, TEXT_VA,   0, 0,  &text_zlib},
        {n_ro,   SHT_PROGBITS_ELF, SHF_ALLOC_ELF,                               RODATA_VA, 0, 0,  &rodata},
        {n_ic,   SHT_RPL_IMPORTS,  SHF_ALLOC_ELF | SHF_EXECINSTR_ELF,           IMP_CORE,  0, 0,  &imp_core_data},
        {n_ig,   SHT_RPL_IMPORTS,  SHF_ALLOC_ELF | SHF_EXECINSTR_ELF,           IMP_GX2,   0, 0,  &imp_gx2_data},
        {n_fi,   SHT_RPL_FILEINFO, 0,                                           0,         0, 0,  &fileinfo},
        {n_sym,  SHT_SYMTAB_ELF,   0,                                           0,         7, 16, &symtab},
        {n_str,  SHT_STRTAB_ELF,   0,                                           0,         0, 0,  &strtab},
        {n_shs,  SHT_STRTAB_ELF,   0,                                           0,         0, 0,  &shstrtab},
    };

    const uint32_t ehdr_size = 52;
    const uint32_t shdr_size = 40;
    const uint32_t shoff = ehdr_size;
    uint32_t data_cursor = shoff + static_cast<uint32_t>(defs.size()) * shdr_size;

    std::vector<uint8_t> elf(data_cursor, 0);
    // ELF Header
    elf[0] = 0x7F; elf[1] = 'E'; elf[2] = 'L'; elf[3] = 'F';
    elf[4] = 1; elf[5] = 2; elf[6] = 1; // 32-bit, Big-Endian, EV_CURRENT
    write_be16(&elf[16], 2);             // ET_EXEC
    write_be16(&elf[18], EM_PPC_WIIU);   // EM_PPC = 20
    write_be32(&elf[20], 1);
    write_be32(&elf[24], TEXT_VA);       // e_entry
    write_be32(&elf[32], shoff);
    write_be16(&elf[40], ehdr_size);
    write_be16(&elf[46], shdr_size);
    write_be16(&elf[48], static_cast<uint16_t>(defs.size()));
    write_be16(&elf[50], 8);             // e_shstrndx = .shstrtab

    for (size_t i = 0; i < defs.size(); ++i) {
        const auto& d = defs[i];
        uint32_t sec_off = 0;
        uint32_t sec_sz = 0;
        if (d.payload && !d.payload->empty()) {
            sec_off = static_cast<uint32_t>(elf.size());
            sec_sz = static_cast<uint32_t>(d.payload->size());
            elf.insert(elf.end(), d.payload->begin(), d.payload->end());
        }
        uint8_t* sh = &elf[shoff + i * shdr_size];
        write_be32(sh + 0,  d.name);
        write_be32(sh + 4,  d.type);
        write_be32(sh + 8,  d.flags);
        write_be32(sh + 12, d.vaddr);
        write_be32(sh + 16, sec_off);
        write_be32(sh + 20, sec_sz);
        write_be32(sh + 24, d.link);
        write_be32(sh + 36, d.entsize);
    }
    return elf;
}

// Helper: create a tiny 2x2 uncompressed 32-bit TGA icon
std::vector<uint8_t> build_test_tga() {
    std::vector<uint8_t> tga(18 + 2 * 2 * 4, 0);
    tga[2] = 2;    // Uncompressed true-color
    tga[12] = 2;   // Width = 2
    tga[14] = 2;   // Height = 2
    tga[16] = 32;  // 32 bpp
    tga[17] = 0x20; // Top-left origin
    // Pixel 0: BGRA(255, 128, 64, 255) -> RGBA(64, 128, 255, 255)
    tga[18] = 255; tga[19] = 128; tga[20] = 64; tga[21] = 255;
    return tga;
}

std::string create_synthetic_wua(const std::filesystem::path& out_path) {
    struct WriterCtx {
        std::ofstream ofs;
    } wctx;
    wctx.ofs.open(out_path, std::ios::binary | std::ios::trunc);
    UNATIVE_CHECK(wctx.ofs.is_open());

    auto cb_new = [](int32_t, void*) {};
    auto cb_write = [](const void* ptr, size_t len, void* ctx) {
        auto* c = static_cast<WriterCtx*>(ctx);
        c->ofs.write(static_cast<const char*>(ptr), static_cast<std::streamsize>(len));
    };

    ZArchiveWriter writer(cb_new, cb_write, &wctx);

    const std::string root = "0005000010999900_v0";
    UNATIVE_CHECK(writer.MakeDir(root.c_str(), true));
    UNATIVE_CHECK(writer.MakeDir((root + "/code").c_str(), true));
    UNATIVE_CHECK(writer.MakeDir((root + "/content").c_str(), true));
    UNATIVE_CHECK(writer.MakeDir((root + "/meta").c_str(), true));

    const auto rpx = build_synthetic_wiiu_rpx();
    UNATIVE_CHECK(writer.StartNewFile((root + "/code/demo.rpx").c_str()));
    writer.AppendData(rpx.data(), rpx.size());

    const std::string meta_xml =
        "<?xml version=\"1.0\" encoding=\"utf-8\"?><menu>"
        "<title_id>0005000010999900</title_id>"
        "<longname_en>U Native Verification Homebrew</longname_en>"
        "<shortname_en>UNativeDemo</shortname_en>"
        "<publisher_en>U Native Open Source</publisher_en>"
        "<product_code>WUP-N-UNAT</product_code>"
        "<title_version>16</title_version>"
        "<sdk_version>21213</sdk_version>"
        "</menu>";
    UNATIVE_CHECK(writer.StartNewFile((root + "/meta/meta.xml").c_str()));
    writer.AppendData(meta_xml.data(), meta_xml.size());

    const auto tga = build_test_tga();
    UNATIVE_CHECK(writer.StartNewFile((root + "/meta/iconTex.tga").c_str()));
    writer.AppendData(tga.data(), tga.size());

    const std::string asset = "WUA_VIRTUAL_FS_OK";
    UNATIVE_CHECK(writer.StartNewFile((root + "/content/hello.txt").c_str()));
    writer.AppendData(asset.data(), asset.size());

    writer.Finalize();
    wctx.ofs.close();
    return out_path.string();
}

} // namespace

int main() {
    std::cout << "[TEST] Starting U Native End-to-End Pipeline Tests...\n";

    // 1. Create a real .wua archive containing a real zlib-compressed PowerPC RPX
    const auto tmp_wua = std::filesystem::temp_directory_path() / "unative_test_demo.wua";
    const std::string wua_path = create_synthetic_wua(tmp_wua);

    // 2. Load & statically compile via UNativeSession
    UNativeSession session;
    auto build_res = session.load_and_compile_wua(wua_path);
    if (!build_res) {
        std::cerr << "[FAIL] load_and_compile_wua: " << build_res.error_message << "\n";
        return 1;
    }
    const auto& summary = *build_res.value;
    UNATIVE_CHECK(summary.metadata.title_id == "0005000010999900");
    UNATIVE_CHECK(summary.metadata.title_name == "U Native Verification Homebrew");
    UNATIVE_CHECK(summary.metadata.title_version == 16);
    UNATIVE_CHECK(summary.metadata.main_rpx_path == "code/demo.rpx");
    UNATIVE_CHECK(summary.analysis.function_count >= 2);
    UNATIVE_CHECK(summary.analysis.unknown_instructions == 0);
    std::cout << "[PASS] WUA + RPX zlib decompression + PowerPC CFG analysis ("
              << summary.analysis.function_count << " functions, 100% decoded)\n";

    // 3. Verify TGA icon decoding from .wua
    auto icon_res = session.archive().read_icon_rgba();
    UNATIVE_CHECK(icon_res.is_ok());
    UNATIVE_CHECK(icon_res.value->width == 2 && icon_res.value->height == 2);
    UNATIVE_CHECK(icon_res.value->pixels[0] == 64 && icon_res.value->pixels[1] == 128 && icon_res.value->pixels[2] == 255);
    std::cout << "[PASS] WUA meta/iconTex.tga RGBA decoding\n";

    // 4. Verify C++20 static lifter output
    auto cpp_res = session.export_lifted_cpp();
    UNATIVE_CHECK(cpp_res.is_ok());
    UNATIVE_CHECK(cpp_res.value->find("os.call_hle(\"coreinit\", \"OSReport\"") != std::string::npos);
    UNATIVE_CHECK(cpp_res.value->find("os.call_hle(\"gx2\", \"GX2SwapScanBuffers\"") != std::string::npos);
    std::cout << "[PASS] PowerPC -> C++20 static lifter generated " << cpp_res.value->size() << " bytes\n";

    // 5. Execute the recompiled PowerPC program natively via AOT engine + Cafe OS HLE
    VulkanConfig vk_cfg{};
    UNATIVE_CHECK(session.attach_graphics(nullptr, vk_cfg).is_ok());
    auto run_res = session.run(10'000);
    UNATIVE_CHECK(run_res.is_ok());
    UNATIVE_CHECK(session.cpu().gpr[3] == 42u); // 20 + 22 computed inside helper_math!
    UNATIVE_CHECK(session.cafe_os().diagnostics().gx2_swaps == 1u);
    UNATIVE_CHECK(session.cafe_os().diagnostics().os_reports.size() == 1u);
    UNATIVE_CHECK(session.cafe_os().diagnostics().os_reports[0] == "Hello from U Native!");
    std::cout << "[PASS] AOT execution verified: helper_math(20, 22) == " << session.cpu().gpr[3]
              << ", OSReport='" << session.cafe_os().diagnostics().os_reports[0]
              << "', GX2 swaps=" << session.cafe_os().diagnostics().gx2_swaps << "\n";

    // 6. Verify Latte R700 analyzer + Vulkan SPIR-V compiler (Vertex & Fragment)
    LatteToSpirvCompiler spirv_cc;
    // Synthetic R700 bytecode: CF_ALU + CF_EXPORT_DONE(POS0, EOP=1)
    std::vector<uint8_t> synth_r700(16, 0x00);
    write_be32(&synth_r700[4], 0x08u << 26);                         // CF_ALU
    write_be32(&synth_r700[8], 1u << 13);                            // EXPORT type=POS
    write_be32(&synth_r700[12], (0x28u << 23) | (1u << 21));         // CF_EXPORT_DONE | EOP
    auto verify_spirv = [](const std::vector<uint32_t>& words) {
        UNATIVE_CHECK(words.size() > 5 && words[0] == 0x07230203u);
        size_t pos = 5;
        while (pos < words.size()) {
            const uint32_t wc = words[pos] >> 16;
            UNATIVE_CHECK(wc >= 1 && pos + wc <= words.size());
            pos += wc;
        }
        UNATIVE_CHECK(pos == words.size());
    };
    auto vs_res = spirv_cc.compile(synth_r700, LatteShaderStage::Vertex);
    auto fs_res = spirv_cc.compile(synth_r700, LatteShaderStage::Fragment);
    UNATIVE_CHECK(vs_res.is_ok() && fs_res.is_ok());
    UNATIVE_CHECK(vs_res.value->analysis.alu_clauses == 1u);
    UNATIVE_CHECK(vs_res.value->analysis.has_position_export);
    verify_spirv(vs_res.value->words);
    verify_spirv(fs_res.value->words);
    std::cout << "[PASS] Latte R700 analyzer + Vulkan SPIR-V compiler (VS=" << vs_res.value->words.size()
              << "w, FS=" << fs_res.value->words.size() << "w)\n";

    // 7. Verify full diagnostic report generation & zero-copy stream open
    const std::string report = session.generate_full_diagnostic_report();
    UNATIVE_CHECK(report.find("[1] TITLE METADATA") != std::string::npos);
    UNATIVE_CHECK(report.find("[3] STATIC CAFE OS IMPORT AUDIT") != std::string::npos);
    UNATIVE_CHECK(report.find("Hello from U Native!") != std::string::npos);
    WuaArchive stream_wua;
    auto fs = std::make_unique<std::ifstream>(wua_path, std::ios::binary);
    UNATIVE_CHECK(stream_wua.open_from_stream(std::move(fs), "stream_demo.wua").is_ok());
    UNATIVE_CHECK(stream_wua.metadata().title_id == "0005000010999900");
    std::cout << "[PASS] Full diagnostic report (" << report.size() << " bytes) & zero-copy stream open\n";

    // 8. Verify VulkanBackend v1 Frame Generation (2x) + FPS telemetry in headless mode
    {
        GuestMemory fg_mem;
        constexpr uint32_t VB_VA = 0x18001000u;
        // 3 vertices (vec2 float32 big-endian) for frame 1 and frame 2
        auto write_f32_be = [&](uint32_t va, float v) {
            uint32_t bits = 0;
            std::memcpy(&bits, &v, 4);
            fg_mem.write32(va, bits);
        };
        auto upload_tri = [&](float dx) {
            write_f32_be(VB_VA + 0,  -0.5f + dx); write_f32_be(VB_VA + 4,  -0.5f);
            write_f32_be(VB_VA + 8,   0.5f + dx); write_f32_be(VB_VA + 12, -0.5f);
            write_f32_be(VB_VA + 16,  0.0f + dx); write_f32_be(VB_VA + 20,  0.5f);
        };
        Gx2State fg_gx2;
        fg_gx2.init(0x18000000u, 0x1000u);
        fg_gx2.set_attrib_buffer(0, VB_VA, 24, 8);
        fg_gx2.register_fetch_shader(0x18002000u, {Gx2AttribStreamInfo{0, 0, 0, 0x080Du, 0}});
        fg_gx2.set_fetch_shader(0x18002000u);

        VulkanBackend fg_vk;
        VulkanConfig fg_cfg{};
        fg_cfg.frame_gen_mode = 1; // 2x Frame Gen
        fg_cfg.fps_cap = 0;
        UNATIVE_CHECK(fg_vk.initialize(nullptr, fg_cfg).is_ok());

        upload_tri(0.0f);
        fg_gx2.submit_draw(fg_mem, Gx2PrimitiveMode::Triangles, 3, 0, false, 0, 0);
        fg_vk.present_frame(fg_gx2);
        UNATIVE_CHECK(fg_vk.generated_frames() == 0u);
        fg_gx2.swap_scan_buffers();

        upload_tri(0.1f);
        fg_gx2.submit_draw(fg_mem, Gx2PrimitiveMode::Triangles, 3, 0, false, 0, 0);
        fg_vk.present_frame(fg_gx2);
        UNATIVE_CHECK(fg_vk.generated_frames() == 1u);
        fg_vk.shutdown();
        std::cout << "[PASS] VulkanBackend v1 Frame Generation (2x) synthesized midpoint frame cleanly\n";
    }

    // 9. Verify standalone build folder extraction + directory loading (works after .wua is deleted!)
    {
        const auto tmp_wua2 = std::filesystem::temp_directory_path() / "unative_test_standalone_src.wua";
        const std::string wua_path2 = create_synthetic_wua(tmp_wua2);
        const auto build_dir = std::filesystem::temp_directory_path() / "unative_test_standalone_build";
        std::error_code bec;
        std::filesystem::remove_all(build_dir, bec);

        {
            UNativeSession builder_sess;
            uint64_t last_files = 0;
            auto b_res = builder_sess.build_wua_to_directory(
                wua_path2, build_dir.string(),
                [&](const BuildProgressInfo& info) {
                    if (info.files_done > last_files) last_files = info.files_done;
                });
            UNATIVE_CHECK(b_res.is_ok());
            UNATIVE_CHECK(last_files >= 4u);
        }
        UNATIVE_CHECK(std::filesystem::exists(build_dir / "unative_package.ok"));
        UNATIVE_CHECK(std::filesystem::exists(build_dir / "code" / "demo.rpx"));
        UNATIVE_CHECK(std::filesystem::exists(build_dir / "content" / "hello.txt"));

        // Now delete the original .wua and verify the standalone built folder loads & runs independently!
        std::filesystem::remove(tmp_wua2, bec);
        UNATIVE_CHECK(!std::filesystem::exists(tmp_wua2));

        UNativeSession dir_sess;
        auto load_res = dir_sess.load_and_compile_directory(build_dir.string());
        UNATIVE_CHECK(load_res.is_ok());
        UNATIVE_CHECK(load_res.value->metadata.title_id == "0005000010999900");
        VulkanConfig vk_cfg2{};
        UNATIVE_CHECK(dir_sess.attach_graphics(nullptr, vk_cfg2).is_ok());
        UNATIVE_CHECK(dir_sess.run(10'000).is_ok());
        UNATIVE_CHECK(dir_sess.cpu().gpr[3] == 42u);

        // Verify case-insensitive lookup + zero-copy streaming slice reads on standalone directory
        WuaArchive dir_arch;
        UNATIVE_CHECK(dir_arch.open_directory(build_dir.string()).is_ok());
        UNATIVE_CHECK(dir_arch.virtual_file_exists("CONTENT/HELLO.TXT"));
        const int64_t hsz = dir_arch.virtual_file_size("CONTENT/HELLO.TXT");
        UNATIVE_CHECK(hsz > 4);
        std::vector<uint8_t> slice(4);
        UNATIVE_CHECK(dir_arch.read_virtual_slice("CONTENT/HELLO.TXT", 0, 4, slice.data()) == 4u);
        dir_arch.close();

        // Verify OE=1 PowerPC XO-form decoding (e.g. divwuo. emitted by Mono AOT .rpl modules)
        const auto divwuo = decode_ppc(0x7C832F97u, 0x060D1AA4u);
        UNATIVE_CHECK(divwuo.op == PpcOpcode::DIVWU && divwuo.rc);

        std::filesystem::remove_all(build_dir, bec);
        std::cout << "[PASS] Standalone build, case-insensitive streaming FS, & OE=1 PPC opcodes verified\n";
    }

    // 9. Automatic Persistent Per-Game Save Round-Trip (nn_save + coreinit::FS*)
    {
        const auto save_dir = std::filesystem::temp_directory_path() / "unative_test_saves";
        std::error_code sec;
        std::filesystem::remove_all(save_dir, sec);

        GuestMemory mem;
        UNATIVE_CHECK(mem.map_region(0x10100000u, 65536u, true, false, "test_save").is_ok());

        const uint32_t path_va = 0x10100000u;
        const uint32_t mode_w_va = 0x10100040u;
        const uint32_t mode_r_va = 0x10100050u;
        const uint32_t fd_out_va = 0x10100060u;
        const uint32_t stat_va = 0x10100080u;
        const uint32_t write_buf_va = 0x10100100u;
        const uint32_t read_buf_va = 0x10100200u;

        auto write_cstr = [&](uint32_t va, const char* s) {
            for (size_t i = 0; s[i]; ++i) mem.write8(va + static_cast<uint32_t>(i), static_cast<uint8_t>(s[i]));
            mem.write8(va + static_cast<uint32_t>(std::strlen(s)), 0);
        };
        write_cstr(path_va, "slot0/progress.sav");
        write_cstr(mode_w_va, "wb");
        write_cstr(mode_r_va, "rb");
        const char* payload = "UNATIVE_AUTOSAVE_PERSISTED_OK_1234";
        const uint32_t payload_len = static_cast<uint32_t>(std::strlen(payload));
        for (uint32_t i = 0; i < payload_len; ++i) mem.write8(write_buf_va + i, static_cast<uint8_t>(payload[i]));

        // Session 1: verify fresh save returns NOT_FOUND (-6), then create & write save
        {
            CafeOsRuntime os1;
            os1.set_save_directory(save_dir.string());
            PpcCpuState ctx{};

            ctx.gpr[5] = 1; ctx.gpr[6] = path_va; ctx.gpr[7] = stat_va;
            os1.call_hle("nn_save", "SAVEGetStat", ctx, mem);
            UNATIVE_CHECK(static_cast<int32_t>(ctx.gpr[3]) == -6);

            ctx.gpr[5] = 1; ctx.gpr[6] = path_va; ctx.gpr[7] = mode_w_va; ctx.gpr[8] = fd_out_va;
            os1.call_hle("nn_save", "SAVEOpenFile", ctx, mem);
            UNATIVE_CHECK(ctx.gpr[3] == 0u);
            const uint32_t fd = mem.read32(fd_out_va);
            UNATIVE_CHECK(fd != 0u);

            ctx.gpr[5] = write_buf_va; ctx.gpr[6] = 1; ctx.gpr[7] = payload_len; ctx.gpr[8] = fd;
            os1.call_hle("coreinit", "FSWriteFile", ctx, mem);
            UNATIVE_CHECK(ctx.gpr[3] == payload_len);

            ctx.gpr[5] = fd;
            os1.call_hle("coreinit", "FSCloseFile", ctx, mem);
            UNATIVE_CHECK(ctx.gpr[3] == 0u);
        }

        // Session 2 (brand new runtime after closing & reopening game): verify save persists on disk!
        {
            CafeOsRuntime os2;
            os2.set_save_directory(save_dir.string());
            PpcCpuState ctx{};

            ctx.gpr[5] = 1; ctx.gpr[6] = path_va; ctx.gpr[7] = stat_va;
            os2.call_hle("nn_save", "SAVEGetStat", ctx, mem);
            UNATIVE_CHECK(ctx.gpr[3] == 0u);
            UNATIVE_CHECK(mem.read32(stat_va + 0x10) == payload_len);

            ctx.gpr[5] = 1; ctx.gpr[6] = path_va; ctx.gpr[7] = mode_r_va; ctx.gpr[8] = fd_out_va;
            os2.call_hle("nn_save", "SAVEOpenFile", ctx, mem);
            UNATIVE_CHECK(ctx.gpr[3] == 0u);
            const uint32_t fd = mem.read32(fd_out_va);

            ctx.gpr[5] = read_buf_va; ctx.gpr[6] = 1; ctx.gpr[7] = payload_len; ctx.gpr[8] = fd;
            os2.call_hle("coreinit", "FSReadFile", ctx, mem);
            UNATIVE_CHECK(ctx.gpr[3] == payload_len);

            std::string got(payload_len, '\0');
            for (uint32_t i = 0; i < payload_len; ++i) got[i] = static_cast<char>(mem.read8(read_buf_va + i));
            UNATIVE_CHECK(got == payload);

            ctx.gpr[5] = fd;
            os2.call_hle("coreinit", "FSCloseFile", ctx, mem);
        }

        std::filesystem::remove_all(save_dir, sec);
        std::cout << "[PASS] Automatic persistent per-game saves verified across sessions\n";
    }

    // 10. Verify v0.20 core upgrades: native zlib125 streaming HLE, MEMResizeForMBlockExpHeap shrink,
    //     3-core OSGetCoreId affinity, and GX2InitSamplerClamping + UNORM_R4_G4 font decoding.
    {
        GuestMemory mem;
        CafeOsRuntime os;
        Gx2State gx2;
        gx2.init(0x18020000u, 0x100000u);
        os.attach_gx2(&gx2);
        PpcCpuState main_ctx{};
        os.init_main_thread(main_ctx);

        // (a) Native zlib125 streaming deflate -> inflate round-trip
        const uint32_t z_def_va = 0x18100000u;
        const uint32_t z_inf_va = 0x18100100u;
        const uint32_t src_va   = 0x18101000u;
        const uint32_t cmp_va   = 0x18102000u;
        const uint32_t out_va   = 0x18103000u;
        const std::string text  = "U_NATIVE_ZLIB125_STREAMING_HLE_60FPS_TEST_PAYLOAD_REPEAT_REPEAT_REPEAT!";
        for (size_t i = 0; i < text.size(); ++i) mem.write8(src_va + static_cast<uint32_t>(i), static_cast<uint8_t>(text[i]));

        PpcCpuState ctx{};
        ctx.gpr[3] = z_def_va; ctx.gpr[4] = 6; // Z_DEFAULT_COMPRESSION
        os.call_hle("zlib125", "deflateInit_", ctx, mem);
        UNATIVE_CHECK(ctx.gpr[3] == 0u);
        mem.write32(z_def_va + 0x00, src_va);
        mem.write32(z_def_va + 0x04, static_cast<uint32_t>(text.size()));
        mem.write32(z_def_va + 0x0C, cmp_va);
        mem.write32(z_def_va + 0x10, 512u);
        ctx.gpr[3] = z_def_va; ctx.gpr[4] = 4; // Z_FINISH
        os.call_hle("zlib125", "deflate", ctx, mem);
        UNATIVE_CHECK(ctx.gpr[3] == 1u); // Z_STREAM_END
        const uint32_t comp_len = mem.read32(z_def_va + 0x14);
        UNATIVE_CHECK(comp_len > 0u && comp_len < 512u);
        ctx.gpr[3] = z_def_va;
        os.call_hle("zlib125", "deflateEnd", ctx, mem);
        UNATIVE_CHECK(ctx.gpr[3] == 0u);

        ctx.gpr[3] = z_inf_va; ctx.gpr[4] = 15; // MAX_WBITS
        os.call_hle("zlib125", "inflateInit2_", ctx, mem);
        UNATIVE_CHECK(ctx.gpr[3] == 0u);
        mem.write32(z_inf_va + 0x00, cmp_va);
        mem.write32(z_inf_va + 0x04, comp_len);
        mem.write32(z_inf_va + 0x0C, out_va);
        mem.write32(z_inf_va + 0x10, 512u);
        ctx.gpr[3] = z_inf_va; ctx.gpr[4] = 4; // Z_FINISH
        os.call_hle("zlib125", "inflate", ctx, mem);
        UNATIVE_CHECK(ctx.gpr[3] == 1u); // Z_STREAM_END
        UNATIVE_CHECK(mem.read32(z_inf_va + 0x14) == text.size());
        std::string roundtrip(text.size(), '\0');
        for (size_t i = 0; i < text.size(); ++i) roundtrip[i] = static_cast<char>(mem.read8(out_va + static_cast<uint32_t>(i)));
        UNATIVE_CHECK(roundtrip == text);
        ctx.gpr[3] = z_inf_va;
        os.call_hle("zlib125", "inflateEnd", ctx, mem);
        UNATIVE_CHECK(ctx.gpr[3] == 0u);

        // (b) MEMResizeForMBlockExpHeap shrink reclaims space back to parent heap
        const uint32_t sub_heap_va = 0x18200000u;
        ctx.gpr[3] = sub_heap_va; ctx.gpr[4] = 0x100000u;
        os.call_hle("coreinit", "MEMCreateExpHeapEx", ctx, mem);
        ctx.gpr[3] = sub_heap_va; ctx.gpr[4] = 0x80000u; ctx.gpr[5] = 16;
        os.call_hle("coreinit", "MEMAllocFromExpHeapEx", ctx, mem);
        const uint32_t blk = ctx.gpr[3];
        UNATIVE_CHECK(blk != 0u);
        ctx.gpr[3] = sub_heap_va; ctx.gpr[4] = blk; ctx.gpr[5] = 0x1000u;
        os.call_hle("coreinit", "MEMResizeForMBlockExpHeap", ctx, mem);
        UNATIVE_CHECK(ctx.gpr[3] == 0x1000u);
        ctx.gpr[3] = sub_heap_va; ctx.gpr[4] = 16;
        os.call_hle("coreinit", "MEMGetAllocatableSizeForExpHeapEx", ctx, mem);
        UNATIVE_CHECK(ctx.gpr[3] >= 0xE0000u);

        // (c) GX2InitSamplerClamping + UNORM_R4_G4 font format decode
        const uint32_t samp_va = 0x18104000u;
        ctx.gpr[3] = samp_va; ctx.gpr[4] = 1; ctx.gpr[5] = 0; ctx.gpr[6] = 2; // Mirror U, Repeat V
        os.call_hle("gx2", "GX2InitSamplerClamping", ctx, mem);
        ctx.gpr[3] = samp_va; ctx.gpr[4] = 0;
        os.call_hle("gx2", "GX2SetPixelSampler", ctx, mem);

        const uint32_t tex_va = 0x18105000u;
        const uint32_t img_va = 0x18106000u;
        mem.write32(tex_va + 0x04, 4u);     // width
        mem.write32(tex_va + 0x08, 4u);     // height
        mem.write32(tex_va + 0x14, 0x0002u); // UNORM_R4_G4 (.bffnt glyph)
        mem.write32(tex_va + 0x20, 16u);
        mem.write32(tex_va + 0x24, img_va);
        mem.write32(tex_va + 0x30, 1u);     // linear
        mem.write32(tex_va + 0x3C, 4u);     // pitch
        mem.write32(tex_va + 0x84, 0x00010203u);
        mem.write8(img_va, 0xF5u); // R=5*17=85, G=15*17=255
        gx2.set_pixel_texture(mem, 0, tex_va);
        const auto* dt = gx2.find_decoded_texture(img_va);
        UNATIVE_CHECK(dt != nullptr && dt->width == 4 && dt->height == 4);
        UNATIVE_CHECK(dt->rgba[0] == 85u && dt->rgba[1] == 255u);

        std::cout << "[PASS] v0.20 zlib125 streaming HLE, ExpHeap resize, GX2 sampler clamping & R4G4 font decode\n";
    }

    // 11. v0.23 AX voice mixer: LPCM16 voice must become running and produce non-zero PCM.
    {
        AxMixer mixer;
        const uint32_t voice_va = 0x10200000u;
        const uint32_t data_va = 0x10300000u;
        std::vector<uint8_t> pcm(64 * 2);
        for (size_t i = 0; i < 64; ++i) { // big-endian constant 0x2000 samples
            pcm[i * 2] = 0x20;
            pcm[i * 2 + 1] = 0x00;
        }
        struct Ctx { const std::vector<uint8_t>* pcm; uint32_t base; } rctx{&pcm, data_va};
        auto read_fn = [](void* user, uint32_t va, size_t size) -> const uint8_t* {
            auto* c = static_cast<Ctx*>(user);
            if (va < c->base || va - c->base + size > c->pcm->size()) return nullptr;
            return c->pcm->data() + (va - c->base);
        };

        UNATIVE_CHECK(mixer.running_voice_count() == 0u);
        mixer.acquire_voice(voice_va);
        mixer.set_voice_offsets(voice_va, AxVoice::FORMAT_LPCM16, 1, 0, 63, 0, data_va);
        mixer.set_voice_ve(voice_va, 0x8000u);
        mixer.set_master_volume(0x8000u);
        uint16_t vols[6] = {0x8000, 0x8000, 0, 0, 0, 0};
        mixer.set_voice_device_mix(voice_va, 0, vols, 6);
        mixer.set_voice_state(voice_va, 1);
        UNATIVE_CHECK(mixer.is_voice_running(voice_va));
        UNATIVE_CHECK(mixer.running_voice_count() == 1u);

        int32_t l[144] = {}, r[144] = {};
        mixer.mix_frame(l, r, 144, read_fn, &rctx);
        bool nonzero = false;
        for (int i = 0; i < 144; ++i) nonzero |= (l[i] != 0 || r[i] != 0);
        UNATIVE_CHECK(nonzero);

        mixer.set_voice_state(voice_va, 0);
        UNATIVE_CHECK(!mixer.is_voice_running(voice_va));
        mixer.free_voice(voice_va);
        UNATIVE_CHECK(mixer.running_voice_count() == 0u);
        std::cout << "[PASS] v0.23 AxMixer LPCM16 voice lifecycle + non-zero PCM mix\n";
    }

    // 12. v0.23 VPADRead chan!=0 edge guard & GX2RCreateSurface BCn / 64MiB sizing.
    {
        GuestMemory mem;
        CafeOsRuntime os;
        Gx2State gx2;
        gx2.init(0x18020000u, 0x100000u);
        os.attach_gx2(&gx2);
        PpcCpuState ctx{};
        os.init_main_thread(ctx);

        // (a) VPADRead chan!=0 must return VPAD_READ_INVALID_CONTROLLER (-4) without consuming triggered edges.
        VpadInputState press{};
        press.buttons_held = 0x8000u; // VPAD_BUTTON_A
        os.set_vpad_input(press);

        const uint32_t vpad_buf_va = 0x18300000u;
        const uint32_t vpad_err_va = 0x18300200u;
        ctx.gpr[3] = 1u; // invalid channel
        ctx.gpr[4] = vpad_buf_va;
        ctx.gpr[5] = 1u;
        ctx.gpr[6] = vpad_err_va;
        os.call_hle("vpad", "VPADRead", ctx, mem);
        UNATIVE_CHECK(ctx.gpr[3] == 0u);
        UNATIVE_CHECK(mem.read32(vpad_err_va) == static_cast<uint32_t>(-4));

        // Now chan=0 must still observe the rising edge!
        ctx.gpr[3] = 0u;
        ctx.gpr[4] = vpad_buf_va;
        ctx.gpr[5] = 1u;
        ctx.gpr[6] = vpad_err_va;
        os.call_hle("vpad", "VPADRead", ctx, mem);
        UNATIVE_CHECK(ctx.gpr[3] == 1u);
        UNATIVE_CHECK(mem.read32(vpad_err_va) == 0u);
        UNATIVE_CHECK(mem.read32(vpad_buf_va + 0x00) == 0x8000u); // held
        UNATIVE_CHECK(mem.read32(vpad_buf_va + 0x04) == 0x8000u); // triggered preserved!

        // Subsequent chan=0 read must have consumed the triggered edge.
        ctx.gpr[3] = 0u;
        ctx.gpr[4] = vpad_buf_va;
        ctx.gpr[5] = 1u;
        ctx.gpr[6] = vpad_err_va;
        os.call_hle("vpad", "VPADRead", ctx, mem);
        UNATIVE_CHECK(ctx.gpr[3] == 1u);
        UNATIVE_CHECK(mem.read32(vpad_buf_va + 0x04) == 0u);

        // (b) GX2RCreateSurface 4096x4096 RGBA8 allocates full 64 MiB (not clamped to 32 MiB) + BCn sizing.
        const uint32_t surf_va = 0x18301000u;
        auto test_surface = [&](uint32_t w, uint32_t h, uint32_t fmt, uint32_t expected_bytes) {
            mem.write32(surf_va + 0x04, w);
            mem.write32(surf_va + 0x08, h);
            mem.write32(surf_va + 0x0C, 1u);
            mem.write32(surf_va + 0x14, fmt);
            mem.write32(surf_va + 0x20, 0u);
            mem.write32(surf_va + 0x24, 0u);
            ctx.gpr[3] = surf_va;
            os.call_hle("gx2", "GX2RCreateSurface", ctx, mem);
            UNATIVE_CHECK(ctx.gpr[3] == 1u);
            UNATIVE_CHECK(mem.read32(surf_va + 0x20) == expected_bytes);
            UNATIVE_CHECK(mem.read32(surf_va + 0x24) != 0u);
            ctx.gpr[3] = surf_va;
            os.call_hle("gx2", "GX2RDestroySurfaceEx", ctx, mem);
            UNATIVE_CHECK(mem.read32(surf_va + 0x24) == 0u);
        };
        test_surface(4096u, 4096u, 0x001Au, 64u * 1024u * 1024u); // RGBA8 64 MiB
        test_surface(1024u, 1024u, 0x0031u, 512u * 1024u);        // BC1 (8 B/block)
        test_surface(1024u, 1024u, 0x0033u, 1024u * 1024u);       // BC3 (16 B/block)

        std::cout << "[PASS] v0.23 VPADRead chan!=0 edge guard + GX2RCreateSurface BCn/64MiB sizing\n";
    }

    std::error_code ec;
    std::filesystem::remove(tmp_wua, ec);
    std::cout << "[ALL TESTS PASSED] U Native core pipeline is green!\n";
    return 0;
}
