#include "unative/cafe/runtime.hpp"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <filesystem>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <map>
#include <string>
#include <vector>

namespace {

void print_usage() {
    std::cout
        << "U Native CLI v0.23-alpha - Wii U (.wua) Static Recompiler & Diagnostic Tool\n"
        << "Usage:\n"
        << "  unative-cli inspect <game.wua>                 Inspect .wua metadata, RPX imports & PPC coverage\n"
        << "  unative-cli audit   <game.wua>                 Print full unknown (op,xo) & missing Cafe OS imports\n"
        << "  unative-cli lift    <game.wua> <output.cpp>    Statically lift RPX PowerPC code to C++20\n"
        << "  unative-cli run     <game.wua> [max_steps]     Run headless AOT diagnostic execution\n"
        << "  unative-cli dumpframe <game.wua> <frames> <out_dir> [max_steps]  Render software frame & dump textures\n";
}

bool write_bmp_rgba(const std::filesystem::path& path, uint32_t w, uint32_t h, const uint8_t* rgba,
                    bool premultiply_alpha = false) {
    if (w == 0 || h == 0 || !rgba) return false;
    std::ofstream f(path, std::ios::binary | std::ios::trunc);
    if (!f.is_open()) return false;
    const uint32_t pixel_bytes = w * h * 4u;
    const uint32_t file_size = 54u + pixel_bytes;
    uint8_t hdr[54]{};
    hdr[0] = 'B'; hdr[1] = 'M';
    hdr[2] = static_cast<uint8_t>(file_size);
    hdr[3] = static_cast<uint8_t>(file_size >> 8);
    hdr[4] = static_cast<uint8_t>(file_size >> 16);
    hdr[5] = static_cast<uint8_t>(file_size >> 24);
    hdr[10] = 54;
    hdr[14] = 40; // BITMAPINFOHEADER
    hdr[18] = static_cast<uint8_t>(w);
    hdr[19] = static_cast<uint8_t>(w >> 8);
    hdr[20] = static_cast<uint8_t>(w >> 16);
    hdr[21] = static_cast<uint8_t>(w >> 24);
    const int32_t neg_h = -static_cast<int32_t>(h); // top-down DIB
    hdr[22] = static_cast<uint8_t>(neg_h);
    hdr[23] = static_cast<uint8_t>(neg_h >> 8);
    hdr[24] = static_cast<uint8_t>(neg_h >> 16);
    hdr[25] = static_cast<uint8_t>(neg_h >> 24);
    hdr[26] = 1; // planes
    hdr[28] = 32; // bpp (BGRA)
    f.write(reinterpret_cast<const char*>(hdr), 54);
    std::vector<uint8_t> row(static_cast<size_t>(w) * 4u);
    for (uint32_t y = 0; y < h; ++y) {
        const uint8_t* src = rgba + static_cast<size_t>(y) * w * 4u;
        for (uint32_t x = 0; x < w; ++x) {
            const uint32_t a = premultiply_alpha ? src[x * 4 + 3] : 255u;
            row[x * 4 + 0] = static_cast<uint8_t>((src[x * 4 + 2] * a) / 255u); // B
            row[x * 4 + 1] = static_cast<uint8_t>((src[x * 4 + 1] * a) / 255u); // G
            row[x * 4 + 2] = static_cast<uint8_t>((src[x * 4 + 0] * a) / 255u); // R
            row[x * 4 + 3] = 255u;           // opaque alpha for viewers
        }
        f.write(reinterpret_cast<const char*>(row.data()), static_cast<std::streamsize>(row.size()));
    }
    return f.good();
}

void software_rasterize_frame(const unative::Gx2State& gx2, uint32_t W, uint32_t H, std::vector<uint8_t>& fb) {
    fb.assign(static_cast<size_t>(W) * H * 4u, 0);
    const auto& cc = gx2.clear_color();
    const uint8_t cr = static_cast<uint8_t>(std::clamp(cc.r, 0.0f, 1.0f) * 255.0f);
    const uint8_t cg = static_cast<uint8_t>(std::clamp(cc.g, 0.0f, 1.0f) * 255.0f);
    const uint8_t cb = static_cast<uint8_t>(std::clamp(cc.b, 0.0f, 1.0f) * 255.0f);
    for (size_t i = 0; i < static_cast<size_t>(W) * H; ++i) {
        fb[i * 4 + 0] = cr; fb[i * 4 + 1] = cg; fb[i * 4 + 2] = cb; fb[i * 4 + 3] = 255;
    }

    const auto& verts = gx2.frame_vertices();
    const auto& batches = gx2.frame_batches();
    if (verts.empty()) return;

    auto wrap_coord = [](float c, unative::Gx2TexWrapMode mode) -> float {
        if (mode == unative::Gx2TexWrapMode::Repeat) {
            float f = c - std::floor(c);
            return std::clamp(f, 0.0f, 1.0f);
        }
        if (mode == unative::Gx2TexWrapMode::MirroredRepeat) {
            float f = c * 0.5f;
            f = (f - std::floor(f)) * 2.0f;
            return std::clamp(f > 1.0f ? (2.0f - f) : f, 0.0f, 1.0f);
        }
        return std::clamp(c, 0.0f, 1.0f);
    };

    auto raster_tri = [&](const unative::Gx2RenderVertex& a,
                          const unative::Gx2RenderVertex& b,
                          const unative::Gx2RenderVertex& c,
                          const unative::Gx2DecodedTexture* tex,
                          bool additive,
                          unative::Gx2TexWrapMode wu,
                          unative::Gx2TexWrapMode wv) {
        if (a.pos[3] <= 1e-5f || b.pos[3] <= 1e-5f || c.pos[3] <= 1e-5f) return;
        const float ax = (a.pos[0] / a.pos[3] * 0.5f + 0.5f) * static_cast<float>(W);
        const float ay = (a.pos[1] / a.pos[3] * 0.5f + 0.5f) * static_cast<float>(H);
        const float bx = (b.pos[0] / b.pos[3] * 0.5f + 0.5f) * static_cast<float>(W);
        const float by = (b.pos[1] / b.pos[3] * 0.5f + 0.5f) * static_cast<float>(H);
        const float cx = (c.pos[0] / c.pos[3] * 0.5f + 0.5f) * static_cast<float>(W);
        const float cy = (c.pos[1] / c.pos[3] * 0.5f + 0.5f) * static_cast<float>(H);

        const float area = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax);
        if (std::abs(area) < 1e-4f) return;
        const float inv_area = 1.0f / area;

        const int x0 = std::max(0, static_cast<int>(std::floor(std::min({ax, bx, cx}))));
        const int x1 = std::min(static_cast<int>(W) - 1, static_cast<int>(std::ceil(std::max({ax, bx, cx}))));
        const int y0 = std::max(0, static_cast<int>(std::floor(std::min({ay, by, cy}))));
        const int y1 = std::min(static_cast<int>(H) - 1, static_cast<int>(std::ceil(std::max({ay, by, cy}))));

        for (int py = y0; py <= y1; ++py) {
            for (int px = x0; px <= x1; ++px) {
                const float x = static_cast<float>(px) + 0.5f;
                const float y = static_cast<float>(py) + 0.5f;
                const float w0 = ((bx - x) * (cy - y) - (by - y) * (cx - x)) * inv_area;
                const float w1 = ((cx - x) * (ay - y) - (cy - y) * (ax - x)) * inv_area;
                const float w2 = 1.0f - w0 - w1;
                if (w0 < -1e-4f || w1 < -1e-4f || w2 < -1e-4f) continue;

                float r = a.color[0] * w0 + b.color[0] * w1 + c.color[0] * w2;
                float g = a.color[1] * w0 + b.color[1] * w1 + c.color[1] * w2;
                float bl = a.color[2] * w0 + b.color[2] * w1 + c.color[2] * w2;
                float al = a.color[3] * w0 + b.color[3] * w1 + c.color[3] * w2;

                if (tex && tex->width > 0 && tex->height > 0 && !tex->rgba.empty()) {
                    float u = wrap_coord(a.uv[0] * w0 + b.uv[0] * w1 + c.uv[0] * w2, wu);
                    float v = wrap_coord(a.uv[1] * w0 + b.uv[1] * w1 + c.uv[1] * w2, wv);
                    const uint32_t tx = std::min(tex->width - 1u, static_cast<uint32_t>(u * static_cast<float>(tex->width - 1u)));
                    const uint32_t ty = std::min(tex->height - 1u, static_cast<uint32_t>(v * static_cast<float>(tex->height - 1u)));
                    const uint8_t* tp = tex->rgba.data() + (static_cast<size_t>(ty) * tex->width + tx) * 4u;
                    r *= tp[0] / 255.0f;
                    g *= tp[1] / 255.0f;
                    bl *= tp[2] / 255.0f;
                    al *= tp[3] / 255.0f;
                }

                uint8_t* dst = fb.data() + (static_cast<size_t>(py) * W + static_cast<size_t>(px)) * 4u;
                const float sa = std::clamp(al, 0.0f, 1.0f);
                if (additive) {
                    dst[0] = static_cast<uint8_t>(std::clamp(r * sa * 255.0f + dst[0], 0.0f, 255.0f));
                    dst[1] = static_cast<uint8_t>(std::clamp(g * sa * 255.0f + dst[1], 0.0f, 255.0f));
                    dst[2] = static_cast<uint8_t>(std::clamp(bl * sa * 255.0f + dst[2], 0.0f, 255.0f));
                } else {
                    const float da = 1.0f - sa;
                    dst[0] = static_cast<uint8_t>(std::clamp(r * sa * 255.0f + dst[0] * da, 0.0f, 255.0f));
                    dst[1] = static_cast<uint8_t>(std::clamp(g * sa * 255.0f + dst[1] * da, 0.0f, 255.0f));
                    dst[2] = static_cast<uint8_t>(std::clamp(bl * sa * 255.0f + dst[2] * da, 0.0f, 255.0f));
                }
                dst[3] = 255;
            }
        }
    };

    if (!batches.empty()) {
        for (const auto& batch : batches) {
            const unative::Gx2DecodedTexture* tex = batch.tex_image_va ? gx2.find_decoded_texture(batch.tex_image_va) : nullptr;
            const size_t end = std::min<size_t>(verts.size(), static_cast<size_t>(batch.first_vertex) + batch.vertex_count);
            for (size_t i = batch.first_vertex; i + 2 < end; i += 3) {
                raster_tri(verts[i], verts[i + 1], verts[i + 2], tex, batch.additive, batch.wrap_u, batch.wrap_v);
            }
        }
    } else {
        for (size_t i = 0; i + 2 < verts.size(); i += 3) {
            raster_tri(verts[i], verts[i + 1], verts[i + 2], nullptr, false,
                       unative::Gx2TexWrapMode::ClampToEdge, unative::Gx2TexWrapMode::ClampToEdge);
        }
    }
}

} // namespace

int main(int argc, char** argv) {
    if (argc < 3) {
        print_usage();
        return 1;
    }

    const std::string cmd = argv[1];
    const std::string wua_path = argv[2];

    unative::UNativeSession session;
    auto build_res = session.load_and_compile_wua(wua_path);
    if (!build_res) {
        std::cerr << "[ERROR] " << build_res.error_message << "\n";
        return 2;
    }

    const auto& s = *build_res.value;
    const double coverage = (s.analysis.total_instructions > 0)
                                ? (100.0 * static_cast<double>(s.analysis.decoded_instructions) /
                                   static_cast<double>(s.analysis.total_instructions))
                                : 100.0;

    std::cout << "=== U Native Build Report ===\n"
              << "Title:        " << s.metadata.title_name << "\n"
              << "Title ID:     " << s.metadata.title_id << " (v" << s.metadata.title_version << ")\n"
              << "Publisher:    " << (s.metadata.publisher.empty() ? "Unknown" : s.metadata.publisher) << "\n"
              << "Update/DLC:   update=" << (s.metadata.has_update ? "yes" : "no")
              << ", dlc=" << (s.metadata.has_dlc ? "yes" : "no") << "\n"
              << "Main RPX:     " << s.metadata.main_rpx_path << " (" << s.rpx_size_bytes << " bytes)\n"
              << "RPX Sections: " << s.rpx_sections << " | Imports: " << s.rpx_imports << "\n"
              << "Functions:    " << s.analysis.function_count << "\n"
              << "Instructions: " << s.analysis.decoded_instructions << "/" << s.analysis.total_instructions
              << " decoded (" << std::fixed << std::setprecision(2) << coverage << "%)\n"
              << "AOT Time:     " << s.aot.compile_time_ms << " ms\n";

    if (cmd == "inspect") {
        std::cout << "\nSections (ALLOC/IMPORT):\n";
        for (const auto& sec : session.rpx().sections) {
            if ((sec.flags & unative::SHF_ALLOC_ELF) || sec.type == unative::SHT_RPL_IMPORTS) {
                char buf[128];
                std::snprintf(buf, sizeof(buf), "  [%2u] %-24s type=0x%08X flags=0x%08X va=0x%08X sz=0x%08X",
                              sec.index, sec.name.c_str(), sec.type, sec.flags, sec.vaddr, sec.size);
                std::cout << buf << "\n";
            }
        }
        std::cout << "\nSample Imports (first 10):\n";
        for (size_t i = 0; i < session.rpx().imports.size() && i < 10; ++i) {
            const auto& imp = session.rpx().imports[i];
            char buf[128];
            std::snprintf(buf, sizeof(buf), "  0x%08X -> %s::%s (data=%d)",
                          imp.stub_vaddr, imp.module_name.c_str(), imp.symbol_name.c_str(), imp.is_data ? 1 : 0);
            std::cout << buf << "\n";
        }
        if (!s.analysis.unknown_primary_opcodes.empty()) {
            std::cout << "\nUnknown Primary Opcodes:\n";
            for (const auto& [op, cnt] : s.analysis.unknown_primary_opcodes) {
                std::cout << "  opcode " << op << ": " << cnt << " occurrences\n";
            }
        }
        return 0;
    }

    if (cmd == "audit") {
        std::map<std::pair<uint32_t, uint32_t>, std::pair<size_t, uint32_t>> unk_xo;
        for (const auto& fn : session.cfg().functions) {
            for (const auto& in : fn.instructions) {
                if (in.op == unative::PpcOpcode::Unknown) {
                    const uint32_t prim = (in.raw >> 26) & 0x3Fu;
                    const uint32_t xo = (in.raw >> 1) & 0x3FFu;
                    auto& e = unk_xo[{prim, xo}];
                    e.first++;
                    if (e.second == 0) e.second = in.raw;
                }
            }
        }
        std::cout << "\nUnknown (primary, xo10) Breakdown:\n";
        for (const auto& [k, v] : unk_xo) {
            char hex[16];
            std::snprintf(hex, sizeof(hex), "0x%08X", v.second);
            std::cout << "  prim=" << k.first << " xo10=" << k.second << " (xo5=" << (k.second & 31)
                      << ") count=" << v.first << " sample=" << hex << "\n";
        }
        std::cout << "\n" << session.generate_full_diagnostic_report() << "\n";
        return 0;
    }

    if (cmd == "rplsym") {
        if (argc < 6) return 1;
        const std::string rpl_path = argv[3];
        const uint32_t text_base = static_cast<uint32_t>(std::stoul(argv[4], nullptr, 16));
        auto rpl_bytes = session.archive().read_virtual_file(rpl_path);
        if (!rpl_bytes) { std::cerr << rpl_bytes.error_message << "\n"; return 1; }
        auto mod = unative::parse_rpx_module(*rpl_bytes.value, rpl_path, text_base, text_base + 0x00800000u);
        if (!mod) { std::cerr << mod.error_message << "\n"; return 1; }
        std::vector<std::pair<uint32_t, std::string>> syms;
        for (const auto& e : mod.value->exports) syms.emplace_back(e.vaddr, e.symbol_name);
        std::sort(syms.begin(), syms.end());
        for (int i = 5; i < argc; ++i) {
            const uint32_t target = static_cast<uint32_t>(std::stoul(argv[i], nullptr, 16));
            auto it = std::upper_bound(syms.begin(), syms.end(), std::make_pair(target, std::string("~")));
            if (it != syms.begin()) {
                --it;
                std::cout << "  0x" << std::hex << target << " -> " << it->second
                          << " (+0x" << (target - it->first) << ")" << std::dec << "\n";
            }
            // Also disassemble 20 instructions ending at target if inside a section
            for (const auto& sec : mod.value->sections) {
                if (target >= sec.vaddr && target < sec.vaddr + sec.data.size()) {
                    const uint32_t start = (target >= sec.vaddr + 80) ? (target - 80) : sec.vaddr;
                    for (uint32_t va = start; va <= target + 16 && va + 4 <= sec.vaddr + sec.data.size(); va += 4) {
                        const size_t off = va - sec.vaddr;
                        const uint32_t raw = (uint32_t(sec.data[off]) << 24) | (uint32_t(sec.data[off+1]) << 16) |
                                             (uint32_t(sec.data[off+2]) << 8) | uint32_t(sec.data[off+3]);
                        const auto in = unative::decode_ppc(raw, va);
                        char buf[200];
                        std::snprintf(buf, sizeof(buf), "    0x%08X: %08X  %s", va, raw, unative::format_ppc_insn(in).c_str());
                        std::cout << buf << "\n";
                    }
                    break;
                }
            }
        }
        return 0;
    }

    if (cmd == "readslice") {
        if (argc < 6) return 1;
        const std::string vp = argv[3];
        const uint64_t off = std::stoull(argv[4], nullptr, 16);
        const size_t len = static_cast<size_t>(std::stoull(argv[5]));
        std::vector<uint8_t> buf(len);
        const size_t got = session.archive().read_virtual_slice(vp, off, len, buf.data());
        std::cout.write(reinterpret_cast<const char*>(buf.data()), static_cast<std::streamsize>(got));
        return 0;
    }

    if (cmd == "readstr") {
        if (argc < 4) return 1;
        for (int i = 3; i < argc; ++i) {
            const uint32_t va = static_cast<uint32_t>(std::stoul(argv[i], nullptr, 16));
            std::cout << "  [0x" << std::hex << va << std::dec << "] = \""
                      << session.memory().read_cstring(va, 256) << "\"\n";
        }
        return 0;
    }

    if (cmd == "disasm") {
        if (argc < 4) {
            std::cerr << "[ERROR] Usage: unative-cli disasm <game.wua> <hex_addr> [count]\n";
            return 1;
        }
        const uint32_t start = static_cast<uint32_t>(std::stoul(argv[3], nullptr, 16));
        const uint32_t count = (argc >= 5) ? static_cast<uint32_t>(std::stoul(argv[4])) : 24u;
        for (uint32_t i = 0; i < count; ++i) {
            const uint32_t va = start + i * 4;
            const uint32_t raw = session.memory().read32(va);
            const auto in = unative::decode_ppc(raw, va);
            std::string extra;
            if (auto it = session.rpx().import_by_vaddr.find(va); it != session.rpx().import_by_vaddr.end()) {
                const auto& imp = session.rpx().imports[it->second];
                extra = "  ; IMPORT " + imp.module_name + "::" + imp.symbol_name;
            } else if (in.op == unative::PpcOpcode::B && in.branch_target != 0) {
                if (auto it2 = session.rpx().import_by_vaddr.find(in.branch_target); it2 != session.rpx().import_by_vaddr.end()) {
                    const auto& imp = session.rpx().imports[it2->second];
                    extra = "  ; -> " + imp.module_name + "::" + imp.symbol_name;
                }
            }
            char buf[200];
            std::snprintf(buf, sizeof(buf), "  0x%08X: %08X  %s",
                          va, raw, unative::format_ppc_insn(in).c_str());
            std::cout << buf << extra << "\n";
        }
        return 0;
    }

    if (cmd == "lift") {
        if (argc < 4) {
            std::cerr << "[ERROR] Missing output .cpp path\n";
            return 1;
        }
        auto cpp_res = session.export_lifted_cpp();
        if (!cpp_res) {
            std::cerr << "[ERROR] " << cpp_res.error_message << "\n";
            return 3;
        }
        std::ofstream ofs(argv[3], std::ios::binary);
        ofs << *cpp_res.value;
        std::cout << "Wrote lifted C++20 source (" << cpp_res.value->size() << " bytes) to " << argv[3] << "\n";
        return 0;
    }

    if (cmd == "dumpframe") {
        const uint64_t target_frames = (argc >= 4) ? std::stoull(argv[3]) : 10ull;
        const std::filesystem::path out_dir = (argc >= 5) ? argv[4] : "dump_out";
        const uint64_t max_steps = (argc >= 6) ? std::stoull(argv[5]) : 1'500'000'000ull;
        std::vector<std::pair<uint64_t, uint32_t>> btn_schedule;
        uint64_t trace_frame = 0;
        for (int ai = 6; ai + 1 < argc; ai += 2) {
            const std::string flag = argv[ai];
            const uint64_t f = std::stoull(argv[ai + 1]);
            if (flag == "--press-a") btn_schedule.emplace_back(f, unative::vpad_btn::A);
            else if (flag == "--press-b") btn_schedule.emplace_back(f, unative::vpad_btn::B);
            else if (flag == "--press-plus") btn_schedule.emplace_back(f, unative::vpad_btn::PLUS);
            else if (flag == "--trace-frame") trace_frame = f;
        }
        std::filesystem::create_directories(out_dir);

        session.cafe_os_mut().set_profile_hle(true);
        session.cafe_os_mut().set_virtual_clock(true);
        session.gx2_mut().set_trace_draws(true);
        if (trace_frame != 0) session.gx2_mut().set_trace_frame(trace_frame);

        unative::VulkanConfig vk_cfg{};
        session.attach_graphics(nullptr, vk_cfg);

        uint64_t dumped_frames = 0;
        session.gx2_mut().set_swap_callback([&](const unative::Gx2State& gx2) {
            const uint64_t fnum = gx2.stats().frame_count;
            if (!btn_schedule.empty()) {
                unative::VpadInputState inp{};
                for (const auto& [bf, mask] : btn_schedule) {
                    if (fnum >= bf && fnum < bf + 5) {
                        inp.buttons_held |= mask;
                        if (fnum == bf) inp.buttons_triggered |= mask;
                    }
                }
                session.update_input(inp);
            }
            if (!gx2.frame_vertices().empty() && (dumped_frames == 0 || fnum >= target_frames)) {
                std::vector<uint8_t> fb;
                software_rasterize_frame(gx2, 1280, 720, fb);
                const auto fname = out_dir / ("frame_" + std::to_string(fnum) + ".bmp");
                write_bmp_rgba(fname, 1280, 720, fb.data());
                std::cout << "[DUMP] Wrote " << fname.string()
                          << " (verts=" << gx2.frame_vertices().size()
                          << ", batches=" << gx2.frame_batches().size()
                          << ", textures=" << gx2.decoded_textures().size() << ")\n";
                if (fnum >= target_frames) {
                    const auto& fv = gx2.frame_vertices();
                    for (size_t bi = 0; bi < gx2.frame_batches().size() && bi < 64; ++bi) {
                        const auto& b = gx2.frame_batches()[bi];
                        const auto& v0 = fv[b.first_vertex];
                        const auto& v1 = fv[std::min(fv.size() - 1, static_cast<size_t>(b.first_vertex + b.vertex_count - 1))];
                        char bb[220];
                        std::snprintf(bb, sizeof(bb),
                            "  batch[%zu]: v=%u..+%u tex=0x%X add=%d wrap=(%u,%u) v0=(%.2f,%.2f uv=%.2f,%.2f) vEnd=(%.2f,%.2f uv=%.2f,%.2f)",
                            bi, b.first_vertex, b.vertex_count, b.tex_image_va, b.additive ? 1 : 0,
                            static_cast<unsigned>(b.wrap_u), static_cast<unsigned>(b.wrap_v),
                            v0.pos[0]/std::max(1e-5f,v0.pos[3]), v0.pos[1]/std::max(1e-5f,v0.pos[3]), v0.uv[0], v0.uv[1],
                            v1.pos[0]/std::max(1e-5f,v1.pos[3]), v1.pos[1]/std::max(1e-5f,v1.pos[3]), v1.uv[0], v1.uv[1]);
                        std::cout << bb << "\n";
                    }
                }
                dumped_frames++;
            }
            if (fnum >= target_frames) {
                session.request_stop();
            }
        });

        (void)session.run(max_steps);

        // Dump up to 16 decoded GX2 textures (premultiplied by alpha so alpha-only BC4/font masks are visible!)
        size_t ti = 0;
        for (const auto& [va, tex] : session.gx2().decoded_textures()) {
            if (ti >= 16) break;
            char tname[64];
            std::snprintf(tname, sizeof(tname), "tex_%zu_0x%X_%ux%u.bmp", ti, va, tex.width, tex.height);
            write_bmp_rgba(out_dir / tname, tex.width, tex.height, tex.rgba.data(), true);
            ti++;
        }

        const auto& diag = session.cafe_os().diagnostics();
        std::cout << "\n=== DumpFrame Summary ===\n"
                  << "Instructions executed: " << session.cpu().instructions_executed << "\n"
                  << "GX2 frames swapped:    " << diag.gx2_swaps << "\n"
                  << "GX2 draws / verts:     " << session.gx2().stats().draw_calls << " / "
                  << session.gx2().stats().vertices_submitted << "\n"
                  << "Decoded textures:      " << session.gx2().decoded_textures().size() << "\n"
                  << "Audio PCM frames:      " << session.audio().frames_submitted()
                  << " (non-silent=" << session.audio().nonzero_frames() << ")\n"
                  << "FS reads:              " << diag.fs_reads << "\n";

        // Print GX2 & Audio HLE call histogram sorted by frequency
        std::vector<std::pair<uint64_t, std::string>> gx2_calls, audio_calls;
        for (const auto& [k, cnt] : session.cafe_os().hle_call_counts()) {
            if (k.rfind("gx2::", 0) == 0) gx2_calls.emplace_back(cnt, k);
            else if (k.rfind("snd", 0) == 0) audio_calls.emplace_back(cnt, k);
        }
        std::sort(gx2_calls.begin(), gx2_calls.end(), std::greater<>());
        std::sort(audio_calls.begin(), audio_calls.end(), std::greater<>());
        std::cout << "\nTop GX2 HLE calls:\n";
        for (size_t i = 0; i < gx2_calls.size() && i < 40; ++i) {
            std::cout << "  " << std::setw(8) << gx2_calls[i].first << "  " << gx2_calls[i].second << "\n";
        }
        std::cout << "\nTop Audio HLE calls:\n";
        for (size_t i = 0; i < audio_calls.size() && i < 30; ++i) {
            std::cout << "  " << std::setw(8) << audio_calls[i].first << "  " << audio_calls[i].second << "\n";
        }
        std::cout << "\nGuest Threads:\n";
        for (const auto& tl : session.cafe_os().debug_thread_states()) {
            std::cout << "  " << tl << "\n";
        }
        if (!diag.missing_imports.empty()) {
            std::cout << "\nMissing Cafe OS imports:\n";
            for (const auto& [sym, cnt] : diag.missing_imports) {
                std::cout << "  " << std::setw(8) << cnt << "  " << sym << "\n";
            }
        }
        return 0;
    }

    if (cmd == "run" || cmd == "trace") {
        uint64_t max_steps = 1'000'000;
        if (argc >= 4) max_steps = std::stoull(argv[3]);
        if (cmd == "trace") {
            session.cafe_os_mut().set_trace_hle(true);
            session.gx2_mut().set_trace_draws(true);
        }
        unative::VulkanConfig vk_cfg{};
        session.attach_graphics(nullptr, vk_cfg);
        auto run_res = session.run(max_steps);
        const auto& diag = session.cafe_os().diagnostics();
        const auto& c = session.cpu();
        char regbuf[160];
        std::snprintf(regbuf, sizeof(regbuf),
                      "PC=0x%08X LR=0x%08X SP=0x%08X r3=0x%08X r4=0x%08X r5=0x%08X",
                      c.pc, c.lr, c.gpr[1], c.gpr[3], c.gpr[4], c.gpr[5]);
        std::cout << "\n=== Execution Summary ===\n"
                  << "Instructions executed: " << c.instructions_executed << "\n"
                  << "CPU State:             " << regbuf << "\n";
        // Walk PPC EABI backchain (SP -> [SP] = prev SP, [prev SP + 4] = saved LR)
        {
            uint32_t sp = c.gpr[1];
            std::cout << "Backtrace:             ";
            for (int depth = 0; depth < 8 && sp >= 0x10000000u && (sp & 3u) == 0; ++depth) {
                const uint32_t next_sp = session.memory().read32(sp);
                if (next_sp <= sp || next_sp - sp > 0x100000u) break;
                const uint32_t saved_lr = session.memory().read32(next_sp + 4u);
                char b[24];
                std::snprintf(b, sizeof(b), "%s0x%08X", depth ? " <- " : "", saved_lr);
                std::cout << b;
                sp = next_sp;
            }
            std::cout << "\n";
        }
        std::cout << "HLE calls:             " << diag.total_hle_calls << "\n"
                  << "GX2 frames swapped:    " << diag.gx2_swaps << "\n"
                  << "GX2 draws / verts:     " << session.gx2().stats().draw_calls << " / "
                  << session.gx2().stats().vertices_submitted << "\n"
                  << "Audio PCM frames:      " << session.audio().frames_submitted()
                  << " (non-silent=" << session.audio().nonzero_frames() << ")\n"
                  << "FS reads from .wua:    " << diag.fs_reads << "\n";
        if (cmd == "trace") {
            const auto tail = session.cafe_os().recent_hle_trace();
            std::cout << "\nLast " << tail.size() << " HLE calls:\n";
            for (const auto& line : tail) {
                std::cout << "  " << line << "\n";
            }
        }
        std::cout << "\nGuest Threads:\n";
        for (const auto& tl : session.cafe_os().debug_thread_states()) {
            std::cout << "  " << tl << "\n";
        }
        if (!diag.missing_imports.empty()) {
            std::cout << "Missing Cafe OS imports:\n";
            for (const auto& [sym, cnt] : diag.missing_imports) {
                std::cout << "  - " << sym << " (" << cnt << "x)\n";
            }
        }
        if (!run_res) {
            std::cerr << "[WARN] " << run_res.error_message << "\n";
        }
        return 0;
    }

    print_usage();
    return 1;
}
