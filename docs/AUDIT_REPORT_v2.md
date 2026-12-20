# TickRust v2.0.0 — Báo cáo Kiểm toán Toàn diện & Chuyên sâu (Strict Read-Only Audit)

- **Phiên bản mục tiêu:** TickRust `2.0.0` (Hybrid Java 21 + Rust `cdylib` cho Minecraft `1.21.1` / NeoForge `21.1.268`)
- **Kho mã nguồn kiểm toán:** `e:\[antigravity]\minecraft\rustrepo\TickRust` (**STRICT READ-ONLY** — 0 tệp mã nguồn, cấu hình hay instance game bị chỉnh sửa)
- **Môi trường phần cứng & Toolchain kiểm chứng:** Intel Core i5-7300HQ @ 2.50 GHz (4C/4T, SSE4.2 + AVX2 + FMA, `cpuMask = 0x7`), GTX 1050 Mobile, **8 GB RAM**, Windows 10 x64; OpenJDK `21.0.13` (Eclipse Temurin C2 Tier-4 JIT), `rustc 1.100.1` (`20ddd0171`), Gradle `9.2.1` (ModDevGradle `2.0.149`).
- **Phạm vi kiểm chứng thực tế:**
  - **100.0% mã nguồn khả kiểm (`204 / 204` tệp)** đọc dòng-theo-dòng (25 tệp Rust `native/src`, 1 tệp benchmark `native/benches`, 156 tệp Java chính gồm 17 Core Mixins + 74 Compat Mixins + 65 lớp non-mixin, 10 bộ kiểm thử JUnit, 12 tệp cấu hình/tài liệu/build/resources).
  - **Đối chiếu bytecode thực (`javap -p -c` + OW2 ASM 9.11)** trên `neoforge-21.1.268-merged.jar`, `neoforge-21.1.268-sources.jar` và **841 mod JARs + nested JiJ (`META-INF/jarjar/*.jar`)** thuộc cả 3 modpack thực tế: `ntm-1-21-1` (264 mods incl. JiJ), `industrialization-hard-part-3` (`ihp3`, 346 mods incl. JiJ), và `create-only` (293 mods incl. JiJ).
  - **7 kịch bản Chaos Adversarial thực thi trực tiếp** trên `build/libs/tickrust-2.0.0.jar` (`1,530,526 B`, 192 `.class`) + `tickrust_native.dll` (`684,544 B`, SHA-256 `3bb15268...3b93`).
  - **Đo đạc JNI vs Java 21 C2 thực nghiệm** trên i5-7300HQ (9/9 Core Rust kernels + 6 nguyên mẫu Core v2.1/v3.0 `B1`–`B6` + giải phẫu 7 Spark profiles thật & 3 tệp `debug.log`).
  - **Tái kiểm toán pháp y Vòng 2 (`v1.0.1` `17a2e7c` vs `v2.0.0`) & Mô phỏng Mass-Scale (`10 → 20.000` đối tượng):** Đối chiếu trực tiếp `git show 17a2e7c`, `javap -p -c` trên `lithium-neoforge-0.15.4+mc1.21.1.jar` (`servercore-1.5.19`, `modernfix-5.28.0`, `forgerust-0.1.7.4`), và chạy **5 kịch bản Mass-Scale Sandbox** không dùng reflection trong vòng đo (`-Xmx4G -XX:MaxDirectMemorySize=512m`) gồm **23 dynamic runtime parity probes** + **5 kiểm chứng chẩn đoán/ASM tĩnh** dưới Luật Chấm Tối thượng (**Supreme Law**).

---

## 1. Executive Scorecard

### 1.1 Tổng hợp Kết quả Xác minh Nền (Baseline & Live Chaos Verification)

| Hạng mục Kiểm chứng | Công cụ / Phạm vi | Kết quả | Ghi chú & Bằng chứng |
| :--- | :--- | :---: | :--- |
| **Rust Clippy** | `cargo clippy --all-targets -- -D warnings` | **PASS** | Exit `0`, **0 warnings, 0 errors** (`14.04s`). |
| **Rust Unit Tests** | `cargo test --manifest-path native/Cargo.toml` | **PASS** | **40 / 40 passed**, 0 failed, 0 ignored (`0.24s` exec). |
| **JUnit Tests (Live Rerun)** | `.\gradlew.bat test --rerun --no-daemon` | **PASS** | **41 / 41 passed** trên 10 test suites (`247.70s`), 0 skipped. |
| **DLL SHA-256 Parity** | `src/main/resources/.../tickrust_native.dll` vs `native/target/release` vs `.meta` | **MATCH** | Khớp tuyệt đối `3bb15268eae94c1dd6735274c47f6598dfc64bb460358cc04a19a22d3e6d3b93` (`684,544 B`, `ABI=1`). |
| **91 Mixins ASM Audit** | OW2 ASM 9.11 trên 3 instances (`841` JARs + JiJ) | **PASS** | **91 / 91** khớp 100% (`0 SILENT_SKIP_BUG`, `0 SIGNATURE_MISMATCH`, 5/5 reflection OK, 24/24 CAO blacklist sạch). |
| **Jasione 1.1.0 Bytecode** | Quét 6 quy tắc trên **192 / 192** `.class` biên dịch | **PASS** | **6 / 6 PASS** (`0` `Enum.values()` ngoài `<clinit>`, `0` đột biến mảng enum, `0` `IExtensibleEnum`, `0` self-fingerprint). |
| **Dedicated Server Isolation** | `URLClassLoader` chặn cứng `client.*`, `yacl3.*`, mod tùy chọn | **PASS** | **0 / 188** lớp common/server tham chiếu client/YACL; `TickRustClient` cô lập đúng `Dist.CLIENT`. |
| **Coverage Mã nguồn** | Kiểm toán toàn bộ kho mã nguồn `TickRust` | **100.0%** | **204 / 204** tệp khả kiểm đã đọc toàn văn (`0` tệp bỏ sót). |
| **Live Chaos Simulation (7 kịch bản)** | `tickrust-2.0.0.jar` + `tickrust_native.dll` (630+ torture, 12k+ races, 20× world cycle, 12k+ fuzz) | **0 CRASH / 26 BUGS** | **0 JVM crash, 0 accidental Rust panic** (`ffi_guard` vững); nhưng tái hiện trực tiếp **18/18 alias UB**, **re-entrancy clobber (`117 -> 0`)**, **80% quad-JVM DLL lock fail**, **`+86.88 MiB` drift**, **`±Inf` Pipes leak**. |
| **Runtime Boot Logs** | `TickRust/logs/*` (`latest.log`, `debug.log`, 23 `.gz`) | **KHÔNG CÓ** | 100% log là từ Gradle `[Test worker]`, **0 log khởi động Minecraft client/server thật** (`NEEDS_IN_GAME_TEST`). |
| **Tái Kiểm toán Phản ánh Người dùng (`v1.0.1` vs `v2.0.0`)** | `git show 17a2e7c` + `javap -p -c` Lithium `0.15.4` + Vanilla `FOLLOW_RANGE` | **3/3 XÁC NHẬN** | Xác nhận cả 3 điểm phản ánh ở `v1.0.1`; `v2.0.0` vẫn hồi quy với Default Lithium `0.15.4` (**`+2.532 ms` / `0.65×`** ở `2k` Husks, **`+2.297 ms` / `0.74×`** ở `5.7k` mixed; `mixin.ai.pathing=false`, `mixin.experimental=false` mặc định) & `CoreTrackerDiffEngine` Rust vẫn chết 100%. |
| **Mass-Scale Sandbox (10 → 20k Đối tượng, Supreme Law)** | 5 kịch bản (`S1`–`S5`), 23 dynamic parity probes + 1 ASM static check (`-Xmx4G -XX:MaxDirectMemorySize=512m`) | **`0 / 5 PASS`** | **`21 / 23` dynamic parity FAIL** + **`1 / 1` ASM static FAIL** (`STATIC-BYTECODE-5.4`); **100% S1 (9/9) & S5 (12/12)** + `2C-20k` + `S3-10k` **`FAIL (DIRECT_LEAK_OVERFLOW)`** (tới `+46.9 MB/s`); `TPS < 10.0` ở `1D-10k`, `2C-Cluster-10k`, `S4 R=4×1k`, `S4 R=8×100/1k`; 0 crash / 0 panic. |
| **Tổng số Lỗi sau Khử trùng lặp** | Hợp nhất Vòng 1 (8 shards + `README.md`) + Vòng 2 (2 shards tái kiểm toán & mass-scale) | **102 Lỗi** | **12 P0-Critical \| 45 P1-High \| 32 P2-Medium \| 13 P3-Low** (`TR-AUD-001` .. `TR-AUD-102`). |

### 1.2 Bảng điểm 8 Trụ cột (Executive Scorecard — Thang 1–10)

| # | Trụ cột Đánh giá | Điểm (/10) | Đánh giá Ngắn gọn Kèm Bằng chứng |
| :-: | :--- | :-: | :--- |
| 1 | **Rust / FFI Safety** | **5.5 / 10** | Tường lửa panic `ffi_guard` đạt 66/66 (`panic="unwind"`), `ShardedArena` chống UAF/double-free tốt (0 crash qua 12k+ torture & toàn bộ Mass-Scale S1–S5), 0 `unsafe` trong kernels; nhưng bị kéo mạnh bởi **18/18 multi-buffer aliasing UB có hỏng dữ liệu thật** (`TR-AUD-001`), bypass `asReadOnlyBuffer()` (`TR-AUD-019`), `ABI_VERSION=1` không tăng (`TR-AUD-016`), và rò rỉ `±Inf/NaN` (kể cả tại `dt=0.05` & bypass đồi 100 block ở Probe `5.3`, `TR-AUD-024..028`). |
| 2 | **Memory / Leak Hygiene** | **4.0 / 10** | Giới hạn LRU 8 MiB của `VoxelGrid`/`FFWorldCache` hoạt động chuẩn qua 20 chu kỳ single-thread (`-1.14 MiB` WS); nhưng Vòng 2 chứng minh **100% S1 (9/9) & S5 (12/12) `FAIL (DIRECT_LEAK_OVERFLOW)`** (tới **`+46.9 MB/s`**, cạn `-XX:MaxDirectMemorySize=512m` trong ~10.9s) từ bẫy non-pow2 `12288`/`5120` (`TR-AUD-018`) cộng thêm tràn trần cap `1 MB` `pushInBuf` (`+21.4 MB/s`) & `512 KB` `DELTA_BUF` (`+768 KB/t`, `TR-AUD-101`), YACL/ConfigWatcher teardown ngoài Server thread lệch `+86.88 MiB` (`TR-AUD-002`), `DirectBufferPool` cạn 100% cap (`TR-AUD-017`), Rust TLS high-watermark (`TR-AUD-020`), và vòng giữ `WeakHashMap` (`TR-AUD-040`). |
| 3 | **Gameplay Parity** | **3.5 / 10** | Dưới Supreme Law Vòng 2, **`21 / 23` dynamic runtime parity probes FAIL** và **`1 / 1` ASM static check FAIL** (`0 / 5` kịch bản đạt): mất 100% phóng xạ HBM (`1500 -> 0`, `TR-AUD-008`), tường đất chặn phóng xạ/kính chì rò (`TR-AUD-009`), Create Chute hút ngược hỏng (`STATIC-BYTECODE-5.4`, `TR-AUD-012`), entity tàng hình `19/19` tick (`TR-AUD-004`), `doPush=(0,0)` & đúng `0.500×` lực đẩy & `159`/`130` cramming hurts sai (`TR-AUD-005`), A\* đi trên KHÔNG KHÍ phía trên mặt nước (`voxel_grid.rs:988`, `TR-AUD-100`), nổ lồng nhau mất sạch `304 -> 0` (`TR-AUD-003`), chết vì Slime Create:Fluid (`TR-AUD-050`), mất NBT HBM (`TR-AUD-042`), hỏng đồng hồ DivineRPG (`TR-AUD-052`), tắt Weather2/SimpleClouds (`TR-AUD-053`), khóa 1.0g Ad Astra (`TR-AUD-054`). |
| 4 | **Mod Compat Bytecode Health** | **8.5 / 10** | Xuất sắc về kỹ thuật tiêm Mixin: **91/91** Mixin xác minh ASM sạch 0 silent-skip trên 841 JARs (kể cả Rats 8.3.0 & 9.0.0), 100% dùng `@Inject`/`@WrapWithCondition` (0 `@Overwrite`/`@Redirect`), tránh sạch 24/24 lớp blacklist của `CreateAdvancedOptimization`. Trừ điểm do `"defaultRequire": 0` che giấu lỗi tương lai (`TR-AUD-062`), eager classload 5 lớp `.compat.*` trong `TickRust.java` (`TR-AUD-039`), và thiếu kiểm tra phương thức cho Rats (`TR-AUD-067`). |
| 5 | **Ecosystem Safety** | **6.5 / 10** | Đạt chuẩn 6/6 Jasione 1.1.0, Dedicated Server 0 lỗi, stand-down chuẩn cho `Clumps`, `FluidLogged`, `CoO`; tương thích bytecode với ForgeRust/ModernFix/Sodium/Krypton/ScalableLux. Trừ điểm do xung đột **Default-ON Lithium NeoForge `0.15.4`** gây hồi quy đo trực tiếp **`+2.532 ms` (`0.65×`)** ở `2k` Husks và **`+2.297 ms` (`0.74×`)** ở `5.7k` mixed (`TR-AUD-099`, với `mixin.ai.pathing=false` & `mixin.experimental=false` mặc định), cùng xung đột `ExplosionDdaMixin` vs Sable/Amendments/ZombieAwareness (`TR-AUD-006`), `ItemEntityMergeMixin` vs `GetItTogetherDrops` (`TR-AUD-033`), `LivingEntityLosMixin`/`SensingMixin` vs `ImprovedMobs` (`TR-AUD-032`), và `HbmRustRadiationBackend` vs `MUT` (`TR-AUD-008`). |
| 6 | **Security / Exploit Resistance** | **4.5 / 10** | Chống crash JVM tốt, nhưng tồn tại các lỗ hổng phá hoại/dupe nghiêm trọng trên server multiplayer: vượt bảo vệ land-claim ở cả Core Explosion (`shouldBlockExplode`, `TR-AUD-006`) lẫn HBM VNT/MK5 (`Protection.gate`, `TR-AUD-010`/`011`), treo watchdog server 16.97M `getBlockState` (`TR-AUD-011`), lag-weapon làm nổ lò hạt nhân & Governor bỏ qua `14,660` tick coolant pump/piston ở Tier 4 (`TR-AUD-007`), dupe 200% năng lượng (`TR-AUD-028`, `TR-AUD-043`), `±Inf/NaN` & bypass đồi 100 block ở `dt=0.05` trong PipesNPhysics (`TR-AUD-024`), miễn phí RF XNet (`TR-AUD-078`), và spam đĩa từ OP level 2 (`TR-AUD-065`). |
| 7 | **Real JNI Performance ROI** | **4.0 / 10** | Khám phá lớn nhất xuyên 2 vòng kiểm toán: `tickrust_native.dll` biên dịch chỉ ở mức SSE2 và gọi `api-ms-win-crt-math!floor`/`hypot` (`TR-AUD-013`), làm **7/9 Core JNI kernels chậm hơn Java 21 C2** (`TelemetryHdr` chậm `7.8x`, `CoreEntitySpatialEngine` tự đốt `648–736 ms` trên Spark & thua Vanilla `0.53×–0.86×` ở `2B`/`2B-World`, `LiveMixin` tracker chậm hơn Vanilla ở **9/12** cấu hình `0.20×–0.96×`, `nativeHbmRadGet` chậm `~500x` ở `TR-AUD-021`), kèm tranh chấp Rayon trên 4C/4T (`T=2` xấu **`2.63×` P99**, `T=4` chậm **`1.24×` mean**, `TR-AUD-102`) và 13 JNI exports chết (`TR-AUD-055`). Tuy nhiên, bật runtime AVX2 (`2.0x–2.66x`) và triển khai **Top 5 Core-First Proposals (`P1`–`P6`, đã được người dùng phê duyệt)** sẽ đảo chiều thành lãi lớn. |
| 8 | **Test Coverage** | **5.0 / 10** | 40/40 Rust + 41/41 JUnit xanh, và `FluidCreateSableV101ParityTest` đối chiếu tốt với Pipes/Create thật; nhưng còn nhiều "bài test xanh giả": tự đối chiếu Rust với Java fallback của chính mình (`TR-AUD-085`), `ChaosStressSandboxTest` đóng gói sai ABI `flags = 0` (`TR-AUD-084`), `InstanceBytecodeCompatTest` bỏ lọt 9 lỗ hổng lớn (`TR-AUD-083`), ~25/45 module chưa có test, 0 test đa luồng/rò rỉ/aliasing/DLL-race/mass-scale, và chưa có kiểm thử chạy game thật. |

> **Kết luận Khuyến nghị Phát hành:** **KHÔNG NÊN PHÁT HÀNH `v2.0.0` NGUYÊN TRẠNG** lên production/modpack công cộng (`0 / 5` kịch bản Mass-Scale đạt chuẩn Supreme Law; `21 / 23` dynamic parity probes FAIL; `100%` S1/S5 rò rỉ DirectByteBuffer). Bắt buộc hoàn tất **Milestone 0 (`v2.0.1` Hotfix — 56 mục)** để vá dứt điểm 12 lỗi `P0-Critical` và 37 `P1-High` an toàn/bộ nhớ/gameplay/Lithium trước khi tiến hành **Milestone 1 (`v2.1.0` — đã được người dùng PHÊ DUYỆT toàn bộ Top 5 Core-First Proposals `P1`–`P6`)**.

---

## 2. Exhaustive Coverage Matrix (204 / 204 Files — 100%)

Toàn bộ **204 tệp khả kiểm** trong `e:\[antigravity]\minecraft\rustrepo\TickRust` (loại trừ thư mục sinh tự động `build/`, `native/target/`, `.gradle/`, `.git/`, `logs/` và tệp nhị phân/boilerplate `.gitignore`, `LICENSE.md`, `gradlew*`, `settings.gradle`, `gradle/wrapper/*`, `Cargo.lock`, `icon.png`, `tickrust_native.dll`, `tickrust_native.meta` — trong đó `tickrust_native.dll` & `.meta` đã được xác minh SHA-256 ở Mục 1.1).

**Chú giải trạng thái:** `CLEAN` = không phát hiện lỗi correctness/security/hot-path; `ISSUE` = có lỗi đã xác minh (liên kết mã `TR-AUD-xxx`); `SILENT_SKIP` = Mixin bị bỏ qua âm thầm (`0` tệp); `NEEDS_IN_GAME_TEST` = logic/test cần xác minh thêm trong game chạy thật.

### 2.1 Native Rust Sources & Benchmarks (`26` tệp: `25` `native/src/**/*.rs` + `1` `native/benches/*.rs`)

| # | Đường dẫn tương đối (`TickRust/...`) | Trạng thái | Mã lỗi liên kết (`TR-AUD-xxx`) |
| :-: | :--- | :---: | :--- |
| 1 | `native/src/arena.rs` | `ISSUE` | `TR-AUD-056`, `TR-AUD-087` |
| 2 | `native/src/ffi.rs` | `ISSUE` | `TR-AUD-001`, `TR-AUD-016`, `TR-AUD-019`, `TR-AUD-059` |
| 3 | `native/src/lib.rs` | `ISSUE` | `TR-AUD-001`, `TR-AUD-016`, `TR-AUD-019`, `TR-AUD-021`, `TR-AUD-055`, `TR-AUD-057`, `TR-AUD-087` |
| 4 | `native/src/pool.rs` | `ISSUE` | `TR-AUD-056`, `TR-AUD-102` |
| 5 | `native/src/core/mod.rs` | `CLEAN` | — |
| 6 | `native/src/core/astar.rs` | `ISSUE` | `TR-AUD-055`, `TR-AUD-058` |
| 7 | `native/src/core/explosion.rs` | `ISSUE` | `TR-AUD-006`, `TR-AUD-013`, `TR-AUD-026`, `TR-AUD-091` |
| 8 | `native/src/core/governor.rs` | `ISSUE` | `TR-AUD-013`, `TR-AUD-066`, `TR-AUD-089` |
| 9 | `native/src/core/potential.rs` | `ISSUE` | `TR-AUD-013`, `TR-AUD-034` |
| 10 | `native/src/core/spatial.rs` | `ISSUE` | `TR-AUD-005`, `TR-AUD-013`, `TR-AUD-020` |
| 11 | `native/src/core/telemetry.rs` | `ISSUE` | `TR-AUD-013`, `TR-AUD-057` |
| 12 | `native/src/core/tracker.rs` | `ISSUE` | `TR-AUD-029`, `TR-AUD-055`, `TR-AUD-058` |
| 13 | `native/src/core/voxel_grid.rs` | `ISSUE` | `TR-AUD-013`, `TR-AUD-020`, `TR-AUD-022`, `TR-AUD-031`, `TR-AUD-089`, `TR-AUD-100` |
| 14 | `native/src/compat/mod.rs` | `CLEAN` | — |
| 15 | `native/src/compat/floodfill3d.rs` | `ISSUE` | `TR-AUD-026`, `TR-AUD-055`, `TR-AUD-058` |
| 16 | `native/src/compat/flowing_fluids.rs` | `ISSUE` | `TR-AUD-020`, `TR-AUD-022`, `TR-AUD-023`, `TR-AUD-058`, `TR-AUD-089` |
| 17 | `native/src/compat/hbm_net.rs` | `ISSUE` | `TR-AUD-028`, `TR-AUD-055`, `TR-AUD-058` |
| 18 | `native/src/compat/hbm_nuke.rs` | `ISSUE` | `TR-AUD-010`, `TR-AUD-011`, `TR-AUD-026`, `TR-AUD-058` |
| 19 | `native/src/compat/hbm_rad.rs` | `ISSUE` | `TR-AUD-008`, `TR-AUD-009`, `TR-AUD-020`, `TR-AUD-021`, `TR-AUD-068` |
| 20 | `native/src/compat/hbm_rbmk.rs` | `ISSUE` | `TR-AUD-055`, `TR-AUD-058`, `TR-AUD-072` |
| 21 | `native/src/compat/mek_heat.rs` | `ISSUE` | `TR-AUD-027`, `TR-AUD-055`, `TR-AUD-058` |
| 22 | `native/src/compat/nr_dda.rs` | `ISSUE` | `TR-AUD-027`, `TR-AUD-055`, `TR-AUD-058` |
| 23 | `native/src/compat/obb_voxel.rs` | `ISSUE` | `TR-AUD-027`, `TR-AUD-058`, `TR-AUD-076`, `TR-AUD-086` |
| 24 | `native/src/compat/pipes_solver.rs` | `ISSUE` | `TR-AUD-024`, `TR-AUD-025`, `TR-AUD-055`, `TR-AUD-058`, `TR-AUD-075` |
| 25 | `native/src/compat/smog_stencil.rs` | `ISSUE` | `TR-AUD-027`, `TR-AUD-055`, `TR-AUD-058`, `TR-AUD-089` |
| 26 | `native/benches/kernels_bench.rs` | `ISSUE` | `TR-AUD-097` |

### 2.2 Bootstrap, API, NativeBridge & MixinPlugin (`9` tệp Java)

| # | Đường dẫn tương đối (`src/main/java/me/thanhtnt2/tickrust/...`) | Trạng thái | Mã lỗi liên kết (`TR-AUD-xxx`) |
| :-: | :--- | :---: | :--- |
| 27 | `TickRust.java` | `ISSUE` | `TR-AUD-002`, `TR-AUD-008`, `TR-AUD-014`, `TR-AUD-017`, `TR-AUD-039`, `TR-AUD-091` |
| 28 | `api/ITickRustModule.java` | `ISSUE` | `TR-AUD-090` |
| 29 | `api/NativeStatus.java` | `CLEAN` | — |
| 30 | `api/TickRustMetricsSnapshot.java` | `CLEAN` | — |
| 31 | `nativebridge/DirectBufferPool.java` | `ISSUE` | `TR-AUD-017` |
| 32 | `nativebridge/NativeBridgeLoader.java` | `ISSUE` | `TR-AUD-014`, `TR-AUD-015`, `TR-AUD-016`, `TR-AUD-060` |
| 33 | `nativebridge/PinnedDirectBuffer.java` | `ISSUE` | `TR-AUD-002`, `TR-AUD-003`, `TR-AUD-018`, `TR-AUD-020`, `TR-AUD-088`, `TR-AUD-101` |
| 34 | `nativebridge/TickRustNative.java` | `ISSUE` | `TR-AUD-013`, `TR-AUD-016`, `TR-AUD-017`, `TR-AUD-055` |
| 35 | `mixinplugin/TickRustMixinPlugin.java` | `ISSUE` | `TR-AUD-062`, `TR-AUD-067`, `TR-AUD-096`, `TR-AUD-099` |

### 2.3 Core Engines & Core Mixins (`30` tệp Java: `13` Core + `17` Core Mixins)

| # | Đường dẫn tương đối (`src/main/java/me/thanhtnt2/tickrust/...`) | Trạng thái | Mã lỗi liên kết (`TR-AUD-xxx`) |
| :-: | :--- | :---: | :--- |
| 36 | `core/CoreAStarEngine.java` | `ISSUE` | `TR-AUD-002`, `TR-AUD-018`, `TR-AUD-031`, `TR-AUD-090`, `TR-AUD-100` |
| 37 | `core/CoreBlockEntityClusterEngine.java` | `ISSUE` | `TR-AUD-002`, `TR-AUD-013`, `TR-AUD-057`, `TR-AUD-064`, `TR-AUD-065` |
| 38 | `core/CoreEntitySpatialEngine.java` | `ISSUE` | `TR-AUD-002`, `TR-AUD-005`, `TR-AUD-013`, `TR-AUD-033`, `TR-AUD-040`, `TR-AUD-082`, `TR-AUD-090`, `TR-AUD-099`, `TR-AUD-101` |
| 39 | `core/CoreExperienceOrbAccess.java` | `CLEAN` | — |
| 40 | `core/CoreExplosionDdaEngine.java` | `ISSUE` | `TR-AUD-002`, `TR-AUD-003`, `TR-AUD-006`, `TR-AUD-013`, `TR-AUD-091` |
| 41 | `core/CoreItemEntityAccess.java` | `CLEAN` | — |
| 42 | `core/CoreMsptGovernor.java` | `ISSUE` | `TR-AUD-002`, `TR-AUD-007`, `TR-AUD-013`, `TR-AUD-035`, `TR-AUD-037`, `TR-AUD-066` |
| 43 | `core/CorePotentialEngine.java` | `ISSUE` | `TR-AUD-002`, `TR-AUD-013`, `TR-AUD-034` |
| 44 | `core/CoreSymmetricLosCache.java` | `ISSUE` | `TR-AUD-032`, `TR-AUD-082` |
| 45 | `core/CoreTrackerDiffEngine.java` | `ISSUE` | `TR-AUD-002`, `TR-AUD-004`, `TR-AUD-029`, `TR-AUD-037`, `TR-AUD-055`, `TR-AUD-082`, `TR-AUD-101` |
| 46 | `core/CoreVoxelGridBridge.java` | `ISSUE` | `TR-AUD-002`, `TR-AUD-013`, `TR-AUD-022`, `TR-AUD-030`, `TR-AUD-031`, `TR-AUD-032`, `TR-AUD-063`, `TR-AUD-082` |
| 47 | `core/GovernorSafetyAllowlist.java` | `ISSUE` | `TR-AUD-007`, `TR-AUD-066` |
| 48 | `core/TickRustDiagnostics.java` | `ISSUE` | `TR-AUD-008`, `TR-AUD-065`, `TR-AUD-067` |
| 49 | `mixin/core/ChunkMapTrackerMixin.java` | `ISSUE` | `TR-AUD-004`, `TR-AUD-099` |
| 50 | `mixin/core/CollectingNeighborUpdaterMixin.java` | `ISSUE` | `TR-AUD-036` |
| 51 | `mixin/core/CoreBlockEntityProfilerMixin.java` | `ISSUE` | `TR-AUD-064` |
| 52 | `mixin/core/CoreLevelChunkSyncMixin.java` | `ISSUE` | `TR-AUD-062`, `TR-AUD-063` |
| 53 | `mixin/core/ExperienceOrbMergeMixin.java` | `ISSUE` | `TR-AUD-033` |
| 54 | `mixin/core/ExplosionDdaMixin.java` | `ISSUE` | `TR-AUD-006`, `TR-AUD-099` |
| 55 | `mixin/core/GovernorBlockEntityMixin.java` | `ISSUE` | `TR-AUD-007` |
| 56 | `mixin/core/GovernorEntityMixin.java` | `ISSUE` | `TR-AUD-007`, `TR-AUD-035` |
| 57 | `mixin/core/ItemEntityMergeMixin.java` | `ISSUE` | `TR-AUD-033` |
| 58 | `mixin/core/LevelTickBlockEntitiesClusterMixin.java` | `ISSUE` | `TR-AUD-064`, `TR-AUD-099` |
| 59 | `mixin/core/LivingEntityLosMixin.java` | `ISSUE` | `TR-AUD-032`, `TR-AUD-099` |
| 60 | `mixin/core/LivingEntityPushMixin.java` | `ISSUE` | `TR-AUD-005`, `TR-AUD-067`, `TR-AUD-099` |
| 61 | `mixin/core/NearestLivingEntitySensorMixin.java` | `ISSUE` | `TR-AUD-090` |
| 62 | `mixin/core/PathFinderMixin.java` | `ISSUE` | `TR-AUD-031`, `TR-AUD-100` |
| 63 | `mixin/core/PotentialCalculatorMixin.java` | `ISSUE` | `TR-AUD-034` |
| 64 | `mixin/core/SensingMixin.java` | `ISSUE` | `TR-AUD-032` |
| 65 | `mixin/core/ServerEntityCoalesceMixin.java` | `ISSUE` | `TR-AUD-037` |

### 2.4 Compat Bridges / Caches & Compat Mixins (`107` tệp Java: `33` `compat/**` + `74` `mixin/compat/**`)

| # | Đường dẫn tương đối (`src/main/java/me/thanhtnt2/tickrust/...`) | Trạng thái | Mã lỗi liên kết (`TR-AUD-xxx`) |
| :-: | :--- | :---: | :--- |
| 66 | `compat/adpother/AdChimneysCache.java` | `ISSUE` | `TR-AUD-082` |
| 67 | `compat/adpother/AdPotherWorldDataAccess.java` | `CLEAN` | — |
| 68 | `compat/create/CreateObbBridge.java` | `ISSUE` | `TR-AUD-027`, `TR-AUD-076`, `TR-AUD-086` |
| 69 | `compat/create/CreateOxidizedCache.java` | `CLEAN` | — |
| 70 | `compat/flowingfluids/CreateFluidGuard.java` | `ISSUE` | `TR-AUD-050` |
| 71 | `compat/flowingfluids/FFFluidCaches.java` | `ISSUE` | `TR-AUD-023` |
| 72 | `compat/flowingfluids/FFRustWorldBridge.java` | `ISSUE` | `TR-AUD-002`, `TR-AUD-018`, `TR-AUD-022`, `TR-AUD-023`, `TR-AUD-082` |
| 73 | `compat/flowingfluids/FFTickFastPath.java` | `ISSUE` | `TR-AUD-074` |
| 74 | `compat/hbm/HbmCompatBootstrap.java` | `ISSUE` | `TR-AUD-008`, `TR-AUD-039` |
| 75 | `compat/hbm/HbmFastCaches.java` | `ISSUE` | `TR-AUD-043`, `TR-AUD-069`, `TR-AUD-070`, `TR-AUD-082` |
| 76 | `compat/hbm/HbmMixinCaches.java` | `ISSUE` | `TR-AUD-071`, `TR-AUD-082` |
| 77 | `compat/hbm/HbmRustExplosionVntHook.java` | `ISSUE` | `TR-AUD-010` |
| 78 | `compat/hbm/HbmRustNukeRayHook.java` | `ISSUE` | `TR-AUD-011` |
| 79 | `compat/hbm/HbmRustRadiationBackend.java` | `ISSUE` | `TR-AUD-002`, `TR-AUD-008`, `TR-AUD-009`, `TR-AUD-021`, `TR-AUD-041` |
| 80 | `compat/industrial/AdAstraGravityCache.java` | `ISSUE` | `TR-AUD-054` |
| 81 | `compat/industrial/MekHeatSolverBridge.java` | `ISSUE` | `TR-AUD-055` |
| 82 | `compat/mobs/DivineRpgCache.java` | `ISSUE` | `TR-AUD-052`, `TR-AUD-077`, `TR-AUD-082` |
| 83 | `compat/mobs/MobCompatCaches.java` | `ISSUE` | `TR-AUD-053`, `TR-AUD-080`, `TR-AUD-082`, `TR-AUD-095` |
| 84 | `compat/nr/NrDdaBridge.java` | `ISSUE` | `TR-AUD-055` |
| 85 | `compat/nr/NrRadiationCaches.java` | `ISSUE` | `TR-AUD-082` |
| 86 | `compat/nr/NrRaycastCache.java` | `ISSUE` | `TR-AUD-081`, `TR-AUD-082` |
| 87 | `compat/ntmspace/FloodFill3DEngine.java` | `ISSUE` | `TR-AUD-055` |
| 88 | `compat/ntmspace/NtmSpaceCaches.java` | `ISSUE` | `TR-AUD-047`, `TR-AUD-048`, `TR-AUD-049`, `TR-AUD-073`, `TR-AUD-082` |
| 89 | `compat/pipes/PipesSolverBridge.java` | `ISSUE` | `TR-AUD-024`, `TR-AUD-055` |
| 90 | `compat/sable/ObbVoxelBridge.java` | `ISSUE` | `TR-AUD-027`, `TR-AUD-055` |
| 91 | `compat/sable/SableCompatSupport.java` | `ISSUE` | `TR-AUD-092` |
| 92 | `compat/sable/SableIdleCaches.java` | `CLEAN` | — |
| 93 | `compat/smog/SmogAbsorptionCache.java` | `ISSUE` | `TR-AUD-082`, `TR-AUD-095` |
| 94 | `compat/smog/SmogStencilBridge.java` | `ISSUE` | `TR-AUD-055` |
| 95 | `compat/world/CableFacadesCache.java` | `ISSUE` | `TR-AUD-040`, `TR-AUD-082` |
| 96 | `compat/world/HydraKernelCache.java` | `ISSUE` | `TR-AUD-082`, `TR-AUD-095` |
| 97 | `compat/world/LeafEventsCache.java` | `ISSUE` | `TR-AUD-082` |
| 98 | `compat/world/SarosSlopesCache.java` | `ISSUE` | `TR-AUD-082` |
| 99 | `mixin/compat/adpother/AdChimneysEventsMixin.java` | `CLEAN` | — |
| 100 | `mixin/compat/adpother/AdPotherChunkEventsMixin.java` | `CLEAN` | — |
| 101 | `mixin/compat/adpother/AdPotherWorldDataMixin.java` | `CLEAN` | — |
| 102 | `mixin/compat/adpother/AdPotherWorldEventsMixin.java` | `CLEAN` | — |
| 103 | `mixin/compat/create/AirCurrentMixin.java` | `ISSUE` | `TR-AUD-076` |
| 104 | `mixin/compat/create/ChuteBlockEntityMixin.java` | `ISSUE` | `TR-AUD-012` |
| 105 | `mixin/compat/create/ContinuousObbColliderMixin.java` | `ISSUE` | `TR-AUD-076`, `TR-AUD-086` |
| 106 | `mixin/compat/create/OxidationPropertiesMixin.java` | `CLEAN` | — |
| 107 | `mixin/compat/flowingfluids/CreateFluidContactMixin.java` | `ISSUE` | `TR-AUD-050` |
| 108 | `mixin/compat/flowingfluids/FFConfigMixin.java` | `CLEAN` | — |
| 109 | `mixin/compat/flowingfluids/FFFluidUtilsMixin.java` | `CLEAN` | — |
| 110 | `mixin/compat/flowingfluids/FFWaterloggingMixin.java` | `CLEAN` | — |
| 111 | `mixin/compat/flowingfluids/FlowingFluidTickFastPathMixin.java` | `CLEAN` | — |
| 112 | `mixin/compat/flowingfluids/WaterFluidBeforeDestroyMixin.java` | `ISSUE` | `TR-AUD-092` |
| 113 | `mixin/compat/hbm/BlockEntityRBMKBaseMixin.java` | `ISSUE` | `TR-AUD-045` |
| 114 | `mixin/compat/hbm/DistributionMixin.java` | `ISSUE` | `TR-AUD-043`, `TR-AUD-055` |
| 115 | `mixin/compat/hbm/EntityEffectHandlerMixin.java` | `ISSUE` | `TR-AUD-071` |
| 116 | `mixin/compat/hbm/GolemAttributesMixin.java` | `CLEAN` | — |
| 117 | `mixin/compat/hbm/GolemSavedDataCacheMixin.java` | `ISSUE` | `TR-AUD-070` |
| 118 | `mixin/compat/hbm/HazardSystemMixin.java` | `ISSUE` | `TR-AUD-071` |
| 119 | `mixin/compat/hbm/HbmAbmRadarSyncMixin.java` | `CLEAN` | — |
| 120 | `mixin/compat/hbm/HbmRadarIdleMixin.java` | `ISSUE` | `TR-AUD-069` |
| 121 | `mixin/compat/hbm/HbmSatelliteRadarSyncMixin.java` | `CLEAN` | — |
| 122 | `mixin/compat/hbm/PollutionHandlerMixin.java` | `ISSUE` | `TR-AUD-044` |
| 123 | `mixin/compat/hbm/TileEntityHeatBoilerMixin.java` | `CLEAN` | — |
| 124 | `mixin/compat/hbm/TileEntityLoadedBaseMixin.java` | `ISSUE` | `TR-AUD-042` |
| 125 | `mixin/compat/hbm/TileEntityReactorZirnoxMixin.java` | `ISSUE` | `TR-AUD-046` |
| 126 | `mixin/compat/industrial/AdAstraFloodFillMixin.java` | `ISSUE` | `TR-AUD-055`, `TR-AUD-094` |
| 127 | `mixin/compat/industrial/AdAstraGravityApiMixin.java` | `ISSUE` | `TR-AUD-054` |
| 128 | `mixin/compat/industrial/MekanismHeatNetworkMixin.java` | `ISSUE` | `TR-AUD-095` |
| 129 | `mixin/compat/industrial/MiItemNetworkMixin.java` | `ISSUE` | `TR-AUD-094` |
| 130 | `mixin/compat/industrial/NuclearCraftHxMixin.java` | `CLEAN` | — |
| 131 | `mixin/compat/industrial/XNetEnergyChannelMixin.java` | `ISSUE` | `TR-AUD-078` |
| 132 | `mixin/compat/mobs/BioForgeNaturalRuleMixin.java` | `ISSUE` | `TR-AUD-093` |
| 133 | `mixin/compat/mobs/BornInChaosAnimationMixin.java` | `ISSUE` | `TR-AUD-080` |
| 134 | `mixin/compat/mobs/BurntRainCacheMixin.java` | `ISSUE` | `TR-AUD-053` |
| 135 | `mixin/compat/mobs/DivineRpgTickerMixin.java` | `ISSUE` | `TR-AUD-052` |
| 136 | `mixin/compat/mobs/MowziesServerEventMixin.java` | `ISSUE` | `TR-AUD-093` |
| 137 | `mixin/compat/mobs/RagdollImpactMixin.java` | `CLEAN` | — |
| 138 | `mixin/compat/mobs/RatsForgeEventsMixin.java` | `CLEAN` | — |
| 139 | `mixin/compat/mobs/RatsRebornHarvestMixin.java` | `ISSUE` | `TR-AUD-055`, `TR-AUD-093` |
| 140 | `mixin/compat/mobs/RegrowthActionCoordinatorMixin.java` | `ISSUE` | `TR-AUD-079` |
| 141 | `mixin/compat/mobs/SereneSeasonsMeltMixin.java` | `CLEAN` | — |
| 142 | `mixin/compat/mobs/SporeLivingTickMixin.java` | `CLEAN` | — |
| 143 | `mixin/compat/mobs/VillagerGuardDutyMixin.java` | `ISSUE` | `TR-AUD-055`, `TR-AUD-093` |
| 144 | `mixin/compat/mobs/ZombieAwarenessScentMixin.java` | `CLEAN` | — |
| 145 | `mixin/compat/nr/NrBlockSourceMixin.java` | `CLEAN` | — |
| 146 | `mixin/compat/nr/NrEntityDoseMixin.java` | `CLEAN` | — |
| 147 | `mixin/compat/nr/ShieldingRaycastMixin.java` | `ISSUE` | `TR-AUD-081` |
| 148 | `mixin/compat/ntmspace/AtmosphereHandlerMixin.java` | `ISSUE` | `TR-AUD-047` |
| 149 | `mixin/compat/ntmspace/BreathingMixin.java` | `CLEAN` | — |
| 150 | `mixin/compat/ntmspace/NeutronActivationMixin.java` | `ISSUE` | `TR-AUD-048` |
| 151 | `mixin/compat/ntmspace/OrbitalStationMixin.java` | `ISSUE` | `TR-AUD-073` |
| 152 | `mixin/compat/ntmspace/SatelliteSkyMixin.java` | `ISSUE` | `TR-AUD-049` |
| 153 | `mixin/compat/ntmspace/TileEntityDysonReceiverMixin.java` | `ISSUE` | `TR-AUD-073` |
| 154 | `mixin/compat/pipes/NetworkSolverMixin.java` | `ISSUE` | `TR-AUD-024`, `TR-AUD-055` |
| 155 | `mixin/compat/sable/ActiveSableCompanionMixin.java` | `CLEAN` | — |
| 156 | `mixin/compat/sable/MobRagdollSourceRecoveryMixin.java` | `CLEAN` | — |
| 157 | `mixin/compat/sable/RapierBoxHandleMixin.java` | `CLEAN` | — |
| 158 | `mixin/compat/sable/RapierPhysicsPipelineMixin.java` | `ISSUE` | `TR-AUD-092` |
| 159 | `mixin/compat/sable/RapierRopeHandleMixin.java` | `CLEAN` | — |
| 160 | `mixin/compat/sable/SubLevelEntityCollisionMixin.java` | `ISSUE` | `TR-AUD-051` |
| 161 | `mixin/compat/sable/SubLevelInclusiveLevelEntityGetterMixin.java` | `CLEAN` | — |
| 162 | `mixin/compat/sable/SubLevelPhysicsSystemMixin.java` | `CLEAN` | — |
| 163 | `mixin/compat/smog/SmogSimulationMixin.java` | `ISSUE` | `TR-AUD-093`, `TR-AUD-095` |
| 164 | `mixin/compat/world/CableFacadeSavedDataMixin.java` | `ISSUE` | `TR-AUD-040` |
| 165 | `mixin/compat/world/CableFacadeUtilsMixin.java` | `CLEAN` | — |
| 166 | `mixin/compat/world/FastLeafDecayMixin.java` | `CLEAN` | — |
| 167 | `mixin/compat/world/HydraChunkNodeAttachmentMixin.java` | `CLEAN` | — |
| 168 | `mixin/compat/world/HydraCreateFluidCompatMixin.java` | `ISSUE` | `TR-AUD-095` |
| 169 | `mixin/compat/world/HydraDirtyGraphTrackerMixin.java` | `CLEAN` | — |
| 170 | `mixin/compat/world/HydraV1CapabilityOverlayMixin.java` | `CLEAN` | — |
| 171 | `mixin/compat/world/SarosSlopesFluidMixin.java` | `CLEAN` | — |
| 172 | `mixin/compat/world/TreeHarvesterMixin.java` | `CLEAN` | — |

### 2.5 Config, Client UI & Commands (`10` tệp Java)

| # | Đường dẫn tương đối (`src/main/java/me/thanhtnt2/tickrust/...`) | Trạng thái | Mã lỗi liên kết (`TR-AUD-xxx`) |
| :-: | :--- | :---: | :--- |
| 173 | `config/GovernorProfile.java` | `CLEAN` | — |
| 174 | `config/RuntimeFlags.java` | `ISSUE` | `TR-AUD-002`, `TR-AUD-014`, `TR-AUD-038`, `TR-AUD-096` |
| 175 | `config/TickRustCommonConfig.java` | `ISSUE` | `TR-AUD-002`, `TR-AUD-061`, `TR-AUD-066`, `TR-AUD-096`, `TR-AUD-102` |
| 176 | `config/TickRustLogLevel.java` | `CLEAN` | — |
| 177 | `config/TickRustModuleId.java` | `ISSUE` | `TR-AUD-055` |
| 178 | `config/TickRustStartupConfig.java` | `ISSUE` | `TR-AUD-061` |
| 179 | `client/TickRustClient.java` | `CLEAN` | — |
| 180 | `client/TickRustConfigScreenRouter.java` | `CLEAN` | `TR-AUD-096` *(ghi chú client-only)* |
| 181 | `client/TickRustYaclScreenFactory.java` | `ISSUE` | `TR-AUD-002`, `TR-AUD-062`, `TR-AUD-067`, `TR-AUD-096` |
| 182 | `command/TickRustCommand.java` | `ISSUE` | `TR-AUD-062`, `TR-AUD-065`, `TR-AUD-091` |

### 2.6 Build, Config, Docs & Resources (`12` tệp)

| # | Đường dẫn tương đối (`TickRust/...`) | Trạng thái | Mã lỗi liên kết (`TR-AUD-xxx`) |
| :-: | :--- | :---: | :--- |
| 183 | `AGENTS.md` | `CLEAN` | — |
| 184 | `ARCHITECTURE.md` | `ISSUE` | `TR-AUD-098` |
| 185 | `build.gradle` | `ISSUE` | `TR-AUD-060` |
| 186 | `CHANGELOG.md` | `CLEAN` | — |
| 187 | `config/tickrust-startup.toml` | `CLEAN` | — |
| 188 | `gradle.properties` | `CLEAN` | — |
| 189 | `native/Cargo.toml` | `ISSUE` | `TR-AUD-013` |
| 190 | `README.md` | `ISSUE` | `TR-AUD-098`, `TR-AUD-102` |
| 191 | `RULES.md` | `ISSUE` | `TR-AUD-098` |
| 192 | `src/main/resources/assets/tickrust/lang/en_us.json` | `ISSUE` | `TR-AUD-008`, `TR-AUD-098` |
| 193 | `src/main/resources/tickrust.mixins.json` | `ISSUE` | `TR-AUD-062` |
| 194 | `src/main/templates/META-INF/neoforge.mods.toml` | `CLEAN` | — |

### 2.7 JUnit Test Suites (`10` tệp Java)

| # | Đường dẫn tương đối (`src/test/java/me/thanhtnt2/tickrust/sandbox/...`) | Trạng thái | Mã lỗi liên kết (`TR-AUD-xxx`) |
| :-: | :--- | :---: | :--- |
| 195 | `ChaosStressSandboxTest.java` | `ISSUE` | `TR-AUD-084`, `TR-AUD-085`, `TR-AUD-097` |
| 196 | `CoreKernelsParityTest.java` | `ISSUE` | `TR-AUD-085` |
| 197 | `CoreV2EngineParityTest.java` | `ISSUE` | `TR-AUD-085` |
| 198 | `FluidCreateSableV101ParityTest.java` | `NEEDS_IN_GAME_TEST` | `TR-AUD-085` *(Pipes/Create parity mạnh; thiếu `FFTickFastPath`)* |
| 199 | `HbmCompatParityTest.java` | `ISSUE` | `TR-AUD-085` |
| 200 | `InstanceBytecodeCompatTest.java` | `ISSUE` | `TR-AUD-083` |
| 201 | `NativeFoundationTest.java` | `ISSUE` | `TR-AUD-085` |
| 202 | `NtmSpaceCompatParityTest.java` | `ISSUE` | `TR-AUD-085` |
| 203 | `Tier1CompatParityTest.java` | `ISSUE` | `TR-AUD-085` |
| 204 | `Tier23CompatParityTest.java` | `ISSUE` | `TR-AUD-085` |

---

## 3. Danh sách toàn bộ Lỗi & Lỗ hổng (P0 -> P1 -> P2 -> P3)

### 3.1 Bảng tổng hợp theo Mức độ & Phân hệ (Sau khử trùng lặp Vòng 1 + Vòng 2 — 102 Lỗi)

| Phân hệ (Subsystem) | P0-Critical | P1-High | P2-Medium | P3-Low | Tổng |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **Rust Native / FFI / JNI / Loader / Off-Heap** | 3 | 18 | 7 | 3 | **31** |
| **Core Vanilla 1.21.1 (`C1–C8`) & Governor** | 4 | 10 | 4 | 2 | **20** |
| **Config / Lifecycle / Client UI / Ecosystem / MixinPlugin** | 0 | 3 | 3 | 1 | **7** |
| **Heavy Compat (`HBM`, `NTM:Space`, `FlowingFluids`, `Pipes`, `Create`, `Sable`)** | 5 | 11 | 9 | 2 | **27** |
| **Remaining Compat (`NR`, `AdPother`, `Smog`, `Industrial`, `World`, `Mobs`)** | 0 | 3 | 6 | 3 | **12** |
| **Test Suite, Benchmarks & Documentation** | 0 | 0 | 3 | 2 | **5** |
| **TỔNG CỘNG (Deduplicated `TR-AUD-001` .. `TR-AUD-102`)** | **12** | **45** | **32** | **13** | **102** |

---

### 3.2 Nhóm P0 — Critical (`TR-AUD-001` .. `TR-AUD-012`)

---

#### `TR-AUD-001` | `P0-Critical` | `Rust / FFI`
- **File:Line & Symbol:**
  - `native/src/ffi.rs:80-126` (`direct_buffer_read<'a>`, `direct_buffer_write<'a>`)
  - `native/src/lib.rs:146-153, 180-187, 222-239, 261-268, 629-636, 657-664, 706-713, 741-748, 769-776, 804-815, 836-843, 864-871, 892-899, 924-935, 956-963, 1181-1188, 1209-1216, 1473-1480` (toàn bộ **18** multi-buffer JNI exports)
- **Evidence / Corroboration:** Xác nhận kép từ phân tích tĩnh (`audit_p1_p2_rust [P0-01]`) và tái hiện trực tiếp trên `tickrust_native.dll` thật (`audit_sandbox_chaos [CHAOS-P0-01]`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. `direct_buffer_read<'a>` và `direct_buffer_write<'a>` trả về `&'a [u8]` và `&'a mut [u8]` với **lifetime `'a` không ràng buộc** vào `&JNIEnv` hay `&JByteBuffer` (cho phép mở rộng vô tình lên `'static`).
  2. Không có bất kỳ hàm nào trong 18 multi-buffer JNI export kiểm tra xem địa chỉ ảo `(in_ptr, in_len)` và `(out_ptr, out_len)` — hoặc hai buffer ghi `(bit_ptr, bit_len)` và `(out_ptr, out_len)` của `nativeCoreTrackerDiff` — có chồng lấn nhau không trước khi gọi `std::slice::from_raw_parts` / `from_raw_parts_mut`.
  3. **Bằng chứng hỏng dữ liệu trực tiếp trong Chaos Scenario 1:** Truyền cùng `DirectByteBuffer` hoặc `.slice()` chồng lấn:
     - **18/18** hàm đều chấp nhận mà không báo lỗi -> vi phạm ngay quy tắc aliasing của Rust (`&[u8]` + `&mut [u8]` hoặc hai `&mut [u8]` cùng tồn tại -> Undefined Behavior dưới LLVM `noalias`).
     - `nativeCoreTrackerDiff(e==out)` làm rơi số delta từ **`32 -> 17`**; `nativeCoreTrackerDiff(bitset==out)` tạo 2 `&mut [u8]` trùng địa chỉ và làm hỏng `entityId` của delta 0 từ **`0` thành `-2`** (`[254, 255, 255, 255]`).
     - `nativeCompatNrBatchDda` với offset `+112` khiến lệnh ghi của Ray 0 đè lên tọa độ Ray 1 trước khi đọc, làm sai lệch suy hao phóng xạ **`3.4x`** (`(0.018316, 0.367879)` -> `(0.062881, 0.500759)`).
- **Ảnh hưởng:** Undefined Behavior thực sự trong Rust (có thể bị LLVM tối ưu sai hoặc crash ngầm) và hỏng dữ liệu tức thời khi caller dùng chung hoặc cắt `.slice()` từ một buffer lớn.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  1. Ràng buộc lifetime trả về của `direct_buffer_read`/`write` vào borrow của buffer (`buf: &'a JByteBuffer<'_>`).
  2. Thêm hàm `ffi::check_no_overlap(ranges: &[(*const u8, usize, bool)]) -> Result<(), i32>` kiểm tra `a_start < b_end && b_start < a_end` (dùng `usize::checked_add`) cho mọi cặp có ít nhất 1 buffer ghi (`bool == true`) trước khi gọi `from_raw_parts(_mut)`, trả về `ERR_NULL_OR_INVALID_BUFFER` (hoặc `ERR_ALIASING_OVERLAP = -7`) nếu chồng lấn.

---

#### `TR-AUD-002` | `P0-Critical` | `Core / NativeBridge Concurrency`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/TickRust.java:183-187` (`onConfigReloading`)
  - `src/main/java/me/thanhtnt2/tickrust/config/TickRustCommonConfig.java:93-136` (`bakeToRuntimeFlags`)
  - `src/main/java/me/thanhtnt2/tickrust/client/TickRustYaclScreenFactory.java:86-87, 254, 449, 833`
  - `src/main/java/me/thanhtnt2/tickrust/nativebridge/PinnedDirectBuffer.java:9, 25-49` (`TOTAL_PINNED_BYTES`, `ensureCapacity`, `release`)
  - `src/main/java/me/thanhtnt2/tickrust/core/{CoreVoxelGridBridge:73-82,324-344,573-589, CoreEntitySpatialEngine:56-92,415-438, CoreBlockEntityClusterEngine:63-77,395-408, CoreAStarEngine:29-42, CoreExplosionDdaEngine:25-41, CorePotentialEngine:15-28, CoreTrackerDiffEngine:37-59}`
  - `src/main/java/me/thanhtnt2/tickrust/compat/flowingfluids/FFRustWorldBridge.java:59-60, 501-518`
  - `src/main/java/me/thanhtnt2/tickrust/compat/hbm/HbmRustRadiationBackend.java:55-110`
- **Evidence / Corroboration:** Xác nhận 4 chiều từ `audit_p1_p2_rust [P0-02]`, `audit_p3_core [P0-04]`, `audit_p5_p7_eco_tests [P1-02]`, và tái hiện đa luồng trực tiếp ở `audit_sandbox_chaos [CHAOS-P1-01]`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. Trong NeoForge 1.21.1, `ModConfigEvent.Reloading` chạy trên luồng nền `ConfigWatcher` của NightConfig; trên Singleplayer, nút Save/Apply của YACL chạy trên **`Render thread`** của Client. Cả hai gọi `TickRustCommonConfig.bakeToRuntimeFlags()` / `RuntimeFlags.setModuleEnabled(...)` kích hoạt trực tiếp các disable callback **ngoài `"Server thread"`** trong lúc Server đang chạy tick!
  2. **Race 1 — Phá hỏng FastUtil & `PinnedDirectBuffer`:** `CoreVoxelGridBridge.freeNativeOnly(slot)` (`L573-589`), `FFRustWorldBridge.freeSlot(slot)` (`L505-517`), `CoreEntitySpatialEngine.LevelSpatialSnapshot.releaseBuffers()` (`L425-438`), và `CoreBlockEntityClusterEngine.shutdownTelemetry()` (`L395-408`) xóa `residentSections` (FastUtil không an toàn đa luồng), đặt `slot.handle = 0L`, giải phóng `nativeArenaFree(h)`, và gọi `PinnedDirectBuffer.release()` không khóa đồng bộ -> gây `NPE` / `AIOOBE` / vòng lặp vô tận trong bảng băm FastUtil và `ERR_INVALID_HANDLE`. Trong Chaos S2A (8 luồng), `PinnedDirectBuffer` bị **lệch kế toán `TOTAL_PINNED_BYTES` vĩnh viễn `+91,095,040 bytes (+86.88 MiB)`** sau khi đã `release()` toàn bộ và ghi đè chéo **632 lần**.
  3. **Race 2 — Đột biến `ServerLevel` ngoài Server thread:** `HbmRustRadiationBackend.uninstallAndFlush()` (`L66-109`) gọi thẳng `RadiationSystemNT.setRadForCoord(level, ...)` từ luồng Render/ConfigWatcher, vi phạm quy luật thread-safety của Minecraft (`RULES.md` §1).
  4. **Race 3 — Rò rỉ `~2.6 MiB` `ThreadLocal<PinnedDirectBuffer>`:** Các hàm `releaseBuffers()` ở `CoreAStarEngine`, `CoreExplosionDdaEngine`, `CorePotentialEngine`, `CoreTrackerDiffEngine`, `CoreBlockEntityClusterEngine` gọi `THREAD_LOCAL.get().release()` trên `Render thread` / `ConfigWatcher` -> tạo mới một `PinnedDirectBuffer` rỗng trên luồng đó để giải phóng (`0 bytes`), trong khi toàn bộ ~2.6 MiB buffer off-heap trên **`"Server thread"` không bao giờ được giải phóng**!
- **Ảnh hưởng:** Crash server ngẫu nhiên (`NPE`/`AIOOBE`/treo bảng FastUtil), hỏng thế giới HBM, và rò rỉ bộ nhớ off-heap + sai lệch số liệu chẩn đoán mỗi lần người chơi bấm Save trong YACL hoặc sửa `tickrust-common.toml`.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  1. Tuyệt đối không giải phóng slot/arena hay gọi `flushToVanilla` trực tiếp trong `RuntimeFlags` disable callback; thay vào đó đẩy tác vụ dọn dẹp vào `ConcurrentLinkedQueue<Runnable> SERVER_CLEANUP_QUEUE` (hoặc tăng `AtomicInteger cleanupEpoch`) để **xả duy nhất trên `"Server thread"`** ở đầu `ServerTickEvent.Pre` (`TickRust.onServerTickPre`) và trong `ServerStoppingEvent`.
  2. Gắn `Thread ownerThread` + `java.lang.ref.Cleaner` (để trừ đúng `TOTAL_PINNED_BYTES` khi luồng phụ thoát) cho `PinnedDirectBuffer`, và gọi `THREAD_LOCAL.remove()` khi dừng server.

---

#### `TR-AUD-003` | `P0-Critical` | `Core / NativeBridge Re-Entrancy`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreExplosionDdaEngine.java:25-28, 92-154` (`IN_BUF`, `OUT_BUF`, `tryCollectDestroyedBlocks`)
  - `src/main/java/me/thanhtnt2/tickrust/nativebridge/PinnedDirectBuffer.java:25-49` (`ensureCapacity`)
- **Evidence / Corroboration:** Tái hiện trực tiếp trên `tickrust-2.0.0.jar` + `tickrust_native.dll` trong `audit_sandbox_chaos [CHAOS-P0-02]` (Scenario 2F).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. `CoreExplosionDdaEngine` dùng một cặp `ThreadLocal<PinnedDirectBuffer>` tĩnh (`IN_BUF`, `OUT_BUF`) không có cơ chế khóa tái nhập (`inUse`).
  2. Trong Minecraft, một vụ nổ (hoặc event `ExplosionEvent` / block mod kích hoạt khi kiểm tra kháng nổ / vụ nổ lồng nhau trên cùng `"Server thread"`) có thể gọi đệ quy `CoreExplosionDdaEngine.tryCollectDestroyedBlocks` khi vòng ngoài đang nạp `IN_BUF` hoặc đang đọc kết quả từ `OUT_BUF`.
  3. **Bằng chứng thực nghiệm (Chaos Scenario 2F):** Khi vụ nổ bên trong chạy đệ quy trên cùng luồng, `PinnedDirectBuffer.ensureCapacity` trả về **đúng cùng một đối tượng `ByteBuffer`**:
     - Ghi đè `IN_BUF` giữa chừng làm số block bị phá của vụ nổ ngoài **rơi âm thầm từ `117 -> 0`**.
     - Ghi đè `OUT_BUF` lúc đang đọc khiến tọa độ đóng gói `entry[10]` bị biến dạng từ **`0x040204 -> 0x060707`** (phá sai vị trí block!).
     - **Xác nhận Vòng 2 (`audit_mass_scale_sim` Probe `4.2`):** Nổ lồng nhau trên cùng luồng (`R=8` ngoài + `R=4` trong) làm số khối phá của vụ nổ ngoài sụp từ **`expectedOuter = 304 -> reentrantOuter = 0`** (`corruptedDiff = 304`, mất sạch 100%).
- **Ảnh hưởng:** Mất hoàn toàn sát thương nổ hoặc phá nhầm tọa độ block không liên quan khi có vụ nổ lồng nhau (dây chuyền TNT/modded bomb/Sable/HBM trigger).
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Chuyển `PinnedDirectBuffer` sang mô hình mượn có kiểm soát `try (PinnedLease lease = pinned.acquire(bytes))` với cờ `boolean inUse`: nếu đã có người giữ trên cùng luồng (`inUse == true`), tự động cấp phát tạm từ `DirectBufferPool.acquire(bytes)` thay vì trả trùng `ByteBuffer`.

---

#### `TR-AUD-004` | `P0-Critical` | `Core C4 Tracker`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/mixin/core/ChunkMapTrackerMixin.java:41-91` (`tickrust$skipUnchangedVisibility`)
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreTrackerDiffEngine.java:80-97, 270-288` (`onLevelPreTick`, `getPrecomputedPlayerHash`, `LevelPlayerHash.update`)
- **Evidence / Corroboration:** Xác minh trực tiếp với mã nguồn `neoforge-21.1.268-sources.jar` (`ChunkMap.java:1024-1031, 1121, 1159-1183, 1327-1368`) trong `audit_p3_core [P0-01]`. **BẬT MẶC ĐỊNH (`CORE_TRACKER_DIFF = true`)**.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Stale Pre-Tick `posHash`:** `CoreTrackerDiffEngine.onLevelPreTick` băm vị trí người chơi **TRƯỚC KHI** người chơi di chuyển/dịch chuyển trong tick. Cuối tick, khi `ChunkMap.tick()` gọi `TrackedEntity.updatePlayers(list)`, `getPrecomputedPlayerHash` thấy `pCount == state.playerCount` (100% trường hợp Singleplayer và mọi lời gọi `list1` trên SMP!) nên trả về **mã băm cũ trước khi di chuyển**!
  2. **Sai bán kính hiển thị & thiếu 4 điều kiện Vanilla:** Vanilla `ChunkMap$TrackedEntity.updatePlayer` tính `Math.min(this.getEffectiveRange(), getPlayerViewDistance(player) * 16)` và kiểm tra `broadcastToPlayer(player)` (Spectator) + `isChunkTracked(player, cx, cz)`. `ChunkMapTrackerMixin:71-73` chỉ dùng `this.range ± 10` thô, bỏ qua cả 4 điều kiện trên!
  3. **Repro 100% Vanilla:** Singleplayer đặt Render Distance = 4 chunk (64 block), Zombie E (`range = 128`) đứng cách 65 block. Khi người chơi bước 0.2 block qua biên chunk để vào tầm 63 block, `ChunkMap.tick()` gọi `E.updatePlayers([P])` đúng 1 lần duy nhất lúc qua biên section -> `ChunkMapTrackerMixin` lấy `pHash` cũ (khớp `lastPlayerPosHash`) và thấy `63^2 < (128-10)^2` -> **`ci.cancel()`!** Vì Vanilla chỉ gọi `updatePlayers` khi qua ranh giới section, **Zombie E tàng hình vĩnh viễn trên client** (hoặc thành ghost không despawn khi đi ra xa) cho đến khi có ai vượt biên 16-block mới!
  4. **Xác nhận Thực nghiệm Vòng 2 (`audit_mass_scale_sim` Scenario 3 & Probes `3.1`–`3.4`, reflection-free):** `ChunkMapTrackerMixin` gây **`ghostTicks = 19/19`** khi nạp chunk (`3.1`), **`desyncTicks = 19/19`** khi đổi view-distance (`3.2`) hoặc Spectator (`3.3`), và giữ **`preHash == postHash = true` -> `MixinSeen = true`** (vs `VanillaSeen = false`) khi người chơi teleport giữa tick (`3.4`). Nghiêm trọng hơn, **`LiveMixin` chậm hơn Vanilla ở 9 / 12 cấu hình `(E × P)`** (`0.20×–0.96×`; ví dụ `E=10,000 × P=20`: `2.051 ms` vs `1.969 ms` = `0.96×`) trong khi **không bao giờ gọi Rust `nativeCoreTrackerDiff`** (`audit_core_user_feedback` §3).
- **Ảnh hưởng:** Mob, người chơi, đạn, xe cộ biến thành thực thể tàng hình hoặc bóng ma vĩnh viễn trên Singleplayer và Multiplayer tầm nhìn thấp (<8 chunk), khi cưỡi thú (passenger range), hoặc bật Spectator.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Gỡ bỏ hoàn toàn nhánh `ci.cancel()` trong `ChunkMapTrackerMixin` (vốn Vanilla `ChunkMap.tick()` đã tự lọc theo sự kiện qua biên section rồi!), hoặc bắt buộc tính `effectiveRange = Math.min(this.getEffectiveRange(), chunkMap.getPlayerViewDistance(sp) * 16)`, chỉ băm vị trí trực tiếp trong `ChunkMap.tick()` (không dùng pre-tick hash), và không bao giờ bỏ qua khi `players != serverLevel.players()`, có đổi Spectator, hay thay đổi `isChunkTracked`.

---

#### `TR-AUD-005` | `P0-Critical` | `Core C2 Entity Push`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/mixin/core/LivingEntityPushMixin.java:14-22` (`tickrust$applyPrecomputedPush`)
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreEntitySpatialEngine.java:122-153, 454-478, 501-553` (`tryApplyPrecomputedPush`, `rebuild`, `runSpatialPush`)
  - `native/src/core/spatial.rs:14, 398-400, 453-455, 480-501` (`solve_entity_push_batch`)
- **Evidence / Corroboration:** Xác nhận kép từ `audit_p3_core [P0-02]` (đối chiếu `LivingEntity.java`, `Entity.java`, `EntitySelector.java`, `Warden.java:560-568`, `IronGolem.java:107-113`) và `audit_p1_p2_rust [P1-12]`. **BẬT MẶC ĐỊNH** (kích hoạt khi có `>= 64` pushable entities).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Vô hiệu hóa hoàn toàn `doPush(Entity)` của Vanilla & Mod:** `LivingEntityPushMixin` hủy `LivingEntity.pushEntities()` tại `HEAD`, bỏ qua lời gọi `this.doPush(entity1)`:
     - **`Warden.doPush`** không chạy -> **đi chạm trực tiếp vào Warden không còn làm Warden nổi giận!**
     - **`IronGolem.doPush`** không chạy -> Iron Golem không aggro quái khi va chạm!
     - Mọi override `doPush`/`Entity.push` của mod (thuyền, minecart, boss tiếp xúc, ArmorStand) bị bỏ qua.
  2. **Lực đẩy chỉ còn 50% Vanilla & mất đối xứng với Player:** Trong Vanilla, A đẩy B áp xung lực lên CẢ A lẫn B, sau đó B đẩy A áp thêm một lượt nữa (= `2 * 0.05 = 0.10`/cặp/tick). `spatial.rs:496-499` chỉ cộng `0.05` một lần và Java gọi `entity.push(dx, 0, dz)` lên bản thân -> **yếu đi 50%**. Đồng thời Player có trong `scratchEntities` nhưng bị bỏ qua ở `L129` -> mob không bao giờ đẩy được Player, trong khi Player đẩy mob `1.5x`!
  3. **Bỏ qua `Team.CollisionRule` (gây chết cramming sai luật):** Không kiểm tra `e.getTeam()` -> mob thuộc team `CollisionRule.NEVER` vẫn bị đẩy và chịu sát thương cramming chí mạng `6.0f`.
  4. **Loại trừ phương tiện (`!e.isVehicle()`, L470) & cắt cụt boss rộng `>10` block (`spatial.rs:398`):** Mob đi xuyên qua Thuyền/Minecart/Ngựa có người cưỡi không bị đẩy/cramming; boss/xe kích thước `> 10` block bị kẹp tối đa 5 ô (`min(cx0 + 4)`) nên mất va chạm phía xa.
  5. **Lệch 1 đơn vị Cramming (`L143`):** Vanilla dùng `list.size() > maxCram - 1` (cần 24 con khác); TickRust dùng `cram >= maxCram - 1` (gây sát thương sớm hơn 1 con ở mức 23!). Ngoài ra `rebuild()` chạy ở `LevelTickEvent.Pre` nên mob đã chết/teleport trong tick vẫn tiếp tục đẩy các mob tick sau.
  6. **Xác nhận Thực nghiệm Vòng 2 (`audit_mass_scale_sim` Scenario 2 & Probes `2.1`–`2.5`, reflection-free):** Cả 5 phép đo động đều **`FAIL`**: `Warden`/`IronGolem` **`doPush = (0, 0)`** vs `(1, 1)` (`2.1`); vận tốc đẩy `dx = -0.027386` vs `-0.054772` (**đúng `0.500×`** — `2.2`); `Team.CollisionRule.NEVER` chịu **`159` cramHurts** vs `0` (`2.3`); `24` bò hợp lệ chịu **`130` hurts** vs `0` (`2.4`); `Horse+Skeleton` đẩy bystander `0.000000` vs `-0.054772` (`2.5`). Về hiệu năng: chuồng `1,000` cừu `5×5` (`2A`) vẫn `WARN (DEGRADED)` (`P95 = 69.959 ms`, `P99 = 109.158 ms`), còn trong game thật người dùng báo `28.2 -> 28.0 ms` (`1.01×`) vì `spatial.rs:34-174` vẫn chạy vòng `O(K^2)` trong 9 ô đặc + `12×N` `ucrtbase!floor`; ở `2C-Clustered-10k` sụp xuống **`103.676 ms` mean / `119.738 ms` P95 (`9.65 / 8.35 TPS`, `FAIL (TPS/STABILITY)`)**.
- **Ảnh hưởng:** Phá vỡ cơ chế cốt lõi của Warden, Iron Golem, scoreboard teams, trang trại mob/entity cramming, và va chạm phương tiện/boss trên mọi thế giới có `>= 64` sinh vật.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Không thay thế toán học `pushEntities()` bằng vector cộng dồn trước tick; chuyển sang dùng Pure Java 21 Spatial Hash (xem P6 / `TR-AUD-013`) chỉ làm **broadphase tìm danh sách láng giềng**, sau đó gọi đúng `this.doPush(neighbor)` (hoặc loại khỏi fast-path mọi lớp ghi đè `doPush`, mọi thực thể có `getTeam() != null`, vehicle/passenger, và AABB rộng `> 10` block), sửa điều kiện cramming thành `cram >= maxCram`, và áp đủ xung lực 2×.

---

#### `TR-AUD-006` | `P0-Critical` | `Core C6 Explosion & Ecosystem`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreExplosionDdaEngine.java:59-64, 110-156` (`tryCollectDestroyedBlocks`)
  - `src/main/java/me/thanhtnt2/tickrust/mixin/core/ExplosionDdaMixin.java:74-139` (`tickrust$fastRustExplode`)
  - `native/src/core/explosion.rs:104-110` (`march_explosion_rays`)
- **Evidence / Corroboration:** Xác nhận kép từ `audit_p3_core [P0-03]` (đối chiếu `Explosion.java:170-317`, NeoForge `EventHooks.getExplosionKnockback`) và `audit_p5_p7_eco_tests [P1-07]` (đối chiếu JAR thật `sable-2.0.6`, `amendments`, `zombieawareness-1.13.2`). **BẬT MẶC ĐỊNH (`CORE_EXPLOSION_DDA = true`)**.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Lỗ hổng bảo mật vượt Land-Claim (`shouldBlockExplode`):** Vanilla `Explosion.java:250` kiểm tra `this.damageCalculator.shouldBlockExplode(...)` trước khi thêm block vào `toBlow`. `CoreExplosionDdaEngine:110-154` **không bao giờ gọi `shouldBlockExplode`** -> giường (Bed), Respawn Anchor, và vụ nổ `source == null` **phá xuyên qua mọi mod bảo vệ vùng/claim** chặn bằng `ExplosionDamageCalculator`!
  2. **Bỏ rơi NeoForge `ExplosionKnockbackEvent`:** `ExplosionDdaMixin:128-129` sao chép vòng lặp entity của Vanilla nhưng bỏ sót lời gọi `EventHooks.getExplosionKnockback(this.level, self, entity, vec31)`, làm hỏng mọi mod NeoForge đăng ký sự kiện này.
  3. **Phá vỡ Sable SubLevels, Amendments & ZombieAwareness:** Hủy `Explosion.explode()` tại `HEAD` (priority `1000`) bỏ qua `sable$redirectBlockExplosionResistance` (**làm tàu/vật thể Sable miễn nhiễm 100% với nổ phá khối**), bỏ qua `@WrapOperation` của `Amendments`, và tranh chấp thứ tự với `ZombieAwareness` (`MixinExplosion.hook` cùng priority `1000`).
  4. **Cưỡng ép tải chunk ẩn sau Obsidian & đường chết cho mọi vụ nổ Entity:** Dòng `112-132` quét hăm hở toàn bộ khối lập phương `(2*maxReach+1)^3` (tới `103,823` block!) gọi `level.getBlockState(cursor)` + `Optional<Float>` ngay cả khi vụ nổ bị bọc kín trong obsidian -> cưỡng ép load chunk chưa nạp; ngược lại dòng `59` từ chối `EntityBasedExplosionDamageCalculator` nên **100% TNT / Creeper / Wither / EndCrystal / Ghast không hề dùng C6**! Ngoài ra khối mod có kháng nổ `< -0.3f` bị mã hóa thành `< 0` và Rust hiểu nhầm là không khí (không thể phá hủy).
  5. **Xác nhận Thực nghiệm Vòng 2 (`audit_mass_scale_sim` Scenario 4 & Probes `4.3`–`4.4`):** Đo trực tiếp `EntityCalc accepted = false` (**0% độ phủ TNT/Creeper/Wither/Ghast**), `calls shouldBlockExplode = false` (`4.3`), và nổ `R=8` trong hộp Obsidian kín gây **`15,312` lượt đọc chunk chưa nạp** vs `0` ở Vanilla (`4.4`). Ở quy mô lớn: `FAIL (TPS/STABILITY)` tại `R=4 × 1,000` (`621.40 ms` / `1.61 TPS`), `R=8 × 100` (`153.02 ms` / `6.54 TPS`), và `R=8 × 1,000` (`1,424.61 ms` / `0.70 TPS`).
- **Ảnh hưởng:** Khai thác phá hoại khu vực claim (griefing), hỏng tàu Sable / Amendments / NeoForge event, và giật lag do tải chunk cưỡng ép.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  1. Thêm `EventHooks.getExplosionKnockback(...)` ở `ExplosionDdaMixin:128`, nâng `@Mixin(priority = 1100)`, và bỏ qua fast-path khi `sable` có SubLevel giao vùng nổ (hoặc khi `amendments` chỉnh sửa nổ).
  2. Lọc toàn bộ khối đầu ra qua `calculator.shouldBlockExplode(...)`, kiểm tra `level.hasChunk(wx >> 4, wz >> 4)` trước khi đọc block, dùng `Float.NaN` thay `-1.0f` làm sentinel không khí, và chấp nhận thêm `EntityBasedExplosionDamageCalculator` (kèm gọi `shouldBlockExplode`).

---

#### `TR-AUD-007` | `P0-Critical` | `Core Adaptive MSPT Governor`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/core/GovernorSafetyAllowlist.java:37-327`
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreMsptGovernor.java:139-188`
  - `src/main/java/me/thanhtnt2/tickrust/mixin/core/GovernorBlockEntityMixin.java:15-33`
  - `src/main/java/me/thanhtnt2/tickrust/mixin/core/GovernorEntityMixin.java:11-23`
- **Evidence / Corroboration:** Xác nhận kép từ `audit_p3_core [P0-05]` và `audit_sandbox_chaos [CHAOS-P1-11]` (Scenario 6 kiểm chứng 47 BE + 14 Entity). *(Opt-in OFF mặc định, nhưng gây thảm họa ngay khi bật.)*
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Mất cân xứng làm mát -> Nổ lò phản ứng hạt nhân (Guaranteed Meltdown):** Lò phản ứng (`RBMK`, `Zirnox`, `Mekanism Fission/Fusion`, `Draconic Reactor`, `NuclearCraft`, `MI`) nằm trong Tier-0 (20 TPS), **nhưng toàn bộ hệ thống phụ trợ sống còn của chúng lại bị bóp xuống 1/3..1/8 TPS** khi ở ngoài bán kính 24 block quanh người chơi:
     - **Mekanism:** `ElectricPump`, `MechanicalPipe`, `PressurizedTube`, `ThermodynamicConductor`, `UniversalCable`, `RadioactiveWasteBarrel`, `GasBurningGenerator` -> cạn nước làm mát hoặc tràn chất thải phóng xạ -> **nổ lò Fission!**
     - **Draconic Evolution:** `TileEnergyPylon` (cấp năng lượng trường giữ lò!) không có trong allowlist -> **mất trường giữ -> nổ bán kính 200 block!**
     - **HBM NTM:** `AMSBase`/`AMSLimiter`/`AMSEmitter` (lò phản vật chất cực kỳ dễ nổ!), `PumpSteam`/`Electric`, `Condenser*`, `CoolingTower`, `HeatExchanger`, `RadarNT` (phòng thủ tên lửa!), `Turret*`, `LaunchPad*` -> quá nhiệt & mất hệ thống phòng thủ ABM.
     - **Create / AE2 / RS2 / Ad Astra:** Create `FluidTankBlockEntity` (nồi hơi có ID `create:fluid_tank`, không chứa chữ `"boiler"`!), `Pump`/`FluidPipe`/`BlazeBurner`/`KineticBlockEntity`; AE2 `EnergyAcceptor`/`CableBus` (Export/Import Bus cấp nước làm mát!)/`QuantumBridge`; Ad Astra **`OxygenLoader`**, **`CryoFreezer`**, `WaterPump`, `GravityNormalizer`, máy phát điện -> **người chơi chết ngạt ngoài vũ trụ!**
  2. **Phá hỏng Redstone Vanilla & Sinh vật quan trọng:**
     - **`PistonMovingBlockEntity`** không được bảo vệ -> piston chuyển động chậm 1/2..1/8 trong khi repeater/observer vẫn 20 TPS -> hỏng mọi cửa piston, máy bay (flying machine), world eater >24 block!
     - **`BeaconBlockEntity`** (tầm 50 block) & **`ConduitBlockEntity`** (tầm 96 block) bị bóp ngoài 24 block -> mất hiệu ứng / chết đuối; `Hopper`/`Crafter`/`SculkSensor`/`SculkShrieker` lệch nhịp; modded chunkloader nhấp nháy.
     - **`TamableAnimal` (chó/mèo/vẹt đã thuần hóa) & `AbstractHorse` đã thuần hóa** rơi vào **`TIER_3_LOW_PRIORITY`** (mức bóp nặng nhất!) nếu không gắn thẻ tên; Create Trains (`CarriageContraptionEntity`), Minecart hàng hóa, `Villager`, `IronGolem`, `EndCrystal`, `ElderGuardian`, `FallingBlockEntity`, `LightningBolt`, `ad_astra:lander` và các boss mod không chứa chuỗi `"boss|dragon|wither|warden"` (`Mowzie's FerrousWroughtnaut`/`Frostmaw`, `Spore Sieger`, `Born in Chaos LordPumpkinhead`) đều bị bóp!
  3. **2 Lỗ hổng Khai thác Multiplayer:**
     - **Vũ khí hóa Lag làm nổ lò đối phương:** Bất kỳ người chơi thường nào dựng máy gây lag trong bán kính `24` block quanh mình (`dSq <= closeSq` -> được bảo vệ Tier-0!) đẩy MSPT >48ms (`EMERGENCY`), ép Governor bóp hệ thống làm mát lò hạt nhân, radar ABM, và tháp pháo của **mọi người chơi khác**!
     - **Miễn trừ 64-block bằng GUI (`L169`):** `if (sp.containerMenu != sp.inventoryMenu && dSq <= 4096.0) return TIER_0_PROTECTED;` cho phép bất kỳ ai chỉ cần mở một Rương hoặc Bàn chế tạo rồi đứng AFK để miễn trừ toàn bộ vùng 128×128×128 block khỏi Governor.
  4. **Xác nhận Thực nghiệm Vòng 2 (`audit_mass_scale_sim` Probe `5.1` & Scenario 5 Tier 2/4):** Ở trạng thái `EMERGENCY (1/4)`: `RBMK = true`, nhưng **`HbmCoolantPump = false`, `MekFluidPipe = false`, `CreatePump = false`, `Piston = false (45/60 skips)`, `TamedWolf = TIER_3 (45/60 skips)`, `ElderGuardian = TIER_2 (45/60 skips)`**. Trong mô phỏng tổng hợp: ngay cả ở **Tier 2 (`20.00 TPS`)**, `Gov-AGG` vẫn bỏ qua **`520` tick coolant pump/piston**; ở **Tier 4 (25 tick)**, `Gov-BAL` bỏ qua **`14,660`** và `Gov-AGG` bỏ qua **`10,428` tick coolant pump/piston**!
- **Ảnh hưởng:** Phá hủy căn cứ/nổ lò hạt nhân trên server công nghiệp, làm hỏng máy redstone/Create Train, và bị lợi dụng để griefing trong multiplayer.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  1. Bổ sung ngay toàn bộ danh sách phụ trợ lò phản ứng/ống/bơm/pylon/AMS/hỗ trợ sự sống/piston/beacon/conduit/thú cưng đã thuần hóa/Create train/minecart/boss mod vào Tier-0 (hoặc đảo ngược sang mô hình opt-in chỉ bóp các BE/Entity thực sự an toàn).
  2. Gỡ bỏ miễn trừ rộng 64-block `containerMenu` (chỉ bảo vệ đúng `BlockPos` của khối đang mở nếu truy cập được) và chuyển từ miễn trừ toàn cục `closePlayerRadius` sang ngân sách phân bổ theo chunk nóng (xem P7 / Per-Chunk Heat Map).

---

#### `TR-AUD-008` | `P0-Critical` | `Compat HBM Radiation`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/compat/hbm/HbmRustRadiationBackend.java:33, 49-110, 201-269, 271-310`
  - `src/main/java/me/thanhtnt2/tickrust/compat/hbm/HbmCompatBootstrap.java:28-37` (`onServerStopping`)
  - `src/main/java/me/thanhtnt2/tickrust/TickRust.java:207, 214`
  - `native/src/compat/hbm_rad.rs:630-650`
  - `src/main/java/me/thanhtnt2/tickrust/core/TickRustDiagnostics.java:184-186, 217-240`, `en_us.json:128`
- **Evidence / Corroboration:** Xác nhận 3 chiều từ `audit_p4a_compat_heavy [P0-1]` (`javap` trên `RadiationSystemNT` của HBM 1.0.8), `audit_p5_p7_eco_tests [P1-10]` (`javap` trên `myuniversaltweaks-1.2.4.jar`), và `audit_p1_p2_rust [P2-06]`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  Khi `IRadiationBackend` được cài vào HBM 1.0.8, `RadiationSystemNT.onChunkLoaded`/`onChunkUnloaded`/`flushForSave`/`tickServer` đều thoát sớm (`if (backend() != null) return;`) và giao toàn quyền lưu trữ cho TickRust. Tuy nhiên:
  1. **Không nghe `LevelEvent.Save` và không nạp `ChunkSidecar("hbm_radiation")` khi load chunk:** Autosave và `/save-all` lưu **0 dữ liệu phóng xạ**; phóng xạ cũ từ thế giới gốc cũng không bao giờ được nạp vào Rust.
  2. **Xóa sạch phóng xạ khi unload chunk (`L239-253`) và unload chiều (`L255-269`):** `onChunkUnload` gọi thẳng `nativeHbmRadUnloadChunk` mà không xuất ngược ra `WorldRadiationData`/sidecar; `onLevelUnload` giải phóng handle Rust mà không gọi `flushToVanilla` -> đi ra xa chunk hoặc rời Nether/hành tinh làm **mất vĩnh viễn toàn bộ phóng xạ**.
  3. **Gọi ngược `install()` lúc tắt server (`HbmCompatBootstrap.java:33`):** `TickRust.onServerStopping()` (`L207`) gọi `HbmCompatBootstrap.onServerStopping()` — hàm này lại gọi **`HbmRustRadiationBackend.install()`** thay vì `uninstallAndFlush()`! Ngay sau đó `TickRust.java:214` gọi `TickRustNative.shutdownAllSafe()` xóa sổ mọi Rust arena trước khi chunk kịp lưu -> **100% phóng xạ toàn thế giới bốc hơi sau mỗi lần restart server!**
  4. **Cắt cụt âm thầm ở 4096 section & lỗi ghi tâm `(8,8,8)`:** `flushToVanilla()`/`forEachChunkMax()` cấp phát cứng buffer `4096` phần tử; nếu có `> 4096` section hoạt động, Rust trả về `ERR_OUTPUT_CAPACITY (-4)` và Java vòng lặp `0 < -4` bỏ rơi toàn bộ dữ liệu! Hơn nữa, `flushToVanilla` chỉ ghi `max_density` vào đúng block tâm `(8,8,8)` (thất bại nếu tâm là tường đặc, mất toàn bộ đa khoang hầm trú ẩn) và kẹp trần `RAD_MAX = 200_000.0` (so với `Double.MAX_VALUE / 2` của HBM).
  5. **Không nhường quyền cho `MyUniversalTweaks RadiationTakeover`:** Dù `TickRustDiagnostics` và `en_us.json:128` khẳng định tự đứng xuống khi MUT bật `RadiationTakeover`, `HbmRustRadiationBackend` không bao giờ kiểm tra `isMutRadiationTakeoverActive()`, vẫn đăng ký backend, tạo arena, và chạy `nativeHbmRadStepTick` mỗi tick.
  6. **Xác nhận Thực nghiệm Vòng 2 (`audit_mass_scale_sim` Probe `5.2`):** Nạp `radBefore = 1500.0` -> sau chunk unload/reload tụt thẳng về **`afterChunkUnloadReload = 0.0`** -> sau `onServerStopping` + `nativeShutdownAll(freed=1)` còn **`0.0`** (**mất 100%**).
- **Ảnh hưởng:** Phá vỡ hoàn toàn cơ chế lưu trữ phóng xạ dài hạn của HBM Continuum (mất 100% dữ liệu khi lưu/unload/tắt máy) và lãng phí CPU/RAM khi chạy cùng MUT.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  1. Đổi `HbmCompatBootstrap.onServerStopping()` thành gọi `HbmRustRadiationBackend.uninstallAndFlush()` trước `TickRustNative.shutdownAllSafe()`.
  2. Đăng ký `ChunkEvent.Load` (nạp sidecar), `ChunkEvent.Unload`, `LevelEvent.Save`, `LevelEvent.Unload` để xuất toàn bộ từng pocket (kèm tọa độ đại diện không phải tường) về `WorldRadiationData` với buffer tự mở rộng khi gặp `ERR_OUTPUT_CAPACITY (-4)`.
  3. Kiểm tra `TickRustDiagnostics.isMutRadiationTakeoverActive()` trong `registerIfEnabled()`/`tickServer()` để tự gỡ backend khi MUT đang chiếm quyền.

---

#### `TR-AUD-009` | `P0-Critical` | `Compat HBM Radiation`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/compat/hbm/HbmRustRadiationBackend.java:178-198, 312-363, 383`
  - `native/src/compat/hbm_rad.rs:29, 47, 60, 101`
- **Evidence / Corroboration:** Xác nhận kép từ `audit_p4a_compat_heavy [P0-2]` (`javap` trên `RadiationWalls.isWall` & `WorldRadiationData.prepare` trong HBM 1.0.8) và `audit_p1_p2_rust [P2-06]`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Sai hoàn toàn điều kiện tường chắn phóng xạ (`L351`):** HBM `RadiationWalls.isWall` chỉ chặn khối thuộc tag `HbmBlockTags.RADIATION_RESISTANT` hoặc `IRadResistantBlock.isRadResistant(...)` (đất, đá, gỗ **KHÔNG** chặn phóng xạ!). `HbmRustRadiationBackend:351` lại dùng **`bs.isSolidRender(level, new BlockPos(...))`**:
     - Biến đất, gỗ, đá cuội thành tường chống phóng xạ 100%!
     - Biến kính chì (lead glass) và cửa chống phóng xạ trong suốt thành **không chắn phóng xạ** (`isSolidRender == false`) -> phóng xạ xuyên thẳng vào boong-ke kính chì!
     - Cấp phát **`new BlockPos(...)` tới 4,096 lần/section** (lên tới `65,536` `BlockPos`/tick!).
  2. **Không bao giờ xây hình học cho section mới tạo:** Section sinh ra từ `nativeHbmRadSet`/`Increment` khởi tạo mặc định `uniform_open = true` (`hbm_rad.rs:47`) và không bao giờ chạy `rebuild_section` cho tới khi người chơi đập/đặt một block trong section đó -> mọi boong-ke xây sẵn đều bị rò phóng xạ!
  3. **`rebuildAllPending` là trường chết (`L195, L383`):** `markAllForRebuild()` gán `slot.rebuildAllPending = true` nhưng không có dòng code nào trong toàn bộ dự án đọc trường này.
- **Ảnh hưởng:** Phá vỡ hoàn toàn cơ chế chống bức xạ cốt lõi của HBM và tạo bão rác GC `BlockPos`.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Thay `isSolidRender` bằng `RadiationWalls.isWall(level, mutablePos, bs)` dùng 1 `BlockPos.MutableBlockPos` tái sử dụng; đánh dấu dirty để build hình học ngay khi section mới được tạo trong Rust; và kiểm tra/xử lý `slot.rebuildAllPending` trong `tickServer`/`rebuildPendingSections`.

---

#### `TR-AUD-010` | `P0-Critical` | `Compat HBM ExplosionVNT`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/compat/hbm/HbmRustExplosionVntHook.java:30-105, 145-151`
  - `native/src/compat/hbm_nuke.rs:245-251`
- **Evidence / Corroboration:** Xác nhận kép từ `audit_p4a_compat_heavy [P0-3]` (`javap` trên `ExplosionVNT.explode` của HBM 1.0.8) và `audit_p5_p7_eco_tests [P2-02]`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Lỗ hổng vượt Land-Claim (`Protection.gate` / `removeDenied`):** `ExplosionVNT.explode()` gốc của HBM kiểm tra bảo vệ vùng (FTB Chunks / claim), xử lý tọa độ `SubLevels`, điền `vnt.affectedBlockPositions`, bắn sự kiện `HbmEvents.explosion`, và chạy `blockProcessor` trước `entityProcessor`/`playerProcessor`. `HbmRustExplosionVntHook` bỏ qua toàn bộ `Protection.gate`/`removeDenied`, `SubLevels`, `affectedBlockPositions`, và `HbmEvents.explosion` -> **người chơi có thể dùng thuốc nổ VNT phá sập vùng claim bảo vệ!**
  2. **Sai thứ tự processor & kháng nổ lỗi thời:** Chạy `playerProcessor` vô điều kiện ngay cả khi `entityProcessor == null` và sai thứ tự với `blockProcessor`; dòng `149` gọi `bs.getBlock().getExplosionResistance()` thay vì `bs.getExplosionResistance(level, pos, explosion)`.
  3. **Lãng phí snapshot lớn & mất vĩnh viễn sau khi tắt-bật runtime:** Cổng ngoài cho phép `size <= 40.0f` (`L55`), nhưng khi `sx > 96` (`size >= ~26.55f`) Rust từ chối sau khi Java đã tốn công snapshot toàn bộ khối lập phương trên main thread; và khi tắt runtime (`L35-36`), hook tự `remove(this)` khỏi `ExplosionVNT.BACKEND` nhưng không bao giờ cài lại khi bật ON trở lại (`en_us.json:124` quảng cáo ngược lại!).
- **Ảnh hưởng:** Khai thác griefing phá vùng claim trên server HBM, hỏng tương tác mod nghe `HbmEvents.explosion`, và lỗi chức năng True-Disable bật-lại.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Lọc kết quả tọa độ qua `Protection.removeDenied`, điền `vnt.affectedBlockPositions`, bắn `HbmEvents.explosion`, gọi processor đúng thứ tự HBM; chặn sớm `size > 26.0f` trước snapshot; dùng `bs.getExplosionResistance(level, pos, ...)`; và kiểm tra `RuntimeFlags` động thay vì gỡ đăng ký vĩnh viễn.

---

#### `TR-AUD-011` | `P0-Critical` | `Compat HBM Nuke MK5`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/compat/hbm/HbmRustNukeRayHook.java:26, 39-65, 88-165, 175-181, 206, 239, 271-272`
  - `native/src/compat/hbm_nuke.rs:19-44, 81, 87-154` (`march_mk5_rays`)
  - `src/main/java/me/thanhtnt2/tickrust/compat/hbm/HbmFastCaches.java:286-295`
- **Evidence / Corroboration:** Xác nhận 3 chiều từ `audit_p4a_compat_heavy [P0-4]` (`javap` trên `ExplosionNukeRayBatched`), `audit_p1_p2_rust [P1-11, P2-14]`, và `audit_p5_p7_eco_tests [P2-02]`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Lỗ hổng vượt Land-Claim (`Protection.gate`):** `setDetonator(UUID)` (`L271-272`) là hàm rỗng no-op và `Protection.gate`/`retireIfProtected` không bao giờ được gọi -> **bất kỳ quả bom hạt nhân MK5 nào cũng san phẳng toàn bộ khu vực claim!**
  2. **Treo Watchdog Main Thread (`16.97 triệu` `getBlockState` trong 1 tick):** Hàm tạo `RustMk5ExplosionRay` chạy đồng bộ `snapshotVolume()` gọi `level.getBlockState(pos)` tới **`257^3 = 16,974,593` lần trên Server thread trong ĐÚNG 1 TICK**, cưỡng ép tải/sinh đồng bộ tới `17×17 = 289` chunk -> kích hoạt Minecraft 60s server watchdog kill!
  3. **Bão cấp phát `~200 MB` bitset & `17 MB` unpooled DirectByteBuffer mỗi tick:** `march_mk5_rays` chia `32,768` tia thành 16 chunk × `2.12 MB` bitset (`34 MB`/tick) ngay cả khi `burstThreads == 1` (`hbm_nuke.rs:133-147`), cộng thêm Java cấp phát mới `17 MB` DirectByteBuffer ngoài pool (`> 4 MB` `MAX_POOLED_SINGLE_BUFFER`) trên **mỗi tick nổ**!
  4. **Tường nước/dung nham lơ lửng & sai sức nổ Obsidian/Class-254:** Dòng `129` mã hóa chất lỏng thành class `0` (air), nên Rust không đào chất lỏng -> đại dương tạo thành bức tường nước lơ lửng quanh hố bom; dùng `getExplosionResistance()` thay `ExplosionNukeGeneric.nukeResistance()` (Obsidian thành `1200` bất tử thay vì `18.0`, Sandstone thành `0.8` thay vì `6.0`) và chia cho `radius` thay `Math.ceil(strength)`; vượt 254 loại kháng nổ sẽ gộp hết vào `tables[254]`; và `level.setBlock(pos, air, 2)` thiếu cờ `16 | 32` (`UPDATE_KNOWN_SHAPE | UPDATE_SUPPRESS_DROPS`) gây bão cập nhật block và rớt item làm treo server! Ngoài ra hook bị gỡ vĩnh viễn khi tắt-bật runtime và tia đang bay không kiểm tra `isNativeActive()`.
- **Ảnh hưởng:** Khai thác phá vùng claim, treo chết server (DoS/watchdog crash) chỉ bằng 1 quả bom MK5, và làm hỏng hoàn toàn hố nổ vật lý của HBM.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  1. Thực thi `setDetonator` + `Protection.gate`/`retireIfProtected`.
  2. Lưu snapshot MK5 vào **1 arena handle duy nhất trong Rust** (tránh sao chép 17 MB mỗi tick), chỉ snapshot từng bước trên chunk đã nạp (`level.hasChunk`), bỏ Rayon khi `configured_threads() <= 1` (hoặc dùng `.fold` 1 bitset/luồng).
  3. Gán chất lỏng class riêng có thể đào, dùng `nukeResistance()` + `Math.ceil(strength)`, lượng tử hóa `<= 253` bucket logarit (hoặc `u16`), xóa block bằng cờ `2 | 16 | 32` (`Compat.setBlockWithRemoval`), và kiểm tra `RuntimeFlags` động.

---

#### `TR-AUD-012` | `P0-Critical` | `Compat Create`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/mixin/compat/create/ChuteBlockEntityMixin.java:19-29` (`tickrust$skipOccupiedOrDisabledChuteSearch`)
- **Evidence / Corroboration:** Xác nhận trực tiếp bằng `javap -p -c` trên `com.simibubi.create.content.logistics.chute.ChuteBlockEntity` trong `create-1.21.1-6.0.10.jar` (`audit_p4a_compat_heavy [P0-5]`). **BẬT MẶC ĐỊNH** trên cả `create-only` và `industrialization-hard-part-3`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. Trong Create 6.0.10, trường `canPickUpItems` được gán bằng `this.canDirectlyInsert()` (chỉ điều khiển việc item rơi từ **trên xuống**). Bytecode của `canDirectlyInsert()` **trả về `false` một cách rõ ràng mỗi khi `getItemMotion() > 0 && getInputChutes().isEmpty()`** (tức là mọi ống Chute hút ngược bằng Encased Fan thổi lên!).
  2. Phương thức `findEntities(float itemMotion)` của Create chính là logic hút item từ bên dưới lên khi luồng khí thổi ngược (`itemMotion > 0`).
  3. `ChuteBlockEntityMixin.java:26` viết: `if (!this.canPickUpItems || (this.item != null && !this.item.isEmpty())) { ci.cancel(); }` -> với mọi Chute hút lên, `!this.canPickUpItems` luôn là **`true`** -> **`findEntities` bị hủy 100% mọi lúc!** *(Xác nhận Vòng 2 `[STATIC-BYTECODE-5.4]` qua `org.objectweb.asm.ClassReader` trên `create-1.21.1-6.0.10.jar` & `tickrust-2.0.0.jar`: `Create.findEntities` đọc `bottomPullDistance = true`; `ChuteBlockEntityMixin` đọc `bottomPullDistance = false` và kiểm tra `canPickUpItems = true` -> **`FAIL (STATIC BYTECODE VERIFIED)`**.)*
- **Ảnh hưởng:** Phá hỏng 100% hệ thống ống Chute hút item ngược của Create (một cơ chế nền tảng trong mọi nhà máy Create).
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  **Xóa bỏ hoàn toàn `ChuteBlockEntityMixin.java`** (gỡ khỏi `src/`, `tickrust.mixins.json`, và `TickRustMixinPlugin`, đồng bộ với `plan_v21_blueprint.md`): dịch ngược `javap -p -c` trên `create-1.21.1-6.0.10.jar` (`ChuteBlockEntity#findEntities(F)V`, `bc 0..42`) chứng minh Create đã tự thực thi chính xác 2 câu lệnh thoát sớm `if (this.bottomPullDistance <= 0.0f && !this.getItem().isEmpty()) return; if (itemMotion <= 0.0f || this.level == null || this.level.isClientSide) return;` — việc hủy khi `!this.item.isEmpty()` mà không kiểm tra `bottomPullDistance <= 0.0f` vẫn làm hỏng chute hút lên có `bottomPullDistance > 0.0f`, còn nếu bổ sung đủ guard `bottomPullDistance <= 0.0f` thì hoàn toàn trùng lặp với `bc 0..42` của Create (ưu tiên xóa hẳn Mixin dư thừa).

---

### 3.3 Nhóm P1 — High (`TR-AUD-013` .. `TR-AUD-054`)

---

#### `TR-AUD-013` | `P1-High` | `Rust Compiler / Core JNI ROI`
- **File:Line & Symbol:**
  - `native/Cargo.toml:23-29`, `native/src/core/{explosion,spatial,voxel_grid,potential,telemetry,governor}.rs`
  - `src/main/java/me/thanhtnt2/tickrust/core/{CoreEntitySpatialEngine,CoreBlockEntityClusterEngine,CorePotentialEngine,CoreMsptGovernor,CoreVoxelGridBridge}.java`
- **Evidence / Corroboration:** Xác nhận thực nghiệm bằng quét bảng PE của `tickrust_native.dll` + 9/9 đo đạc JNI trên i5-7300HQ (`audit_core_lab.md` §1–§3), Spark thật (`rZA9H4MMuX`, `aq3DM173ln`), và phân tích tĩnh (`audit_p1_p2_rust [P2-02, §3.2]`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Lỗi biên dịch SSE2-only + gọi DLL ngoài `api-ms-win-crt-math!floor`/`hypot`:** `native/Cargo.toml` biên dịch ở baseline `x86_64-pc-windows-msvc` (chỉ SSE2) và **0 hàm** dùng `#[target_feature(enable = "avx2")]` dù `nativeCpuFeatures()` trả `0x7` (SSE4.2+AVX2+FMA). Mọi `.floor()` trong `explosion.rs` (~100k lần/vụ nổ), `spatial.rs` (12 lần/entity), `voxel_grid.rs` phải gọi hàm C ngoài vào `ucrtbase.dll`, trong khi OpenJDK 21 C2 JIT phát lệnh phần cứng 1 chu kỳ `VROUNDSD` + AVX2!
  2. **7/9 Core JNI kernels lỗ thực tế ở ngưỡng v2.0.0:**
     - `nativeCoreTelemetryRecordHdr`: **`42.00 ns` vs `5.39 ns` Java (`7.8x` chậm hơn!)** và bị gọi trên mỗi lời gọi A\*/LOS/Push/Merge/Expl!
     - `nativeTelemetryRecord`: **`2.3x–8.3x` chậm hơn Java** ở mọi `N=4..1024`.
     - `nativeCorePotentialEval`: **`0.57x` ở `N=64`**, không bao giờ hòa vốn E2E (`0.69x` ở `N=1024`) do sao chép lại `N*32` bytes mỗi truy vấn + SSE2.
     - `nativeCoreEntitySpatialPush` & `Merge`: chậm hơn Java 21 Spatial Hash **`1.6x–2.2x`** ở mọi `N=4..1024` (ở ngưỡng `N=32`, `Merge` chậm hơn cả O(N²) Java **`8.6x`**!); trong Spark thật `CoreEntitySpatialEngine.onLevelPreTick` tự đốt **`648–736 ms`** so với `92–220 ms` Vanilla `pushEntities`!
     - `nativeCoreExplosionDda`: chậm hơn Java C2 (`0.63x–0.72x`) chỉ vì `ucrtbase!floor`; bật AVX2 lập tức đảo ngược thành **`1.65x–2.08x` nhanh hơn Java** (`2.38x–2.66x` so với v2.0.0)!
     - `nativeCoreVoxelRaycastLos`: chậm hơn Java `byte[2048]` DDA **`1.5x–3.1x`** ở mọi độ dài tia (`138.7 ns` vs `44.1 ns` ở 4 block).
- **Ảnh hưởng:** Mod tối ưu đang **tự làm tăng MSPT** trên 7/9 đường dẫn Core nóng ở cấu hình mặc định trên CPU 4C/4T i5-7300HQ.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  1. Thêm runtime `#[target_feature(enable = "avx2", enable = "fma")]` dispatcher (`OnceLock` + fallback SSE2) cho toàn bộ kernel toán học nặng (`ExplosionDDA`, `BitAStar`, `NaturalSpawner`, `ObbCollider`, `HbmNuke`).
  2. Chuyển ngay `TelemetryHdr`, `TelemetryRecord`, `GovernorRecordTick`, `SpatialPush`, `SpatialMerge`, và `VoxelRaycastLos` về Pure Java 21 (chi tiết tại Mục 5 & Đề xuất P1, P6, P7).

---

#### `TR-AUD-014` | `P1-High` | `NativeBridge Loader / Lifecycle`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/TickRust.java:59-67, 177-181` (`TickRust` constructor, `onConfigLoading`)
  - `src/main/java/me/thanhtnt2/tickrust/nativebridge/NativeBridgeLoader.java:33-41` (`init`)
  - `src/main/java/me/thanhtnt2/tickrust/config/RuntimeFlags.java:9-10`
- **Evidence / Corroboration:** Xác nhận 4 chiều từ `audit_p1_p2_rust [P1-16]`, `audit_p3_core [P1-08]`, `audit_p5_p7_eco_tests [P2-03]`, và `audit_overseer_log` (`README.md:20,149`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  `TickRust` constructor đăng ký `TickRustCommonConfig.SPEC` (`L61`) và `this::onConfigLoading` (`L62`), rồi **gọi ngay `NativeBridgeLoader.init()` tại dòng `66`** TRƯỚC KHI `ModConfigEvent.Loading` kịp chạy — và không kiểm tra `TickRustStartupConfig.get().isMasterEnabled()`. Lúc đó `RuntimeFlags.nativeEnabled` vẫn mang giá trị tĩnh mặc định `true`.
- **Ảnh hưởng:** Người dùng đặt `nativeEnabled = false` trong `tickrust-common.toml` hoặc `master_enabled = false` trong `tickrust-startup.toml` (để né antivirus chặn DLL hoặc sự cố native) **vẫn bị giải nén và `System.load()` `tickrust_native.dll` vào tiến trình JVM** (và JVM không thể unload thư viện JNI đã nạp).
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Xóa `NativeBridgeLoader.init()` khỏi constructor `TickRust` (`L66`), chuyển sang gọi trong `onConfigLoading` ngay sau `TickRustCommonConfig.bakeToRuntimeFlags()`, đồng thời kiểm tra `TickRustStartupConfig.get().isMasterEnabled()` (và/hoặc thêm khóa `native_enabled` vào `tickrust-startup.toml`).

---

#### `TR-AUD-015` | `P1-High` | `NativeBridge Loader`
- **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/nativebridge/NativeBridgeLoader.java:81, 91-107` (`init`)
- **Evidence / Corroboration:** Xác nhận kép từ `audit_p1_p2_rust [P1-02]` và tái hiện trực tiếp đa tiến trình Windows trong `audit_sandbox_chaos [CHAOS-P1-04]` (Scenario 5).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. Khi hai hay nhiều tiến trình Minecraft/Server khởi động cùng lúc trên Windows với phiên bản TickRust mới, cả hai cùng thấy `!Files.isRegularFile(target)` (`L91`) và ghi tệp tạm `staging-*.tmp`.
  2. Tiến trình thắng cuộc chạy `Files.move(..., ATOMIC_MOVE)` (`L95`) và `System.load(target)` (`L116`), khóa ghi độc quyền tệp DLL theo cơ chế Windows.
  3. Tiến trình thua gặp `AccessDeniedException` ở `L95`, rơi vào `catch` (`L96`) và thử ghi đè phi nguyên tử `Files.copy(staging, target, REPLACE_EXISTING)` (`L97`) — tiếp tục văng `AccessDeniedException`! Lệnh `Files.deleteIfExists(staging)` (`L98`) không nằm trong `finally` nên **bị bỏ qua**, để lại rác `staging-*.tmp` và đẩy tiến trình xuống `FALLBACK_LOAD_ERROR` dù tệp đích đã hợp lệ 100%!
  4. **Bằng chứng thực nghiệm (Chaos S5):** Dual-process lỗi **1/15** (`Trial 14`, 1 orphan `.tmp`); Quad-process lỗi **4/5 lượt (`80%`, `7/20` JVM văng về Pure-Java)** + **`7` tệp `staging-*.tmp` bị rò rỉ**. Ngoài ra tại `L81`, nếu `tickrust_native.meta` trống/vắng (`expectedSha.isEmpty()`), bước kiểm tra SHA-256 bị bỏ qua âm thầm.
- **Ảnh hưởng:** Khởi chạy client + server cục bộ hoặc nhiều instance song song trên Windows thường xuyên rơi về Pure-Java và để lại rác ổ đĩa.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Đặt `Files.deleteIfExists(staging)` trong `finally`. Trong khối `catch (IOException)` của `ATOMIC_MOVE`, **kiểm tra trước xem `target` đã tồn tại và khớp `expectedSha` chưa** -> nếu khớp thì `loadAndVerify(target)` ngay lập tức! Nếu vẫn cần fallback khóa file, nạp từ đường dẫn gắn PID (`<filename>.pid<pid>.dll` với `deleteOnExit`). Bắt buộc `expectedSha` không rỗng trừ khi có cờ dev tường minh.

---

#### `TR-AUD-016` | `P1-High` | `NativeBridge ABI`
- **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/nativebridge/NativeBridgeLoader.java:22, 115-134`, `native/src/ffi.rs:6` (`ABI_VERSION`), `TickRustNative.java`
- **Evidence / Corroboration:** Xác minh trực tiếp trong `audit_p1_p2_rust [P1-03]`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  `ABI_VERSION` giữ nguyên giá trị `1` xuyên suốt `v1.0.0 -> v1.0.1 (+10 exports) -> v2.0.0 (+13 exports)`. Nếu người dùng trỏ `-Dtickrust.native.dir` tới DLL cũ (v1.0.0/v1.0.1) hoặc tồn tại DLL cũ khớp đường dẫn cache, bước kiểm tra `nativeAbiVersion() == 1` vẫn **PASS** và đánh dấu `status = ACTIVE`, nhưng ngay lời gọi đầu tiên vào hàm v2.0.0 (`nativeCoreVoxel*`, `nativeCoreGovernor*`, `nativeCoreTelemetry*Hdr`, `nativeCoreEntitySpatialMerge`) sẽ **crash Server thread bằng `java.lang.UnsatisfiedLinkError`** (là `Error`, vượt qua mọi `catch (Exception)`!).
- **Ảnh hưởng:** Crash cứng server không thể tự phục hồi về Pure-Java khi lệch phiên bản DLL.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Tăng `ABI_VERSION` / `EXPECTED_ABI_VERSION` lên **`2`** cho bản vá sắp tới (và bắt buộc tăng mỗi khi thêm/sửa export JNI), đồng thời gọi smoke-check hoặc kiểm tra phiên bản trong `loadAndVerify`.

---

#### `TR-AUD-017` | `P1-High` | `NativeBridge Memory`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/nativebridge/DirectBufferPool.java:17-18, 32-34, 74-82, 105-145`
  - `src/main/java/me/thanhtnt2/tickrust/nativebridge/TickRustNative.java:232-238`, `TickRust.java:214`
- **Evidence / Corroboration:** Xác nhận 3 chiều từ `audit_p1_p2_rust [P1-04]`, `audit_p5_p7_eco_tests [P1-01]`, và tái hiện trực tiếp ở `audit_sandbox_chaos [CHAOS-P1-03]` (Scenario 2B).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Cạn kiệt vĩnh viễn `TOTAL_POOLED_BYTES` khi luồng thoát:** `TickRust.onServerStopping` (`L214`) -> `TickRustNative.shutdownAllSafe()` (`L233`) chỉ gọi `clearThreadLocalPool()` trên `"Server thread"` (và không gọi `LOCAL.remove()`). Mọi luồng khác (Client `Render thread` gọi `CreateObbBridge` & `YACL Dump Report`, Netty, ForkJoinPool, worker) khi giữ buffer trong `LocalPool` rồi kết thúc sẽ bị GC thu hồi `LocalPool` mà **không bao giờ trừ `TOTAL_POOLED_BYTES`**. **Bằng chứng Chaos S2B-1/2:** 8 luồng thoát làm rò vĩnh viễn **`4,194,304 bytes` (100% cap 4 MiB)** ngay cả sau khi main thread gọi `clearThreadLocalPool()` -> vô hiệu hóa pooling cho toàn bộ JVM (kể cả `"Server thread"`) đến hết phiên chạy!
  2. **Thiếu `RuntimeFlags.registerNativeDisableCallback`:** Tắt Native/Master lúc đang chạy không giải phóng buffer đã pool (lên tới 16 MiB).
  3. **TOCTOU cap race (`L107-109`) & `Lease.close()` khác luồng không đồng bộ (`L74-82, 116-126`):** Kiểm tra `prev + cap <= maxCap` rồi mới `addAndGet(cap)` cho phép vượt trần cap khi đa luồng; đóng `Lease` từ luồng khác phá hỏng `owner.tops[]`/`stacks[][]` (**589 ngoại lệ `AIOOBE`/`NPE` trong Chaos S2B-3**!).
- **Ảnh hưởng:** Tắt ngầm hoàn toàn cơ chế pool off-heap (gây bão cấp phát DirectByteBuffer trên 8 GB RAM), sai số liệu telemetry, và crash nếu `Lease` đóng chéo luồng.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Gọi `LOCAL.remove()` trong `clearThreadLocalPool()`; quản lý danh sách yếu các `LocalPool` kèm `java.lang.ref.Cleaner` để tự trừ `TOTAL_POOLED_BYTES` khi luồng chết và dọn toàn bộ khi tắt native; đổi `L107-109` sang vòng lặp CAS `compareAndSet`; và kiểm tra `Thread.currentThread() == ownerThread` trong `LocalPool.release()`.

---

#### `TR-AUD-018` | `P1-High` | `NativeBridge Memory`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/nativebridge/PinnedDirectBuffer.java:31-35` (`ensureCapacity`, `nextPowerOfTwo`)
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreAStarEngine.java:26-30, 103` (`OUT_BUF = new PinnedDirectBuffer(1024 * 12)`)
  - `src/main/java/me/thanhtnt2/tickrust/compat/flowingfluids/FFRustWorldBridge.java:538` (`patchBuf = new PinnedDirectBuffer(256 * 20)`)
- **Evidence / Corroboration:** Phát hiện và tái hiện trực tiếp trong `audit_sandbox_chaos [CHAOS-P1-02]` (Scenario 2B-0).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  `PinnedDirectBuffer.ensureCapacity(minBytes)` tính `int target = nextPowerOfTwo(Math.max(4096, minBytes));` rồi kiểm tra `if (target > maxCapacityBytes)` -> cấp phát **một `ByteBuffer.allocateDirect(minBytes)` mới dùng 1 lần (KHÔNG lưu vào `this.buffer`!)**.
  - `CoreAStarEngine.OUT_BUF` có `maxCapacityBytes = 12,288` (`1024 * 12`) và mỗi lần gọi A\* xin đúng `12,288` bytes -> `nextPowerOfTwo(12288) = 16,384 > 12,288` -> **`pinnedCap = 0`, `b1 == b2` là `false`!** TickRust cấp phát một **`DirectByteBuffer` off-heap 12 KiB mới trên MỌI LẦN TÌM ĐƯỜNG A\***!
  - Tương tự, `FFRustWorldBridge.patchBuf` có `maxCapacityBytes = 5,120` (`256 * 20`); mọi lô vá `n > 204` (`> 4,080 B`) tính `nextPowerOfTwo = 8,192 > 5,120` -> cấp phát off-heap mới liên tục!
  - **Xác nhận Mass-Scale Vòng 2 (`audit_mass_scale_sim` Probe `1.1`, S1 & S5):** Đo trực tiếp `200` lời gọi A\* rò **`+201` DirectByteBuffers (`+2.35 MB`)**; trong `1B` (`2,000` Husks), rò **`+7,000` buffer / `+82.03 MB` trong 35 tick = `+46.9 MB/s`** (làm cạn `-XX:MaxDirectMemorySize=512m` chỉ sau **~10.9 giây** nếu không có Full-GC cứu!). Lỗi này một mình khiến **TOÀN BỘ 9/9 trường hợp Scenario 1** và **TOÀN BỘ 12/12 cấu hình Scenario 5** (ví dụ Tier 4: `+35.16 MB` = **`+28.13 MB/s`**) đều **`FAIL (DIRECT_LEAK_OVERFLOW)`** dưới Supreme Law!
- **Ảnh hưởng:** Phá hủy hoàn toàn cam kết "Zero-Alloc Pinned Off-Heap Buffer" của C1 A\* và FlowingFluids, tạo áp lực cấp phát & thu dọn `DirectByteBuffer` (PhantomReference/Cleaner) liên tục trên 8 GB RAM.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Trong constructor `PinnedDirectBuffer(int maxCapacityBytes)`, tự làm tròn lên lũy thừa 2 (`this.maxCapacityBytes = nextPowerOfTwo(Math.max(4096, maxCapacityBytes))`) hoặc kẹp `int target = Math.min(maxCapacityBytes, nextPowerOfTwo(...))` khi `minBytes <= maxCapacityBytes`.

---

#### `TR-AUD-019` | `P1-High` | `Rust / FFI Security`
- **File:Line & Symbol:** `native/src/ffi.rs:105-126` (`direct_buffer_write`), toàn bộ 18 dual-buffer JNI exports + `nativeCoreTelemetryExportHdr` trong `native/src/lib.rs`
- **Evidence / Corroboration:** Tái hiện trực tiếp 100% trong `audit_sandbox_chaos [CHAOS-P1-07]` (Scenario 1).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  `direct_buffer_write` lấy thẳng con trỏ thô qua `env.get_direct_buffer_address(buf)` mà không kiểm tra `buf.isReadOnly()`. **Bằng chứng Chaos S1:** Mọi hàm ghi JNI (`18/18` + `nativeCoreTelemetryExportHdr`) đều **ghi đè trực tiếp nội dung của `DirectByteBuffer.asReadOnlyBuffer()`** mà không ném lỗi, vi phạm bất biến an toàn bộ nhớ của Java (`ReadOnlyBufferException`).
- **Ảnh hưởng:** Phá vỡ tính bất biến read-only của Java NIO buffer; bất kỳ caller/addon nào truyền view read-only đều bị đột biến bộ nhớ ngầm.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Kiểm tra `if (outBuf == null || !outBuf.isDirect() || outBuf.isReadOnly()) throw new IllegalArgumentException(...)` ở lớp bọc Java trước mọi lời gọi JNI ghi (hoặc kiểm tra `isReadOnly` một lần qua cached `jmethodID` khi khởi tạo trong `ffi.rs`).

---

#### `TR-AUD-020` | `P1-High` | `Rust Memory / 8 GB RAM`
- **File:Line & Symbol:**
  - `native/src/core/spatial.rs:34-337` (`PUSH_SCRATCH`, `MERGE_SCRATCH`)
  - `native/src/core/voxel_grid.rs:1116-1246` (`ASTAR_SCRATCH`)
  - `native/src/compat/flowing_fluids.rs:203-293` (`FFWorldCache.seen`, `bfs_queue`)
  - `native/src/compat/hbm_rad.rs:443-502` (`HbmRadiationWorld.sections`)
  - `src/main/java/me/thanhtnt2/tickrust/nativebridge/PinnedDirectBuffer.java`
- **Evidence / Corroboration:** Xác nhận kép từ `audit_p1_p2_rust [P1-07]` và đo RSS/Private Bytes thực trên Windows ở `audit_sandbox_chaos [CHAOS-P2-04, P2-05]` (Scenario 3).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. `PUSH_SCRATCH`, `MERGE_SCRATCH`, `ASTAR_SCRATCH`, và `FFWorldCache.seen` chỉ phình ra (`resize`/`grow`) và **không bao giờ co lại**, không được tính vào `nativeEstimatedOffheapBytes()`, và không được dọn bởi `nativeShutdownAll()`. **Bằng chứng Chaos S3:** Sau một spike 10k thực thể rồi hạ về 20 thực thể trong 100 tick, Java `PinnedDirectBuffer` giữ chết `1.88 MiB` và Rust `thread_local!` giữ chết **`+8.25 MiB` OS Working Set** ngay cả khi `nativeEstimatedOffheapBytes() == 0.00 MiB`!
  2. `HbmRadiationWorld` hoàn toàn **không có trần section** (2,000 section không đồng nhất = `10.23 MiB` ước tính / `+13.35 MiB` OS Private Bytes) và không bao giờ cắt tỉa các section đã phân rã về `0.0` khỏi `self.sections` (`hbm_rad.rs:491-500`).
  3. Mỗi dimension tải riêng một `VoxelWorld` (tối đa `8.4 MiB`) + `FFWorldCache` (`8.4 MiB`) -> trong modpack có 10+ chiều (`ntm-1-21-1` với các hành tinh/mặt trăng/quỹ đạo), RAM off-heap vượt **80–170+ MiB** hoàn toàn nằm ngoài trần `16 MiB` của `DirectBufferPool`!
- **Ảnh hưởng:** Rò rỉ RSS chậm dẫn tới Windows đẩy tiến trình Minecraft vào pagefile swap trên laptop 8 GB RAM.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Thêm cơ chế co high-watermark (`shrink_to` sau N tick dưới 25% sức chứa) cho toàn bộ TLS scratch + hàm `nativeCoreTrimMemory()` gọi trong `nativeShutdownAll()` và dưới áp lực RAM (xem Đề xuất P8); cắt tỉa section `0.0` và đặt trần LRU toàn cục cho `HbmRadWorld`, `VoxelWorld`, `FFWorldCache` xuyên suốt các dimension.

---

#### `TR-AUD-021` | `P1-High` | `Rust HBM Radiation`
- **File:Line & Symbol:** `native/src/compat/hbm_rad.rs:263-269` (`memory_bytes`), `700-710` (`with_world`), `native/src/lib.rs:412-426` (`nativeHbmRadGet`), `HbmRustRadiationBackend.java:122-131`
- **Evidence / Corroboration:** Xác minh trực tiếp trong `audit_p1_p2_rust [P1-01]`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  `nativeHbmRadGet` (gọi trên mỗi tick phóng xạ của thực thể, Geiger counter, cây trồng) đi qua `hbm_rad::with_world(handle, ...)` (`L700-710`). Hàm này khóa độc quyền `arena::with_mut` **VÀ luôn thực thi `*bytes = w.memory_bytes();` (`L706`)**! Trong khi đó `memory_bytes()` (`L263-269`) duyệt **toàn bộ `self.sections.values()`** (O(N_sections))! Với 2,000 section bị nhiễm xạ, mỗi truy vấn đọc đơn giản mất ~`5–15 µs` thay vì ~`20 ns` (**chậm hơn ~500x!**).
- **Ảnh hưởng:** Gây tụt TPS nghiêm trọng ngay khi thế giới HBM có diện tích nhiễm xạ rộng.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Thêm `with_world_ref` dùng `arena::with_ref` (không cập nhật `bytes`) cho `nativeHbmRadGet`, `ExportChunkMaxima`, `ExportActiveSections`; và theo dõi `cached_bytes: usize` tăng giảm `O(1)` ngay khi thêm/xóa section hoặc pocket map.

---

#### `TR-AUD-022` | `P1-High` | `Rust / Java Cache Sync`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreVoxelGridBridge.java:288, 629-642` (`trackResidentSection`, `evictionRing`) vs `native/src/core/voxel_grid.rs:242-257`
  - `src/main/java/me/thanhtnt2/tickrust/compat/flowingfluids/FFRustWorldBridge.java:117, 166, 523-574` vs `native/src/compat/flowing_fluids.rs:359-384`
- **Evidence / Corroboration:** Xác nhận 3 chiều từ `audit_p1_p2_rust [P1-05]`, `audit_p3_core [P2-01]`, và `audit_p4a_compat_heavy [P1-11]`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. Cả `VoxelWorld` (cap 4096) và `FFWorldCache` (cap 2048) trong Rust đều evict theo **LRU tail**. Ngay sau khi `uploadSection` trả về, Java kiểm tra `residentSections.size() > MAX` và evict theo **FIFO `evictionRing[ringCursor]`** -> gửi lệnh `native*EvictSection` đuổi một section **đang nóng** (ví dụ căn cứ người chơi!), trong khi section Rust vừa evict bằng LRU vẫn nằm chết trong `residentSections` của Java (tiếp tục nhận patch vô ích!).
  2. `onChunkUnload` xóa khóa khỏi `residentSections` nhưng không xóa khỏi `evictionRing` -> khi `evictionRing` quay vòng tới khóa đã unload, `residentSections.remove(victim)` trả `false`, làm `residentSections.size()` phình vượt trần vô hạn!
  3. Riêng ở `FFRustWorldBridge`, Rust đếm theo `(cx, sy, cz, fluid_id)` (`MAX=2048`) trong khi Java đếm theo `(cx, sy, cz)` -> chỉ cần 1,025 section có cả nước + dung nham là Rust bắt đầu evict trong khi Java tưởng mới dùng 50%!
- **Ảnh hưởng:** Thrashing liên tục (đuổi section nóng -> `STATUS_NEED_SECTION` -> re-upload 4,096 block ngay lập tức), gửi patch thừa, và rò rỉ `residentSections`.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Xóa bỏ hoàn toàn `evictionRing` FIFO phía Java; để Rust là nguồn chân lý duy nhất cho LRU — `upload_section` trả về khóa `(cx, sy, cz[, fluid_id])` bị evict (nếu có) để Java xóa đúng khóa đó khỏi `residentSections`.

---

#### `TR-AUD-023` | `P1-High` | `Rust / Java FlowingFluids`
- **File:Line & Symbol:**
  - `native/src/compat/flowing_fluids.rs:286, 337-339, 420-435, 462-479, 549-567` (`known_fluids`)
  - `src/main/java/me/thanhtnt2/tickrust/compat/flowingfluids/FFFluidCaches.java:162-163, 172, 203, 231, 240, 253`
  - `src/main/java/me/thanhtnt2/tickrust/compat/flowingfluids/FFRustWorldBridge.java:46, 53-54, 160-195`
- **Evidence / Corroboration:** Xác nhận kép từ `audit_p1_p2_rust [P1-06]` và `audit_p4a_compat_heavy [P1-11]`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. `upload_section` chỉ đẩy `fluid_id` vào `self.known_fluids` khi `self.known_fluids.len() < 64` (`L337`), nhưng **vẫn chèn section đó vào `self.index`**. Trong khi đó `evict_section` (`L551`) và `patch_voxel` (`L420, L462`) **chỉ duyệt `self.known_fluids`**! Do đó mọi chất lỏng thứ #65+ (rất phổ biến trong modpack có HBM + Create + Mekanism + MI + Ad Astra) **không bao giờ bị vá khi đặt tường đặc và không bao giờ bị evict khi unload chunk!**
  2. Lỗi bị nhân đôi gấp 2× bởi `FFFluidCaches.putNonDisplacer` (`L162-163`): truyền trực tiếp `fluid` thô (ví dụ `Fluids.FLOWING_WATER`) thay vì `FFFluidUtils.sourceOf(fluid)` vào `getOrAssignFluidId`, đốt gấp đôi ID tiến tới vách 64 và làm hỏng ánh xạ `idToFluid`!
  3. Ngoài ra `FFFluidCaches` ghi vào mảng `byte[]` không đồng bộ khi có thể resize bằng `Arrays.copyOf`, gây mất cập nhật trên đa luồng.
- **Ảnh hưởng:** Chất lỏng mod #65+ chảy xuyên tường đặc vừa đặt, không giải phóng bộ nhớ khi unload chunk, và làm hỏng ánh xạ cache.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Gỡ giới hạn `< 64` trên `known_fluids` (hoặc lập chỉ mục phụ `(cx, sy, cz) -> Vec<u16>` các `fluid_id` đang cư trú để `patch_voxel`/`evict_section` luôn duyệt 100% section); chuẩn hóa `FFFluidUtils.sourceOf(fluid)` trong `putNonDisplacer`; đồng bộ hóa resize trong `FFFluidCaches`.

---

#### `TR-AUD-024` | `P1-High` | `Rust / Java PipesNPhysics`
- **File:Line & Symbol:**
  - `native/src/compat/pipes_solver.rs:187, 601, 624-686, 769-797` (`solve_network`)
  - `src/main/java/me/thanhtnt2/tickrust/compat/pipes/PipesSolverBridge.java:19-107` (`trySolveNetworkRust`)
- **Evidence / Corroboration:** Xác nhận 3 chiều từ `audit_p1_p2_rust [P1-15]`, `audit_p4a_compat_heavy [P1-12]`, và tái hiện trực tiếp trong `audit_sandbox_chaos [CHAOS-P1-05]` (Scenario 4).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. `pipes_solver.rs:779-784` chỉ kiểm tra `is_finite()` trên mảng **`heads[]`**, **hoàn toàn bỏ qua `flows[]` và `net_inflow[]`**!
  2. **Bằng chứng Chaos S4 & Mass-Scale Probe `5.3`:**
     - *Chaos S4 (`dt=1e200`):* `heads` vẫn hữu hạn (`[-3.33e199, +3.33e199]`), nhưng `net_inflow = q * dt` tràn thành **`[-Infinity, +Infinity]`** (cộng 2 nhánh `±Inf` sinh `NaN`), Rust vẫn trả **`Ok(2)`**!
     - *Mass-Scale Probe `5.3` (ở đúng bước tick chuẩn **`dt = 0.05`**):* **Exploit A** (`res != null = true`, `h0 = 1.47e+308`) làm rò **`flow0 = Infinity`**, **`netInflow0 = -Infinity`**; **Exploit B** (`crestH = 100`, `crestPos/crestFloor/primeAllowance = NaN`) trả `res != null = true` với **`crestBlocked = false`** — **`NaN` xuyên thủng hoàn toàn ngọn đồi cao 100 block!**
  3. Ngoài ra `L659` không từ chối `cap < 0.0` (phá đường chéo dương và nhánh cắt tỉa `comp_cap`) hay `floor.is_nan()`/`ceil.is_nan()`, và `L684` bỏ qua kiểm tra finiteness của `crest_floor`, `crest_pos`, `prime_allowance`. Phía Java (`PipesSolverBridge:80-106`) đóng gói thẳng `heads`/`flows`/`netInflow` vào `NetworkSolver.Result` với 0 kiểm tra `Double.isFinite`.
- **Ảnh hưởng:** Rò rỉ `±Infinity` / `NaN` vào thể tích chất lỏng của `PipesNPhysics` -> dupe chất lỏng vô hạn hoặc làm kẹt vĩnh viễn mạng ống/chunk.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Từ chối `cap < 0.0` và kiểm tra `.is_finite()` cho toàn bộ `floor`, `ceil`, `crest_floor`, `crest_pos`, `prime_allowance` ở đầu vào, và kiểm tra `flows.iter().all(|v| v.is_finite()) && net_inflow.iter().all(|v| v.is_finite())` ở `L780` (cùng kiểm tra phòng thủ `Double.isFinite` trong `PipesSolverBridge`).

---

#### `TR-AUD-025` | `P1-High` | `Rust PipesNPhysics`
- **File:Line & Symbol:** `native/src/compat/pipes_solver.rs:822-852` (`solve_sparse_cg`)
- **Evidence / Corroboration:** Xác minh trực tiếp trong `audit_p1_p2_rust [P1-08]`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  `let nnz = read_i32_le(input, 4) as usize;` biến `nnz == -1i32` thành `usize::MAX`. Trong `[profile.release]` (`overflow-checks = false`), `val_off = col_idx_off + nnz * 4` và `total_in = b_off + n * 8` bị wrap-around thành `24`, vượt qua kiểm tra `input.len() < total_in` (`L835`) và lao vào `Vec::with_capacity(usize::MAX)` (`L850`), kích hoạt panic `capacity_overflow` (`ERR_PANIC_CAUGHT` + tăng `PANIC_COUNT`) thay vì trả lỗi `ERR_INVALID_ARGUMENT`. Cũng thiếu kiểm tra biên trên của `nnz` và tính đơn điệu của `row_ptr`.
- **Ảnh hưởng:** Cho phép input sai định dạng kích hoạt panic và bộ đếm sự cố FFI (dù hiện đang là dead export — xem `TR-AUD-055`).
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Kiểm tra `n_i32 > 0 && n_i32 <= MAX_SPARSE_N as i32 && nnz_i32 > 0 && nnz_i32 <= (MAX_BRANCHES * 4) as i32` và dùng `checked_mul`/`checked_add` (hoặc xóa dead export `nativeCompatPipesSparseCg`).

---

#### `TR-AUD-026` | `P1-High` | `Rust Core & Compat Validation`
- **File:Line & Symbol:**
  - `native/src/core/explosion.rs:55-65, 94-99, 129` (`march_explosion_rays`)
  - `native/src/compat/floodfill3d.rs:19-29, 89, 134` (`run_floodfill_3d`)
  - `native/src/compat/hbm_nuke.rs:85, 102-104, 180-182, 238-240, 272` (`march_mk5_rays`, `march_vnt_rays`)
- **Evidence / Corroboration:** Xác minh trực tiếp trong `audit_p1_p2_rust [P1-09]`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. `explosion.rs:129` đóng gói tọa độ 8-bit/trục `(lx) | (ly << 8) | (lz << 16)` (tối đa `255`), nhưng `L55-65` chỉ kiểm tra `sx * sy * sz <= 262_144`, KHÔNG kiểm tra `sx, sy, sz <= 256` -> kích thước `(300, 1, 1)` tràn bit 8 của `lx` sang làm hỏng `ly`; `L97-99` trừ `bx - min_x` không chống tràn `i32`.
  2. `floodfill3d.rs:134` và `hbm_nuke.rs:272` đóng gói 10-bit/trục (tối đa `1023`) mà không kiểm tra `sx, sy, sz <= 1024`; `floodfill3d.rs:89` tính `rx*rx + ry*ry + rz*rz` tràn `i32` nếu chiều > `26,754`.
  3. `march_vnt_rays` (`hbm_nuke.rs:180`) không kiểm tra `ox/oy/oz.is_finite()`; `march_mk5_rays` (`L85`) cộng `start_ray + ray_count` không chống tràn `i32`.
- **Ảnh hưởng:** Tọa độ phá block / lấp đầy bị cắt bit và phá nhầm vị trí hoàn toàn khác trên các vùng biên dạng dẹt/dài.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Bắt buộc `sx, sy, sz <= 256` (`explosion.rs`) và `<= 1024` (`floodfill3d.rs`, `march_vnt_rays`), kiểm tra `ox/oy/oz.is_finite()`, dùng `checked_sub`/`i64` cho hiệu tọa độ và `saturating_add` cho `start_ray + ray_count`.

---

#### `TR-AUD-027` | `P1-High` | `Rust Compat Numerical Safety`
- **File:Line & Symbol:**
  - `native/src/compat/obb_voxel.rs:281-289, 518-520` (`create_collide_many`, `solve_swept_aabb_voxels`)
  - `native/src/compat/mek_heat.rs:37-43, 76-113` (`step_mek_heat`)
  - `native/src/compat/smog_stencil.rs:18-21, 43-49, 62-98` (`step_smog_2d`)
  - `native/src/compat/nr_dda.rs:46-47` (`batch_shielding_dda`)
- **Evidence / Corroboration:** Xác nhận 3 chiều từ `audit_sandbox_chaos [CHAOS-P1-08, P1-09, P1-10]` (Scenario 4), `audit_p1_p2_rust [P2-09]`, và `audit_p4a_compat_heavy [P2-11, P3-4]`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **`obb_voxel.rs` (`CHAOS-P1-10` — LIVE trong Create!):** `create_collide_many` chỉ kiểm tra `obb_c` và `mot`, **bỏ qua `obb_e`, ma trận xoay `m00..m22`, `max_up_step`, và tọa độ box** -> ma trận xoay `NaN` vẫn trả `rc=1` với phản hồi sai! `solve_swept_aabb_voxels` chỉ kiểm tra `min_x.is_finite()`, cho phép `min_y = NaN` rơi xuyên thẳng qua sàn đặc (`rc=1, dy=-1.0`).
  2. **`mek_heat.rs` (`CHAOS-P1-08`):** Nhiệt độ hữu hạn cực trị `(1e308, -1e308)` tràn `dt` thành `+Infinity` -> trả `Ok(2)` với `totalAdj = +Inf, t1 = +Inf`; `.max(0.0)` bỏ lọt `+Inf` trong `inv_cap`/`inv_cond`/`inv_ins` gây `0.0 * (+Inf) = NaN`.
  3. **`smog_stencil.rs` (`CHAOS-P1-09`):** `+Infinity` ở ô 0 lây lan `+Infinity` sang ô sạch; `rain_decay = NaN` đi qua `.clamp(0.0, 1.0)` vẫn là `NaN` và **xóa trắng 100% khói bụi về `0.0`**; `cx = i32::MAX` tràn `cx + 1` thành `i32::MIN` **dịch chuyển tức thời `37.50` khói bụi sang đầu kia bản đồ**!
  4. **`nr_dda.rs`:** `.max(0.0)` cho phép `+Inf` trong `lut_x`/`lut_n` sinh `NaN`.
- **Ảnh hưởng:** Vật thể Create/Sable rơi xuyên sàn hoặc văng ra vô cực khi gặp trạng thái `NaN`; hỏng dữ liệu vật lý nhiệt/khói bụi/phóng xạ.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Kiểm tra `.is_finite()` toàn bộ tham số đầu vào VÀ đầu ra trên cả 4 kernel (trả lỗi `ERR_INVALID_ARGUMENT`/`ERR_CONVERGENCE_OR_SOLVER` để Java fallback), và dùng `checked_add` cho tọa độ hàng xóm `(cx ± 1, cz ± 1)` trong `smog_stencil.rs`.

---

#### `TR-AUD-028` | `P1-High` | `Rust HBM Net Conservation`
- **File:Line & Symbol:** `native/src/compat/hbm_net.rs:22-50` (`solve_debit_batch`)
- **Evidence / Corroboration:** Xác nhận kép từ `audit_p1_p2_rust [P1-14]` và tái hiện trực tiếp ở `audit_sandbox_chaos [CHAOS-P1-06]` (Scenario 4).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Dupe 200% năng lượng:** Khi `sum(weights) > totalWeight` (ví dụ tràn `long` phía Java: `w0 = w1 = Long.MAX_VALUE, totalWeight = Long.MAX_VALUE, supply = 10000`), vòng lặp đầu không kẹp tổng đã phát (`distributed`) với `total_to_distribute`, trả về **`d0 = 10000, d1 = 10000 (tổng = 20000)`** từ nguồn chỉ có `10000`!
  2. **Rò dữ liệu cũ trong buffer pool:** Khi `totalToDistribute <= 0 || totalWeight <= 0`, `L22-24` trả `Ok(0)` mà **không xóa `out_debits` về 0** -> dữ liệu rác `999999` từ lời gọi trước vẫn nằm nguyên trong buffer mượn từ `DirectBufferPool`!
- **Ảnh hưởng:** Nguy cơ dupe 2x tài nguyên và ghi nhầm giá trị cũ nếu kernel này được nối vào production (hiện đang là dead export — `TR-AUD-055`).
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Xóa `out_debits[..needed_out].fill(0)` trước khi trả sớm `Ok(0)`, kẹp mỗi `debit` theo `remaining = total_to_distribute - distributed` — hoặc xóa bỏ dead kernel `hbm_net.rs`.

---

#### `TR-AUD-029` | `P1-High` | `Rust / Java Core Tracker`
- **File:Line & Symbol:** `native/src/core/tracker.rs:54-67` (`diff_tracker_visibility`), `src/main/java/me/thanhtnt2/tickrust/core/CoreTrackerDiffEngine.java:193-252` (`computeVisibilityDeltasJava`)
- **Evidence / Corroboration:** Xác minh trực tiếp trong `audit_p1_p2_rust [P1-10]`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  Khi số thay đổi hiển thị `K + 1` vượt sức chứa `K` của `out_deltas` (ví dụ người chơi teleport vào trang trại mob), cả Rust và Java đều **đột biến `bitset_buf` / `prevBitset` ngay tại chỗ** cho `K` phần tử đầu trước khi phần tử thứ `K+1` trả về `ERR_OUTPUT_CAPACITY (-4)`. Khi `CoreTrackerDiffEngine:193` thấy `-4`, nó bỏ qua việc chép `bb` từ Rust **nhưng lại rơi xuống gọi `computeVisibilityDeltasJava` (`L205`)**, hàm này tiếp tục **phá hỏng `prevBitset` của Java tại chỗ** trước khi cũng trả `-4`!
- **Ảnh hưởng:** Mọi lần thử lại với buffer lớn hơn đều mất vĩnh viễn `K` thay đổi hiển thị đầu -> thực thể kẹt tàng hình/ghost (hiện chưa được nối trong prod — xem `TR-AUD-055`).
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Hoặc chỉ commit cập nhật `bitset_buf` khi toàn bộ diff vừa vặn, hoặc trả số delta đã ghi `max_deltas` để caller tiếp tục ở lượt sau (hoặc gỡ bỏ dead export).

---

#### `TR-AUD-030` | `P1-High` | `Core C1 VoxelGrid Concurrency`
- **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/core/CoreVoxelGridBridge.java:76, 133-135, 486-504` (`stateCodeLut`, `invalidateStateLut`, `encodeStateFast`)
- **Evidence / Corroboration:** Xác minh trực tiếp trong `audit_p1_p2_rust [P1-13]`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  `stateCodeLut` là mảng `byte[]` không `volatile`. Khi mở rộng (`L495-498`): `grown = Arrays.copyOf(...); Arrays.fill(grown, oldLen, newLen, LUT_UNKNOWN); stateCodeLut = grown;`. Không có rào chắn `volatile`, Java Memory Model cho phép luồng khác quan sát thấy tham chiếu `grown` mới trước khi `Arrays.fill(..., LUT_UNKNOWN = -1)` hoàn tất -> đọc phải giá trị mặc định **`0` (`VOXEL_OPEN` = KHÔNG KHÍ)** cho các block đặc của mod!
- **Ảnh hưởng:** Block đặc có thể bị đánh dấu nhầm là không khí trong LUT cho cả A\* lẫn LOS.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Khai báo `private static volatile byte[] stateCodeLut` và đồng bộ hóa khối resize bằng `synchronized (STATE_LUT_LOCK)` trước khi gán `volatile`.

---

#### `TR-AUD-031` | `P1-High` | `Core C1 A* Pathfinding`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreVoxelGridBridge.java:508-558` (`classifyStateSlow`)
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreAStarEngine.java:44-144` (`tryFindPath`)
  - `src/main/java/me/thanhtnt2/tickrust/mixin/core/PathFinderMixin.java:31-53`
  - `native/src/core/voxel_grid.rs:464-991` (`solve_astar_grid`, `eval_standable`)
- **Evidence / Corroboration:** Xác nhận kép từ `audit_p3_core [P1-01]` (đối chiếu `WalkNodeEvaluator.java`, `PathFinder.java`, `BaseRailBlock.java`, `IBlockExtension.java`, `Mob.java`) và `audit_p1_p2_rust [P2-05]`. **BẬT MẶC ĐỊNH**.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Phá hỏng rào chắn đường ray Vanilla:** `BaseRailBlock` có hình va chạm rỗng và `isPathfindable(LAND) == true`, nên `classifyStateSlow` mã hóa mọi loại Rail thành **`VOXEL_OPEN (0)`**! Trong Vanilla, `WalkNodeEvaluator` trả `UNPASSABLE_RAIL (-1.0F)` -> với TickRust, **mob đi thẳng qua bẫy/hàng rào đường ray!**
  2. **Thiếu quét 26 ô nguy hiểm xung quanh (`checkNeighbourBlocks`):** Rust `eval_standable` không gán malus `DANGER_FIRE` / `DANGER_OTHER` / `WATER_BORDER` -> mob đi sát mép dung nham, lửa, xương rồng và bị đẩy rơi vào.
  3. **Bỏ qua NeoForge `IBlockExtension.getBlockPathType` & `isBurning`, và `Mob.getMaxFallDistance()`:** Mã hóa cứng rơi tối đa `1..=3` block (`voxel_grid.rs:685`) bất chấp máu/loài mob -> mob yếu máu hoặc mod mob có `maxFallDistance < 3` tự nhảy vực chết.
  4. **Lệch 1 đơn vị Hitbox (`L62`):** Cho phép `bbWidth == 1.0f` (Vanilla rộng 2 ô) và `bbHeight == 2.05f` (Vanilla cao 3 ô) chạy trên hành lang 1×2 -> mob kẹt cứng trong tường!
  5. **Thiếu `accuracy` & Partial Path -> Chạy A\* gấp đôi (Double-Work):** `voxel_grid.rs:569,810` trả `-1` nếu không chạm đúng đích `(dx_t, dy_t, dz_t)` thay vì trả đường đi gần nhất (`best_h`) như Vanilla -> mọi đích không tới được hoặc `accuracy >= 1` (dân làng tìm giường/bàn nghề) đều tốn trọn 1 lượt Rust A\* (tải tới 16 section!) **VÀ SAU ĐÓ** rơi về chạy lại trọn 1 lượt Vanilla Java `PathFinder`! (Spark `aq3DM173ln` chứng minh ~97% thời gian `PathFinder` vẫn rơi về Vanilla!)
  6. Ngoài ra: dùng `mob.blockPosition()` thay `WalkNodeEvaluator.getStart()`, luôn gán `Node.type = WALKABLE` kể cả dưới nước, và dùng khoảng cách Chebyshev thay Manhattan cho `accuracy`. *(Xác nhận Thực nghiệm Vòng 2 — `audit_mass_scale_sim` Probes `1.3`, `1.5`, `1.6/1.7` & `1D-10k`: Probe `1.3` đi sát mép dung nham **`adjLava = 9`** vs `0` ở Vanilla; Probe `1.5` mob máu yếu `maxFallDistance = 1` vẫn **`canReach = true`** nhảy vực chết 3 block; Probes `1.6/1.7` hộp kẹt & Cửa/Hàng rào/Slab đều trả `null` đẩy `1B-fb` tụt còn `1.24×`; ở `1D-10k` [1,000 path/tick] vẫn **`FAIL (TPS/STABILITY)`** với `102.048 ms` mean / `149.685 ms` P95 = `9.80 / 6.68 TPS`. Xem thêm lỗi đi trên không khí mặt nước & ngưỡng `FOLLOW_RANGE` tại **`TR-AUD-100`**.)*
- **Ảnh hưởng:** Hỏng hàng rào ray/mob farm, mob lao vào dung nham/vực/kẹt tường, và đốt gấp đôi CPU trên các đích bị chắn.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Phân loại `BaseRailBlock`, `FENCES`, `WALLS`, `TRAPDOORS`, `CAMPFIRES`, `getBlockPathType != null`, `isBurning` thành `VOXEL_NON_FULL_FALLBACK`/`VOXEL_DANGER`; siết ngưỡng `bbWidth < 1.0f && bbHeight < 2.0f`; truyền `accuracy` (Manhattan) + `maxFallDistance` vào Rust; trả partial best-effort path; và nâng cấp lên Flat-Window Bidirectional A\* (Đề xuất P2).

---

#### `TR-AUD-032` | `P1-High` | `Core C3 LOS & Ecosystem`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreSymmetricLosCache.java:54-127`
  - `src/main/java/me/thanhtnt2/tickrust/mixin/core/SensingMixin.java:33-78`
  - `src/main/java/me/thanhtnt2/tickrust/mixin/core/LivingEntityLosMixin.java:15-30`
- **Evidence / Corroboration:** Xác nhận kép từ `audit_p3_core [P1-02]` (đối chiếu `LivingEntity`, `Sensing`, `Ravager`) và `audit_p5_p7_eco_tests [P1-09]` (`javap` trên `improvedmobs-1.16.1`, `sable-2.0.6`). **BẬT MẶC ĐỊNH**.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Cache LOS cũ trong cùng tick -> Bắn/Aggro xuyên tường:** `CoreSymmetricLosCache` lưu `(minId, maxId)` trọn 1 tick mà **không đăng ký `BlockChangeListener` và không kiểm tra dịch chuyển/teleport** -> Mob A thấy Mob B đầu tick; người chơi đặt tường/đóng cửa hoặc B teleport ra sau tường; Mob B kiểm tra LOS cuối tick nhận ngay `VISIBLE` giả!
  2. **Bất đối xứng khi ghi đè `hasLineOfSight`:** `Ravager` bị choáng (`stunnedTick > 0`) hoặc mob mod có X-Ray/mù vẫn bị lưu chung khóa đối xứng `(A, B)`, làm hỏng tầm nhìn của đối phương.
  3. **Bỏ qua `Level.clip` (Sable SubLevels) & Phá `ImprovedMobs` Extended LOS:** `LivingEntityLosMixin` chạy thẳng Rust DDA trên thế giới chính tại `HEAD` -> mob nhìn xuyên tàu/SubLevel của Sable; và với `improvedmobs` (có trong cả `ntm` & `ihp3`), `LivingEntityLosMixin` bỏ qua `@ModifyArg` `SeeThroughContext` và làm cờ `improvedMobs$extended_los` bị kẹt `true` mãi! Đồng thời `SensingMixin` và `EntitySensingMixin` cùng priority `1000` gây tranh chấp thứ tự.
  4. Block nhạy ngữ cảnh (một chiều/lọc thực thể) không gắn `.dynamicShape()` bị mã hóa sai vĩnh viễn trong `stateCodeLut`, và `SensingMixin.tickrust$skipStore` không an toàn nếu gọi lồng nhau.
- **Ảnh hưởng:** Mob bắn xuyên tường vừa dựng, nhìn xuyên tàu Sable, và hỏng hoàn toàn tính năng nhìn xuyên/đào tường của `ImprovedMobs`.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Gắn `BlockChangeListener` tăng `generation` + lưu tọa độ lượng tử hóa của 2 thực thể để tự hủy khi di chuyển; chỉ cache cho lớp không override `hasLineOfSight`; nâng `SensingMixin` lên `priority = 1100`; và bỏ qua fast-path khi có `sable` SubLevel hoặc `improvedmobs` bật extended LOS.

---

#### `TR-AUD-033` | `P1-High` | `Core C2 Item/XP Merge & Ecosystem`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreEntitySpatialEngine.java:440-487, 574-777`
  - `src/main/java/me/thanhtnt2/tickrust/mixin/core/ItemEntityMergeMixin.java:14-44`
  - `src/main/java/me/thanhtnt2/tickrust/mixin/core/ExperienceOrbMergeMixin.java:17-54`
  - `native/src/core/spatial.rs:585-632`
- **Evidence / Corroboration:** Xác nhận kép từ `audit_p3_core [P1-03]` (đối chiếu `ItemEntity.java:254-258`) và `audit_p5_p7_eco_tests [P1-08]` (`javap` trên `getittogetherdrops-1.4.jar` có mặt ở **cả 3 instances**). **BẬT MẶC ĐỊNH**.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Sụp đổ topo hình sao trên stack bằng nhau (hiệu suất 1/99!):** Rust xuất các cặp `(0, 1), (0, 2), ..., (0, 63)` chung `dst = 0`. Khi 64 item đơn (`count = 1`) rớt ra, cặp đầu `(0, 1)` gọi `dst.tryToMerge(src)`: vì `src.count (1) < dst.count (1)` là `false`, Vanilla gộp `item[0]` VÀO `item[1]` rồi **xóa `item[0]` (`discard()`)**! Toàn bộ 62 cặp còn lại `(0, 2)..(0, 63)` thấy `dst.isRemoved() == true` nên bị hủy bỏ, trong khi `item[1]` lại bị đưa vào `handledItemIds` nên bị chặn luôn `mergeWithNeighbours()` Vanilla!
  2. **Ép gộp lớp con mod & chunk không tick:** Kiểm tra `e instanceof ItemEntity` / `ExperienceOrb` bắt nhầm cả item phóng xạ/nổ/quest của mod và chạy ở `LevelTickEvent.Pre` trước `tick()` của chúng; duyệt `level.getAllEntities()` không kiểm tra `isPositionEntityTicking()` -> gộp cả item ở chunk đóng băng ngoài biên.
  3. **Bỏ qua hoàn toàn `GetItTogetherDrops` trên cả 3 modpack:** `CoreEntitySpatialEngine` chỉ đọc bán kính của `ServerCore`, bỏ qua hoàn toàn `GetItTogetherDropsConfig.radius`/`checkY` và các tag `IGNORED`/`DO_NOT_COMBINE` -> ép gộp cả vật phẩm cấm gộp! *(Xác nhận Vòng 2 — `audit_mass_scale_sim` Probe `2.6`: thả `64 × 1` kim cương cùng cỡ + 2 item đổi tên `DataComponents`, Vanilla còn `aliveStacks = 1`, nhưng TickRust để lại **`aliveStacks = 63`**, `handledSkipped = 1` -> `FAIL`!)*
- **Ảnh hưởng:** Gộp vật phẩm farm rơi gần như vô tác dụng trên các stack cùng cỡ, phá hỏng quy tắc `GetItTogetherDrops` và lớp con `ItemEntity` của mod.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Đứng xuống (`standDownIfModLoaded = "getittogetherdrops"`) tương tự `Clumps` (hoặc phản chiếu config/tag của nó); theo dõi đại diện còn sống `clusterHead[dstIdx] = srcIdx` khi `dst` bị `discard()`; và giới hạn chặt `e.getClass() == ItemEntity.class` + `isPositionEntityTicking()`.

---

#### `TR-AUD-034` | `P1-High` | `Core C8 PotentialCalculator`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/core/CorePotentialEngine.java:30-79`
  - `src/main/java/me/thanhtnt2/tickrust/mixin/core/PotentialCalculatorMixin.java:17-61`
  - `native/src/core/potential.rs:30-35, 45-57`
- **Evidence / Corroboration:** Xác nhận kép từ `audit_p3_core [P1-04]` (đối chiếu `PotentialCalculator.java:39-42`) và `audit_p5_p7_eco_tests [P2-03]`. **BẬT MẶC ĐỊNH**.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Sai công thức Vanilla tại `distSq == 0.0`:** Vanilla `PointCharge.getPotentialChange` trả về **`Double.POSITIVE_INFINITY`** khi `distSq == 0.0`. Cả Java (`CorePotentialEngine.java:76`) lẫn Rust (`potential.rs:30-31`) đều cộng giá trị hữu hạn **`c`** (ngay cả unit test Rust `L45-57` cũng kiểm chứng giá trị sai `12.0`!). Hậu quả: tại các biome dùng ngân sách tiềm năng spawn (Soul Sand Valley, Warped Forest, Nether Fortress), kiểm tra vị trí trùng `BlockPos` mob hiện có trả về năng lượng hữu hạn thay vì `+Infinity`, vượt trần mật độ spawn Vanilla!
  2. **Vi phạm True-Disable (`PotentialCalculatorMixin:20,25-40`):** Luôn cấp phát `new double[32]` và sao chép mảng trên mọi `addCharge()` ngay cả khi `CORE_POTENTIAL_SIMD = false` hoặc `masterEnabled = false`.
- **Ảnh hưởng:** Phá luật giới hạn mật độ mob ở Nether và lãng phí bộ nhớ khi module đã tắt.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Đổi nhánh `distSq == 0.0` thành cộng `+Infinity` (bảo toàn dấu của `charge`) ở cả Rust lẫn Java và sửa unit test; kiểm tra `RuntimeFlags.isEnabled(CORE_POTENTIAL_SIMD)` + cấp phát lười `tickrust$flatCharges` trong `PotentialCalculatorMixin`.

---

#### `TR-AUD-035` | `P1-High` | `Core Adaptive Governor`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/mixin/core/GovernorEntityMixin.java:13-22` (`tickrust$governEntityTick`)
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreMsptGovernor.java:165-188` (`shouldTickEntity`)
- **Evidence / Corroboration:** Xác minh trực tiếp đối chiếu `ServerLevel.java:769-785` (`neoforge-21.1.268-sources.jar`) trong `audit_p3_core [P1-05]`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. `GovernorEntityMixin` dùng `@WrapWithCondition` chỉ chặn đúng lời gọi `p_entity.tick()` bên trong `ServerLevel.tickNonPassenger`, để mặc `p_entity.setOldPosAndRot()`, **`p_entity.tickCount++`**, `EventHooks.fireEntityTickPre/Post`, và `tickPassenger` vẫn chạy mọi tick!
  2. **Cộng hưởng đồng dư làm chết hẳn logic định kỳ (0% thực thi!):** Khi `stride` là số chẵn (`2, 4, 6, 8`), hiệu `(serverTickCount - p_entity.tickCount)` là hằng số! Với 50% thực thể (khi `stride=2`) hoặc 75% (khi `stride=4`), `p_entity.tickCount` **KHÔNG BAO GIỜ chia hết cho 2, 4, 20 hay 40** vào các tick mà `tick()` được phép chạy -> mọi cơ chế định kỳ (`ItemEntity` merge `%2`/`%40`, `ExperienceOrb` `%20`, AI sensor, cooldown mod) tụt từ `1/stride` xuống **0% hoàn toàn**!
  3. Sự kiện `EntityTickEvent.Pre/Post` vẫn bắn liên tục khi `tick()` bị bỏ qua (đốt CPU mod lúc server đang lag và phá bất biến sự kiện), đồng thời `setOldPosAndRot()` làm giật nội suy vị trí trên client.
- **Ảnh hưởng:** Khi bật Governor, một nửa đến 3/4 số sinh vật/item bị liệt hoàn toàn các chu kỳ định kỳ và làm lệch nội suy chuyển động.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Đổi sang `@Inject(method = "tickNonPassenger", at = @At("HEAD"), cancellable = true)` (sau khi đảm bảo không có hành khách `Player`) để bỏ qua đồng bộ cả `setOldPosAndRot`, `tickCount++`, `EntityTickEvent.Pre/Post`, và `tickPassenger`.

---

#### `TR-AUD-036` | `P1-High` | `Core C7 Neighbor Coalescer`
- **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/mixin/core/CollectingNeighborUpdaterMixin.java:25-145`
- **Evidence / Corroboration:** Xác minh trực tiếp đối chiếu `CollectingNeighborUpdater.java:28-155` trong `audit_p3_core [P1-06]`. **BẬT MẶC ĐỊNH (`CORE_NEIGHBOR_COALESCER = true`)**.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Kiểm tra sai khối nguồn & bỏ sót hàng loạt khối Redstone cốt lõi:** `tickrust$isSensitiveRedstone` (`L131-136`) chỉ miễn trừ 4 lớp (`RedStoneWireBlock`, `DiodeBlock`, `ObserverBlock`, `PistonBaseBlock`), bỏ sót hoàn toàn `PistonHeadBlock`, `MovingPistonBlock` (0-tick piston!), `RedstoneTorchBlock`, `BaseRailBlock` (instant rail wire/BUD!), `PoweredBlock`, `LeverBlock`, `ButtonBlock`, `BasePressurePlateBlock`, `TargetBlock`, `SculkSensorBlock`, `CrafterBlock`, `CopperBulbBlock`, `Dropper`/`Dispenser`/`Hopper`, khối dẫn điện rắn (`Stone`/`Wool`), và toàn bộ khối redstone/ống của mod!
  2. **Rơi xung 0-tick & Observer `shapeUpdate`:** Nếu khối nguồn đổi `A -> B -> A` trong cùng tầng cascade, cập nhật thứ hai trùng khóa bị **nuốt mất**; tương tự `shapeUpdate` chỉ miễn trừ theo khối *láng giềng* thay vì kiểm tra xem khối *nhận tại `pos`* có phải `ObserverBlock` hay không (Observer nhận `shapeUpdate` từ Lá cây, Note Block, Hàng rào, Nước, Cửa sập!).
  3. **Trùng bit & va chạm băm 64-bit không đối chiếu:** Dòng `98` tính `(direction << 24) ^ (flags << 16) ^ (recursionLevel << 8) ^ stateId` — trong modpack, `stateId` thường đạt `10,000–100,000+` (> 256), trực tiếp XOR đè lên `recursionLevel` và `flags`! Dòng `50, 70` dùng `System.identityHashCode(sourceBlock)` và chỉ lưu mã băm 64-bit vào `LongOpenHashSet` không kiểm tra bằng nhau -> va chạm băm âm thầm nuốt neighbor update hợp lệ!
- **Ảnh hưởng:** Phá hỏng mạch 0-tick piston, instant rail wire, Observer đọc lá/hàng rào/note block, và mạch redstone/mod phức tạp.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Không bao giờ khử trùng lặp khi khối *đích tại `pos`* là khối redstone/Observer/rail/piston/BlockEntity; dùng khóa cấu trúc chính xác (dùng `Block.getId` không chồng bit + lưu cặp chính xác thay vì chỉ hash 64-bit); và xóa `tickrust$layerDedup` tại đúng điểm chuyển tầng `addedThisLayer.clear()` + trong `finally`.

---

#### `TR-AUD-037` | `P1-High` | `Core C4 ServerEntity Coalesce`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/mixin/core/ServerEntityCoalesceMixin.java:40-57`
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreTrackerDiffEngine.java:99-136` (`shouldCoalesceServerEntity`)
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreMsptGovernor.java:64-95`
- **Evidence / Corroboration:** Xác nhận kép từ `audit_p3_core [P1-07]` (`ServerEntity.java:86-227`) và `audit_p5_p7_eco_tests [P2-05]` (`sable`, `draconicevolution`). **BẬT MẶC ĐỊNH** (kích khi `EWMA >= 32ms`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Rơi gói dừng vận tốc bằng 0 (`ClientboundSetEntityMotionPacket(0,0,0)`):** Khi thực thể đang di chuyển đột ngột dừng lại, `vel^2 == 0 < 0.0025` (`L117`) -> `ServerEntityCoalesceMixin` hủy `sendChanges()` -> client không nhận gói dừng và tiếp tục ngoại suy thực thể trượt xuyên tường!
  2. **Bỏ lỡ dịch chuyển không vận tốc, Sable SubLevels & Camera Spectator:** Thực thể di chuyển bằng `setPos`/`moveTo` không gán `deltaMovement` (Create contraption xoay, tên lửa HBM không kế thừa `Projectile`, thực thể đứng trên Sable SubLevel >48 block) bị nuốt gói đồng bộ (đồng thời bỏ qua mixin sticking/rotation của Sable trên `ServerEntity.sendChanges`); `teleportDelay` không tăng khi bị hủy; và khoảng cách kiểm tra dùng `sp.getX/Z` bỏ qua `sp.getCamera()` khi Spectator đang xem qua thực thể ở xa.
  3. **Tự tắt âm thầm khi `telemetryEnabled == false`:** Khi tắt telemetry và Governor OFF (mặc định), `CoreMsptGovernor.onServerTickPre:66` đặt `tickStartNs = 0L`, giữ `currentEwmaMspt() == 0.0` vĩnh viễn -> vô hiệu hóa toàn bộ coalescing ngay cả ở 100ms MSPT. *(Xác nhận Vòng 2 — `audit_mass_scale_sim` Probe `3.5`: khi `ewma >= 32 ms`, `Projectile` trả `false` đúng, nhưng **`FarMob(0.98 b/s) = true`** và **`FarMobStop(v=0) = true`** làm rơi gói dừng hẳn -> `FAIL`!)*
- **Ảnh hưởng:** Thực thể trượt xuyên tường, lệch vị trí trên tàu Sable/Create ở xa, giật hình khi dùng Spectator camera.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  `@Shadow` `lastSentMovement` và `positionCodec` để không bao giờ coalesce nếu `deltaMovement.distanceToSqr(lastSentMovement) > 1e-7` hoặc `positionCodec.delta(...) >= 7.629e-6`; kiểm tra `sp.getCamera()`; bỏ qua nếu đang theo dõi bởi Sable SubLevel; và duy trì EWMA MSPT nhẹ độc lập với `telemetryEnabled`.

---

#### `TR-AUD-038` | `P1-High` | `Config / Concurrency`
- **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/config/RuntimeFlags.java:29, 129-135, 269-279` (`MODULE_FLAGS`, `isEnabled`, `setModuleEnabled`)
- **Evidence / Corroboration:** Xác minh trực tiếp trong `audit_p5_p7_eco_tests [P1-05]`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  `MODULE_FLAGS` được khai báo là `private static final boolean[]` thường (phần tử mảng Java **không** có ngữ nghĩa `volatile`). `setModuleEnabled(id, false)` ghi `MODULE_FLAGS[ord] = enabled;` dưới `synchronized(RuntimeFlags.class)` mà không chạm biến `volatile` nào, trong khi luồng đọc nóng `isEnabled(id)` (`L129-131`) không đồng bộ -> **không tồn tại cạnh happens-before theo JMM** giữa YACL `Render thread` / NightConfig thread và `"Server thread"`! C2 JIT được phép nâng (hoist) giá trị cũ `true` vô thời hạn.
- **Ảnh hưởng:** Phá vỡ cam kết True-Disable tức thời ở Layer 2 khi tắt riêng lẻ từng module trên runtime.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Thay `boolean[] MODULE_FLAGS` bằng `AtomicBooleanArray` hoặc `VarHandle` (`arrayElementVarHandle(boolean[].class)` với `getAcquire`/`setRelease`) hoặc copy-on-write `private static volatile boolean[] moduleFlags`.

---

#### `TR-AUD-039` | `P1-High` | `Architecture / Classloading`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/TickRust.java:4-8, 134, 147, 158, 167, 203-207`
  - `src/main/java/me/thanhtnt2/tickrust/compat/hbm/HbmCompatBootstrap.java:28-30`
- **Evidence / Corroboration:** Xác minh bytecode trên 192 `.class` trong `audit_p5_p7_eco_tests [P1-06]`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  Vi phạm trực tiếp quy tắc `AGENTS.md` §2 (*"`.compat.<mod>` classes MUST NEVER be eagerly class-loaded when `<mod>` is absent"*): `TickRust.java` import trực tiếp và gọi 5 lớp `.compat.*` (`FFRustWorldBridge`, `FFFluidCaches`, `SableIdleCaches`, `CreateOxidizedCache`, `HbmCompatBootstrap -> HbmFastCaches` trước kiểm tra `isLoaded("hbm")` ở `L32`) ngay cả trên các server **KHÔNG cài** `flowing_fluids`, `sable`, `createoxidized`, hay `hbm`! Phân tích constant-pool cho thấy `FFFluidCaches`, `FFRustWorldBridge`, và `HbmFastCaches` mang tham chiếu bytecode trực tiếp tới `traben/flowing_fluids/*` và `com/hbm/*` (hiện chỉ thoát `NoClassDefFoundError` nhờ chưa gọi tới các nhánh đó, nhưng bất kỳ chỉnh sửa field/signature nào cũng làm crash ngay mọi server không cài mod đó; ngoài ra `HbmFastCaches.<clinit>` chạy lúc `ServerStoppingEvent` còn đăng ký lại unload hook gây `clearAll()` 2 lần).
- **Ảnh hưởng:** Lãng phí bộ nhớ khởi tạo `IdentityHashMap` thừa trên server không cài mod và rủi ro crash `NoClassDefFoundError` cực cao trong các bản cập nhật sau.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Gỡ toàn bộ lệnh gọi `.compat.*` trực tiếp khỏi `TickRust.java`; để mỗi lớp compat tự đăng ký vào `TickRust.register*Hook(...)` bên trong `<clinit>` của chính nó (chỉ chạy khi Mixin tương ứng thực sự được nạp!), và đưa `HbmFastCaches.clearAll()` vào trong `if (list.isLoaded("hbm"))`.

---

#### `TR-AUD-040` | `P1-High` | `Memory Leaks (WeakHashMap Cycles)`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreEntitySpatialEngine.java:54-57, 114-116, 399-401, 440-487` (`LEVELS`, `lastSnap`, `scratchEntities`, `scratchItems`, `scratchXp`)
  - `src/main/java/me/thanhtnt2/tickrust/compat/world/CableFacadesCache.java:22-25, 70-95, 165-173` (`BY_DATA`, `lastIndex`, `CachedIndex.savedData`)
- **Evidence / Corroboration:** Xác nhận 3 chiều từ `audit_p5_p7_eco_tests [P1-03, P1-04]`, `audit_p3_core [P2-05]`, và `audit_p4b_compat_rest [F-P1-04]`.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **`CoreEntitySpatialEngine.LEVELS` (`WeakHashMap<ServerLevel, LevelSpatialSnapshot>`):** `rebuild()` nạp đầy `scratchEntities`, `scratchItems`, `scratchXp` bằng tham chiếu mạnh tới `Entity` nhưng **không bao giờ `.clear()` 3 list này sau khi kết thúc**! Mỗi `Entity` giữ tham chiếu mạnh `Entity.level` ngược về khóa `ServerLevel` -> tạo **vòng tham chiếu mạnh Value -> Key** khiến `WeakHashMap` không bao giờ GC được `ServerLevel` (đặc biệt các SubLevel động/giả), đồng thời khi người chơi cuối cùng rời dimension (`L114` thoát sớm), toàn bộ thực thể chết/unload của tick cuối bị ghim chết trong RAM (cả qua static `lastSnap`).
  2. **`CableFacadesCache.BY_DATA` (`WeakHashMap<CableFacadeSavedData, CachedIndex>`):** `CachedIndex` (`L166`) lưu trực tiếp `final CableFacadeSavedData savedData;` — tham chiếu mạnh ngược về chính khóa của `WeakHashMap`! Khi `registerIfAbsent` (`L82-91`) ghi đè `BY_LEVEL.put(level, created)` cho một `SavedData` mới, nó **không xóa `existing.savedData` khỏi `BY_DATA`**, làm rò rỉ vĩnh viễn đối tượng cũ và toàn bộ `LevelFacadeMap`! Static `lastIndex` (`L25`) cũng ghim mạnh `savedData` sau khi `lastLevelRef` hết hạn.
- **Ảnh hưởng:** Rò rỉ RAM nghiêm trọng (ghim toàn bộ `ServerLevel` / `Entity` / `LevelFacadeMap` không thể GC) qua các lần chuyển chiều/tải lại thế giới trên laptop 8 GB RAM.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Gọi `scratchEntities.clear(); scratchItems.clear(); scratchXp.clear();` trong khối `finally` ở cuối `LevelSpatialSnapshot.rebuild()`; đổi `CachedIndex.savedData` thành `WeakReference<CableFacadeSavedData>`, xóa `existing.savedData` khỏi `BY_DATA` trước khi thay thế, và bọc `lastIndex`/`lastSnap` bằng `WeakReference` hoặc cặp record `volatile`.

---

#### `TR-AUD-041` | `P1-High` | `Compat HBM Radiation`
- **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/compat/hbm/HbmRustRadiationBackend.java:271-310` (`tickServer`)
- **Evidence / Corroboration:** Xác minh qua `javap` trên `RadiationSystemNT.tickServer` trong HBM 1.0.8 (`audit_p4a_compat_heavy [P1-1]`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  Khi `HbmRustRadiationBackend` được cài đặt, `RadiationSystemNT.tickServer` của HBM trả về sớm sau khi gọi `backend.tickServer(level)`. TickRust không kiểm tra `GeneralConfig.enableRads` (nên tắt phóng xạ trong config HBM bị vô hiệu!) và không bao giờ gọi `RadiationWorldHandler.handleWorldDestruction(level)` (`WorldDataMaps.RADIATION_DECAY`: cỏ chết thành dead grass, lá cây rụng do bụi phóng xạ).
- **Ảnh hưởng:** Mất hiệu ứng tàn phá môi trường của bụi phóng xạ HBM và phá hỏng tùy chọn tắt phóng xạ của HBM.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Kiểm tra `GeneralConfig.enableRads` ở đầu `tickServer` và gọi `RadiationWorldHandler.handleWorldDestruction(level)` đúng chu kỳ của `RadiationSystemNT`.

---

#### `TR-AUD-042` | `P1-High` | `Compat HBM Persistence`
- **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/mixin/compat/hbm/TileEntityLoadedBaseMixin.java:34, 49-74` (`tickrust$pooledZeroAllocPack`)
- **Evidence / Corroboration:** Xác minh trực tiếp qua `javap -p -c` trên `TileEntityLoadedBase.networkPackNT` của HBM 1.0.8 (`audit_p4a_compat_heavy [P1-2]`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. Máy HBM thay đổi trạng thái (năng lượng/chất lỏng/tiến độ) ở tick `T` mà `floorMod(gameTime + pos.hashCode(), 100) != 0` và `hasDataChanged == false` (`hash != lastPackedBufHash`).
  2. `TileEntityLoadedBaseMixin` bỏ qua `L63-71`, **gán ngay `this.tickrust$lastSavedHash = hash;` tại dòng `72`**, rồi rơi xuống `networkPackNT(save)` gốc của HBM.
  3. Trong `networkPackNT` gốc (bytecode `57`), vì `floorMod != 0`, HBM **bỏ qua `this.setChanged()`** (chỉ cập nhật `lastPackedBufHash = hash`).
  4. Đến tick thứ 100 (`floorMod == 0`), `hash == lastPackedBufHash` nhảy vào `L63-70`, nhưng `this.tickrust$lastSavedHash != hash` (`L64`) lúc này đã là **`false`** (vì bị ghi đè sớm tại dòng 72 ở tick `T`!) -> **`this.setChanged()` KHÔNG BAO GIỜ ĐƯỢC GỌI!**
  5. Ngoài ra ở nhánh `!watched` (`L50-55`), `lastPackedBufHash` không bao giờ cập nhật -> máy trong chunkload không có người chơi đứng cạnh cũng không bao giờ gọi `setChanged()`; và trì hoãn 100 tick (5 giây) gây mất dữ liệu khi crash.
- **Ảnh hưởng:** Khi chunk unload hoặc server save/restart, chunk không được đánh dấu bẩn -> **mất trắng tiến độ/năng lượng/chất lỏng của máy móc HBM!**
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Xóa ngay dòng `72` (`this.tickrust$lastSavedHash = hash;` CHỈ được phép gán ngay sau khi `this.setChanged()` thực sự chạy!), đánh dấu cờ `tickrust$dirtySavePending` xả ngay khi lưu chunk/không hoãn 100 tick khi state đổi, và vẫn tính hash định kỳ cho nhánh `!watched` khi `save == true`.

---

#### `TR-AUD-043` | `P1-High` | `Compat HBM Energy Conservation`
- **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/mixin/compat/hbm/DistributionMixin.java:14-20`, `src/main/java/me/thanhtnt2/tickrust/compat/hbm/HbmFastCaches.java:245-277` (`weightedShareExactJava`)
- **Evidence / Corroboration:** Xác minh qua `javap -p -c` trên `com.hbm.uninos.graph.Distribution.weightedShare(JJJJ)J` trong HBM 1.0.8 (`audit_p4a_compat_heavy [P1-3]`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  HBM gốc bắt đầu bằng: `if (amount <= 0 || share <= 0 || total <= 0 || cap <= 0) return 0L; if (share >= total) return Math.min(amount, cap);`. `HbmFastCaches.weightedShareExactJava` bỏ sót hoàn toàn nhánh `if (share >= total) return Math.min(amount, cap);`. Bất kỳ lời gọi nào với `amount=100, share=200, total=100, cap=500` sẽ trả **`200`** thay vì **`100`** (dupe 2x năng lượng/chất lỏng/vật phẩm!).
- **Ảnh hưởng:** Phá vỡ định luật bảo toàn tài nguyên của `Distribution.weightedShare` (nguy cơ dupe 2x cho bất kỳ addon/caller nào có `share > total && cap > amount`).
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Thêm `if (share >= total) return Math.min(amount, cap);` vào `HbmFastCaches.java:249`.

---

#### `TR-AUD-044` | `P1-High` | `Compat HBM Pollution`
- **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/mixin/compat/hbm/PollutionHandlerMixin.java:14-36`
- **Evidence / Corroboration:** Xác minh qua `javap` trên `PollutionHandler.diffuse` của HBM 1.0.8 (`audit_p4a_compat_heavy [P1-4]`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  `PollutionHandler.diffuse` gốc phân rã mọi chunk (`SOOT *= 0.99f`, `HEAVYMETAL *= 0.9995f`, `POISON *= 0.995f`) và chỉ lan tỏa sang hàng xóm khi `> 10.0f` (`SOOT`/`POISON`). Dòng `27` của Mixin chỉ kiểm tra `pd.pollution[0] > 10.0f || pd.pollution[2] > 10.0f` — nếu không chunk nào vượt `10.0f`, hủy toàn bộ `diffuse()` -> **`SOOT`/`POISON <= 10.0` không bao giờ phân rã về 0, và `HEAVYMETAL` (`pollution[1]`) KHÔNG BAO GIỜ phân rã ngay cả khi lên tới 10,000+!**
- **Ảnh hưởng:** Ô nhiễm kim loại nặng và bụi/độc tồn lưu vĩnh viễn trong thế giới HBM.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Chỉ hủy `diffuse()` khi tất cả chunk đều có `pollution[0] == 0 && pollution[1] == 0 && pollution[2] == 0` (hoặc `pollutionList.isEmpty()`).

---

#### `TR-AUD-045` | `P1-High` | `Compat HBM RBMK`
- **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/mixin/compat/hbm/BlockEntityRBMKBaseMixin.java:26-46` (`tickrust$sleepColdAmbientColumn`)
- **Evidence / Corroboration:** Xác minh qua `javap` trên `BlockEntityRBMKBase.moveHeat` của HBM 1.0.8 (`audit_p4a_compat_heavy [P1-5]`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  `moveHeat()` của HBM không chỉ truyền nhiệt mà còn điền `this.neighborCache[]` VÀ chạy **cân bằng nước/hơi `reasimWater` / `reasimSteam`** giữa các cột RBMK ReaSim ngay cả khi cột đang ở nhiệt độ môi trường (`heat == 20.0`). Hủy `moveHeat()` 19/20 tick khi `|heat - 20.0| <= 1e-6` làm chậm **19x** tốc độ cân bằng nước/hơi ReaSim lúc nguội và trì hoãn phát hiện cột RBMK mới đặt bên cạnh tới 1 giây.
- **Ảnh hưởng:** Hỏng nhịp nạp nước làm mát trước khởi động cho lò RBMK ReaSim (nguy cơ quá nhiệt lúc mới bật lò).
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Chỉ cho ngủ cột nguội khi `!hasReasimFluid` (`reasimWater == 0 && reasimSteam == 0` trên bản thân và các cột láng giềng) VÀ `neighborCache` đã được điền đầy đủ.

---

#### `TR-AUD-046` | `P1-High` | `Compat HBM Zirnox`
- **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/mixin/compat/hbm/TileEntityReactorZirnoxMixin.java:17-31` (`tickrust$idleZirnoxGuard`)
- **Evidence / Corroboration:** Xác minh qua `javap` trên `TileEntityReactorZirnox.serverTick` của HBM 1.0.8 (`audit_p4a_compat_heavy [P1-6]`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  Ngay cả khi lò Zirnox tắt (`!isOn && !redstonePowered && heat == 0 && pressure == 0`), `serverTick` vẫn bơm chất lỏng vào/ra cổng Zirnox (`fillFluid`/`sendFluid`), xử lý bình chứa nước/CO2 trong slot item, và đồng bộ GUI. Bóp `serverTick` xuống 1/10 tick làm chậm **10x** tốc độ nạp nước làm mát/CO2, xả hơi, và làm giật GUI lò Zirnox.
- **Ảnh hưởng:** Gây khó khăn nạp chất làm mát trước khởi động và làm giật giao diện Zirnox.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Chỉ bóp khi toàn bộ bình chứa rỗng/không đổi, các slot bình chứa trống, và không có người chơi ở gần — hoặc gỡ bỏ Mixin này.

---

#### `TR-AUD-047` | `P1-High` | `Compat NTM:Space`
- **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/mixin/compat/ntmspace/AtmosphereHandlerMixin.java:29-56`, `src/main/java/me/thanhtnt2/tickrust/compat/ntmspace/NtmSpaceCaches.java:20, 48-58`
- **Evidence / Corroboration:** Xác minh qua `javap` trên `AtmosphereHandler` và quét toàn bộ 31 caller trong `ntmspace-neoforge-1.0.5-1.21.1.jar` (`audit_p4a_compat_heavy [P1-7]`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Vi phạm hợp đồng trả `null` trên Client:** `AtmosphereHandler.getAtmosphere` gốc trả `null` ngay khi `level.isClientSide()`. `AtmosphereHandlerMixin` không kiểm tra `isClientSide()` mà vẫn trả về một `CBT_Atmosphere` non-null trên Client!
  2. **Vi phạm hợp đồng trả `null` ở hành tinh chân không/quỹ đạo:** Khi `getCelestialAtmosphere` trả về `CBT_Atmosphere` rỗng (`fluids.isEmpty()`), `combine(celestial, null)` gốc trả **`null`** để báo chân không; Mixin trả thẳng đối tượng non-null rỗng -> làm hỏng mọi kiểm tra `if (atmo == null)` để phát hiện chân không!
  3. **Chia sẻ đối tượng `CBT_Atmosphere` mutable giữa mọi caller suốt 20 tick** (và khóa `synchronized` toàn cục): dù 31 caller nội bộ của `ntmspace` hiện đều `.clone()`, bất kỳ addon/script nào gọi `atmo.reduce()` sẽ làm hỏng khí quyển toàn chiều trong 20 tick.
- **Ảnh hưởng:** Sai lệch nhận diện chân không trên Mặt Trăng/Quỹ Đạo/tiểu hành tinh và rủi ro hỏng dữ liệu khí quyển trên client/addon.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Trả sớm khi `level == null || level.isClientSide()`; khi `fresh == null || fresh.fluids.isEmpty()` lưu `NULL_SENTINEL` và trả `null`; trả `cached.clone()` và thay khóa toàn cục bằng `ConcurrentHashMap`.

---

#### `TR-AUD-048` | `P1-High` | `Compat NTM:Space`
- **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/mixin/compat/ntmspace/NeutronActivationMixin.java:17-53`, `src/main/java/me/thanhtnt2/tickrust/compat/ntmspace/NtmSpaceCaches.java:21, 60-72`
- **Evidence / Corroboration:** Xác minh qua `javap` trên `NeutronActivation` & `HbmLivingProps` trong `ntmspace-1.0.5` & `hbm-1.0.8` (`audit_p4a_compat_heavy [P1-8]`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  `NeutronActivation.getActivation(LivingEntity)` gọi `HbmLivingProps.DATA.get(entity)` — hành động này **TỰ ĐỘNG CẤP PHÁT VÀ GẮN MỘT `EntityHbmProps` ATTACHMENT LÂU DÀI** vào thực thể nếu chưa có! Bản gốc kiểm tra `isClientSide()` và `DATA.has(entity)` trước, nhưng `NeutronActivationMixin:50` gọi thẳng `getActivation(entity) == 0.0f` trên mọi sinh vật (kể cả trên Client!) -> **gắn `EntityHbmProps` + chi phí lưu NBT lên MỌI con gà, bò, dân làng, quái trong thế giới!** Đồng thời `NEUTRON_CACHE` không xóa khi `TagsUpdatedEvent` (`/reload`).
- **Ảnh hưởng:** Tăng mạnh bộ nhớ heap, phình kích thước lưu NBT thực thể trong file chunk `.mca`, và làm cache neutron sai sau `/reload`.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Kiểm tra `if (entity.level().isClientSide()) return;` và `if (!HbmLivingProps.DATA.has(entity))` trước khi gọi `getActivation`; đăng ký `clearNeutronCache` vào `TickRust.registerTagsUpdatedHook` và chuyển sang `ConcurrentHashMap`.

---

#### `TR-AUD-049` | `P1-High` | `Compat NTM:Space`
- **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/mixin/compat/ntmspace/SatelliteSkyMixin.java:15-23`, `src/main/java/me/thanhtnt2/tickrust/compat/ntmspace/NtmSpaceCaches.java:23, 91-101`
- **Evidence / Corroboration:** Xác minh qua `javap` trên `com.ntmspace.satellite.SatelliteSky` trong `ntmspace-1.0.5` (`audit_p4a_compat_heavy [P1-9]`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  Bóp `SatelliteSky.tick(MinecraftServer)` xuống 1 lần mỗi 20 tick (và bỏ qua hẳn khi `playerCount == 0`) gây ra 3 hệ quả: (a) bầu trời hành tinh sai/cũ tới 1 giây sau khi teleport giữa các hành tinh/quỹ đạo; (b) tia bắn railgun quỹ đạo/laser vệ tinh giật cứng ở mức 1 FPS; (c) map `SatelliteSky.SENT` bị rò rỉ `UUID` khi người chơi cuối cùng thoát server.
- **Ảnh hưởng:** Hỏng hiệu ứng bầu trời/vệ tinh NTM:Space và rò rỉ map `SENT`.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Chỉ bóp khi không có người chơi đổi chiều, không có chùm tia/sự kiện bầu trời hoạt động, và `SENT.size() == onlinePlayers` — hoặc gỡ bỏ Mixin này vì diff packet của `SatelliteSky` vốn rất nhẹ.

---

#### `TR-AUD-050` | `P1-High` | `Compat Create:Fluid`
- **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/mixin/compat/flowingfluids/CreateFluidContactMixin.java:12-21`, `src/main/java/me/thanhtnt2/tickrust/compat/flowingfluids/CreateFluidGuard.java:12-24`
- **Evidence / Corroboration:** Xác minh qua `javap` trên `com.adonis.fluid.handler.FluidContactEffectHandler` (`fluid-2.1.7.jar`) và vòng đời `EntityTickEvent.Pre` của NeoForge (`audit_p4a_compat_heavy [P1-10]`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. NeoForge bắn `EntityTickEvent.Pre` **TRƯỚC** `Entity.baseTick()` -> `updateInWaterStateAndDoFluidPushing()` (nơi cập nhật `entity.forgeFluidTypeHeight` cho `entity.isInFluidType()`).
  2. Khi người chơi nhảy từ tháp cao 40 block xuống hồ **Slime Fluid** của `Create:Fluid`, vào đúng **tick tiếp đất (impact tick)**, `entity.isInFluidType()` vẫn đang là **`false`**! `CreateFluidGuard:23` trả về `true` -> `CreateFluidContactMixin` hủy `FluidContactEffectHandler.onEntityTick` -> Slime Fluid không kịp xóa `fallDistance` -> **người chơi chết vì sát thương rơi ngay trong hồ Slime!**
  3. Ngoài ra Vanilla co AABB đi `0.001` block khi kiểm tra `forgeFluidTypeHeight`, còn `Create:Fluid` kiểm tra AABB gốc không co -> bỏ sót cả hiệu ứng tiếp xúc sát mép chất lỏng.
- **Ảnh hưởng:** Gây chết oan trong hồ Slime Fluid và mất hiệu ứng tiếp xúc chất lỏng `Create:Fluid` ở tick đầu / sát biên.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Gỡ bỏ guard `!entity.isInFluidType()` (hoặc thay bằng kiểm tra trực tiếp mặt nạ `hasFluid` của chunk section trên AABB nguyên vẹn không co, tuyệt đối không dùng `forgeFluidTypeHeight` trễ 1 tick).

---

#### `TR-AUD-051` | `P1-High` | `Compat Sable`
- **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/mixin/compat/sable/SubLevelEntityCollisionMixin.java:17-41`
- **Evidence / Corroboration:** Xác minh qua `javap -p -c` trên `SubLevelEntityCollision.collide` (bc `403..415`) & `EntityMixin.sable$collideRedirect` trong `sable-neoforge-1.21.1-2.0.6.jar` (`audit_p4a_compat_heavy [P1-13]`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  Trong Sable 2.0.6, khi không có SubLevel nào giao cắt, mọi thực thể không phải `ServerPlayer` (`LocalPlayer`, mob, item, xe) vẫn được cộng quán tính kế thừa: **`info.motion = motion.add(worldMotion);`** (`sable$inheritedVelocity`, suy giảm `0.99`/tick trên không). `SubLevelEntityCollisionMixin:38` lại gán cứng **`info.motion = motion;`**, vứt bỏ hoàn toàn `worldMotion`! Khi người chơi/mob nhảy văng ra khỏi tàu Sable rồi SubLevel cuối cùng bị xóa/unload lúc còn đang bay, thực thể bị phanh chết đứng giữa không trung (và lệch vị trí client/server). Ngoài ra hủy sớm theo `isSpectator`/`noPhysics` khi `trackingSubLevel != null` còn bỏ qua `kickEntity` và khóa chạm đất `ServerPlayer`.
- **Ảnh hưởng:** Đứng hình giữa không trung và desync client/server khi rời tàu/ragdoll Sable.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Sửa `L38` thành `info.motion = (entity instanceof ServerPlayer || worldMotion == null) ? motion : motion.add(worldMotion);` và chỉ bỏ qua theo `isSpectator`/`noPhysics` khi `getTrackingSubLevel(entity) == null`.

---

#### `TR-AUD-052` | `P1-High` | `Compat DivineRPG`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/mixin/compat/mobs/DivineRpgTickerMixin.java:19-42`
  - `src/main/java/me/thanhtnt2/tickrust/compat/mobs/DivineRpgCache.java:33-67`
- **Evidence / Corroboration:** Xác minh trực tiếp bằng `javap -p -c` trên `divinerpg.events.Ticker.onEntityLeave` (bc `99..1262`) và dữ liệu tag/recipe trong `divinerpg-1.10.10.jar` (`audit_p4b_compat_rest [F-P1-01]`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  `Ticker.onEntityLeave` xử lý **2 cơ chế riêng biệt**: (1) `FireConversionRecipe` (bc `99..1192`), và (2) **ngay cả khi không khớp recipe nào**, kiểm tra `BlockTags.FIRE` + `TagRegistry.CLOCKS` (`#c:clocks`) để gọi **`Utils.clockUse(...)`** (bc `1195..1262`)! Trong `divinerpg-1.10.10.jar`, 3 đồng hồ `divinerpg:frozen_clock`, `divinerpg:mysterious_clock`, và `divinerpg:moon_clock` nằm trong `#c:clocks` nhưng **KHÔNG** có trong bất kỳ `FireConversionRecipe` nào -> `DivineRpgCache.canSkipFireConversion` trả `true` -> `DivineRpgTickerMixin:40` hủy sự kiện -> **ném cả 3 đồng hồ DivineRPG vào lửa đều vô tác dụng 100%!**
- **Ảnh hưởng:** Khóa hoàn toàn tiến trình/cơ chế kích hoạt bằng đồng hồ ném lửa của DivineRPG trên `ihp3`.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Thêm `if (stack.is(divinerpg.registries.TagRegistry.CLOCKS)) return;` trong `DivineRpgTickerMixin` trước khi tra cứu `DivineRpgCache` (hoặc gộp `#c:clocks` vào tập không được bỏ qua và xóa cache trên `TagsUpdatedEvent`).

---

#### `TR-AUD-053` | `P1-High` | `Compat Burnt`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/mixin/compat/mobs/BurntRainCacheMixin.java:16-24`
  - `src/main/java/me/thanhtnt2/tickrust/compat/mobs/MobCompatCaches.java:199-215` (`isGloballyRainingCached`)
- **Evidence / Corroboration:** Xác minh qua `javap -p -c` trên `net.pixelbank.burnt.procedures.IsRainingProcedure.isGloballyRaining` trong `burnt_basic-1.10.5.4-neoforge-1.21.1.jar` (`audit_p4b_compat_rest [F-P1-02]`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  Hàm `isGloballyRaining` gốc của Burnt kiểm tra lần lượt: (1) `world.getLevelData().isRaining()`, (2) `Weather2Bridge.isActive() && Weather2Bridge.isAnyPrecipitationActive(world)`, (3) `SimpleCloudsBridge.isActive() && SimpleCloudsBridge.isAnyPrecipitationActive(world)`. `BurntRainCacheMixin` thay thế hoàn toàn thân hàm tại `HEAD` bằng mỗi **`level.isRaining()`**:
  1. Vô hiệu hóa 100% tích hợp `Weather2` và `SimpleClouds` (lửa Burnt không bao giờ tắt khi có bão cục bộ!).
  2. Ngay cả trên Vanilla, `Level.isRaining()` kiểm tra `getRainLevel(1.0F) > 0.2F` (tăng dần chậm trong nhiều giây) khác với `LevelData.isRaining()` tức thời của Burnt.
- **Ảnh hưởng:** Phá hỏng tích hợp thời tiết và cơ chế dập lửa của Burnt trên cả 3 modpack.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Đổi sang mô hình `HEAD` đọc cache + `RETURN` ghi kết quả thực trả về từ `IsRainingProcedure.isGloballyRaining(world)` theo `(Level, gameTime)` (không tự viết lại thân hàm Burnt).

---

#### `TR-AUD-054` | `P1-High` | `Compat Ad Astra`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/compat/industrial/AdAstraGravityCache.java:11-38` (`DIM_GRAVITY_CACHE`)
  - `src/main/java/me/thanhtnt2/tickrust/mixin/compat/industrial/AdAstraGravityApiMixin.java:16-43`
- **Evidence / Corroboration:** Xác nhận kép từ `audit_p4b_compat_rest [F-P1-03]` (`javap` trên `adastra-1.16.26`) và `audit_p5_p7_eco_tests [P2-04]`. *(Chỉ đang được che khuất trên `ntm`/`ihp3` vì `collections_of_optimizations` stand-down; bùng phát ngay khi không cài CoO!)*
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  `AdAstraGravityCache` lưu `IdentityHashMap<ResourceKey<Level>, Float>` (khóa `ResourceKey<Level>` là singleton toàn JVM!) và **chỉ xóa duy nhất khi tắt module `COMPAT_AD_ASTRA`**, hoàn toàn **không đăng ký `ServerStoppingEvent`, `TagsUpdatedEvent`, hay sự kiện ngắt kết nối client**. Khi Client hỏi `GravityApi.getGravity(moon)` trước khi gói `ClientboundSyncPlanetsPacket` đến nơi, Ad Astra trả giá trị mặc định `1.0f` — và TickRust **ghim chết `1.0g` cho Mặt Trăng/Sao Hỏa/Sao Kim đến hết phiên JVM**! Chuyển giữa các thế giới/server hoặc chạy `/reload` datapack hành tinh cũng giữ vĩnh viễn trọng lực cũ.
- **Ảnh hưởng:** Làm hỏng vĩnh viễn trọng lực các hành tinh Ad Astra (mọi hành tinh thành 1.0g) và tràn dữ liệu giữa các thế giới.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  Đăng ký `TickRust.registerUnloadHook(AdAstraGravityCache::clear)` + `registerTagsUpdatedHook`, thêm TTL ~200 ticks (hoặc hook `ClientboundSyncPlanetsPacket` / `PlanetData` reload), và thay `synchronized (DIM_GRAVITY_CACHE)` bằng `ConcurrentHashMap`.

---

### 3.4 Nhóm P2 — Medium (`TR-AUD-055` .. `TR-AUD-085`)

- **`TR-AUD-055` | `P2-Medium` | `Rust / Compat Dead Code & Unwired Bridges`**
  - **File:Line & Symbol:** `TickRustNative.java` & `native/src/lib.rs` (13 JNI exports chết + 1 Java wrapper chết `computeVisibilityDeltas`); `native/src/core/{astar.rs:210,275,303-305, tracker.rs}`, `native/src/compat/{hbm_net.rs, hbm_rbmk.rs, floodfill3d.rs:15,43,107-111, pipes_solver.rs:818-931, nr_dda.rs:114, smog_stencil.rs, obb_voxel.rs:491-624, mek_heat.rs}`; Java: `CoreTrackerDiffEngine.java:37-44,138-256`, `NrDdaBridge.java:109,116-117`, `SmogStencilBridge.java`, `MekHeatSolverBridge.java`, `FloodFill3DEngine.java:26,73,128-132`, `PipesSolverBridge.java:149-317`, `ObbVoxelBridge.java`, `TickRustModuleId.java:32-56`.
  - **Trace / Repro:** 13 export `native*` (`nativeCoreSolveAStar`, `nativeCoreTrackerDiff`, `nativeHbmWeightedShareU128`, `nativeHbmSolveDebitBatch`, `nativeHbmRbmkHeat2D`, `nativeCompatFloodFill3D`, `nativeCompatPipesSparseCg`, `nativeCompatNrBatchDda`, `nativeCompatSmogStep2D`, `nativeCompatSweptAabbVoxels`, `nativeCompatMekHeatStep`, `nativeCompatFFPatchVoxel`, `nativeCompatFFSolveSlope`) cùng Java wrapper `CoreTrackerDiffEngine.computeVisibilityDeltas` có **0 caller production** (chỉ gọi từ unit tests). Riêng `NrDdaBridge` sai vật lý so với `ShieldingRaycast.cast` thật (nhân `segLen` + giới hạn `512` bước thay vì cộng trực tiếp per-voxel + `1024` bước); `FloodFill3DEngine` lệch 1 ở `maxBlocks`, kẹp ngầm `262_144`, và thiếu mô hình `IBlockSealable.isSealed`; `core/astar.rs` gọi 2× `f32::hypot` trong vòng lặp, thiếu kiểm tra trần khi bước lên, và tràn `(x - tx).abs()`. Đồng thời `TickRustModuleId` quảng cáo hàng loạt tính năng chưa hề cài đặt cho Spore, ZombieAwareness, Rats, AdAstra, Regrowth, VillagerGuard, Mekanism, MI, XNet, NuclearCraft.
  - **Ảnh hưởng:** Phình kích thước `tickrust_native.dll` (`684.5 KB`), mở rộng bề mặt FFI thừa, giữ 4 `ThreadLocal<PinnedDirectBuffer>` vô dụng, và tạo ảo giác tính năng đang chạy.
  - **Fix Blueprint:** Xóa sạch các dead export & kernel lỗ/trùng lặp; nếu nối lại `FloodFill3D` hay `NrBatchDda`, sửa dứt điểm vật lý per-voxel/`1024` bước/`IBlockSealable`; cập nhật `TickRustModuleId` đúng với mã đang chạy.

- **`TR-AUD-056` | `P2-Medium` | `Rust Arena & Thread Pool`**
  - **File:Line & Symbol:** `native/src/arena.rs:36-99, 134-135, 158-159` (`insert`, `with_mut`, `remove`, `shutdown_all`); `native/src/pool.rs:54-60, 69-105` (`configure_worker_threads`, `run_burst`).
  - **Trace / Repro:** (1) Trong `arena.rs`, nếu closure trong `with_mut` panic sau khi cấp phát bộ nhớ, `slot.bytes` không cập nhật và `unwrap_or_else(|e| e.into_inner())` tiếp tục đọc trạng thái bán đột biến từ lock bị poison; `estimated_bytes.fetch_sub(...)` không bão hòa (sai lệch kế toán gây wrap `u64` lên `18.4 EB`); `insert()` nhả `free_list` trước khi lấy `slots.read()`, tạo cửa sổ race với `shutdown_all()`. (2) Trong `pool.rs:54`, `CONFIGURED_THREADS.store(effective, Relaxed)` chạy trước khi `state().write()` cập nhật `guard.threads = effective` (`L58`), cho phép `run_burst` song song tạo Rayon pool với số luồng cũ.
  - **Ảnh hưởng:** Nguy cơ sai số liệu off-heap lên `18.4 EB`, đọc dữ liệu hỏng sau panic, hoặc dùng sai số luồng burst.
  - **Fix Blueprint:** Dùng vòng lặp CAS saturating cho `estimated_bytes`, loại bỏ slot khi lock bị poison, đóng race `insert`/`shutdown_all` bằng cờ `shutting_down`, và đặt `CONFIGURED_THREADS.store(..., Release)` sau `guard.threads = effective` (kèm `Acquire`).

- **`TR-AUD-057` | `P2-Medium` | `Rust / Java Telemetry Lifecycle`**
  - **File:Line & Symbol:** `native/src/lib.rs:70-80` (`nativeShutdownAll`), `native/src/core/telemetry.rs:250-262` (`HDR_GLOBAL`), `src/main/java/me/thanhtnt2/tickrust/core/CoreBlockEntityClusterEngine.java:51, 352-360, 395-408` (`shutdownTelemetry`).
  - **Trace / Repro:** Rời Thế giới A sang Thế giới B gọi `onServerStopping` -> `shutdownTelemetry()` + `nativeShutdownAll()`, nhưng không hàm nào gọi `core::telemetry::reset_hdr()` hay xóa `BE_PROFILE_BUCKETS` / `NAME_TO_ID` / `ID_TO_NAME` -> `/tickrust diag` và `/tickrust top` ở Thế giới B in lẫn số liệu p50/p95/p99 và BlockEntity của Thế giới A!
  - **Ảnh hưởng:** Nhiễu kết quả chẩn đoán giữa các thế giới Singleplayer.
  - **Fix Blueprint:** Gọi `core::telemetry::reset_hdr()` bên trong `nativeShutdownAll()` và xóa `BE_PROFILE_BUCKETS`/`NAME_TO_ID`/`ID_TO_NAME` + `resetModuleStats()` trong `shutdownTelemetry()`.

- **`TR-AUD-058` | `P2-Medium` | `Rust Hot-Path Allocations & Linear Eviction`**
  - **File:Line & Symbol:** `native/src/compat/pipes_solver.rs:323-360, 422-472, 535-560, 651-770`; `native/src/compat/obb_voxel.rs:317`; `native/src/compat/hbm_nuke.rs:74, 88, 134, 198-204, 265`; `native/src/compat/flowing_fluids.rs:359-372` (`upload_section`); các dead kernels (`astar.rs`, `tracker.rs`, `hbm_net.rs`, `hbm_rbmk.rs`, `mek_heat.rs`, `nr_dda.rs`, `smog_stencil.rs`, `floodfill3d.rs`).
  - **Trace / Repro:** `pipes_solver` cấp phát 15–25+ `Vec`/`VecDeque` mỗi lần giải (thêm 6 `Vec` mỗi vòng active-set PCG); `obb_voxel` cấp phát `candidates: Vec<[f64; 6]>` mỗi va chạm contraption; `march_vnt_rays` sao chép toàn bộ `atten: Vec<f32>` + `FxHashMap` thay vì đọc trực tiếp + bitset; và `FFWorldCache::upload_section` duyệt tuyến tính toàn bộ `2,048` slot mỗi lần evict — Chaos Scenario 3 đo được **`6.89 µs/sec` (chậm hơn `1.47x` lúc fill `4.70 µs/sec`, so với `2.90 µs/sec` O(1) LRU của `VoxelGrid`)**.
  - **Ảnh hưởng:** Tăng độ trễ P99 và phân mảnh bộ nhớ allocator hệ điều hành trên các đường dẫn nóng đang chạy thực tế.
  - **Fix Blueprint:** Dùng `thread_local!` scratch có high-watermark shrink (hoặc mảng stack) cho `pipes_solver`/`obb_voxel`/`hbm_nuke`, bỏ copy `atten` & `FxHashMap` trong `march_vnt_rays`, và đổi `FFWorldCache` sang O(1) doubly-linked LRU giống `voxel_grid.rs`.

- **`TR-AUD-059` | `P2-Medium` | `Rust FFI Endianness`**
  - **File:Line & Symbol:** `native/src/ffi.rs:128-192` (`read_*_le` / `write_*_le`).
  - **Trace / Repro:** `ByteBuffer.allocateDirect(...)` của Java mặc định dùng `BIG_ENDIAN`, còn Rust giải mã cứng `LITTLE_ENDIAN` không kiểm tra. Chaos S1 chứng minh `nativeCorePotentialEval` với `BIG_ENDIAN` trả về **`1.375500e-319`** thay vì **`6.000000`** mà không báo lỗi!
  - **Ảnh hưởng:** Bất kỳ caller/test mới nào quên `.order(ByteOrder.LITTLE_ENDIAN)` sẽ nhận dữ liệu số thực vô nghĩa âm thầm.
  - **Fix Blueprint:** Chuẩn hóa mọi đầu vào qua `DirectBufferPool`/`PinnedDirectBuffer` (luôn ép `LITTLE_ENDIAN` trong `ensureCapacity` — xem `TR-AUD-088`) và thêm assertion trong các lớp bridge Java.

- **`TR-AUD-060` | `P2-Medium` | `Build System & Boot Diagnostics`**
  - **File:Line & Symbol:** `build.gradle:76-131, 214-240` (`buildRustNative`, `optionalCompatJars`); `src/main/java/me/thanhtnt2/tickrust/nativebridge/NativeBridgeLoader.java:129-132`; `TickRust/logs/*`.
  - **Trace / Repro:** (1) `buildRustNative` thiếu `inputs.file('native/Cargo.lock')` và `inputs.property('mod_version', project.mod_version)`, khiến tăng `mod_version` hoặc đổi `Cargo.lock` bị coi là `UP-TO-DATE` và giữ `version=` cũ trong `tickrust_native.meta`; `optionalCompatJars` hardcode `D:/Sklauncher/instances/...`. (2) `NativeBridgeLoader:129` ẩn dòng log `Native Rust engine ACTIVE` (kèm đường dẫn & `burstThreads`) sau `isDebugLog()`; và toàn bộ 25 log trong `TickRust/logs/` chỉ đến từ Gradle `[Test worker]`, hoàn toàn **chưa có log chạy Minecraft client/server thật cho v2.0.0**.
  - **Ảnh hưởng:** Build lỗi thời `tickrust_native.meta`, khó chẩn đoán lỗi native của người dùng ở `NORMAL`, và thiếu xác minh runtime thực tế.
  - **Fix Blueprint:** Khai báo đủ `Cargo.lock` và `mod_version` làm input của `buildRustNative`; in 1 dòng `INFO` gọn khi native load thành công (kèm `burstThreads`); thực hiện smoke test `runClient`/`runServer` thật trên cả 3 modpack trước khi phát hành.

- **`TR-AUD-061` | `P2-Medium` | `Config Startup TOML Parser`**
  - **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/config/TickRustStartupConfig.java:18, 89-213`; `TickRustCommonConfig.java:107-111`.
  - **Trace / Repro:** (1) `isModuleMixinEnabled`/`setModuleMixinEnabled`/`snapshot` truy cập `EnumMap` không `synchronized`, đua với `loadOrCreate`/`save` giữa YACL, NightConfig và Mixin/Server. (2) `Boolean.parseBoolean(v)` làm mọi lỗi gõ (`tru`, `yes`, `1`, `'true'`) âm thầm biến thành **`false`** (tắt ngầm TickRust/module!). (3) `stripQuotes()` không gỡ nháy đơn `'...'`; `stripComment()` cắt tại `#` kể cả bên trong chuỗi; không gỡ UTF-8 BOM `\uFEFF` dòng đầu; `foundModules++` đếm trùng khóa thay vì `EnumSet`. (4) `save()` dùng `Files.writeString` ghi đè tại chỗ không atomic (crash giữa chừng -> tệp 0 byte reset hết config!). (5) `TickRustCommonConfig:107-111` ghi đè `logLevel` trong `tickrust-startup.toml` ngược về `NORMAL` nếu người dùng sửa tay startup TOML lên `DEBUG`.
  - **Ảnh hưởng:** Mất cấu hình người dùng, tắt nhầm toàn bộ mod do lỗi chính tả nhỏ, hoặc race đa luồng.
  - **Fix Blueprint:** Đồng bộ `EnumMap` (hoặc `AtomicBooleanArray`), gỡ UTF-8 BOM, hỗ trợ `'...'` + `#` theo ngữ cảnh ngoặc, phân tích boolean nghiêm ngặt (cảnh báo & giữ mặc định khi sai cú pháp), đếm khóa bằng `EnumSet`, và lưu atomic qua `.tmp` + `ATOMIC_MOVE`.

- **`TR-AUD-062` | `P2-Medium` | `Two-Layer True-Disable & Global defaultRequire: 0`**
  - **File:Line & Symbol:** `src/main/resources/tickrust.mixins.json:101-103` (`"defaultRequire": 0`); `TickRustMixinPlugin.java:92`; `TickRustYaclScreenFactory.java:266, 706, 886-928`; `TickRustCommand.java:183-194`.
  - **Trace / Repro:** (1) Toàn bộ 91 Mixin dùng `"defaultRequire": 0` -> nếu bản cập nhật NeoForge hoặc mod đích đổi tên hàm/`@At(INVOKE)`, Mixin âm thầm bỏ qua một nửa cặp hook (ví dụ bỏ qua `onAddFacade` trong khi `cachedGet` vẫn chạy!). (2) `CoreLevelChunkSyncMixin` có `module = null` (`L92`), nên tắt toàn bộ từng module Core/World trong startup TOML vẫn tiêm vào `LevelChunk.setBlockState`. (3) Khi bật runtime một module `hasMixin=true` đang bị tắt từ startup (`DISABLED_STARTUP`), `/tickrust toggle` in `-> ON` không báo cần restart và YACL `formatLoadedCompatLine` (`L917-928`) hiển thị sai huy hiệu **`[ACTIVE]`** dù `appliedCount == 0`! (4) YACL `L266, L706` dùng getter có lọc `masterEnabled` thay vì raw getter khi `!specLoaded`.
  - **Ảnh hưởng:** Che giấu hỏng Mixin trong tương lai và hiển thị sai trạng thái hoạt động trong YACL/CLI.
  - **Fix Blueprint:** Đặt `require = 1` cho toàn bộ 17 Core Mixin và các cặp stateful Compat Mixin (hoặc nâng `"defaultRequire": 1` vì `TickRustMixinPlugin` đã lọc mod/class tồn tại); gắn `CoreLevelChunkSyncMixin` vào điều kiện có ít nhất 1 consumer bật; hiển thị `[RESTART REQUIRED]` khi `hasMixin && appliedCount == 0`.

- **`TR-AUD-063` | `P2-Medium` | `Core C1 VoxelGrid Sync`**
  - **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/core/CoreVoxelGridBridge.java:137-191`; `src/main/java/me/thanhtnt2/tickrust/mixin/core/CoreLevelChunkSyncMixin.java:15-39`.
  - **Trace / Repro:** (1) `onBlockStateChanged` (`L156-168`) chỉ OR bật `FLAG_HAS_LEAVES | FLAG_HAS_SLOPE | FLAG_HAS_FALLBACK` và **không bao giờ xóa bit khi block bị đập** (dù Rust `VoxelSection.patch` đã giữ bộ đếm chính xác!). (2) `CoreLevelChunkSyncMixin` chỉ móc `LevelChunk.setBlockState`; mọi thay đổi trực tiếp qua `LevelChunkSection.setBlockState` (worldgen/cấu trúc/WorldEdit/FAWE/thay thế chunk) vượt qua đồng bộ và để lại voxel cũ cho tới khi unload.
  - **Ảnh hưởng:** Tụt tỷ lệ fast-path vĩnh viễn trên các section từng có lá/cửa, và sai lệch hình học sau WorldEdit/cấu trúc.
  - **Fix Blueprint:** Khi `oldState` có cờ đặc biệt bị thay đổi, xóa cache `sectionFlags` để đồng bộ lại từ `summary_mask()` của Rust; vô hiệu hóa section khi có sự kiện nạp/thay thế chunk.

- **`TR-AUD-064` | `P2-Medium` | `Core C5 BE Cluster & Profiler`**
  - **File:Line & Symbol:** `LevelTickBlockEntitiesClusterMixin.java:37-67`; `CoreBlockEntityProfilerMixin.java:13-37`; `CoreBlockEntityClusterEngine.java:31-45, 75, 135-241, 327-347`.
  - **Trace / Repro:** (1) `blockEntityTickers.sort(CHUNK_KEY_COMPARATOR)` chạy `O(N log N)` trên **mỗi tick** có bất kỳ BE nào mới thêm (`!pendingBlockEntityTickers.isEmpty()`) -> vừa tốn CPU lúc di chuyển nạp chunk, vừa đảo thứ tự tick liên-chunk của chuỗi Hopper/Comparator/Create/AE2. (2) Khi bật `/tickrust profile`, mỗi BE tick cấp phát `ResourceLocation.toString()` + `ConcurrentHashMap.computeIfAbsent` + `synchronized (SAMPLE_KEYS)`; nếu `BoundTickingBlockEntity.tick()` ném ngoại lệ, `@At("RETURN")` không chạy làm kẹt `profStartNs != 0L` sang tick sau; thời lượng đếm theo `sec * 20` tick nên ở 5 TPS kéo dài **20 phút** thay vì 5 phút! (3) Tắt `CORE_CHUNK_CLUSTER_BE` gọi `shutdownTelemetry()` (`L75`) làm hỏng luôn `/tickrust profile` & `/tickrust top`; mảng `MODULE_CALLS[]`/`MODULE_TOTAL_NS[]` cập nhật không atomic.
  - **Ảnh hưởng:** Tốn CPU sắp xếp khi đi khám phá, sai thứ tự chuỗi máy liên-chunk, profiler gây giật khi bật, và liên kết chéo bất hợp lý giữa cluster với telemetry.
  - **Fix Blueprint:** Giới hạn tần suất sort (tối đa 1 lần mỗi 100–200 tick hoặc nhóm theo chunk lúc chèn pending); cache `BlockEntityType<?> -> ProfileBucket` bằng `Reference2ObjectOpenHashMap` (0 alloc `String`); giới hạn profile theo đồng hồ thực `System.nanoTime()`; tách telemetry khỏi `CORE_CHUNK_CLUSTER_BE`.

- **`TR-AUD-065` | `P2-Medium` | `Core Commands & Security`**
  - **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/command/TickRustCommand.java:53-54, 132-195, 216-243`; `TickRustDiagnostics.java:157-176, 334-349`; `CoreBlockEntityClusterEngine.java:210-241`.
  - **Trace / Repro:** (1) `TickRustCommand:166` viết `boolean on = "on".equalsIgnoreCase(s) || "true".equalsIgnoreCase(s);` -> gõ nhầm `/tickrust toggle all enable` hay `onn` **âm thầm gán `false` và tắt toàn bộ TickRust trong cả 2 tệp TOML!** (2) `TickRustDiagnostics.dumpReport` không có cooldown hay giới hạn số tệp tối đa trong `logs/tickrust/`, ghi đè nhau nếu chạy cùng giây, và chạy đồng bộ `Files.writeString` + `Class.forName` reflection **ngay trên Main Server Thread** (trong `ServerTickEvent.Post` khi hết profile!). (3) Các lệnh sửa config/ghi đĩa chỉ yêu cầu OP level 2 (cho phép Command Block thực thi!).
  - **Ảnh hưởng:** Lỗi gõ tắt sạch mod, lag spike khi kết thúc profile, và nguy cơ command block spam đầy ổ đĩa.
  - **Fix Blueprint:** Kiểm tra nghiêm `on|true` vs `off|false` (báo lỗi nếu khác); đặt cooldown 5s + giữ tối đa 20 tệp log + thêm ms vào tên file; đẩy `Files.writeString` sang `Util.ioPool()`; nâng yêu cầu quyền lên OP level 3 cho lệnh sửa config/ghi đĩa.

- **`TR-AUD-066` | `P2-Medium` | `Core Adaptive Governor Control Law`**
  - **File:Line & Symbol:** `CoreMsptGovernor.java:110-188, 282-358`; `GovernorSafetyAllowlist.java:131-268`; `TickRustCommonConfig.java:62-65`; `native/src/core/governor.rs:28-35, 46-65, 89-128`.
  - **Trace / Repro:** (1) **Không có hysteresis** giữa ngưỡng vào/ra -> dao động răng cưa (sawtooth oscillation). (2) **Đầu độc EWMA không kẹp trần (Chaos S6 `CHAOS-P2-01`):** 1 cú dừng GC/sleep 30 giây làm kẹt EWMA trong **`30–32` tick yên bình liên tiếp**; 1 tick `Long.MAX_VALUE` ns khóa `EMERGENCY` tới **`163` tick (8.15s)**! (3) **Nhảy pha khi đổi stride (Chaos S6 `CHAOS-P2-02`):** `(serverTickCount + phase) % stride == 0` gây khoảng chờ `worstWaitGap = 6 > maxStride = 4` trên `LOW_END` và `4 > 3` trên `BALANCED`. (4) **Race đọc ring đa luồng (Chaos S2D `CHAOS-P2-03`):** `sample_count.fetch_add(1)` tăng trước `ring_ns[slot].store()` gây **7 lần đọc torn `p95Us == 0`** khi mọi đầu vào đều 50ms! (5) **Đảo ngược tài liệu config:** `governorTier2StartMs` (38ms) thực tế bóp Tier-3 trước, còn `governorTier3StartMs` (46ms) bóp Tier-2. (6) **Nặng đường nóng lúc lag:** tăng `volatile long++` trên từng BE/Entity tick và vòng lặp `O((BE + Entity) * Players)` + boxing `ConcurrentHashMap<..., Byte>`.
  - **Ảnh hưởng:** Bóp sai nhịp, kẹt lag giả nhiều giây sau 1 cú GC pause, và tăng thêm overhead đúng lúc server quá tải.
  - **Fix Blueprint:** Chuyển sang Pure Java Predictive Governor v2 (Đề xuất P7): kẹp trần `min(rawMs, 250ms)`, thêm hysteresis 2–3ms, bộ đếm deficit accumulator tránh nhảy pha, counter thường xả 1 lần/tick, `Reference2ByteOpenHashMap`, và đóng gói tọa độ player `double[]` 1 lần đầu tick.

- **`TR-AUD-067` | `P2-Medium` | `Ecosystem Priority & Detection Gaps`**
  - **File:Line & Symbol:** `LivingEntityPushMixin.java:12-22`; `TickRustMixinPlugin.java:68-89, 239-242`; `TickRustDiagnostics.java:202-215`; `TickRustYaclScreenFactory.java:344-345, 990-1003`.
  - **Trace / Repro:** (1) `LivingEntityPushMixin` (prio `1000`) tranh thứ tự với `sable_player_ragdoll` (`LivingEntityRagdollDamageMixin`, `PlayerRagdollHiddenMixin`) và `villagerguardgunners` (`CasualtyHealingMixin`) cùng prio `1000` -> có thể đẩy ragdoll ẩn/thương binh. (2) `TickRustMixinPlugin:239-242` chỉ kiểm tra `requiredTargetClass` cho Rats, chưa kiểm tra sự tồn tại của phương thức `onLivingUpdate`/`canUse` như `RULES.md` §4 L74 yêu cầu. (3) `ECOSYSTEM_MODS` bỏ sót `scalablelux` và `toms_storage_star_optimized`. (4) Cảnh báo chồng lấn Governor trong Diagnostics/YACL bỏ sót **`collections_of_optimizations`** dù CoO có `MixinServerLevelIdleTick` & `MixinLevelServerBlockEntityPark` trên cả 3 pack!
  - **Ảnh hưởng:** Lệch hành vi ragdoll phụ thuộc thứ tự tải JAR và người dùng không được cảnh báo bóp kép khi dùng CoO + Governor.
  - **Fix Blueprint:** Đặt `priority = 1100` trên `LivingEntityPushMixin`; thêm probe phương thức ASM cho Rats; thêm `scalablelux` & `toms_storage_star_optimized` vào `ECOSYSTEM_MODS`; bổ sung `collections_of_optimizations` vào cảnh báo Governor.

- **`TR-AUD-068` | `P2-Medium` | `Compat HBM Radiation Physics & Perf`**
  - **File:Line & Symbol:** `native/src/compat/hbm_rad.rs:33, 277-286, 333-348, 390, 555-613, 680-690`.
  - **Trace / Repro:** (1) Khuếch tán theo thứ tự trục cố định `X -> Z -> Y` thay vì hoán vị 6 chiều + xen kẽ parity của HBM (gây lệch hướng); công thức độ dẫn khác công thức khoảng cách tâm pocket của HBM; `increment_rad` (`L343`) bỏ qua `delta <= 0.0` (HBM cho phép số âm để giảm phóng xạ); `L390` hardcode `1e-5` thay vì `epsilon`. (2) **Không bảo toàn khối lượng (`L580-613`):** Khi pocket `pa` tiếp xúc 2 pocket `pb1, pb2`, cả hai delta tính từ cùng `da` ban đầu -> `pa` bị kẹp về `0.0` trong khi cả `pb1` và `pb2` nhận đủ phần dương (tự sinh thêm phóng xạ!). (3) Tính lại `16×16` `face_contacts` (cấp phát `FxHashMap` + `Vec`) mỗi tick (trái với `ARCHITECTURE.md:57`); `unload_chunk` duyệt tuyến tính `O(N_sections)`; trường `backup: [f64; 64]` (`L33`) hoàn toàn chết, lãng phí **512 B/section** trong `FxHashMap`.
  - **Ảnh hưởng:** Sai vật lý lan truyền phóng xạ, tự sinh phóng xạ, lãng phí RAM & CPU mỗi tick HBM.
  - **Fix Blueprint:** Xoay thứ tự trục theo `tick % 6`, chuẩn hóa drain đa pocket để bảo toàn khối lượng, định tuyến delta âm sang `decrement_rad`, cache `face_contacts` theo section, lập chỉ mục chunk -> sections, và xóa trường chết `backup[64]`.

- **`TR-AUD-069` | `P2-Medium` | `Compat HBM Radar`**
  - **File:Line & Symbol:** `HbmRadarIdleMixin.java:27-56`; `HbmFastCaches.java:38-40, 72-104`.
  - **Trace / Repro:** HBM gọi `TileEntityMachineRadarNT.updateSystem(server)` ở `ServerTickEvent.Post` (SAU khi mọi BE/Entity đã tick). Trong tick `T` có radar hoạt động, radar BE / tên lửa ABM tick trước gọi `ensureRadarPopulated(level)` -> chạy `updateSystem(server)` lần 1; đến `ServerTickEvent.Post`, `HbmRadarIdleMixin` thấy `isRadarActive(T) == true` nên không hủy -> **`updateSystem(server)` quét toàn bộ thực thể LẦN THỨ 2 trong cùng một tick!**
  - **Ảnh hưởng:** Tăng gấp **2×** chi phí radar HBM mỗi khi có radar hoạt động.
  - **Fix Blueprint:** Hủy trong `HbmRadarIdleMixin.tickrust$skipIdleRadarUpdate` nếu `HbmFastCaches.wasPopulatedThisTick(tick)` đã là `true`.

- **`TR-AUD-070` | `P2-Medium` | `Compat HBM / GolemCore SavedData & Scratch`**
  - **File:Line & Symbol:** `GolemSavedDataCacheMixin.java:18-59`; `HbmFastCaches.java:31, 34-36, 106-171, 297-305`.
  - **Trace / Repro:** (1) `GolemSavedDataCacheMixin` cache theo `name` thô thay vì chuẩn hóa `legacyFileId` như `CompatSavedData.getOrCreate`, dễ trả trùng/cũ khi truy cập dưới hai khóa; `HbmFastCaches` đọc `HashMap.get` không đồng bộ đua với `HashMap.put` khi tải chunk/world. (2) `HbmFastCaches.PACK_SCRATCH` (`ThreadLocal<ByteBuf>`) phình lớn theo gói mạng lớn nhất và **không bao giờ được `.remove()` hay thu gọn trong `clearAll()`** (`L297-305` chỉ xóa `PREBUILT_PAYLOAD`).
  - **Ảnh hưởng:** Nguy cơ trả sai `SavedData`, race trên `HashMap`, và rò rỉ `ByteBuf` qua các lần đổi thế giới.
  - **Fix Blueprint:** Chuẩn hóa khóa theo `legacyFileId`, dùng `ConcurrentHashMap` đồng bộ đúng chuẩn, và gọi `PACK_SCRATCH.remove()` trong `HbmFastCaches.clearAll()`.

- **`TR-AUD-071` | `P2-Medium` | `Compat HBM Crater Biome & Hazard Caches`**
  - **File:Line & Symbol:** `EntityEffectHandlerMixin.java:18-42`; `HazardSystemMixin.java:20-52`; `HbmMixinCaches.java:12-13, 29-65`.
  - **Trace / Repro:** (1) `quartKey` của `EntityEffectHandlerMixin` chỉ mã hóa `(x>>2, y>>2, z>>2)` **không có ID chiều (dimension)** -> teleport từ tọa độ `(0,64,0)` sạch ở Overworld sang hố bom `(0,64,0)` ở chiều khác sẽ bị tắt phóng xạ hố bom tới 20 tick; độ phân giải quart 4×4×4 lệch viền Voronoi 1 block. (2) `HazardSystemMixin` không đăng ký `TickRust.registerTagsUpdatedHook` -> item được KubeJS/datapack thêm tag độc hại sau `/reload` vẫn bị cache là sạch tới lúc restart. (3) Cả hai dồn toàn bộ truy vấn thực thể/vật phẩm qua khóa `synchronized` tĩnh toàn cục.
  - **Ảnh hưởng:** Tắt nhầm phóng xạ hố bom khi chuyển chiều, bỏ sót độc hại sau `/reload`, và tranh chấp khóa toàn cục.
  - **Fix Blueprint:** Đưa `level` (hoặc cache cục bộ trên entity) vào khóa biome, đổi `HazardSystem` sang `ConcurrentHashMap.newKeySet()`, và đăng ký `clearHazardCache` vào `registerTagsUpdatedHook`.

- **`TR-AUD-072` | `P2-Medium` | `Compat HBM RBMK Numerical`**
  - **File:Line & Symbol:** `native/src/compat/hbm_rbmk.rs:36-71` (`solve_rbmk_heat_2d`).
  - **Trace / Repro:** Chaos Scenario 4 (`CHAOS-P2-08`) chứng minh `solve_rbmk_heat_2d` bỏ qua các ô không hữu hạn trong vòng tính nhiệt nhưng vẫn **ghi nguyên `NaN` và `+Infinity` ra `output` với mã `Ok(0)`** thay vì từ chối hoặc làm sạch.
  - **Ảnh hưởng:** Cho phép `NaN`/`+Inf` đi xuyên qua kernel RBMK mà không kích hoạt fallback (hiện dead export — xem `TR-AUD-055`).
  - **Fix Blueprint:** Từ chối đầu vào không hữu hạn bằng `Err(ERR_INVALID_ARGUMENT)` hoặc xóa dead kernel `hbm_rbmk.rs`.

- **`TR-AUD-073` | `P2-Medium` | `Compat NTM:Space Orbital & Dyson`**
  - **File:Line & Symbol:** `OrbitalStationMixin.java:24-32`; `TileEntityDysonReceiverMixin.java:21-48`; `NtmSpaceCaches.java:22, 74-89`.
  - **Trace / Repro:** (1) `OrbitalStationMixin` vẫn cấp phát `new ArrayList<>()` trên mọi tick (kể cả Client level!) trong một guard no-op. (2) `TileEntityDysonReceiverMixin` kiểm tra `now - cachedTick < 20L` — sau lệnh `/time set` lùi thời gian hoặc tái sử dụng chiều, `now - cachedTick` mang giá trị âm (`< 20L == true`) khiến trạng thái che khuất bị khóa cứng vĩnh viễn! Đồng thời `NtmSpaceCaches` không móc `LevelEvent.Unload` và dùng khóa `synchronized` toàn cục.
  - **Ảnh hưởng:** Rác GC vô ích trên Client/Server, máy thu Dyson bị kẹt che khuất vĩnh viễn sau `/time set`, và giữ tham chiếu chiều đã unload.
  - **Fix Blueprint:** Thêm `if (level.isClientSide()) return;` và bỏ cấp phát `ArrayList` trong `OrbitalStationMixin`; đổi điều kiện Dyson thành `long dt = now - cachedTick; if (dt >= 0L && dt < 20L)`; móc `LevelEvent.Unload` và dùng `ConcurrentHashMap`.

- **`TR-AUD-074` | `P2-Medium` | `Compat FlowingFluids + NoRandomTicks`**
  - **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/compat/flowingfluids/FFTickFastPath.java:68, 852-871` (`isBlockedByNoRandomTicks`).
  - **Trace / Repro:** Bytecode của `NoRandomTicks` trả `true` khi chất lỏng **ĐƯỢC PHÉP tick** và `false` khi **BỊ CHẶN**. `isBlockedByNoRandomTicks` trả thẳng giá trị này mà **thiếu dấu phủ định `!`** -> vô hiệu hóa hoàn toàn fast-path cho mọi chất lỏng được phép, đồng thời **vượt rào chắn `NoRandomTicks`** cho các chất lỏng bị cấm!
  - **Ảnh hưởng:** Logic đảo ngược 100% mỗi khi cài cùng `NoRandomTicks`.
  - **Fix Blueprint:** Sửa dòng trả về thành `return !(Boolean) m.invoke(null, fluid);`.

- **`TR-AUD-075` | `P2-Medium` | `Compat PipesNPhysics SPFA Cycles`**
  - **File:Line & Symbol:** `native/src/compat/pipes_solver.rs:415-520` (`friction_free_potentials`).
  - **Trace / Repro:** Vanilla `NetworkSolver.frictionFreePotentials` chạy chính xác `n` lượt Bellman-Ford đồng bộ. Rust đổi sang FIFO SPFA kẹp `push_count[v] < n` (`L511`) nhưng vẫn ghi `pot[v] = cand` ở `L510` ngay cả khi `push_count[v] == n` -> trên **vòng bơm kín có tổng EMF dương (chu trình dương)**, SPFA dừng tại điểm tùy ý khác với Bellman-Ford `n` lượt, làm thay đổi các crest mở/khóa.
  - **Ảnh hưởng:** Lệch hành vi thủy lực với `PipesNPhysics` gốc trên các mạch bơm khép kín.
  - **Fix Blueprint:** Chạy Bellman-Ford chuẩn tối đa `n` lượt có thoát sớm khi không đổi (rất nhanh trong Rust và khớp bit-exact 100%), hoặc fallback về Bellman-Ford khi phát hiện `push_count[v] >= n`.

- **`TR-AUD-076` | `P2-Medium` | `Compat Create OBB Out-Param & AirCurrent Leak`**
  - **File:Line & Symbol:** `CreateObbBridge.java:166-188`; `native/src/compat/obb_voxel.rs:216`; `AirCurrentMixin.java:28-44`.
  - **Trace / Repro:** (1) `CreateObbBridge:168,178` luôn gán `outList.size = 0` thay vì điền các AABB sống sót qua broadphase như hợp đồng `ContinuousOBBCollider.collideMany(inList, outList, ...)` (làm hỏng addon nào đọc `outList`); và `obb_voxel.rs:216` chia cho `v28.dot(v29)` không kiểm tra mẫu số `0.0` (sinh `NaN`/`Inf` khi trục gần song song). (2) `AirCurrentMixin:39-41` hủy `tickAffectedEntities` khi `speed == 0.0f` mà **không gọi `this.caughtEntities.clear()`**, ghim tham chiếu mạnh tới thực thể chết/unload cho tới khi `findEntities()` chạy lại.
  - **Ảnh hưởng:** Nguy cơ `NaN` hình học khi góc trục cực đoan, vỡ hợp đồng `outList` với Create addon, và ghim thực thể chết trong quạt dừng quay.
  - **Fix Blueprint:** Chặn `v28.dot(v29).abs() <= 1e-12` + kiểm tra finiteness đầu ra; ghi chú hoặc điền `outList`; gọi `this.caughtEntities.clear();` trước `ci.cancel()` ở `AirCurrentMixin:40`.

- **`TR-AUD-077` | `P2-Medium` | `Compat DivineRPG Reload`**
  - **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/compat/mobs/DivineRpgCache.java:20-43` (`FIRE_RECIPES`).
  - **Trace / Repro:** `FIRE_RECIPES` khóa bằng định danh `RecipeManager`. Khi chạy `/reload`, Minecraft tái sử dụng **cùng một đối tượng `RecipeManager`** và đột biến bảng công thức tại chỗ; `DivineRpgCache` không đăng ký `registerTagsUpdatedHook` hay `registerUnloadHook` -> mọi sửa đổi KubeJS/datapack cho `divinerpg:fire_conversion` bị bỏ qua tới khi restart.
  - **Ảnh hưởng:** Hỏng hot-reload công thức chuyển hóa lửa của DivineRPG.
  - **Fix Blueprint:** Đăng ký `DivineRpgCache::clearAll` vào `TickRust.registerTagsUpdatedHook` và `registerUnloadHook`.

- **`TR-AUD-078` | `P2-Medium` | `Compat XNet Parity / Exploit`**
  - **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/mixin/compat/industrial/XNetEnergyChannelMixin.java:24-33`.
  - **Trace / Repro:** `EnergyChannelSettings.tick` gốc (bc `0..25`) gọi `context.checkAndConsumeRF(Config.controllerOperationRFT.get())` TRƯỚC `updateCache(...)`. Hủy tại `HEAD` khi một trong hai danh sách `energyExtractors`/`energyConsumers` rỗng khiến bộ điều khiển XNet **không tốn điện vận hành RF** trên các kênh chưa ghép cặp!
  - **Ảnh hưởng:** Miễn phí điện vận hành controller XNet (lệch parity tài nguyên).
  - **Fix Blueprint:** Tiêm tại `@At(value = "INVOKE", target = "...updateCache...", shift = At.Shift.AFTER)` để `checkAndConsumeRF` và `updateCache` luôn chạy đầy đủ trước khi thoát sớm khỏi phần cấp phát `HashMap`/`ArrayList`.

- **`TR-AUD-079` | `P2-Medium` | `Compat Regrowth Parity`**
  - **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/mixin/compat/mobs/RegrowthActionCoordinatorMixin.java:19-30`.
  - **Trace / Repro:** Hủy 3/4 lượt gọi `coordinateLivingEntityActions` khi `deltaMovement.lengthSqr() < 1e-6`, làm giảm **4x** xác suất thực hiện hành động Regrowth của thực thể đứng yên/ngủ/cưỡi (trong khi mob đứng trên mặt đất có trọng lực `dy = -0.0784` -> `lengthSqr = 0.00614 > 1e-6` nên không hề kích hoạt!). Đồng thời hoàn toàn không cài đặt `"O(1) EntityType Action Fast-Reject"` như mô tả của module.
  - **Ảnh hưởng:** Làm sai xác suất gameplay Regrowth 4x cho thú cưỡi/mob không trọng lực trong khi không tăng tốc được mob thường.
  - **Fix Blueprint:** Gỡ bỏ bộ bóp 1/4 theo vận tốc; thay bằng cache `O(1)` các `EntityType<?>` có trong `RegrowthEntitiesManager` kết hợp sửa lỗi `(0,0,0)` ở Đề xuất P9.

- **`TR-AUD-080` | `P2-Medium` | `Compat Born in Chaos Contention`**
  - **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/compat/mobs/MobCompatCaches.java:36, 185-197` (`isBornInChaosEntity`); `BornInChaosAnimationMixin.java`.
  - **Trace / Repro:** Khi không cài `collections_of_optimizations`, `EntityAnimationFactory.onEntityTick` bắn trên **mọi thực thể mỗi tick ở CẢ Client lẫn Server**; `isBornInChaosEntity` chiếm khóa `synchronized (IS_BIC_ENTITY)` trên **mọi lần gọi** (kể cả cache hit!), gây tranh chấp khóa liên luồng giữa Render/Client thread và Integrated Server thread.
  - **Ảnh hưởng:** Tăng độ trễ đồng bộ luồng trên toàn bộ vòng tick thực thể khi không có CoO.
  - **Fix Blueprint:** Thay `synchronized (IS_BIC_ENTITY)` bằng `ClassValue<Boolean>` (lock-free, được JVM nội tuyến `O(1)`, tự giải phóng theo classloader).

- **`TR-AUD-081` | `P2-Medium` | `Compat NuclearRadiation Raycast Cache`**
  - **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/compat/nr/NrRaycastCache.java:19-73`; `ShieldingRaycastMixin.java`.
  - **Trace / Repro:** (1) `rayKey(a, b)` băm `(floor(a), floor(b))` vào 1 số `long` 64-bit không đối chiếu tọa độ thực -> va chạm băm trả nhầm độ suy hao của tia khác. (2) Làm tròn `floor()` bỏ mất phần thập phân sub-block (`a.x - vx`) dùng tính `tMaxX/Y/Z` trong `ShieldingRaycast.cast` thật -> gộp nhầm các tia chéo đi qua các khối biên khác nhau. (3) Lưu kết quả tới 8 tick mà không vô hiệu hóa khi đặt/phá tường chắn chì, khóa `synchronized` toàn cục, và không móc `LevelEvent.Unload`/`ServerStoppingEvent`.
  - **Ảnh hưởng:** Sai lệch che chắn phóng xạ đường chéo/sau khi đặt tường chì trong 8 tick và tranh chấp khóa.
  - **Fix Blueprint:** Lưu tọa độ đầu-cuối (hoặc chỉ cache tia tâm-đến-tâm chính xác) để kiểm tra va chạm, đăng ký unload hooks, và vô hiệu hóa khi block trong chunk thay đổi.

- **`TR-AUD-082` | `P2-Medium` | `Cross-Cutting Cache Concurrency & Multi-World Cleanup`**
  - **File:Line & Symbol:** `NrRadiationCaches.java:46-47, 148-160, 261-266`; `AdChimneysCache.java:33-34`; `CableFacadesCache.java:24-25`; `HydraKernelCache.java:42-43`; `LeafEventsCache.java:36-37`; `SarosSlopesCache.java:29-30`; `MobCompatCaches.java:36-49, 63-64`; `HbmFastCaches.java:34-36`; `CoreVoxelGridBridge.java:73-74`; `CoreEntitySpatialEngine.java:56-57`; `CoreSymmetricLosCache.java:26-27`; `CoreTrackerDiffEngine.java:34-35`; `FFRustWorldBridge.java:53-54`; thiếu `ServerStoppingEvent` clear trên `NrRaycastCache`, `NtmSpaceCaches`, `SmogAbsorptionCache`, `DivineRpgCache`, `HbmMixinCaches`, `MobCompatCaches.BURNT_RAIN_CACHE`/`IS_BIC_ENTITY`.
  - **Trace / Repro:** (1) `NrRadiationCaches.shouldSkipMarkChanged:150-157` đọc trực tiếp `byBlock.isEmpty()` (plain `HashMap`) **bên ngoài `synchronized (reg)`** của `WorldSourceRegistry`; `tryFastBackgroundRadiation` cache biome 4×4×4 suốt 1,200 tick (60s) bỏ qua biên Voronoi và live edit `RadiationConfig`. (2) Cả **13 lớp** đều dùng cặp trường tĩnh **không `volatile`** `lastLevelRef` + `lastSlot/lastMap` ghi dưới lock nhưng đọc không đồng bộ trên đường nóng -> JMM cho phép đọc cặp bị xé (torn read: `lastLevelRef` khớp chiều mới nhưng `lastMap` là `null` hoặc chiều cũ khi YACL/unload xóa cache!). (3) 6 cache compat thiếu `TickRust.registerUnloadHook`, để sót dữ liệu Thế giới A sang Thế giới B.
  - **Ảnh hưởng:** Nguy cơ `NullPointerException` / đọc nhầm dữ liệu chiều khác khi chuyển thế giới hoặc bấm YACL, và rác dữ liệu tồn lưu giữa các lần tải save.
  - **Fix Blueprint:** Dùng `reg.size() == 0` (đã `synchronized`) trong `NrRadiationCaches`; gom mọi cặp `lastLevelRef`/`last*` ở 13 lớp thành 1 `private static volatile LastEntry<V>` bất biến; và đăng ký `registerUnloadHook` cho toàn bộ 6 cache còn thiếu.

- **`TR-AUD-083` | `P2-Medium` | `Test Suite (InstanceBytecodeCompatTest)`**
  - **File:Line & Symbol:** `src/test/java/me/thanhtnt2/tickrust/sandbox/InstanceBytecodeCompatTest.java:336-408, 452-679, 1038-1057`.
  - **Trace / Repro:** Bộ kiểm thử bytecode chính mang **9 điểm mù nghiêm trọng**: (1) không kiểm tra chữ ký tham số / kiểu trả về / `ACC_STATIC` / `CI` vs `CIR` / `@WrapWithCondition` của handler; (2) không kiểm tra `ACC_STATIC` trên `@Shadow` và bỏ lọt overload trùng tên; (3) không kiểm tra tính nhất quán `remap`; (4) `methodContainsInvoke` (`L1041-1043`) âm thầm trả `true` nếu target sai cú pháp thiếu `L`/`;`/`(`; (5) bỏ qua mọi `@At` ngoài `"INVOKE"` (`FIELD`, `NEW`, `INVOKE_ASSIGN`, `ordinal`, `@Slice`); (6) ecosystem audit khớp bằng chuỗi tên tệp JAR (bỏ lọt JiJ `META-INF/jarjar/*.jar` & `scalablelux`), mặc định coi mọi đụng độ trên `net/minecraft/*` là "an toàn" (nên bỏ lọt `TR-AUD-006`, `TR-AUD-032`, `TR-AUD-033`, `TR-AUD-067`), và chỉ kiểm tra `HEAD`/`@Overwrite` của CoO; (7) Jasione audit chỉ kiểm tra 2/6 quy tắc; (8) boundary audit chỉ quét 3 lớp cho YACL và 0 lớp cho `client.*`/`.compat.*` (nên bỏ lọt `TR-AUD-039`!); (9) chưa bao giờ gọi `TickRustMixinPlugin.shouldApplyMixin(...)`.
  - **Ảnh hưởng:** Cho kết quả xanh giả trong khi nhiều lỗi xung đột mod, rò rỉ biên giới gói và lỗi chữ ký Mixin lọt thẳng ra bản phát hành.
  - **Fix Blueprint:** Nâng cấp `InstanceBytecodeCompatTest` theo hạng mục `T-02` tại Mục 6.

- **`TR-AUD-084` | `P2-Medium` | `Test Suite (ChaosStressSandboxTest)`**
  - **File:Line & Symbol:** `src/test/java/me/thanhtnt2/tickrust/sandbox/ChaosStressSandboxTest.java:250-292`.
  - **Trace / Repro:** Đóng gói sai hoàn toàn định dạng ABI 56-byte của `nativeCoreEntitySpatialPush` (ghi `int i, 1` đè lên `double maxZ` và ghi **`flags = 0` -> mọi 500 thực thể đều UNPUSHABLE**, bị Rust bỏ qua hết!), đồng thời đóng gói sai stride `32` bytes (thay vì `24` bytes) cho `tEnt` và ghi `int (p, 0)` vào `double playerViewSq` (`~1e-323`) khiến `nativeCoreTrackerDiff` không thấy thực thể nào! Cả hai vẫn vượt qua `assertTrue(... >= 0)` ở `L290-291`.
  - **Ảnh hưởng:** Bài stress test quan trọng nhất của v2.0.0 đang test trên đầu vào rỗng/hỏng và tạo số liệu tốc độ ảo.
  - **Fix Blueprint:** Đóng gói đúng ABI 56-byte (`FLAG_PUSHABLE | FLAG_LIVING`) và 24-byte `(x, z, rangeSq)`, đồng thời assert số cặp cramming và số delta hiển thị `> 0`.

- **`TR-AUD-085` | `P2-Medium` | `Test Suite Systemic Gaps`**
  - **File:Line & Symbol:** `src/test/java/me/thanhtnt2/tickrust/sandbox/{CoreKernelsParityTest, CoreV2EngineParityTest, ChaosStressSandboxTest, HbmCompatParityTest, NtmSpaceCompatParityTest, Tier1CompatParityTest, Tier23CompatParityTest, NativeFoundationTest, FluidCreateSableV101ParityTest}.java`.
  - **Trace / Repro:** (1) Hầu hết bài test parity chỉ so sánh Rust của TickRust với Java fallback do chính TickRust viết (tự-parity vòng tròn — chỉ duy nhất `FluidCreateSableV101ParityTest` đối chiếu PipesNPhysics 3.4.0 & Create 6.0.10 thật!). (2) Đầu vào quá đơn giản: A\* chỉ test kernel v1 phẳng `12×3×12`, LOS chỉ bắn 1 tia thẳng ngang không chéo/âm, `trueDisableProof` chỉ đếm một lambda giả. (3) **~25 / 45 module có 0 unit test** (bao gồm `FFTickFastPath` 921 LOC, `FFFluidCaches` 532 LOC, `CollectingNeighborUpdaterMixin`, `ChunkMapTrackerMixin`, toàn bộ World/Mobs/Industrial compat caches). (4) **0 bài test** cho rò rỉ đa thế giới GC, đa luồng/re-entrancy, aliasing UB, hay đua khóa DLL Windows.
  - **Ảnh hưởng:** Toàn bộ 12 lỗi P0 và 45 lỗi P1 trong báo cáo này đã lọt qua 41/41 JUnit test xanh!
  - **Fix Blueprint:** Triển khai danh sách bài test ưu tiên `T-01`..`T-14` tại Mục 6.

---

### 3.5 Nhóm P3 — Low & Informational (`TR-AUD-086` .. `TR-AUD-098`)

- **`TR-AUD-086` | `P3-Low / Upstream Create 6.0.10 Parity Quirk (Informational)` | `Compat Create OBB`**
  - **File:Line & Symbol:** `native/src/compat/obb_voxel.rs:301-336` (`create_collide_many`), `CreateObbBridge.java`, `ContinuousObbColliderMixin.java`.
  - **Trace / Repro (Đã đối chiếu thống nhất giữa P2, P4A, Chaos & Overseer):** Thực nghiệm Chaos S4 xác nhận OBB di chuyển nhanh `mot_x=10.0` đi xuyên tường tại `x=5.0` (`rc=0, toi=1.0`) và OBB cao xoay 90° (`ex=0.2, ey=3.0`) cắt sâu 1.5 block vào box tại `x=2.0` bị loại sớm (`rc=0`) vì `max_axis_x = (a00+a01+a02)*obb_ex + 0.5` và kiểm tra chỉ tại điểm cuối `obb_c + mot`. **TUY NHIÊN**, `javap -p -c` trực tiếp trên `com.simibubi.create.foundation.collision.ContinuousOBBCollider.collideMany` trong `create-1.21.1-6.0.10.jar` (**bytecode `108..146` và `195..289`**) chứng minh **chính upstream Create 6.0.10 sử dụng y hệt hai công thức này**!
  - **Ảnh hưởng:** **Không phải lỗi sai lệch của TickRust** — là tương thích chính xác từng lệnh với Create 6.0.10. *(Lưu ý: lỗ hổng `NaN` ma trận/extent trong cùng tệp vẫn là lỗi thật ở mức `P1-High` tại `TR-AUD-027`!)*
  - **Fix Blueprint:** Giữ nguyên công thức broadphase để đảm bảo parity 100% với Create 6.0.10; thêm comment ghi rõ đối chiếu `ContinuousOBBCollider.collideMany` bc `108..288` để không ai "sửa nhầm" phá parity.

- **`TR-AUD-087` | `P3-Low` | `Rust Arena / JNI Handle Edge Cases`**
  - **File:Line & Symbol:** `native/src/arena.rs:70`, `native/src/lib.rs:103-113, 122, 321, 349, 380, ...` (27 export kiểm tra `handle <= 0`).
  - **Trace / Repro:** `arena.rs:70` đóng gói `u32` generation vào bit `[32..63]` (khi `generation >= 2^31`, `jlong` mang dấu âm) nhưng 27 hàm trong `lib.rs` từ chối `handle <= 0`; ngoài ra `nativeArenaCreateDummy(-100)` / `(Integer.MIN_VALUE)` kẹp về `0` và vẫn cấp phát handle sống (`CHAOS-P3-01`).
  - **Ảnh hưởng:** Từ chối nhầm handle hợp lệ sau 2 tỷ vòng tạo/hủy và cho phép kích thước âm ở hàm test dummy.
  - **Fix Blueprint:** Mặt nạ `generation` trong `0x7FFF_FFFF` (hoặc kiểm tra `handle == 0`) và từ chối `size < 0` trong `nativeArenaCreateDummy`.

- **`TR-AUD-088` | `P3-Low` | `NativeBridge PinnedDirectBuffer Hygiene`**
  - **File:Line & Symbol:** `src/main/java/me/thanhtnt2/tickrust/nativebridge/PinnedDirectBuffer.java:25-41`.
  - **Trace / Repro:** Khi tái sử dụng buffer đã ghim, `ensureCapacity` không reset `cur.order(ByteOrder.LITTLE_ENDIAN)`; đồng thời tổng `TOTAL_PINNED_BYTES` không tính vào trần toàn cục `RuntimeFlags.getMaxOffheapBufferBytes()` (`16 MiB`).
  - **Ảnh hưởng:** Nếu bất kỳ caller nào đổi byte order sẽ ảnh hưởng lệnh gọi sau; tổng off-heap thực tế vượt nhẹ trần cấu hình.
  - **Fix Blueprint:** Gọi `cur.order(ByteOrder.LITTLE_ENDIAN)` trên nhánh reuse và cộng gộp `TOTAL_PINNED_BYTES + TOTAL_POOLED_BYTES` khi kiểm soát ngân sách off-heap.

- **`TR-AUD-089` | `P3-Low` | `Rust Kernel Minor Hygiene`**
  - **File:Line & Symbol:** `native/src/compat/flowing_fluids.rs:728-741, 780-782`; `native/src/core/voxel_grid.rs:22, 419-429`; `native/src/compat/smog_stencil.rs:48-49`; `native/src/core/governor.rs:54-65`.
  - **Trace / Repro:** (1) `flowing_fluids::solve_slope_core` quên đánh dấu tâm `(0, 0)` đã thăm (`visited[r*side + r] = 1`), làm độ sâu 3 đọc thừa lại gốc. (2) `voxel_grid.rs` có hằng chết `MOB_CAN_OPEN_DOORS` và `bx += step_x` có thể tràn khi `|x0| >= 2^31`. (3) `smog_stencil.rs` ghi đè `index_map` nếu đầu vào có tọa độ `(cx, cz)` trùng lặp trong khi cả 2 ô vẫn phát thông lượng (`CHAOS-P3-04`). (4) Vòng 64-tick p95 của `governor.rs` gây độ trễ hồi phục cố định **60 tick (3.0s)** trên cả 3 preset (`CHAOS-P3-02`).
  - **Ảnh hưởng:** Chi phí nhỏ hoặc biên đầu vào hiếm gặp; riêng Governor đã được giải quyết triệt để trong Đề xuất P7.
  - **Fix Blueprint:** Đánh dấu gốc `visited` trong `solve_slope_core`; kẹp tọa độ raycast vào `±30_000_100.0`; khử trùng lặp `(cx,cz)` trong `smog_stencil` (hoặc xóa dead kernel); chuyển Governor sang Pure Java v2.

- **`TR-AUD-090` | `P3-Low` | `Core Dead Code & No-Op Mixin`**
  - **File:Line & Symbol:** `NearestLivingEntitySensorMixin.java:28-40` + `CoreEntitySpatialEngine.java:177-179`; `api/ITickRustModule.java:1-11`; `CoreAStarEngine.java:86-88, 146-252`.
  - **Trace / Repro:** `NearestLivingEntitySensorMixin` móc vào mọi `NearestLivingEntitySensor.doTick` chỉ để gọi `tryQueryNearestLiving` vốn **trả về `null` vô điều kiện**; `ITickRustModule` có 0 lớp cài đặt; `CoreAStarEngine.solveFlatGridJava` (test-only) cấp phát `openIdx = new int[total]` không khử trùng decrease-key (gây `AIOOBE` nếu nút được relax nhiều lần) và chỉ đi 4 hướng ngang.
  - **Ảnh hưởng:** Overhead nhỏ vô ích trên mỗi chu kỳ sensor của mob và lỗi tiềm ẩn trong helper test.
  - **Fix Blueprint:** Triển khai thật `tryQueryNearestLiving` (Đề xuất P6) hoặc tạm gỡ `NearestLivingEntitySensorMixin`; xóa hoặc đánh dấu `@Deprecated` cho `ITickRustModule`; sửa heap/kích thước `openIdx` trong `solveFlatGridJava`.

- **`TR-AUD-091` | `P3-Low` | `Core Minor Precision, Bench & Unload Log`**
  - **File:Line & Symbol:** `CoreExplosionDdaEngine.java:62,66,80,105-108` + `native/src/core/explosion.rs:27-29,111`; `TickRustCommand.java:200-213`; `TickRust.java:208-213`.
  - **Trace / Repro:** (1) `CoreExplosionDdaEngine` cho phép `radius <= 16.0f` nhưng `MAX_DIM = 48` thực tế cắt âm thầm ở `~12.11f` *(xác nhận Vòng 2 Probe `4.5`: `R=12.0` chấp nhận `606` blocks, còn `R=13.0` và `R=16.0` đều bị từ chối `false`)*; Rust tính hướng tia bằng `f64` và bước `0.3f64` thay vì `float` và `(double) 0.3F` của Vanilla (lệch hiếm 1 block ở mép); `level.random` bị tiêu thụ 1,352 lần trước khi biết native có thành công hay không. (2) `/tickrust bench` chế độ Java chạy vòng `sum += (i+1)` bị C2 JIT gập hằng số thành `0 µs`, làm sai lệch so sánh A/B. (3) `TickRust.onServerStopping` nuốt `Throwable` của `UNLOAD_HOOKS` không ghi log kể cả ở chế độ `DEBUG`.
  - **Ảnh hưởng:** Sai số mép nhỏ, số liệu `/tickrust bench` không phản ánh thực tế, khó debug lỗi unload hook.
  - **Fix Blueprint:** Đồng bộ phép tính `f32`/`0.3f32 as f64` trong `explosion.rs`; dùng biến `volatile` sink trong `/tickrust bench`; ghi log cảnh báo khi `isLogDebug()` trong `UNLOAD_HOOKS`.

- **`TR-AUD-092` | `P3-Low` | `Compat FlowingFluids & Sable Minor`**
  - **File:Line & Symbol:** `WaterFluidBeforeDestroyMixin.java:20-42`; `RapierPhysicsPipelineMixin.java:68-92`; `SableCompatSupport.java:27-32, 91-106`.
  - **Trace / Repro:** (1) `WaterFluidBeforeDestroyMixin` hủy `beforeDestroyingBlock` khi `lootTable == BuiltInLootTables.EMPTY` (cạnh biên hiếm nếu mod/datapack bơm drop qua `BlockDropsEvent`). (2) `RapierPhysicsPipelineMixin` bỏ qua `prePhysicsTicks`/`physicsTick` khi nhàn rỗi nhưng **quên bỏ qua `postPhysicsTicks()`**, khiến Sable vẫn cấp phát `6 Vector3d + 2 MutableBlockPos` và gọi `Rapier3D.clearCollisions` qua JNI mỗi tick ngay cả khi không có vật thể vật lý nào. (3) `SableCompatSupport.LIQUID_SIG_CACHE` không được xóa khi `/reload` datapack thuộc tính vật lý.
  - **Ảnh hưởng:** Lãng phí nhỏ trên mỗi tick khi cài Sable nhàn rỗi và cache cũ sau `/reload`.
  - **Fix Blueprint:** Thêm guard nhàn rỗi cho `postPhysicsTicks()` khi `recentCollisions.isEmpty()`; đăng ký `SableIdleCaches::clearCaches` vào `TickRust.registerTagsUpdatedHook`.

- **`TR-AUD-093` | `P3-Low` | `Compat Redundant / Negative-ROI Mixin Guards`**
  - **File:Line & Symbol:** `SmogSimulationMixin.java:28-37`; `BioForgeNaturalRuleMixin.java:16-29`; `VillagerGuardDutyMixin.java:17-25`; `RatsRebornHarvestMixin.java:21-30`; `MowziesServerEventMixin.java:16-25`.
  - **Trace / Repro:** Đối chiếu `javap` xác nhận cả 5 Mixin đều dư thừa hoặc lỗ nhẹ: `Smog.Simulation.step` (bc `0..27`) đã tự kiểm tra `LOADED.get(dim).isEmpty()`; `BioForge.onLivingTick` đã tự chạy 1/100 tick còn Mixin kiểm tra 100% tick; `VillagerGuard` `GuardAutomaticDutyMovementGoal.tick` chỉ là 4 phép so sánh enum con trỏ nên gọi virtual `activeOwner()` làm chậm hơn; `BaseRatHarvestGoal.canUse` vốn chỉ chạy trên mob sống ở server; `Mowzies.onLivingTick` (bc `0..9`) đã tự kiểm tra `instanceof LivingEntity`.
  - **Ảnh hưởng:** Tăng nhẹ chi phí lệnh gọi mà không đem lại lợi ích MSPT đáng kể.
  - **Fix Blueprint:** Gỡ bỏ `SmogSimulationMixin.tickrust$skipEmptyDimensionStep` và `VillagerGuardDutyMixin`, hoặc thay bằng tối ưu thực sự có bằng chứng Spark.

- **`TR-AUD-094` | `P3-Low` | `Compat MI & Ad Astra Minor Parity`**
  - **File:Line & Symbol:** `MiItemNetworkMixin.java:15-24`; `AdAstraFloodFillMixin.java:34-36`.
  - **Trace / Repro:** (1) `MiItemNetworkMixin` hủy `ItemNetwork.doNetworkTransfer` tại `HEAD` mà không reset `this.lastMovedItems = 0L` (bc `188..190` của MI 2.5.14), làm chỉ số mạng ống giữ giá trị cũ khi các chunk ống unload hết. (2) `AdAstraFloodFillMixin` trả `Collections.emptySet()` (bất biến) thay vì `LinkedHashSet`/`HashSet` khả biến như `FloodFill3D.run` (2 caller nội bộ của Ad Astra chỉ đọc nên hiện chưa crash, nhưng addon thứ 3 gọi `.add()` sẽ gặp `UnsupportedOperationException`).
  - **Ảnh hưởng:** Sai nhẹ số liệu `lastMovedItems` của MI và rủi ro tương thích addon Ad Astra.
  - **Fix Blueprint:** `@Shadow private long lastMovedItems;` và gán `= 0L` trước `ci.cancel()`; trả `limitToArea ? new LinkedHashSet<>(0) : new HashSet<>(0)` trong `AdAstraFloodFillMixin`.

- **`TR-AUD-095` | `P3-Low` | `Compat Smog, Mekanism, SereneSeasons & Hydra Minor`**
  - **File:Line & Symbol:** `SmogAbsorptionCache.java:20-60`; `MekanismHeatNetworkMixin.java:35-38`; `MobCompatCaches.java:276-279`; `HydraKernelCache.java:101-113`.
  - **Trace / Repro:** (1) `SmogAbsorptionCache` đóng băng kết quả 1 lần lấy mẫu Monte-Carlo 6 điểm suốt 100 tick (5s), và khóa đóng gói `(now << 32) | floatBits` có va chạm lý thuyết với sentinel `Long.MIN_VALUE` khi `now & 0xFFFFFFFF == 0x80000000 && val == 0f`. (2) `MekanismHeatNetworkMixin` giữ nguyên `meanTemp` thay vì `NaN` khi mạng trống (thực tế an toàn hơn). (3) `MobCompatCaches:276-279` nuốt im lặng `catch (Throwable ignored)` khi gọi `ICE_MELT`. (4) `HydraKernelCache.isCreateFluidActiveCached()` trễ 1 giây khi đổi cấu hình runtime.
  - **Ảnh hưởng:** Sai lệch phương sai nhỏ ở Smog và khó debug nếu `ICE_MELT` đổi chữ ký ở bản MC sau.
  - **Fix Blueprint:** Dùng `Float.NaN` làm sentinel ở `SmogAbsorptionCache`; ghi log cảnh báo 1 lần khi `ICE_MELT` lỗi.

- **`TR-AUD-096` | `P3-Low` | `Plugin, Config Callbacks & Client UI Hygiene`**
  - **File:Line & Symbol:** `TickRustMixinPlugin.java:400-422`; `RuntimeFlags.java:281-296`; `TickRustCommonConfig.java:107-111, 127-134`; `TickRustYaclScreenFactory.java:852-875`; `TickRustConfigScreenRouter.java:17-39`.
  - **Trace / Repro:** (1) Nhánh fallback của `TickRustMixinPlugin.getMixinReports()` bỏ sót kiểm tra `standDownIfClassExists` và `requiredTargetClass` (có thể báo nhầm `APPLIED`). (2) `RuntimeFlags.resetToDefaults()` bỏ qua disable callbacks cho module mặc định `false` (như Governor), còn `bakeToRuntimeFlags()` kích đúp disable callback khi tắt cả module lẫn master cùng lúc. (3) Bấm nút "Dump Report" trong YACL chạy `Files.writeString` đồng bộ trên `Render thread` (gây khựng khung hình). (4) Ghi chú: `TickRustConfigScreenRouter` không thể `Class.forName` trên Dedicated Server do tham chiếu `Screen` (hiện đã cô lập an toàn trong `TickRustClient` với `Dist.CLIENT`).
  - **Ảnh hưởng:** Báo cáo chẩn đoán lệch nhẹ, kích đúp callback, và khựng 1 khung hình lúc bấm Dump Report trong YACL.
  - **Fix Blueprint:** Đồng bộ logic `getMixinReports()` với `shouldApplyMixin()`; định tuyến `resetToDefaults()` qua `setModuleEnabled`; đẩy nút Dump Report sang `Util.ioPool()` + phản hồi qua `mc.execute(...)`.

- **`TR-AUD-097` | `P3-Low` | `Benchmarks & Test Comments`**
  - **File:Line & Symbol:** `native/benches/kernels_bench.rs:1-180`; `ChaosStressSandboxTest.java:392-399`.
  - **Trace / Repro:** `kernels_bench.rs` chỉ đo 7/~20+ kernel (bỏ trống toàn bộ nhóm v2.0.0 Core Voxel A\*/LOS, Spatial Push/Merge, Explosion DDA, Governor, HDR, HBM Rad/MK5), dùng đầu vào quá dễ (Create OBB ma trận đơn vị chưa xoay, Pipes 1D không van/crest, FF 1 section nóng), và không đo điểm hòa vốn JNI; `ChaosStressSandboxTest:399` ghi chú sai về Rats 8.3.0 (`BaseRatHarvestGoal` thực tế có mặt ở cả Rats 8.3.0 lẫn 9.0.0).
  - **Ảnh hưởng:** Không phát hiện được hồi quy hiệu năng (như lỗi SSE2/`ucrtbase!floor`!) qua `cargo bench`.
  - **Fix Blueprint:** Bổ sung nhóm Criterion v2.0.0/v2.1 thực tế + microbench vượt biên JNI Java-Rust; cập nhật comment Rats trong `ChaosStressSandboxTest`.

- **`TR-AUD-098` | `P3-Low` | `Documentation & Lang Drift`**
  - **File:Line & Symbol:** `README.md:20, 26, 32, 42-44, 149`; `ARCHITECTURE.md:23, 56, 57, 72`; `RULES.md:64, 74`; `src/main/resources/assets/tickrust/lang/en_us.json:124, 128`.
  - **Trace / Repro:** (1) `README.md`: `L20, L149` khẳng định có thể tắt native hoàn toàn nhưng thực tế DLL vẫn nạp ở constructor (`TR-AUD-014`); `L26` nhắc stand-down `Clumps` & `ServerCore` nhưng bỏ sót `GetItTogetherDrops` đang bị xung đột (`TR-AUD-033`); `L32` mô tả bảo vệ open-menu nhưng không cảnh báo phạm vi rộng 64-block đang tạo lỗ hổng (`TR-AUD-007`); `L42-44` quảng cáo Rust RBMK 2D heat, `u128` net và NTM:Space 3D flood-fill đang hoạt động dù cả 3 là dead code (`TR-AUD-055`). (2) `ARCHITECTURE.md` chưa cập nhật cho v2.0.0 (`VoxelWorld`, `Governor`, `HDR`, `SpatialMerge`, `PinnedDirectBuffer`) và sai tên hàm `shutdownAll()` (thực tế: `shutdownAllSafe()`/`nativeShutdownAll()`). (3) `RULES.md:64` ghi `CoO (1.1.6)` trong khi metadata JAR báo `1.1.5`; `L74` quy định Rats method probe chưa cài. (4) `en_us.json:124, 128` quảng cáo sai việc bật-lại zero-mixin HBM hooks và stand-down MUT RadiationTakeover (`TR-AUD-008`, `TR-AUD-010`, `TR-AUD-011`).
  - **Ảnh hưởng:** Gây hiểu nhầm cho quản trị viên modpack và lập trình viên bảo trì.
  - **Fix Blueprint:** Đồng bộ lại toàn bộ `README.md`, `ARCHITECTURE.md`, `RULES.md`, và `en_us.json` ngay sau khi hoàn tất Milestone 0 (`v2.0.1`).

---

### 3.6 Bổ sung Tái Kiểm toán Vòng 2 (Round 2 Additions — `TR-AUD-099` .. `TR-AUD-102`)

*(Giữ nguyên toàn bộ mã `TR-AUD-001` .. `TR-AUD-098` của Vòng 1 để đảm bảo tham chiếu chéo bất biến với bản kế hoạch triển khai; 4 phát hiện riêng biệt mới được xác minh thực nghiệm trong Vòng 2 được gắn mã nối tiếp `TR-AUD-099` .. `TR-AUD-102` theo thứ tự giảm dần `P1-High -> P2-Medium`.)*

---

#### `TR-AUD-099` | `P1-High` | `Ecosystem / Lithium 0.15.4 Coexistence`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/mixinplugin/TickRustMixinPlugin.java`
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreEntitySpatialEngine.java:454` (`rebuild` -> `level.getAllEntities()`)
  - `src/main/java/me/thanhtnt2/tickrust/mixin/core/{LivingEntityPushMixin,LivingEntityLosMixin,ExplosionDdaMixin,LevelTickBlockEntitiesClusterMixin,ChunkMapTrackerMixin}.java`
- **Evidence / Corroboration:** Xác nhận kép bằng dịch ngược bytecode `javap -p -c` trên `lithium-neoforge-0.15.4+mc1.21.1.jar` + `lithium-mixin-config-default.properties` (`audit_core_user_feedback.md` §2.2) và đo thực nghiệm không reflection trong `audit_mass_scale_sim.md` (Rev 2, Scenario `2B` & `2B-World`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Phân định chính xác cấu hình mặc định của Lithium NeoForge `0.15.4+mc1.21.1` (đã xác minh `javap -c` trên `LithiumConfig.getEffectiveOptionForMixin` `bc 54..64` & `Option.isEnabledRecursive` `bc 0..32`):**
     - **Mặc định TẮT (`false`):** `mixin.ai.pathing=false` (`BlockStatePathingCache`/`WalkNodeEvaluatorMixin`/`PathNodeCache`) và `mixin.experimental=false` (ngắt mạch tắt toàn bộ nhánh `mixin.experimental.*`, bao gồm `mixin.experimental.entity.item_entity_merging` / `ItemEntityList`) trừ khi người dùng bật thủ công. **KHÔNG được đứng xuống mù quáng `PathFinderMixin`/`ItemEntityMergeMixin` chỉ vì thấy `lithium` được nạp!**
     - **7 quy tắc MẶC ĐỊNH BẬT (`true`) xung đột trực tiếp với TickRust v2.0.0:**
       - `mixin.entity.fast_retrieval=true` (`EntitySectionStorageMixin.forEachInBox` `bc 0..126`) + `mixin.entity.collisions.unpushable_cramming=true` (`EntitySectionMixin.lithium$collectPushableEntities` `bc 0..147`, `ReferenceMaskedList`) + `mixin.collections.entity_{by_type,filtering}=true`: TickRust chạy `CoreEntitySpatialEngine.rebuild` (`L454`) quét tuyến tính **`level.getAllEntities()`** toàn chiều mỗi tick + đóng gói 56 B/entity + JNI + `12×N` `ucrtbase!floor`, rồi `LivingEntityPushMixin` hủy `pushEntities` tại `HEAD`, triệt tiêu hoàn toàn tối ưu `O(1)` section hash & `ReferenceMaskedList` của Lithium!
       - `mixin.world.explosions.{block_raycast,cache_exposure}=true`: `ExplosionDdaMixin` hủy `Explosion.explode()` tại `HEAD` để chạy quét lập phương eager + SSE2 `ucrtbase!floor` chậm hơn Java C2 (`0.63×`).
       - `mixin.world.raycast=true` (`BlockGetterMixin.clip` `bc 0..152`): `LivingEntityLosMixin` hủy `hasLineOfSight` tại `HEAD` để chạy JNI DDA chậm hơn Java `1.5×–3.1×`.
       - `mixin.world.block_entity_ticking.sleeping=true`: mỗi khi Lithium đánh thức BE ngủ (`!pendingBlockEntityTickers.isEmpty()`), `LevelTickBlockEntitiesClusterMixin:59` sắp xếp lại toàn bộ `blockEntityTickers` với chi phí `O(N log N)`.
       - `mixin.alloc.entity_tracker=true` (`ChunkMap$TrackedEntityMixin`) & `mixin.entity.inactive_navigations=true`: bị đè bởi `ChunkMapTrackerMixin` (`TR-AUD-004`).
  2. **Bằng chứng hồi quy đo trực tiếp (`audit_mass_scale_sim.md` Rev 2, reflection-free):**
     - `2B_2000Husks` (`totalEnt = 2,400`): Vanilla `7.135 ms`, Default Lithium `4.679 ms`, TickRust một mình `8.303 ms` (`0.86×` vs Vanilla), **Lithium + TickRust v2.0.0 `7.211 ms` (`+2.532 ms` / `0.65×` chậm hơn Lithium!)**.
     - `2B_World` (`2,000` husks hoạt động + `3,000` thực thể bất động/ngoài tầm + `700` item/xp = `5,700`): Vanilla `5.062 ms`, Default Lithium `6.610 ms`, TickRust một mình `9.491 ms` (`0.53×` vs Vanilla), **Lithium + TickRust v2.0.0 `8.907 ms` (`+2.297 ms` / `0.74×` chậm hơn Lithium; `+3.845 ms` chậm hơn Vanilla!)**.
- **Ảnh hưởng:** Gây hồi quy MSPT rõ rệt (`+2.30..+2.53 ms` trong kịch bản push/merge và `+18.8 ms` trong bài đo game thật của người dùng) trên mọi modpack có cài Lithium (cả 3 instance `ntm-1-21-1`, `ihp3`, `create-only` đều cài `lithium-neoforge-0.15.4+mc1.21.1.jar`!).
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  1. Đứng xuống có mục tiêu (targeted stand-down) khi nạp `lithium`: đứng xuống `LivingEntityPushMixin` (do `unpushable_cramming=true` + `fast_retrieval=true` mặc định BẬT), đứng xuống `ExplosionDdaMixin` cho tới khi P1 AVX2 + lazy section đọc block hoàn tất, đứng xuống `LivingEntityLosMixin` (chuyển sang Pure Java hoặc giữ riêng `SensingMixin`), và giới hạn tần suất sắp xếp `LevelTickBlockEntitiesClusterMixin` tối đa 1 lần / 200 tick.
  2. Với `PathFinderMixin` và `ItemEntityMergeMixin`, truy vấn đúng trạng thái thực tế của `LithiumConfig.getEffectiveOptionForMixin(...)` — **chỉ đứng xuống cho Lithium khi người dùng thực sự bật opt-in `mixin.ai.pathing=true` hoặc `mixin.experimental.entity.item_entity_merging=true`** (đồng thời bỏ quét `level.getAllEntities()` bằng duyệt theo `EntitySectionStorage` đang hoạt động ở P6).

---

#### `TR-AUD-100` | `P1-High` | `Core C1 A* Pathfinding`
- **File:Line & Symbol:**
  - `native/src/core/voxel_grid.rs:988` (`eval_standable`)
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreAStarEngine.java:59, 62, 81` (`tryFindPath`)
  - `src/main/java/me/thanhtnt2/tickrust/mixin/core/PathFinderMixin.java:31-53`
- **Evidence / Corroboration:** Xác nhận kép từ `audit_core_user_feedback.md` §1.1 (đối chiếu `neoforge-21.1.268-sources.jar`: `Mob.java:1193-1200`, `Zombie.java:122,527-537`, `Villager.java:270`, `Blaze.java:54`, `EnderMan.java:115`) và tái hiện trực tiếp trong `audit_mass_scale_sim.md` (Probes `1.2` & `1.4`). **BẬT MẶC ĐỊNH**.
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  1. **Lỗi đi trên KHÔNG KHÍ phía trên mặt nước (`voxel_grid.rs:988`, Probe `1.4`):** Khi `can_float == true` (mặc định của hầu hết mob trên cạn), `eval_standable` đánh dấu ô có `body == VOXEL_OPEN && below == VOXEL_WATER` là ô đi bộ hợp lệ (`WALKABLE`). **Bằng chứng Probe `1.4`:** Trước kênh nước rộng 5 block có tường kín hai bên, Vanilla sinh đường bơi `10` nút ở mực nước `y = 63` (`airOverWater = 0`); TickRust sinh `10` nút với **`airOverWater = 5`**, toàn bộ gắn **`Node.type = WALKABLE`**, bắt mob **đi trên KHÔNG KHÍ ở độ cao `y = 64`** phía trên mặt nước!
  2. **Ngưỡng cắt `maxRange > 48.0f` (`CoreAStarEngine.java:62`), `dy > 24` (`L81`), và `targets.size() != 1` (`L59`) loại trừ quy mô lớn mob phổ biến Vanilla:**
     - Trong Vanilla 1.21.1, `Mob.finalizeSpawn` cộng hệ số ngẫu nhiên `triangle(0.0, 0.11485)` và `Zombie.handleAttributes` cộng thêm hệ số `(2.0..2.5)×` ở độ khó Hard (tới `33.3%` lượt spawn):
       - **`Villager` & `Blaze`** (gốc `48.0`, thực tế `42.49–53.51`): **~50% bị loại** (Probe `1.2`: chỉ **`50.4%`** được nhận!).
       - **`Zombie`/`Husk`/`Drowned`/`ZombieVillager`/`ZombifiedPiglin`** (gốc `35.0`, bonus Hard `61.96–97.55`): v1.0.1 (`<= 32` tại `17a2e7c:L50`) chỉ nhận **`1.8%`**; v2.0.0 (`<= 48` tại `L62`) tăng lên **`65.4%`** nhưng vẫn loại sạch ≤33% zombie thủ lĩnh/bonus Hard!
       - **`EnderMan`** (`64.0`, thực tế `56.65–71.35`), **`Spider`/`IronGolem`/`Ravager`/`Warden`/`WitherSkeleton`** (`W > 1.0f || H > 2.1f`): bị loại **100%** (dù `voxel_grid.rs:36` đã hỗ trợ bán kính `64`).
- **Ảnh hưởng:** Mob trên cạn nhận đường đi trên không khí phía trên mặt nước (kẹt/nhấp nhô bất thường trên kênh nước, phá vỡ parity hành vi bơi) và bỏ sót ~35–50% mob mục tiêu chính (`Villager`, `Blaze`, `Zombie`/`Husk` Hard) ngay cả trong điều kiện địa hình đơn giản.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  1. Xóa nhánh `below == VOXEL_WATER` cho phép đi trên ô `VOXEL_OPEN` phía trên mặt nước ở `voxel_grid.rs:988`; chỉ chấp nhận ô `body == VOXEL_WATER` khi `can_float == true` kèm đúng chi phí `PathType.WATER` (`malus`) và trả về `Node.type = WATER`.
  2. Nâng ngưỡng `CoreAStarEngine.java:62` từ `48.0f` lên **`64.0f`** (hoặc cửa sổ `96` trong P2), bỏ ràng buộc `dy > 24` quá chật (đồng bộ theo cửa sổ dọc `FlatBiDir`), hỗ trợ đa mục tiêu (`targets.size() >= 1`), và mặc định tắt `CORE_ASTAR_PATHFINDING` ở `v2.0.1` cho đến khi P2 + toàn bộ bản vá parity `TR-AUD-031`/`100` hoàn tất.

---

#### `TR-AUD-101` | `P1-High` | `NativeBridge Off-Heap Cap Overflow`
- **File:Line & Symbol:**
  - `src/main/java/me/thanhtnt2/tickrust/nativebridge/PinnedDirectBuffer.java:31-35` (`ensureCapacity`)
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreEntitySpatialEngine.java:415` (`pushInBuf = new PinnedDirectBuffer(1024 * 1024)`)
  - `src/main/java/me/thanhtnt2/tickrust/core/CoreTrackerDiffEngine.java:43-44, 162, 166` (`DELTA_BUF = new PinnedDirectBuffer(512 * 1024)`)
- **Evidence / Corroboration:** Tái hiện trực tiếp bằng giám sát `BufferPoolMXBean("direct")` dưới giới hạn `-XX:MaxDirectMemorySize=512m` trong `audit_mass_scale_sim.md` (Rev 2, Scenario `2C_Spread_N20000_AllPushable` & Scenario `3` `E=10,000 × P=8/20`).
- **Cơ chế & Kịch bản tái hiện (Trace/Repro/Exploit):**
  Khác với bẫy non-pow2 `12288`/`5120` (`TR-AUD-018`), hai vị trí sau dùng lũy thừa 2 chuẩn (`1 MB` và `512 KB`) nhưng **vẫn tràn trần cố định `maxCapacityBytes`** ở tải mass-scale, khiến `PinnedDirectBuffer.java:31-35` rơi vào nhánh `return ByteBuffer.allocateDirect(minBytes)` (cấp phát mới không ghim trên MỌI tick, rò rỉ đơn điệu off-heap):
  1. **`CoreEntitySpatialEngine.pushInBuf` (`1 MB` cap = `18,724` thực thể × `56 B`):** Tại `2C_Spread_N20000_AllPushable` (`20,000 × 56 B = 1.12 MB > 1 MB`), hệ thống rò rỉ **`+20` buffer không ghim / `+21.36 MB` trong 20 tick = `+21.4 MB/s`** -> **`FAIL (DIRECT_LEAK_OVERFLOW)`** (cạn 512 MB Direct Memory chỉ sau ~24 giây).
  2. **`CoreTrackerDiffEngine.DELTA_BUF` (`512 KB` cap, hiện dead in prod nhưng vẫn được kiểm thử/sẵn sàng nối):** Tại `E=10,000 × P=8` và `E=10,000 × P=20`, `outBytes = 768 KB > 512 KB` -> rò rỉ **`+30` buffer không ghim / `+22.50 MB` trong 30 tick = `+768 KB/tick`** -> **`FAIL (DIRECT_LEAK_OVERFLOW)`**.
- **Ảnh hưởng:** Gây `OutOfMemoryError: Cannot reserve ... bytes of direct buffer memory` trên server đông thực thể/mob farm lớn hoặc server nhiều người chơi dưới cờ `-XX:MaxDirectMemorySize=512m`.
- **Bản thiết kế vá tối thiểu (Fix Blueprint):**
  1. Chuyển `CoreEntitySpatialEngine` sang Pure Java 21 duyệt cục bộ theo `EntitySectionStorage` (P6) hoặc chia lô tối đa `<= 16,384` thực thể/lượt (mượn qua `DirectBufferPool.acquire` nếu vượt `1 MB`, không cấp phát trần `allocateDirect` trôi nổi).
  2. Gỡ bỏ 4 trường tĩnh `ThreadLocal<PinnedDirectBuffer>` chết trong `CoreTrackerDiffEngine` (hoặc chia lô theo chunk/batch `<= 4,096` thực thể/lần khi nối cho SMP `E × P >= 2,048` ở P8).

---

#### `TR-AUD-102` | `P2-Medium` | `Rust Thread Pool (4C/4T Contention)`
- **File:Line & Symbol:**
  - `native/src/pool.rs:28-105` (`configure_pool`, `configured_threads`)
  - `src/main/java/me/thanhtnt2/tickrust/config/TickRustCommonConfig.java` (`rustWorkerThreads`)
  - `README.md:128-130`
- **Evidence / Corroboration:** Đo thực nghiệm trực tiếp trên phần cứng mục tiêu i5-7300HQ (4C/4T) có tải client render nền `~1.25–1.55` core (`ClientRenderLoadSim`) trong `audit_mass_scale_sim.md` (Rev 2, §4.5 `HBM Rad 512 active sections`).
- **Trace / Repro:** Khi máy chạy integrated client + server trên đúng 4 luồng phần cứng (4C/4T), tăng `rustWorkerThreads` từ mặc định `1` lên `2` hoặc `4` gây tranh chấp trực tiếp với Render thread, Main Server thread, và GC threads:
  - **`T = 1` (mặc định trên 4C):** `mean = 2.310 ms`, `P50 = 2.261 ms`, `P95 = 2.619 ms`, **`P99 = 2.708 ms`** (tốt nhất trên mọi phân vị).
  - **`T = 2`:** `mean = 2.687 ms`, `P95 = 3.057 ms`, **`P99 = 7.124 ms`** (**xấu hơn `2.63×` ở P99!**).
  - **`T = 4`:** **`mean = 2.863 ms`** (**chậm hơn `1.24×` ở trung bình**), `P50 = 2.832 ms`, `P95 = 3.024 ms`, `P99 = 3.437 ms`.
- **Ảnh hưởng:** Người dùng tăng `rustWorkerThreads` trên laptop 4C/4T (như i5-7300HQ) nhằm tăng tốc sẽ bị phản tác dụng: tăng độ trễ trung bình `24%` và kéo giật P99 tới `2.63×`.
- **Fix Blueprint:** Giữ tự động kẹp `rustWorkerThreads = 1` khi `Runtime.getRuntime().availableProcessors() <= 4` (đặc biệt trên integrated Singleplayer), ghi chú cảnh báo rõ ràng trong YACL tooltip & `README.md:128-130`, và chỉ khuyến nghị `T >= 2` trên máy chủ chuyên dụng `>= 8` luồng phần cứng.

---

## 4. Bảng kiểm toán 91 Mixin & Silent-Skip Audit

### 4.1 Tóm tắt Kết quả Xác minh OW2 ASM 9.11 (Trên 3 Modpack Thực — 841 JARs + JiJ)

| Chỉ số Kiểm toán Mixin | Giá trị / Kết quả |
| :--- | :--- |
| **Tổng số Mixin trong `tickrust.mixins.json` & `TickRustMixinPlugin`** | **91 / 91** (`17` Core Vanilla + `74` Compat; khớp 1:1, 0 rule mồ côi, 0 `@Overwrite`, 0 `@Redirect`) |
| **`ntm-1-21-1`** (264 mods incl. JiJ, 102,196 classes) | **54** `APPLIED_VERIFIED` \| **2** `DEFAULT_OFF` \| **3** `STOOD_DOWN` \| **32** `SKIPPED_NO_MOD` \| **`0` SILENT_SKIP_BUG** \| **`0` SIGNATURE_MISMATCH** |
| **`industrialization-hard-part-3` (`ihp3`)** (346 mods incl. JiJ, 110,276 classes) | **49** `APPLIED_VERIFIED` \| **2** `DEFAULT_OFF` \| **3** `STOOD_DOWN` \| **37** `SKIPPED_NO_MOD` \| **`0` SILENT_SKIP_BUG** \| **`0` SIGNATURE_MISMATCH** |
| **`create-only`** (293 mods incl. JiJ, 83,959 classes) | **58** `APPLIED_VERIFIED` \| **2** `DEFAULT_OFF` \| **0** `STOOD_DOWN` \| **31** `SKIPPED_NO_MOD` \| **`0` SILENT_SKIP_BUG** \| **`0` SIGNATURE_MISMATCH** |
| **Reflection Targets & CAO 24-Class Blacklist** | **5 / 5** reflection targets verified (`WorldSourceRegistry`, `EntityDoseProcessor$Dose`, `SmokeLocations`, `IceBlock.melt`); **24 / 24** CAO blacklist classes respected (0 chồng lấn). |
| **Cảnh báo cấu hình (`TR-AUD-062`)** | `"defaultRequire": 0` toàn cục hiện không che giấu lỗi nào trên 3 pack, nhưng cần nâng lên `require = 1` cho 17 Core + các cặp stateful Compat để chống im lặng khi cập nhật mod. |

### 4.2 Bảng Đầy đủ 91 / 91 Mixins

*(Ký hiệu Instance: `A` = `APPLIED_VERIFIED`, `O` = `DEFAULT_OFF` [xác minh bytecode OK khi bật], `SD` = `STOOD_DOWN` [đứng xuống có chủ đích, bytecode vẫn xác minh OK], `-` = `SKIPPED_NO_MOD` [mod không cài trong pack].)*

| # | Mixin Class (`me.thanhtnt2.tickrust.mixin...`) | Layer | Target Class & Method(s) | Instance (`ntm` / `ihp3` / `create`) | ASM Status | Parity / Safety Findings -> `TR-AUD-xxx` |
| :-: | :--- | :---: | :--- | :---: | :---: | :--- |
| 1 | `core.CoreLevelChunkSyncMixin` | Core | `LevelChunk#setBlockState(BlockPos,BlockState,boolean)` | `A / A / A` | `VERIFIED` | `TR-AUD-062`, `TR-AUD-063` |
| 2 | `core.PathFinderMixin` | Core | `PathFinder#findPath(PathNavigationRegion,Mob,Set,float,int,float)` | `A / A / A` | `VERIFIED` | `TR-AUD-031`, `TR-AUD-100` *(air-over-water + `FOLLOW_RANGE`)* |
| 3 | `core.LivingEntityPushMixin` | Core | `LivingEntity#pushEntities()V` | `A / A / A` | `VERIFIED` | **`TR-AUD-005`**, `TR-AUD-067`, `TR-AUD-099` *(Lithium default-ON `unpushable_cramming`)* |
| 4 | `core.NearestLivingEntitySensorMixin` | Core | `NearestLivingEntitySensor#doTick(ServerLevel,LivingEntity)V` | `A / A / A` | `VERIFIED` | `TR-AUD-090` *(no-op `return null`)* |
| 5 | `core.ItemEntityMergeMixin` | Core | `ItemEntity#mergeWithNeighbours()V` | `A / A / A` | `VERIFIED` | `TR-AUD-033` *(vs `GetItTogetherDrops`)* |
| 6 | `core.ExperienceOrbMergeMixin` | Core | `ExperienceOrb#scanForEntities()V` | `SD / SD / A` | `VERIFIED` | `TR-AUD-033` *(SD on `clumps`)* |
| 7 | `core.SensingMixin` | Core | `Sensing#hasLineOfSight(Entity)Z` (`HEAD`+`RETURN`) | `A / A / A` | `VERIFIED` | `TR-AUD-032` *(vs `ImprovedMobs`)* |
| 8 | `core.LivingEntityLosMixin` | Core | `LivingEntity#hasLineOfSight(Entity)Z` | `A / A / A` | `VERIFIED` | `TR-AUD-032`, `TR-AUD-099` *(vs `Sable`/`ImprovedMobs`/Lithium default-ON `raycast`)* |
| 9 | `core.ChunkMapTrackerMixin` | Core | `ChunkMap$TrackedEntity#updatePlayers(List)V` | `A / A / A` | `VERIFIED` | **`TR-AUD-004`**, `TR-AUD-099` *(P0 ghost entities + 9/12 slower)* |
| 10 | `core.ServerEntityCoalesceMixin` | Core | `ServerEntity#sendChanges()V` | `A / A / A` | `VERIFIED` | `TR-AUD-037` |
| 11 | `core.LevelTickBlockEntitiesClusterMixin` | Core | `Level#tickBlockEntities()V` (`HEAD`+`TAIL`) | `A / A / A` | `VERIFIED` | `TR-AUD-064`, `TR-AUD-099` *(Lithium `sleeping` wake O(N log N) sort)* |
| 12 | `core.CoreBlockEntityProfilerMixin` | Core | `LevelChunk$BoundTickingBlockEntity#tick()V` (`HEAD`+`RETURN`) | `A / A / A` | `VERIFIED` | `TR-AUD-064` |
| 13 | `core.ExplosionDdaMixin` | Core | `Explosion#explode()V` | `A / A / A` | `VERIFIED` | **`TR-AUD-006`**, `TR-AUD-099` *(P0 claim/Sable/event + Lithium default-ON `explosions`)* |
| 14 | `core.CollectingNeighborUpdaterMixin` | Core | `CollectingNeighborUpdater#{neighborChanged,updateNeighborsAtExceptFromFacing,shapeUpdate,runUpdates}` | `A / A / A` | `VERIFIED` | `TR-AUD-036` |
| 15 | `core.PotentialCalculatorMixin` | Core | `PotentialCalculator#{addCharge,getPotentialEnergyChange}` | `A / A / A` | `VERIFIED` | `TR-AUD-034` |
| 16 | `core.GovernorBlockEntityMixin` | Core | `LevelChunk$BoundTickingBlockEntity#tick()V` | `O / O / O` | `VERIFIED` | **`TR-AUD-007`** *(P0 when enabled)* |
| 17 | `core.GovernorEntityMixin` | Core | `ServerLevel#tickNonPassenger(Entity)V` (`@WrapWithCondition`) | `O / O / O` | `VERIFIED` | **`TR-AUD-007`**, `TR-AUD-035` |
| 18 | `compat.hbm.TileEntityLoadedBaseMixin` | Compat (`hbm`) | `TileEntityLoadedBase#{networkPackNT(Z)V,compilePayload()[B}` | `A / - / -` | `VERIFIED` | `TR-AUD-042` *(P1 NBT save loss)* |
| 19 | `compat.hbm.GolemAttributesMixin` | Compat (`golemcore`) | `Attributes#{has,modifierAmount}` | `A / - / -` | `VERIFIED` | `CLEAN` |
| 20 | `compat.hbm.GolemSavedDataCacheMixin` | Compat (`golemcore`) | `CompatSavedData#get(...)` (`HEAD`+`RETURN`) | `A / - / -` | `VERIFIED` | `TR-AUD-070` |
| 21 | `compat.hbm.EntityEffectHandlerMixin` | Compat (`hbm`) | `EntityEffectHandler#craterBiomeRadiation(LivingEntity)V` | `A / - / -` | `VERIFIED` | `TR-AUD-071` |
| 22 | `compat.hbm.HazardSystemMixin` | Compat (`hbm`) | `HazardSystem#{clearCaches,getHazardsFromStack}` | `A / - / -` | `VERIFIED` | `TR-AUD-071` |
| 23 | `compat.hbm.PollutionHandlerMixin` | Compat (`hbm`) | `PollutionHandler#diffuse(PollutionSavedData)V` | `A / - / -` | `VERIFIED` | `TR-AUD-044` *(P1 decay freeze)* |
| 24 | `compat.hbm.DistributionMixin` | Compat (`hbm`) | `Distribution#weightedShare(JJJJ)J` | `A / - / -` | `VERIFIED` | `TR-AUD-043`, `TR-AUD-055` |
| 25 | `compat.hbm.BlockEntityRBMKBaseMixin` | Compat (`hbm`) | `BlockEntityRBMKBase#moveHeat()V` | `A / - / -` | `VERIFIED` | `TR-AUD-045` *(P1 19x ReaSim)* |
| 26 | `compat.hbm.TileEntityHeatBoilerMixin` | Compat (`hbm`) | `TileEntityHeatBoiler#{getSendingTanks,getReceivingTanks}` | `A / - / -` | `VERIFIED` | `CLEAN` |
| 27 | `compat.hbm.TileEntityReactorZirnoxMixin` | Compat (`hbm`) | `TileEntityReactorZirnox#serverTick(...)V` | `A / - / -` | `VERIFIED` | `TR-AUD-046` *(P1 10x ports)* |
| 28 | `compat.hbm.HbmRadarIdleMixin` | Compat (`hbm`) | `TileEntityMachineRadarNT#{serverTick,updateSystem}` | `A / - / -` | `VERIFIED` | `TR-AUD-069` *(P2 2x active cost)* |
| 29 | `compat.hbm.HbmAbmRadarSyncMixin` | Compat (`hbm`) | `EntityMissileAntiBallistic#targetMissile()V` | `A / - / -` | `VERIFIED` | `CLEAN` *(chia sẻ `TR-AUD-069`)* |
| 30 | `compat.hbm.HbmSatelliteRadarSyncMixin` | Compat (`hbm`) | `SatelliteRadar#onCommandImpl(...)V` | `A / - / -` | `VERIFIED` | `CLEAN` *(chia sẻ `TR-AUD-069`)* |
| 31 | `compat.ntmspace.AtmosphereHandlerMixin` | Compat (`ntmspace`) | `AtmosphereHandler#getAtmosphere(Level,BlockPos,AtmosphereBlob)` | `A / - / -` | `VERIFIED` | `TR-AUD-047` *(P1 client/vacuum null)* |
| 32 | `compat.ntmspace.BreathingMixin` | Compat (`ntmspace`) | `Breathing#handleCorrosion(LivingEntity,CBT_Atmosphere)V` | `A / - / -` | `VERIFIED` | `CLEAN` |
| 33 | `compat.ntmspace.NeutronActivationMixin` | Compat (`ntmspace`) | `NeutronActivation#{registeredNeutron,livingTick}` | `A / - / -` | `VERIFIED` | `TR-AUD-048` *(P1 eager HbmLivingProps)* |
| 34 | `compat.ntmspace.TileEntityDysonReceiverMixin` | Compat (`ntmspace`) | `TileEntityDysonReceiver#isOccluded(Level,BlockPos)Z` | `A / - / -` | `VERIFIED` | `TR-AUD-073` |
| 35 | `compat.ntmspace.SatelliteSkyMixin` | Compat (`ntmspace`) | `SatelliteSky#tick(MinecraftServer)V` | `A / - / -` | `VERIFIED` | `TR-AUD-049` |
| 36 | `compat.ntmspace.OrbitalStationMixin` | Compat (`ntmspace`) | `OrbitalStation#update(Level)V` | `A / - / -` | `VERIFIED` | `TR-AUD-073` |
| 37 | `compat.pipes.NetworkSolverMixin` | Compat (`pipesnphysics`) | `NetworkSolver#{solve,gaussianSolve}` | `- / - / A` | `VERIFIED` | `TR-AUD-024`, `TR-AUD-055`, `TR-AUD-075` |
| 38 | `compat.nr.ShieldingRaycastMixin` | Compat (`nuclear_radiation`) | `ShieldingRaycast#cast(Level,Vec3,Vec3)AttenuationResult` | `A / A / A` | `VERIFIED` | `TR-AUD-081` |
| 39 | `compat.nr.NrBlockSourceMixin` | Compat (`nuclear_radiation`) | `BlockSourceChangeProcessor#markChanged(ServerLevel,BlockPos)V` | `A / A / A` | `VERIFIED` | `CLEAN` *(helper `TR-AUD-082`)* |
| 40 | `compat.nr.NrEntityDoseMixin` | Compat (`nuclear_radiation`) | `EntityDoseProcessor#{computeContamination,backgroundRadiation}` | `A / A / A` | `VERIFIED` | `CLEAN` *(helper `TR-AUD-082`)* |
| 41 | `compat.adpother.AdPotherWorldDataMixin` | Compat (`adpother`) | `adpother.pollution.WorldData#tick()V` | `A / A / A` | `VERIFIED` | `CLEAN` |
| 42 | `compat.adpother.AdPotherChunkEventsMixin` | Compat (`adpother`) | `adpother.events.ChunkEvents#onChunkTick(...)V` | `A / A / A` | `VERIFIED` | `CLEAN` |
| 43 | `compat.adpother.AdPotherWorldEventsMixin` | Compat (`adpother`) | `adpother.events.WorldEvents#onBlockChange(...)V` | `A / A / A` | `VERIFIED` | `CLEAN` |
| 44 | `compat.adpother.AdChimneysEventsMixin` | Compat (`adchimneys`) | `adchimneys.world.Events#onBlockChanged(...)V` | `A / A / A` | `VERIFIED` | `CLEAN` *(helper `TR-AUD-082`)* |
| 45 | `compat.smog.SmogSimulationMixin` | Compat (`smog`) | `dev.eecler.smog.Simulation#{step,absorption}` | `- / - / A` | `VERIFIED` | `TR-AUD-093`, `TR-AUD-095` |
| 46 | `compat.flowingfluids.FFFluidUtilsMixin` | Compat (`flowing_fluids`) | `FFFluidUtils#{matchInfiniteBiomes,checkBlockIsNonDisplacer,getStateForFluidByAmount,getBlockForFluidByAmount,isSame,placeConnected...}` (6 hooks) | `- / A / A` | `VERIFIED` | `CLEAN` *(cache `TR-AUD-023`)* |
| 47 | `compat.flowingfluids.FFConfigMixin` | Compat (`flowing_fluids`) | `FFConfig#{isFluidAllowed,validate,setFromBuff}` | `- / A / A` | `VERIFIED` | `CLEAN` |
| 48 | `compat.flowingfluids.FFWaterloggingMixin` | Compat (`flowing_fluids`) | `FFWaterlogging#{isLeveled,isLegacyWaterloggable}` | `- / A / A` | `VERIFIED` | `CLEAN` |
| 49 | `compat.flowingfluids.WaterFluidBeforeDestroyMixin` | Compat (`flowing_fluids`) | `WaterFluid#beforeDestroyingBlock(...)V` | `- / A / A` | `VERIFIED` | `TR-AUD-092` |
| 50 | `compat.flowingfluids.FlowingFluidTickFastPathMixin` | Compat (`flowing_fluids`) | `FlowingFluid#tick(Level,BlockPos,FluidState)V` | `- / SD / A` | `VERIFIED` | `CLEAN` *(SD on `fluidlogged`; helper `TR-AUD-074`)* |
| 51 | `compat.flowingfluids.CreateFluidContactMixin` | Compat (`fluid`) | `FluidContactEffectHandler#onEntityTick(EntityTickEvent$Pre)V` | `- / - / A` | `VERIFIED` | `TR-AUD-050` *(P1 fatal Slime fall)* |
| 52 | `compat.create.AirCurrentMixin` | Compat (`create`) | `AirCurrent#{tickAffectedEntities,findEntities}` | `- / A / A` | `VERIFIED` | `TR-AUD-076` *(stale `caughtEntities`)* |
| 53 | `compat.create.ChuteBlockEntityMixin` | Compat (`create`) | `ChuteBlockEntity#findEntities(F)V` | `- / A / A` | `VERIFIED` | **`TR-AUD-012`** *(P0 upward chute broken)* |
| 54 | `compat.create.ContinuousObbColliderMixin` | Compat (`create`) | `ContinuousOBBCollider#collideMany(...)CollisionResponse` | `- / A / A` | `VERIFIED` | `TR-AUD-027`, `TR-AUD-076`, `TR-AUD-086` |
| 55 | `compat.create.OxidationPropertiesMixin` | Compat (`createoxidized`) | `OxidationProperties#hasProperties(BlockState)Z` | `- / - / A` | `VERIFIED` | `CLEAN` |
| 56 | `compat.sable.SubLevelEntityCollisionMixin` | Compat (`sable`) | `SubLevelEntityCollision#collide(...)CollisionInfo` | `- / - / A` | `VERIFIED` | `TR-AUD-051` *(P1 drops `worldMotion`)* |
| 57 | `compat.sable.SubLevelPhysicsSystemMixin` | Compat (`sable`) | `SubLevelPhysicsSystem#handleBlockChange(...)V` | `- / - / A` | `VERIFIED` | `CLEAN` |
| 58 | `compat.sable.SubLevelInclusiveLevelEntityGetterMixin` | Compat (`sable`) | `SubLevelInclusiveLevelEntityGetter#get(...)V` (2 overloads) | `- / - / A` | `VERIFIED` | `CLEAN` |
| 59 | `compat.sable.ActiveSableCompanionMixin` | Compat (`sable`) | `ActiveSableCompanion#getAllIntersecting(...)Iterable` | `- / - / A` | `VERIFIED` | `CLEAN` |
| 60 | `compat.sable.RapierPhysicsPipelineMixin` | Compat (`sable`) | `RapierPhysicsPipeline#{addBox,addRope,dispose,prePhysicsTicks,physicsTick,handleBlockChange}` | `- / - / A` | `VERIFIED` | `TR-AUD-092` *(idle `postPhysicsTicks`)* |
| 61 | `compat.sable.RapierBoxHandleMixin` | Compat (`sable`) | `RapierBoxHandle#remove()V` | `- / - / A` | `VERIFIED` | `CLEAN` |
| 62 | `compat.sable.RapierRopeHandleMixin` | Compat (`sable`) | `RapierRopeHandle#remove()V` | `- / - / A` | `VERIFIED` | `CLEAN` |
| 63 | `compat.sable.MobRagdollSourceRecoveryMixin` | Compat (`sable_player_ragdoll`) | `MobRagdollSourceRecovery#{active,hasRecord}` | `- / - / A` | `VERIFIED` | `CLEAN` |
| 64 | `compat.world.HydraV1CapabilityOverlayMixin` | Compat (`hydrakernel`) | `V1CapabilityOverlay#onNeighborNotify(...)V` | `- / A / A` | `VERIFIED` | `CLEAN` *(helper `TR-AUD-082`)* |
| 65 | `compat.world.HydraDirtyGraphTrackerMixin` | Compat (`hydrakernel`) | `DirtyGraphTracker#onNeighborNotify(...)V` | `- / A / A` | `VERIFIED` | `CLEAN` *(helper `TR-AUD-082`)* |
| 66 | `compat.world.HydraCreateFluidCompatMixin` | Compat (`hydrakernel`) | `CreateFluidCompatModule#{isActive,onNeighborNotify}` | `- / A / A` | `VERIFIED` | `TR-AUD-095` |
| 67 | `compat.world.HydraChunkNodeAttachmentMixin` | Compat (`hydrakernel`) | `ChunkNodeAttachment#{indexNode,removeNode,scanChunkForHydraulicNodes,clearChunk}` | `- / A / A` | `VERIFIED` | `CLEAN` |
| 68 | `compat.world.SarosSlopesFluidMixin` | Compat (`sarosslopes`) | `SlopeFluidFlowEngine#handleFluidTickHook(...)Z` | `- / A / A` | `VERIFIED` | `CLEAN` *(helper `TR-AUD-082`)* |
| 69 | `compat.world.CableFacadeUtilsMixin` | Compat (`cable_facades`) | `FacadeUtils#getFacadeData(BlockGetter,BlockPos)` | `A / A / A` | `VERIFIED` | `CLEAN` *(helper `TR-AUD-040`)* |
| 70 | `compat.world.CableFacadeSavedDataMixin` | Compat (`cable_facades`) | `CableFacadeSavedData#{get,addFacade,addDirectionalFacade,removeFacade,removeDirectionalFacade}` | `A / A / A` | `VERIFIED` | `TR-AUD-040` *(P1 WeakHashMap cycle)* |
| 71 | `compat.world.FastLeafDecayMixin` | Compat (`fastleafdecay`) | `FastLeafDecay#notifyNeighbors(...)V` | `- / - / A` | `VERIFIED` | `CLEAN` *(helper `TR-AUD-082`)* |
| 72 | `compat.world.TreeHarvesterMixin` | Compat (`treeharvester`) | `NeoForgeLeafEvents#onNeighbourNotice(...)V` | `A / A / A` | `VERIFIED` | `CLEAN` *(helper `TR-AUD-082`)* |
| 73 | `compat.mobs.BornInChaosAnimationMixin` | Compat (`born_in_chaos_v1`) | `EntityAnimationFactory#onEntityTick(EntityTickEvent$Pre)V` | `SD / - / -` | `VERIFIED` | `TR-AUD-080` *(SD on `CoO`)* |
| 74 | `compat.mobs.BurntRainCacheMixin` | Compat (`burnt`) | `IsRainingProcedure#isGloballyRaining(LevelAccessor)Z` | `A / A / A` | `VERIFIED` | `TR-AUD-053` *(P1 Weather2/SimpleClouds)* |
| 75 | `compat.mobs.SereneSeasonsMeltMixin` | Compat (`sereneseasons`) | `RandomUpdateHandler#meltInChunk(ServerLevel,LevelChunk,float)V` | `A / A / A` | `VERIFIED` | `CLEAN` *(helper `TR-AUD-082`, `095`)* |
| 76 | `compat.mobs.RegrowthActionCoordinatorMixin` | Compat (`regrowth`) | `ActionCoordinator#coordinateLivingEntityActions(LivingEntity)V` | `A / A / A` | `VERIFIED` | `TR-AUD-079` *(P2 4x nerf)* |
| 77 | `compat.mobs.SporeLivingTickMixin` | Compat (`spore`) | `LivingTickEvent#TickEvents(EntityTickEvent$Pre)V` | `A / - / -` | `VERIFIED` | `CLEAN` *(desc drift `TR-AUD-055`)* |
| 78 | `compat.mobs.ZombieAwarenessScentMixin` | Compat (`zombieawareness`) | `ZAUtil#{tickAI,getSenseNearEntity}` | `A / - / -` | `VERIFIED` | `CLEAN` *(desc drift `TR-AUD-055`)* |
| 79 | `compat.mobs.RatsForgeEventsMixin` | Compat (`rats`) | `ForgeEvents#onLivingUpdate(EntityTickEvent$Post)V` | `A / A / A` | `VERIFIED` | `CLEAN` *(8.3.0 & 9.0.0 verified)* |
| 80 | `compat.mobs.RatsRebornHarvestMixin` | Compat (`rats`) | `BaseRatHarvestGoal#canUse()Z` | `A / A / A` | `VERIFIED` | `TR-AUD-055`, `TR-AUD-093` |
| 81 | `compat.mobs.BioForgeNaturalRuleMixin` | Compat (`bioforge`) | `NaturalInfectionManager#onLivingTick(EntityTickEvent$Pre)V` | `- / A / -` | `VERIFIED` | `TR-AUD-093` |
| 82 | `compat.mobs.VillagerGuardDutyMixin` | Compat (`villagerguardgunners`) | `GuardAutomaticDutyMovementGoal#tick()V` | `A / - / -` | `VERIFIED` | `TR-AUD-055`, `TR-AUD-093` |
| 83 | `compat.mobs.MowziesServerEventMixin` | Compat (`mowziesmobs`) | `ServerEventHandler#onLivingTick(EntityTickEvent$Pre)V` | `- / A / A` | `VERIFIED` | `TR-AUD-093` |
| 84 | `compat.mobs.DivineRpgTickerMixin` | Compat (`divinerpg`) | `Ticker#onEntityLeave(EntityLeaveLevelEvent)V` | `- / A / -` | `VERIFIED` | `TR-AUD-052` *(P1 3 clocks broken)* |
| 85 | `compat.mobs.RagdollImpactMixin` | Compat (`ragdoll_reactions`) | `MobImpactReactionHandler#onMobTick(Mob)V` | `- / - / A` | `VERIFIED` | `CLEAN` |
| 86 | `compat.industrial.MekanismHeatNetworkMixin` | Compat (`mekanism`) | `HeatNetwork#onUpdate()V` | `A / A / -` | `VERIFIED` | `TR-AUD-095` |
| 87 | `compat.industrial.MiItemNetworkMixin` | Compat (`modern_industrialization`) | `ItemNetwork#doNetworkTransfer(ServerLevel)V` | `- / A / -` | `VERIFIED` | `TR-AUD-094` |
| 88 | `compat.industrial.AdAstraFloodFillMixin` | Compat (`ad_astra`) | `FloodFill3D#run(...)Set` | `A / A / -` | `VERIFIED` | `TR-AUD-055`, `TR-AUD-094` |
| 89 | `compat.industrial.AdAstraGravityApiMixin` | Compat (`ad_astra`) | `GravityApiImpl#getGravity(ResourceKey)F` | `SD / SD / -` | `VERIFIED` | `TR-AUD-054` *(SD on `CoO`)* |
| 90 | `compat.industrial.XNetEnergyChannelMixin` | Compat (`xnet`) | `EnergyChannelSettings#tick(int,IControllerContext)V` | `A / A / -` | `VERIFIED` | `TR-AUD-078` *(P2 free RF)* |
| 91 | `compat.industrial.NuclearCraftHxMixin` | Compat (`nuclearcraftneohaul`) | `HeatExchangerLogic#prepareTransferProposals()V` | `- / A / -` | `VERIFIED` | `CLEAN` *(desc drift `TR-AUD-055`)* |

---

## 5. Bảng đánh giá JNI ROI (66 Native Exports)

### 5.1 Root-Cause Compiler & ABI Diagnosis (Đo thực nghiệm trên i5-7300HQ + JDK 21 C2)

> **CẢNH BÁO KIẾN TRÚC QUAN TRỌNG NHẤT CỦA ĐỢT KIỂM TOÁN (`audit_core_lab.md` & `TR-AUD-013`):**
> 1. **Lỗi biên dịch SSE2-only & Import `ucrtbase!floor`/`hypot`:** Quét bảng PE của `src/main/resources/natives/windows-x64/tickrust_native.dll` (`684,544 B`) chứng minh DLL hiện tại **import `floor` và `hypot` từ `api-ms-win-crt-math` (Windows UCRT)**! Dù `nativeCpuFeatures()` trả `cpuMask = 0x7` (SSE4.2 + AVX2 + FMA), `native/Cargo.toml` biên dịch ở baseline SSE2 và **0 hàm** trong toàn bộ codebase dùng `#[target_feature(enable = "avx2")]`. Kết quả: mọi lệnh `.floor()` trong vòng nóng Rust đều là **1 lời gọi hàm C ngoài qua DLL**, trong khi Java 21 C2 JIT phát lệnh phần cứng 1 chu kỳ `VROUNDSD` + AVX2!
> 2. **Bằng chứng A/B khi bật runtime `#[target_feature(enable = "avx2")]` (`core_lab_proto.dll` trên i5-7300HQ):**
>    - `ExplosionDDA`: **`2.38x–2.66x`** nhanh hơn v2.0.0 (`r=4`: `252.01 -> 105.73 µs`; `r=8`: `508.74 -> 200.38 µs`; `r=12`: `745.06 -> 280.12 µs`), đảo ngược từ `0.63x` *chậm hơn* Java thành **`1.65x–2.08x` *nhanh hơn* Java C2**!
>    - `PotentialCalculator` (Pre-packed SoA AVX2): **`1.90x–2.50x`** nhanh hơn v2.0.0 (`N=64`: `280.2 -> 147.7 ns` = **`1.41x`** Java; `N=512`: `2,075.8 -> 829.2 ns` = **`2.06x`** Java).
> 3. **Ngưỡng JNI đo thực tế trên i5-7300HQ:** Raw primitive JNI = **`11.36 ns/call`** (`nativeSelfTestAdd`), tăng lên **`42–95 ns/call`** khi kèm `DirectByteBuffer` lookup + `ShardedArena` `RwLock` + `Mutex`. **7 / 9 Core JNI kernels v2.0.0 đang có ROI âm so với Java 21 C2 ở ngưỡng hiện tại!**

### 5.2 Bảng Đầy đủ 66 / 66 Native Exports (`TickRustNative.java` ↔ `native/src/lib.rs`)

*(Số liệu in đậm có đơn vị chính xác đo trực tiếp trên `tickrust_native.dll` & i5-7300HQ từ `audit_core_lab.md`; các hàm compat còn lại dùng số liệu ước lượng phân tích từ `audit_p1_p2_rust.md`.)*

| # | `TickRustNative` Method | Nhóm | Live Prod? | Ngưỡng hiện tại | Chi phí JNI vs Java 21 C2 & Điểm hòa vốn `N` (i5-7300HQ) | Verdict | Hành động đề xuất |
| :-: | :--- | :---: | :---: | :--- | :--- | :--- | :--- |
| 1 | `nativeAbiVersion` | Infra | YES | 1x startup | ~`11.4 ns` vs `~1 ns` | **Keep Rust** | Tăng `ABI_VERSION = 2` (`TR-AUD-016`) |
| 2 | `nativeCpuFeatures` | Infra | YES | 1x startup | ~`20 ns` (CPUID 1 lần) | **Keep Rust** | Dùng để khởi tạo `OnceLock` AVX2 dispatcher (P1) |
| 3 | `nativeConfigurePool` | Infra | YES | Startup/cfg | ~`1 µs` *(Vòng 2 4C/4T: `T=2` `2.63×` P99, `T=4` `1.24×` mean)* | **Keep Rust** | Sửa race `Release/Acquire` (`TR-AUD-056`) + kẹp `T=1` trên `<=4C` (`TR-AUD-102`) |
| 4 | `nativeActiveHandles` | Infra | YES | `/status` | ~`20 ns` | **Keep Rust** | Giữ cho diagnostics & leak tests |
| 5 | `nativeEstimatedOffheapBytes` | Infra | YES | `/status` | ~`20 ns` | **Keep Rust** | Bổ sung thống kê TLS scratch (`TR-AUD-020`) |
| 6 | `nativePanicCount` | Infra | YES | `/status` | ~`20 ns` | **Keep Rust** | Giữ cho giám sát panic firewall |
| 7 | `nativeShutdownAll` | Infra | YES | Server stop | ~`50 µs` | **Keep Rust** | Bổ sung `reset_hdr()` + `shrink_tls_scratches()` (`TR-AUD-057`) |
| 8 | `nativeSelfTestAdd` | Infra | YES | `/bench`/test | **`11.36 ns`** (raw JNI floor) vs `2.89 ns` Java | **Keep Rust** | Giữ đo sàn độ trễ JNI |
| 9 | `nativeSelfTestPanicFirewall` | Test | TEST | Test only | ~`5 µs` | **Keep Rust** | Giữ cho kiểm chứng CI panic firewall |
| 10 | `nativeArenaCreateDummy` | Test | TEST | Test only | ~`100 ns` | **Keep Rust** | Từ chối `size < 0` (`TR-AUD-087`) |
| 11 | `nativeArenaFree` | Infra | YES | Unload/off | ~`100 ns` | **Keep Rust** | Giữ giải phóng arena xác định |
| 12 | `nativeCoreSolveAStar` | Core | **NO** | Dead (v1) | `12.78 µs` (`32×4×32`), 6 `Vec` allocs/call | **Remove Dead Export** | Đã bị thay bởi Voxel A\* / B5 (`TR-AUD-055`) |
| 13 | `nativeCoreEntitySpatialPush` | Core | YES | `N >= 64` | **Đo thực:** `N=64`: **`7.89 µs`** E2E vs **`3.85 µs`** JavaGrid (**`0.49x`**); `N=256`: `37.99 µs` vs **`19.72 µs`** (**`0.52x`**); Vòng 2 `2B`: **`+2.532 ms` vs Lithium** & `>18,724` tràn `1 MB` cap! | **Move to Pure Java 21** | Chuyển sang Pure Java 2-block Spatial Hash (`N>=128`, P6); stand-down Lithium (`TR-AUD-099`), vá cap (`TR-AUD-101`) |
| 14 | `nativeCoreEntitySpatialMerge` | Core | YES | `N >= 32` | **Đo thực:** `N=32`: **`3.48 µs`** vs `0.41 µs` O(N²) Java (**`8.6x` chậm hơn!**); `N=256`: `19.40 µs` vs **`10.59 µs`** JavaGrid (**`0.55x`**); **KHÔNG thắng JavaGrid!** | **Move to Pure Java 21** | Chuyển sang Pure Java 21 (O(N²) `<128`, JavaGrid `>=128`, P6) + sửa `TR-AUD-033` |
| 15 | `nativeCoreTrackerDiff` | Core | **NO** | `E*P >= 64` (dead) | **Đo thực:** SP (`P=1`) **KHÔNG BAO GIỜ hòa vốn** (`0.35x` ở `64`, `0.93x` ở `1024`); SMP (`P=8`) hòa vốn ở **`E*P >= 1,024`** (`1.20x–1.38x`); Vòng 2 `E=10k×P=8/20` tràn `512 KB` (`+22.5 MB` leak)! | **Remove Dead / Wire SMP Only (`>=2048`)** | Hoặc xóa dead export + 4 TLS buffers (`TR-AUD-101`), hoặc nối riêng SMP `E*P >= 2,048` theo lô (P8) |
| 16 | `nativeCoreExplosionDda` | Core | YES | `r >= 3.0` | **Đo thực:** v2 SSE2 **thua Java (`0.63x–0.72x`)** (`252 vs 174 µs` ở `r=4`); bật **AVX2 `VROUNDSD`** thắng **`1.65x–2.08x`** (`105.7 vs 174.4 µs` ở `r=4`, `200.4 vs 416.3 µs` ở `r=8`)! | **Keep Rust + Add AVX2** | Bật `#[target_feature(enable="avx2")]` (P1) + vá P0 `TR-AUD-006` & re-entrancy `TR-AUD-003` |
| 17 | `nativeCorePotentialEval` | Core | YES | `N >= 64` | **Đo thực:** v2 E2E **thua mọi `N`** (`363.8 vs 208.5 ns` ở `N=64` = **`0.57x`**); **Pre-packed SoA AVX2** thắng từ **`N >= 32`** (`147.7 ns` = `1.41x` ở `64`, **`2.06x`** ở `512`)! | **Move to Pure Java 21** *(hoặc **Keep + Persistent SoA AVX2**)* | Nếu copy mỗi lần -> Pure Java; nếu nâng cấp Persistent SoA + AVX2 (P4) -> lãi `1.41x–2.06x` + sửa `TR-AUD-034` |
| 18 | `nativeCoreVoxelCreateWorld` | Core | YES | 1/dim | ~`200 ns` | **Keep Rust + Upgrade Algorithm** | Nâng lên `BitVoxelWorld` (`u64[64]`, 1–2 KB/sec, P4) |
| 19 | `nativeCoreVoxelUploadSection` | Core | YES | Cache miss | **Đo thực:** **`2.79 µs`/section** (2 KB copy + scan) | **Keep Rust + Fix Bug** | Sửa LRU sync (`TR-AUD-022`), nâng `BitSection` (P4) |
| 20 | `nativeCoreVoxelPatchBatch` | Core | YES | Batch <=256 | **Đo thực:** `N=1: 104.6 ns`; `N=16: 12.2 ns/p`; `N=256: 6.5 ns/p` | **Keep Rust (Batched)** | Thiết kế batch tốt; giữ trong `BitVoxelWorld` |
| 21 | `nativeCoreVoxelEvictSection` | Core | YES | Chunk unload | ~`60 ns` × **24 lần/chunk unload** | **Optimize Batching** | Gộp thành `EvictChunk(cx, cz)` (1 JNI thay 24 JNI!) |
| 22 | `nativeCoreVoxelRaycastLos` | Core | YES | Per mob LOS | **Đo thực:** `4 blk`: **`138.7 ns`** JNI vs **`44.1 ns`** Java (`0.32x`); `64 blk`: `703.7` vs `466.9 ns` (`0.66x`); **thua Java `1.5x–3.1x` ở mọi độ dài!** | **Move to Pure Java 21** | Chuyển sang Pure Java `long[64]`/`byte[2048]` DDA (P6) + vá `TR-AUD-032` |
| 23 | `nativeCoreVoxelSolveAStar` | Core | YES | Per mob path | **Đo thực:** v2 Hash A\* thắng ở Open/Maze (`7.49×–10.21×`) nhưng tụt `1.24×` ở `85%` fallback & rò `+46.9 MB/s` (`12288`); **B5 FlatBiDir Rust** thắng v2 **`2.6x–90.4x`** và thắng Java FlatBiDir **`1.51x–1.88x`**! | **Keep Rust + Upgrade Algorithm** | **Flagship v2.1 (P2):** Thay Hash A\* bằng B5 `FlatUni`/`FlatBiDir` + sửa pow2 `16384` (`TR-AUD-018`) & parity (`TR-AUD-031`, `100`) |
| 24 | `nativeCoreGovernorRecordTick` | Core | YES | 1/tick | **Đo thực:** `455.2 ns` vs `564.7 ns` Java (`1.24x` = chỉ tiết kiệm `0.11 µs`/tick); còn tra chunk qua JNI mất `37.2 ns` vs `2–4 ns` Java! | **Move to Pure Java 21** | Chuyển sang Pure Java Predictive Governor v2 + Per-Chunk Heat Map (P7) |
| 25 | `nativeCoreGovernorReset` | Core | YES | Disable/stop | ~`70 ns` | **Move to Pure Java 21** | Gỡ bỏ cùng #24 |
| 26 | `nativeTelemetryCreate` | Core | YES | 1x lazy | ~`130 ns` | **Move to Pure Java 21** | Gỡ bỏ cùng #27–#28 (`BE_PROFILE_BUCKETS` đã ở Java) |
| 27 | `nativeTelemetryRecord` | Core | YES | Batch 128 | **Đo thực:** **`907.2 ns`** vs **`340.8 ns`** Java (**`2.66x` chậm hơn** ở batch 128; thua ở mọi `N=4..1024`!) | **Move to Pure Java 21** | Xóa JNI, dùng trực tiếp mảng Java |
| 28 | `nativeTelemetryExportTop` | Core | YES | `/tickrust top` | ~`3 µs` | **Move to Pure Java 21** | Xóa JNI -> có fallback đầy đủ khi native tắt |
| 29 | `nativeCoreTelemetryRecordHdr` | Core | YES | **Mỗi lệnh kernel!** | **Đo thực:** **`42.00 ns`** vs **`5.39 ns`** Java (**`7.8x` chậm hơn** — ROI âm tệ nhất toàn dự án!) | **Move to Pure Java 21** | Thay bằng mảng `long[64*64]` tĩnh Pure Java (P6) |
| 30 | `nativeCoreTelemetryExportHdr` | Core | YES | `/tickrust diag` | ~`1.5 µs` | **Move to Pure Java 21** | Xóa JNI, hết lỗi trả `null` khi native OFF |
| 31 | `nativeCoreTelemetryResetHdr` | Core | YES | `/diag reset` | ~`125 ns` | **Move to Pure Java 21** | Xóa JNI, hết rò rỉ World A -> World B (`TR-AUD-057`) |
| 32 | `nativeHbmRadCreateWorld` | HBM | YES | 1/dim | ~`530 ns` | **Keep Rust** | Thêm trần section toàn cục (`TR-AUD-020`) |
| 33 | `nativeHbmRadLoadChunk` | HBM | YES | Chunk load | ~`50 ns` | **Keep Rust** | Nạp dữ liệu từ `ChunkSidecar` (`TR-AUD-008`) |
| 34 | `nativeHbmRadUnloadChunk` | HBM | YES | Chunk unload | **O(N_sections) scan!** | **Optimize Batching / Fix Bug** | Lập chỉ mục chunk->sections O(1) + flush trước unload (`TR-AUD-008`, `068`) |
| 35 | `nativeHbmRadGet` | HBM | YES | **Rất cao (per entity)** | **~`5–15 µs` (LỖI `memory_bytes()` O(N) — chậm ~500x!)** vs ~`20 ns` sau sửa | **Optimize Batching / Fix Bug** | **Vá khẩn `TR-AUD-021`** (`with_ref` O(1)) + cân nhắc batch query |
| 36 | `nativeHbmRadSet` | HBM | YES | Per rad write | ~`80 ns` (sau sửa `memory_bytes`) | **Keep Rust + Fix Bug** | Bỏ duyệt O(N) `memory_bytes()` (`TR-AUD-021`) |
| 37 | `nativeHbmRadIncrement` | HBM | YES | Per emitter | ~`90 ns` (sau sửa `memory_bytes`) | **Keep Rust + Fix Bug** | Sửa delta âm + `memory_bytes()` (`TR-AUD-021`, `068`) |
| 38 | `nativeHbmRadDecrement` | HBM | YES | Per scrubber | ~`90 ns` (sau sửa `memory_bytes`) | **Keep Rust + Fix Bug** | Sửa `memory_bytes()` (`TR-AUD-021`) |
| 39 | `nativeHbmRadRebuildSection` | HBM | YES | <=16 sec/tick | ~`100 ns` JNI vs **`5–15 µs`** (BFS 4096 voxel) | **Keep Rust** | ROI cao; sửa tường `RadiationWalls.isWall` (`TR-AUD-009`) |
| 40 | `nativeHbmRadStepTick` | HBM | YES | 1/rad tick | ~`30 ns` JNI vs **`50 µs–3 ms`** compute | **Keep Rust + Fix Bug** | Cache `face_contacts`, sửa bảo toàn khối lượng & xóa `backup[64]` (`TR-AUD-068`) |
| 41 | `nativeHbmRadClear` | HBM | YES | Admin/reset | ~`1 µs` | **Keep Rust** | Giữ |
| 42 | `nativeHbmRadExportChunkMaxima` | HBM | YES | Sync/render | ~`5–30 µs` | **Keep Rust + Fix Bug** | Dùng `with_ref` + bỏ cắt cụt 4096 (`TR-AUD-008`) |
| 43 | `nativeHbmRadExportActiveSections` | HBM | YES | Save/disable | ~`5–50 µs` | **Keep Rust + Fix Bug** | Xuất từng pocket + bỏ cắt cụt 4096 (`TR-AUD-008`) |
| 44 | `nativeHbmNukeMk5March` | HBM | YES | Burst (32k ray/t) | **~`5 ms` copy 17 MB/tick + 34 MB bitset churn!** vs `2–10 ms` compute | **Optimize Batching / Fix Bug** | Lưu volume 1 lần trong Rust arena handle + AVX2 + vá `TR-AUD-011` |
| 45 | `nativeHbmVntMarch` | HBM | YES | Burst (size 8..40) | ~`50–500 µs` | **Keep Rust + Add AVX2** | Bỏ copy `atten` & `FxHashMap` (`TR-AUD-058`) + vá `TR-AUD-010` |
| 46 | `nativeHbmWeightedShareU128` | HBM | **NO** | Dead | ~`25 ns` JNI vs `~3 ns` Java `multiplyHigh` (**lỗ!**) | **Remove Dead Export** | Xóa (`TR-AUD-055`) |
| 47 | `nativeHbmSolveDebitBatch` | HBM | **NO** | Dead | ~`200 ns` JNI vs `~100 ns`, 2 `Vec` allocs | **Remove Dead Export** | Xóa (có lỗi dupe `TR-AUD-028`) |
| 48 | `nativeHbmRbmkHeat2D` | HBM | **NO** | Dead | ~`300 ns` JNI vs `~300 ns` Java C2 (`15×15`) | **Remove Dead Export** | Xóa (`TR-AUD-055`, `072`) |
| 49 | `nativeCompatFloodFill3D` | NTM:Space | **NO** | Dead | ~`2–20 µs` JNI vs `10–300 µs` (>1k block) | **Remove Dead Export** *(hoặc Wire sau khi sửa)* | Chỉ đáng giữ nếu sửa `IBlockSealable` & `maxBlocks` (`TR-AUD-055`) |
| 50 | `nativeCompatPipesGaussianSolve` | Pipes | YES | `4..256` dense | `N=4..12`: lỗ (`~500 ns` JNI vs `~200 ns` Java); **`N >= 16..256`: lãi lớn** | **Keep Rust (Batched)** | Nâng ngưỡng tối thiểu lên **`N >= 16`** + AVX2 (P1) |
| 51 | `nativeCompatPipesSparseCg` | Pipes | **NO** | Dead | Unused (`solve_network` có sẵn PCG) | **Remove Dead Export** | Xóa (có lỗi tràn `nnz=-1` `TR-AUD-025`) |
| 52 | `nativeCompatPipesSolveNetwork` | Pipes | YES | `n>=4 \|\| m>=4` | `n=4..12`: biên/lỗ; **`n >= 16`: lãi mạnh** (`5 µs–5 ms`) | **Keep Rust + Add AVX2** | Nâng ngưỡng lên `n >= 16`, pool scratch `Vec`, vá `TR-AUD-024`/`075` |
| 53 | `nativeCompatCreateCollideMany` | Create | YES | `>= 16` boxes | ~`0.5–5 µs` JNI vs `2–30 µs` compute (SoA tốt!) | **Keep Rust + Add AVX2** | Vector hóa AVX2 4-wide `f64` broadphase (P1), pool `candidates`, vá `TR-AUD-027`/`076` |
| 54 | `nativeCompatFFCreateWorld` | Fluids | YES | 1/dim | ~`230 ns` | **Keep Rust** | Giữ + nâng Dual-Layer `FluidLogged` (P11) |
| 55 | `nativeCompatFFBeginTick` | Fluids | YES | 1/tick/dim | ~`35 ns` | **Keep Rust** | Không đáng kể |
| 56 | `nativeCompatFFUploadSection` | Fluids | YES | Cache miss | **`4.70 µs`** fill / **`6.89 µs`** evict (Chaos S3) | **Keep Rust + Fix Bug** | Đổi O(2048) sang O(1) LRU (`TR-AUD-058`) + bỏ trần 64 fluid (`TR-AUD-023`) |
| 57 | `nativeCompatFFPatchVoxel` | Fluids | **NO** | Dead | Bị thay bởi `PatchBatch` | **Remove Dead Export** | Xóa (`TR-AUD-055`) |
| 58 | `nativeCompatFFPatchBatch` | Fluids | YES | Batch <=256 | ~`0.5–1 µs` JNI vs `1–3 µs` | **Keep Rust (Batched)** | Sửa non-pow2 `patchBuf(5120 -> 8192)` (`TR-AUD-018`) |
| 59 | `nativeCompatFFEvictSection` | Fluids | YES | Chunk unload | ~`60 ns` × 24/chunk | **Optimize Batching** | Gộp thành `EvictChunk(cx, cz)` + vá trần 64 fluid (`TR-AUD-023`) |
| 60 | `nativeCompatFFSolveSlope` | Fluids | **NO** | Dead | Bị thay bởi `SolveSlopePacked` | **Remove Dead Export** | Xóa (`TR-AUD-055`) |
| 61 | `nativeCompatFFSolveSlopePacked` | Fluids | YES | Cao (per tick) | ~`35 ns` (0 buffer, trả `jlong`!) vs `0.3–3 µs` | **Keep Rust (Batched)** | Thiết kế JNI chuẩn mực (0 alloc, 0 buffer) |
| 62 | `nativeCompatFFSolveConnectedPlace` | Fluids | YES | TB (pressure) | ~`100–500 ns` vs `1–50 µs` | **Keep Rust** | ROI cao (lọc tầng Y O(1) + BFS off-heap) |
| 63 | `nativeCompatNrBatchDda` | NR | **NO** | Dead | ~`2–20 µs` vs `10–200 µs` | **Remove Dead Export** *(hoặc sửa vật lý rồi nối)* | Sai vật lý `segLen`/512 bước (`TR-AUD-055`) |
| 64 | `nativeCompatSmogStep2D` | Smog | **NO** | Dead | 5 allocs/call; lỗ vs Java | **Remove Dead Export** | Xóa (có lỗi `TR-AUD-027`) |
| 65 | `nativeCompatSweptAabbVoxels` | Sable | **NO** | Dead | 3 buffer leases + AoS copy -> thua Java C2 | **Remove Dead Export** | Xóa (có lỗi `min_y=NaN` `TR-AUD-027`) |
| 66 | `nativeCompatMekHeatStep` | Mekanism | **NO** | Dead | 6 `Vec` allocs/call; lỗ vs Java | **Remove Dead Export** | Xóa (có lỗi `+Inf` `TR-AUD-027`) |

**Tổng kết Phân loại 66 JNI Exports (Căn chỉnh theo thực nghiệm i5-7300HQ):**
- **Keep Rust / Optimize Batching (Infra / Test / Batched / Add AVX2 / Upgrade Algorithm / Fix Bug):** **41** exports (`9` Infra `#1–#8, #11` + `2` Test `#9–#10` + `30` Production kernels: `6` Core `#16, #18–#21, #23`, `14` HBM `#32–#45`, `2` Pipes `#50, #52`, `1` Create `#53`, `7` FlowingFluids `#54–#56, #58–#59, #61–#62`).
- **Move to Pure Java 21 (Negative ROI đã chứng minh bằng đo đạc):** **12** exports (`#13` `SpatialPush`, `#14` `SpatialMerge`, `#17` `PotentialEval` [hoặc giữ Rust nếu nâng lên Persistent SoA AVX2 ở P4 -> còn 11 chuyển Java, 42 giữ Rust], `#22` `VoxelRaycastLos`, `#24–#25` `GovernorRecordTick/Reset`, `#26–#28` `TelemetryCreate/Record/ExportTop`, `#29–#31` `TelemetryRecordHdr/ExportHdr/ResetHdr`).
- **Remove Dead JNI Exports (`Live = NO`, 0 caller production):** **13** exports (`#12` `CoreSolveAStar`, `#15` `CoreTrackerDiff` [hoặc nối riêng cho SMP `E*P >= 2048` ở P8], `#46–#49` `HbmWeightedShareU128/SolveDebitBatch/RbmkHeat2D/FloodFill3D`, `#51` `PipesSparseCg`, `#57` `FFPatchVoxel`, `#60` `FFSolveSlope`, `#63–#66` `NrBatchDda/SmogStep2D/SweptAabbVoxels/MekHeatStep`). *(Tổng khớp tuyệt đối: **`41 + 12 + 13 = 66 / 66`**.)*

---

## 6. Đánh giá lỗ hổng Test Suite & Benchmark

### 6.1 Kiểm toán toàn bộ 10 Bộ kiểm thử JUnit & `native/benches/kernels_bench.rs`

Dù `cargo test` (`40/40`) và `.\gradlew.bat test --rerun` (`41/41`) đều báo **PASS**, toàn bộ **12 lỗi P0-Critical** và **45 lỗi P1-High** vẫn lọt qua bộ kiểm thử do 4 nhóm lỗ hổng hệ thống ("green-lie"):

| Bộ kiểm thử / Benchmark | Số Test | Vấn đề Cốt lõi & Điểm mù Đã xác minh (`TR-AUD-083..085, 097`) |
| :--- | :---: | :--- |
| **`ChaosStressSandboxTest.java`** (`409` LOC) | 4 | **ABI hỏng (`TR-AUD-084`):** Đóng gói sai 56-byte `SpatialPush` ghi `flags = 0` (Rust bỏ qua toàn bộ 500 thực thể!) và sai 24-byte `TrackerDiff` (`playerViewSq ~ 1e-323`), vẫn pass `>= 0`; `trueDisableProof` chỉ đếm lambda giả; comment Rats 8.3.0 lỗi thời (`TR-AUD-097`). |
| **`InstanceBytecodeCompatTest.java`** (`1,098` LOC) | 6 | **9 điểm mù (`TR-AUD-083`):** Không kiểm tra chữ ký tham số/`static`/`CI` vs `CIR`/overload của Mixin; `methodContainsInvoke` trả `true` cho target sai cú pháp; bỏ qua `@At(FIELD\|NEW\|INVOKE_ASSIGN\|ordinal)`; bỏ lọt JiJ JARs & `scalablelux`; coi mọi đụng độ `net/minecraft/*` là "an toàn" (lọt Sable/GetItTogetherDrops/ImprovedMobs); chỉ kiểm tra 2/6 luật Jasione; chỉ quét 3 lớp cho biên giới gói (lọt `TR-AUD-039`!); chưa từng gọi `shouldApplyMixin()`. |
| **`CoreKernelsParityTest.java`** (`272` LOC) | 5 | **Tự-parity vòng tròn (`TR-AUD-085`):** Chỉ so Rust với Java fallback của chính TickRust (không so Vanilla 1.21.1); A\* chỉ test kernel v1 phẳng `12×3×12` thay vì v2 `CoreAStarEngine`, assertion 1 chiều; test hàm chết `computeVisibilityDeltas`; `PotentialCalculator` khẳng định giá trị sai tại `distSq == 0`. |
| **`CoreV2EngineParityTest.java`** (`790` LOC) | 5 | Gọi thẳng JNI thô, bỏ qua `CoreVoxelGridBridge` LUT/eviction ring (`TR-AUD-022`, `030`); LOS chỉ bắn 1 tia thẳng ngang `(1.3,4.5,4.5)->(13,4.5,4.5)` (0 tia chéo/âm/cạnh); Governor allowlist chỉ test chuỗi tên (bỏ lọt piston/coolant/boss); `PinnedDirectBuffer` chỉ test đơn luồng (bỏ lọt `TR-AUD-002`, `003`, `018`). |
| **`FluidCreateSableV101ParityTest.java`** (`693` LOC) | 4 | **Bộ test mạnh nhất** (đối chiếu trực tiếp lớp thật `PipesNPhysics 3.4.0` & `Create 6.0.10`), nhưng bỏ trống hoàn toàn `FFTickFastPath` (`921` LOC) & `FFFluidCaches` (`532` LOC) và không fuzz `NaN`/`±Inf` hoặc chất lỏng #65+. |
| **`HbmCompatParityTest.java`** (`188` LOC) | 4 | Không đối chiếu lớp HBM thật; 0 test cho `HbmRustRadiationBackend` save/unload/stop flush (`TR-AUD-008`), `RadiationWalls` (`TR-AUD-009`), MUT stand-down, hay bật-lại VNT/MK5. |
| **`NativeFoundationTest.java`** (`125` LOC) | 6 | Chỉ test happy-path TOML & pool đơn luồng; thiếu fuzzing TOML (`TR-AUD-061`), test thread-exit cap leak (`TR-AUD-017`), test đa tiến trình khóa DLL Windows (`TR-AUD-015`), và kiểm tra Dedicated Server `URLClassLoader`. |
| **`NtmSpace` / `Tier1` / `Tier23CompatParityTest`** (`359` LOC) | 7 | 100% tự-parity trên các bridge chết (`FloodFill3D`, `NrDda`, `Smog`, `SweptAABB`, `MekHeat`); **~25 / 45 module sản xuất có 0 test** (`CollectingNeighborUpdater`, `ChunkMapTracker`, `ServerEntityCoalesce`, `CoreBlockEntityCluster`, `AdAstra`, `XNet`, `DivineRPG`, `Burnt`, `Regrowth`, `CableFacades`, `HydraKernel`, `SarosSlopes`, `LeafEvents`, `AdChimneys`, `MobCompatCaches`). |
| **`native/benches/kernels_bench.rs`** (`180` LOC) | 7 nhóm | Chỉ phủ 7/~20+ kernel (bỏ trống toàn bộ nhóm v2.0.0 Core + HBM Rad/MK5), đầu vào lý tưởng hóa (Create OBB chưa xoay, Pipes 1D không van/crest), và **không có benchmark vượt biên JNI vs Java 21 C2** để phát hiện lỗi SSE2/`ucrtbase!floor` (`TR-AUD-013`, `097`). |

### 6.2 Danh sách Ưu tiên Bổ sung Test & Benchmark (`T-01` .. `T-14`)

| ID | Ưu tiên | Tên Bài kiểm thử / Benchmark cần thêm | Bắt được lỗi nào ngay lập tức |
| :-: | :---: | :--- | :--- |
| **T-01** | **P0** | **JNI Aliasing, ReadOnly & Special-Float Torture Suite** (truyền `in==out`, `.slice()` chồng lấn, `asReadOnlyBuffer()`, `NaN`/`±Inf`/`i32::MIN/MAX` qua toàn bộ 66 exports) | `TR-AUD-001`, `019`, `024`, `025`, `026`, `027`, `028`, `059`, `072`, `087` |
| **T-02** | **P0** | **Nâng cấp `InstanceBytecodeCompatTest` Toàn diện** (chữ ký đầy đủ + `static` + overload + `@At(FIELD\|NEW\|ordinal)` + JiJ JARs + đụng độ vanilla + Lithium `0.15.4` Default-ON vs Opt-In + 6/6 Jasione + quét 192 `.class` cho `.api`/client/`.compat.*` + gọi thật `shouldApplyMixin()`) | `TR-AUD-006`, `032`, `033`, `039`, `062`, `067`, `083`, `099` |
| **T-03** | **P0** | **Same-Thread Re-Entrancy & 8-Thread Concurrency Stress Test** (vụ nổ lồng nhau trên `PinnedDirectBuffer`, YACL/ConfigWatcher tắt live song song Server thread, `DirectBufferPool` thread-exit + cross-thread `Lease.close()`, non-pow2 `12288`/`5120`, tràn trần `pushInBuf > 1 MB` & `DELTA_BUF > 512 KB`) | `TR-AUD-002`, `003`, `017`, `018`, `038`, `056`, `082`, `101` |
| **T-04** | **P0** | **Multi-World Reload GC & Off-Heap Leak Test (`World A -> Stop -> World B × 10`)** (kiểm chứng `WeakReference<ServerLevel>` bị GC sạch, `activeHandles == 0`, `TOTAL_POOLED/PINNED == 0`, HDR & `BE_PROFILE_BUCKETS` sạch) | `TR-AUD-017`, `020`, `040`, `054`, `057`, `070`, `082` |
| **T-05** | **P0** | **Windows Multi-Process DLL Extraction Race Test** (khởi chạy đồng bộ 4 JVM con vào thư mục cache trống, xác minh 4/4 `ACTIVE` và 0 tệp `staging-*.tmp` mồ côi) | `TR-AUD-014`, `015`, `016` |
| **T-06** | **P0** | **Vanilla 1.21.1 Ground-Truth Core Parity & Mass-Scale Supreme Law Suite** (so trực tiếp với hành vi Vanilla: `ChunkMap` render distance 4 + Spectator; `Warden`/`IronGolem` `doPush` + `Team.CollisionRule` + cramming 23 vs 24; `Explosion` `shouldBlockExplode` + `KnockbackEvent`; `PotentialCalculator` `distSq==0 -> +Inf`; `WalkNodeEvaluator` rail/hazard/air-over-water/maxFallDistance/`FOLLOW_RANGE`/partial-path; `CollectingNeighborUpdater` 0-tick piston/Observer; 23/23 dynamic parity probes + 0 Lithium `0.15.4` regression) | `TR-AUD-004`, `005`, `006`, `031`, `032`, `033`, `034`, `036`, `037`, `099`, `100` |
| **T-07** | **P0** | **Governor Safety, Resonance & Spike-Poison Suite** (kiểm chứng Tier-0 coolant/pipe/pylon/AMS/piston/pet/boss; không tồn tại `tickCount % K` resonance; kẹp EWMA trước 30s freeze; không nhảy pha `worstWaitGap > maxStride`) | `TR-AUD-007`, `035`, `066` |
| **T-08** | **P1** | **HBM Radiation Persistence, Wall Predicate, VNT/MK5 Protection & `TileEntityLoadedBase` Save Test** | `TR-AUD-008`, `009`, `010`, `011`, `021`, `041`–`046`, `068`, `069` |
| **T-09** | **P1** | **Create Chute Upward Suction, Create:Fluid Slime Landing Tick & Sable `worldMotion` Parity Test** | `TR-AUD-012`, `050`, `051`, `076` |
| **T-10** | **P1** | **FlowingFluids 70+ Fluids Eviction, LRU Sync & `NoRandomTicks` Inversion Test** | `TR-AUD-022`, `023`, `074` |
| **T-11** | **P1** | **Remaining Compat Regression Suite** (DivineRPG 3 clocks + `/reload`, Burnt Weather2/SimpleClouds, Ad Astra gravity reload/client-sync, NTM:Space vacuum/client `null`/Dyson `/time set`, XNet RF cost, Regrowth `(0,0,0)` & rate) | `TR-AUD-047`–`049`, `052`–`054`, `073`, `077`–`081` |
| **T-12** | **P1** | **`TickRustStartupConfig` Adversarial TOML Fuzz & Crash-Safety Test** (BOM, `'single'`, `#` trong chuỗi, `yes`/`1`/`tru`, duplicate keys, concurrent read/write, atomic save) | `TR-AUD-061`, `065` |
| **T-13** | **P1** | **Fix `ChaosStressSandboxTest` ABI Packing & Real Live-Toggle Test** (sửa `flags = FLAG_PUSHABLE \| FLAG_LIVING`, assert non-zero cramming/deltas, kiểm tra thật cache release sau toggle) | `TR-AUD-084`, `085` |
| **T-14** | **P2** | **Dedicated Server Strict `URLClassLoader` Gate + Expanded Criterion & JMH JNI-Crossover Benchmark** (kiểm tra tự động AVX2 vs SSE2 vs Java 21 C2 + Rayon 4C/4T `T=1/2/4` contention trong CI + chạy thực `runServer` headless smoke test trên 3 modpack) | `TR-AUD-013`, `060`, `097`, `102` |

---

## 7. Đề xuất Tính năng Tối ưu Mới (v2.1 / v3.0 — Core-First Roadmap)

> **Triết lý Core-First (Căn chỉnh theo thực nghiệm i5-7300HQ & 7 Spark Profiles thật):**
> 1. **Ưu tiên số 1 là Core Vanilla 1.21.1 (`P1`–`P8`)**: Các nút cổ chai Core Vanilla chưa được v2.0.0 khai thác triệt để chiếm **25–45% `tickServer`** trên mọi modpack (`PoiManager.checkConsistencyWithBlocks` `19.61%`, `NaturalSpawner` `2.3–7.4%`, `Entity.collide` `2.8–5.4%`, `PathFinder` `2.7–4.3%` với ~97% fallback, `RandomTick` `1.0–4.1%`, `Level.getProfiler()` `6.1–10.9%`).
> 2. **Nguyên tắc chọn ngôn ngữ trung thực theo số liệu lab (`audit_core_lab.md`)**: **Chỉ giữ Rust ở nơi Rust thắng thực sự trên Java 21 C2** (`AVX2` multiversioning, `B5` FlatBiDir A\*, `B4A` AVX2 `NaturalSpawner` + Persistent SoA Potential, `ExplosionDDA` AVX2, `FluidLogged` Dual-Layer BFS, Client Acoustic DDA); **chuyển thẳng về Pure Java 21** ở nơi JNI lỗ (`TelemetryHdr`, `SpatialPush/Merge`, `VoxelRaycastLos`, `Entity.collide` inline `long[64]`, `RandomTick`, `Predictive Governor v2`).
> 3. **Hiệp lực Hệ sinh thái & Compat ROI cao nhất (`P9`–`P12`)**: Diệt tận gốc 2 nút cổ chai khổng lồ còn nguyên trên TickRust v2.0.0 — **`Regrowth` lỗi `(0,0,0)` cưỡng ép tải chunk (`43.56%` `tickServer`, spike `6.8–9.0s`!)** và **`APT`/`CSA` xả `debug.log` đồng bộ (`2.86–4.26%` `tickServer`, `35–166 MB` log!)** — cùng nâng cấp `FluidLogged`/`ForgeRust` và gói diệt idle-loop xuyên 3 modpack.
> 4. **Quyết định Phê duyệt của Người dùng (Round 2 Approval):** Người dùng đã **PHÊ DUYỆT toàn bộ Top 5 Đề xuất Core-First (`P1`–`P6`)** để triển khai ngay trong **Milestone 1 (`v2.1.0`)** sau khi hoàn tất hàng rào an toàn/parity **Milestone 0 (`v2.0.1`)** (kiến trúc triển khai chi tiết theo từng tệp được lập trong bản kế hoạch v2.1 riêng biệt).

### 7.1 Bảng Xếp hạng ROI Tổng thể (12 Đề xuất: 8 Core Vanilla + 4 Ecosystem/Compat)

| Hạng | Nhóm | Mã & Tên Đề xuất | Rust / Java 21 | Bằng chứng Nút cổ chai (Spark / Lab i5-7300HQ) | Impact | Effort | Risk | Milestone |
| :---: | :---: | :--- | :--- | :--- | :---: | :---: | :---: | :---: |
| **#1** | **Core** | **P1 — Runtime AVX2/FMA Multiversioning & Loại bỏ `ucrtbase!floor`** | **Rust `cdylib`** | `tickrust_native.dll` SSE2-only; `ExplosionDDA` **`2.38x–2.66x`** (`0.63x -> 2.08x` vs Java), `Potential` `1.9x–2.5x` | **CRITICAL** | Thấp | Rất thấp | **v2.0.1 / v2.1** |
| **#2** | **Core** | **P2 — Zero-Hash Flat-Window Bidirectional A\* (`1 KB` `BitSection`) & Epoch Path Memoizer** | **Rust JNI + Java** | `PathFinder` `2.7–4.3%` (~97% fallback); Lab: **`2.55x–4.32x`** thường, **`90.37x`** trapped-target, `1.51x–1.88x` vs Java | **CRITICAL** | TB | TB | **v2.1 Flagship** |
| **#3** | **Core** | **P3 — Async `.poi` Column Prefetch & Non-Blocking `PoiManager` Chunk-Load Pipeline** | **Pure Java 21** | `aq3DM173ln`: `PoiManager.checkConsistencyWithBlocks` = **`10,784 ms` (`19.61%` tick!)**, `Thread.yield0` `9,764 ms` | **CRITICAL** | Thấp–TB | Thấp | **v2.1** |
| **#4** | **Core** | **P4 — Shared `u64[64]` Section Bitmasks & AVX2 `NaturalSpawner` + Persistent SoA Potential** | **Rust AVX2 + Java Mirror** | `NaturalSpawner` = **`2.3–7.4%` tick** (`988–6,076 ms`); Lab: **`2.82x–3.16x`** vs Vanilla (`1.11x–1.47x` vs Java bits) | **HIGH** | TB | Thấp–TB | **v2.1 Tier-1** |
| **#5** | **Core** | **P5 — Pure Java 21 Inline `long[64]` Swept-AABB Collider & `RandomTick` Bitmask Skip** | **Pure Java 21** | `Entity.collide` `2.8–5.4%` + `RandomTick` `1.0–4.1%`; Lab: **`2.88x–7.36x`** vs Vanilla `BlockCollisions`, 0 alloc | **HIGH** | TB | TB | **v2.1 Tier-1** |
| **#6** | **Core** | **P6 — De-JNI Negative-ROI Core Kernels + Real `NearestLiving` + `Level.getProfiler()` Fast-Path** | **Pure Java 21** | `CoreEntitySpatial` tự đốt `648–736 ms`; `TelemetryHdr` chậm `7.8x`; `Level.getProfiler()` `6.1–10.9%` self-time | **HIGH** | Thấp–TB | Thấp | **v2.1** |
| **#7** | **Core** | **P7 — Predictive Adaptive Governor v2 (256-Slot Chunk Heat Map) & `ImmersiveOptimization` Tier-0 Shield** | **Pure Java 21** | Lab B6: P99 **`63.35 -> 49.76 ms`**, Max **`-27.5 ms`**, phản ứng `0 tick`, `+1.69 TPS` calm chunks + bảo vệ lò hạt nhân IO | **HIGH** | TB | Thấp | **v2.1 / v3.0** |
| **#8** | **Core** | **P8 — Zero-UB FFI ABI v2, Dynamic 8 GB RAM / `ForgeRust` Off-Heap Governor & SMP `ChunkMap` Tracker** | **Hybrid Rust + Java** | Diệt toàn bộ P0 Alias UB (18/18), Re-entrancy, Win DLL race (`4/5`), `12288` non-pow2 + SMP `TrackerDiff` (`1.38x`) | **HIGH** | TB | Thấp | **v2.0.1 / v2.1** |
| **#9** | **Synergy** | **P9 — `Regrowth` `(0,0,0)` Blocking Chunk-Load Bugfix & `RegrowthCompat` Non-Blocking POI Guard** | **Pure Java 21** | **`aq3DM173ln`: `23,952 ms` (`43.56%` tick!), spike `6,876 ms`**; **`rZA9H4MMuX`: `17,628 ms` (`41.50%`), spike `9,039 ms`** | **CRITICAL** | Rất thấp | Rất thấp | **v2.0.1 / v2.1** |
| **#10** | **Synergy** | **P10 — `Adaptive Performance Tweaks` + `CreateStructuresArise` `debug.log` & `String.format` Spam Mitigator** | **Pure Java 21** | `APT.shouldDenyNaturalSpawn` = **`2.86–4.26%` tick** (`2,344–3,544 ms`), **`35–166 MB` `debug.log` (85–95% spam)** | **HIGH** | Rất thấp | Rất thấp | **v2.0.1 / v2.1** |
| **#11** | **Synergy** | **P11 — `FluidLogged` Dual-Layer Native Fluid Engine & `ForgeRust LazyTickPositionSet` Coalesced Commit** | **Hybrid Rust + Java** | Gỡ stand-down `FluidLogged` trên `ihp3` (`588 ms` self); cắt `ForgeRust LazyTickPositionSet` (`5,464 ms` / `4.41%` trên `create-only`) | **HIGH** | Cao | TB | **v3.0** |
| **#12** | **Compat** | **P12 — Cross-Pack Idle-Loop Killers (`NR`, `Quark`, `DE`/`Artifacts`, `Hamsters`, `Lootr`) + Client Rust AVX2 `SoundPhysics`** | **Pure Java + Client Rust AVX2** | Tổng **`4.5–7.5%` tick** trên 3 pack (`MutationProcessor`, `TroughPointer` `2.48%`, `Hamsters` `1.64%`, `DE` `1.03%`) + Client Audio | **MED–HIGH** | TB–Cao | Thấp–TB | **v2.1 / v3.0** |

---

### 7.2 Chi tiết 12 Đề xuất (Phần I: Core Vanilla 1.21.1 FIRST — `P1` .. `P8`)

---

#### Đề xuất P1: Runtime AVX2/FMA Multiversioning (`#[target_feature(enable = "avx2")]`) & Loại bỏ `ucrtbase!floor`/`hypot`

##### 1. Vấn đề & Nút cổ chai mục tiêu
- Quét PE trên `tickrust_native.dll` (`684,544 B`) chứng minh DLL biên dịch chỉ SSE2 và gọi `api-ms-win-crt-math!floor`/`hypot` (Windows UCRT) hàng trăm nghìn lần trên mỗi vụ nổ/tick (`TR-AUD-013`), dù `nativeCpuFeatures() == 0x7`.
- Đo thực tế trên i5-7300HQ (`audit_core_lab.md` §3): `ExplosionDDA` v2.0.0 chậm hơn Java C2 (`0.63x–0.72x`: `252.01 vs 174.42 µs` ở `r=4`; `508.74 vs 416.31 µs` ở `r=8`; `745.06 vs 557.14 µs` ở `r=12`). Khi thêm `#[target_feature(enable = "avx2")]`, cùng thuật toán nhảy lên **`105.73 µs` (`2.38x` v2, `1.65x` Java)** ở `r=4`, **`200.38 µs` (`2.54x` v2, `2.08x` Java)** ở `r=8`, **`280.12 µs` (`2.66x` v2, `1.99x` Java)** ở `r=12`; `PotentialCalculator` Pre-packed SoA tăng **`1.90x–2.50x`** (`2.06x` Java ở `N=512`).

##### 2. Giải pháp & Quyết định Rust vs Pure Java 21
- **Quyết định:** **Rust `cdylib` với Runtime CPU Feature Dispatch (`OnceLock` function pointer table + `is_x86_feature_detected!("avx2")`)**.
- **Lý do:** `#[target_feature(enable = "avx2", enable = "fma")]` phát thẳng `vroundsd` (1 chu kỳ), `vfmadd231pd`, `vsqrtpd` 4-wide `f64`, và `vpand`/`vptest` 256-bit, thắng Java 21 C2 **`1.41x–2.08x`** mà vẫn giữ fallback SSE2 100% an toàn (không bao giờ gây `SIGILL` trên CPU cũ trước Haswell 2013).

##### 3. Thiết kế kỹ thuật chi tiết
- Thêm `native/src/simd.rs` chứa `static DISPATCH: OnceLock<KernelDispatch>` chọn giữa cặp `foo_sse2` và `#[target_feature(enable = "avx2", enable = "fma")] unsafe fn foo_avx2` cho `explosion.rs`, `potential.rs`, `voxel_grid.rs`, `obb_voxel.rs`, `hbm_nuke.rs`, `nr_dda.rs`; thay mọi `.hypot(b)` bằng `(a*a + b*b).sqrt()`.
- Kết hợp vá P0 `CoreExplosionDdaEngine` (`TR-AUD-006`): chấp nhận cả `EntityBasedExplosionDamageCalculator`, kiểm tra `level.hasChunkAt(cursor)`, lọc kết quả qua `calculator.shouldBlockExplode(...)`, và gọi `EventHooks.getExplosionKnockback(...)` đầy đủ tại `ExplosionDdaMixin` (`@Inject(HEAD, priority=1100)`).
- Vòng đời: `OnceLock<KernelDispatch>` ~128 bytes tĩnh, 0 heap/off-heap động.

##### 4. Kiểm tra xung đột hệ sinh thái & compat mod tối ưu
- **ForgeRust / Lithium / ServerCore / ModernFix / FerriteCore / Sodium / Jasione / ScalableLux:** 0 xung đột (tầng biên dịch thuần Rust + giữ nguyên `HEAD` seam).
- **Sable / Amendments / ZombieAwareness (`TR-AUD-006`):** Kiểm tra `!(level instanceof SubLevel)` / không giao vùng Sable SubLevel và nâng priority `1100` để đứng sau `ZombieAwareness`.

##### 5. Đảm bảo Gameplay Parity & Hai lớp True-Disable
- **Parity:** Bit-exact 1,352 tia nổ Vanilla theo thứ tự `RandomSource` gốc; giữ đủ `ExplosionEvent`, `shouldBlockExplode`, `getExplosionKnockback`.
- **2 lớp True-Disable:** Layer 1 (`core_explosion_dda = false` trong `tickrust-startup.toml` + `force_sse2_fallback = false` debug); Layer 2 (`RuntimeFlags.isEnabled` + xả `PinnedDirectBuffer` trên Server thread).

##### 6. Tác động dự kiến (i5-7300HQ, 8 GB RAM)
- **MSPT / P99:** Giảm **58–62%** thời gian lõi mọi kernel dùng `.floor()`/`.hypot()` (`ExplosionDDA`: `508 -> 200 µs` ở `r=8`), cắt mạnh P99 spike khi nổ dây chuyền.
- **GC & RAM:** 0 byte GC thêm; +~35–50 KB kích thước mã máy trong DLL, **0 byte RAM động thêm**.

##### 7. Xếp hạng Ưu tiên
- **Impact:** `CRITICAL (9.5/10)` | **Effort:** `Thấp (2/10)` | **Risk:** `Rất thấp (1/10)`.

---

#### Đề xuất P2: Zero-Hash Flat-Window Bidirectional A\* (`BitVoxelWorld` 1 KB/Section) & Epoch-Invalidated Negative Path Memoizer (`CoreAStar` v2)

##### 1. Vấn đề & Nút cổ chai mục tiêu
- **Spark thật:** `PathFinder.findPath` đốt `6,892 ms` (`4.55%`, `VeYbHkbQxX`), `1,164 ms` (`2.7%`, `rZA9H4MMuX`), và **`2,352 ms` (`4.3%`)** trên `aq3DM173ln` (chạy TickRust v2.0.0 — trong đó `CoreAStarEngine` chỉ chạy `68 ms`, tức **~97% vẫn rơi về Vanilla Java**, bao gồm `DivineRPG FindOreGoal` `1,080 ms` và `ImprovedMobs KeepDistanceMover` `476 ms`!).
- **Nguyên nhân gốc (`TR-AUD-018`, `031`):** `CoreAStarEngine` v2.0.0 từ chối `targets.size() != 1`, không hỗ trợ `accuracy`/partial path (gây chạy A\* gấp đôi!), dính bẫy non-pow2 `PinnedDirectBuffer(12288)` cấp phát mỗi lần gọi, còn `voxel_grid.rs` dùng bảng băm mở đơn hướng (mở rộng vô ích `2,891` nút khi mục tiêu bị nhốt trong phòng kín!).

##### 2. Giải pháp & Quyết định Rust vs Pure Java 21
- **Quyết định:** **Rust JNI (Flagship v2.1) cho `FlatUni`/`FlatBiDir` A\*** + **Pure Java 21 cho Negative/Identical Path Memoizer** gắn `sectionMutationEpoch`.
- **Chứng minh thực nghiệm i5-7300HQ (`audit_core_lab.md` §4 B5):**
  - **So với v2.0.0 Hash A\*:** Đồng bằng `D=16..48`: `2.54 / 5.08 / 7.35 µs` (**`2.55x–2.79x`**); Nhà máy 1–3 tường: `10.86 / 40.34 µs` (**`3.54x–4.32x`**); **Bẫy mục tiêu trong phòng kín:** **`7.30 µs` (`65` nút)** vs **`659.37 µs` (`2,891` nút)** (**nhanh hơn `90.37x`!**).
  - **So với Java 21 C2 cùng thuật toán `FlatBiDir`:** Rust JNI thắng toàn diện **`1.51x–1.88x`** (`4.35 vs 7.80 µs` ở `D=16`, `45.62 vs 85.99 µs` ở 3-Wall, `7.24 vs 12.21 µs` ở Trap), giữ cửa sổ `3.0 MiB` ngoài Heap (0 áp lực G1GC).

##### 3. Thiết kế kỹ thuật chi tiết
- **Mixin Hooks (`javap` verified):** Giữ nguyên `PathFinderMixin` (`PathFinder#findPath`, `@Inject(HEAD, cancellable=true)`) + tùy chọn chặn sớm cache âm ở `PathNavigation#createPath(Set,int,boolean,int,float)` trước khi tạo `PathNavigationRegion`.
- **Lõi Rust (`native/src/core/bit_astar.rs`):** Đọc trực tiếp từ `BitVoxelWorld` chia sẻ của P4; cửa sổ phẳng cục bộ tái sử dụng `105×17×105` (`187,425` ô, `u16` generation stamp -> reset `O(1)` 0 lần xóa, `~3.0 MiB` off-heap cố định); tự chọn `FlatUni` khi `Manhattan <= 10 || targets > 1` và **`FlatBiDir`** (ưu tiên mở rộng frontier nhỏ hơn!) khi `targets == 1 && dist > 10`.
- **Negative Path Memoizer (Java 21):** Bảng LRU 512 mục per-`ServerLevel` khóa `(mobFlags, startPos, targetPos, sectionEpochHash)`, TTL `20` ticks, tự hủy tức thời khi `CoreLevelChunkSyncMixin` tăng `sectionMutationEpoch`. Sửa `OUT_BUF` từ `12,288` lên **`16,384`** (lũy thừa 2).

##### 4. Kiểm tra xung đột hệ sinh thái & compat mod tối ưu
- **Lithium (`0.15.4`) & ServerCore (`1.5.19`):** Đều chỉnh bên trong `WalkNodeEvaluator`/`PathFinder`; `HEAD` seam an toàn 100%, mọi khối `VOXEL_NON_FULL_FALLBACK` (cửa, hàng rào, `BaseRailBlock`, `IBlockExtension`) nhường sạch về Lithium/Vanilla.
- **ForgeRust (`0.1.7.4`):** Tải section lười qua `getBlockState()`, kiểm tra `forgerust$isCompacted()`, không chạm `PalettedContainer` nội bộ.
- **Lợi ích ngang modpack:** Tự động triệt tiêu bão tìm đường vô vọng của `DivineRPG FindOreGoal` (`1,080 ms`) và `ImprovedMobs KeepDistanceMover` (`476 ms`) không cần thêm Mixin riêng!

##### 5. Đảm bảo Gameplay Parity & Hai lớp True-Disable
- **Parity:** Sửa toàn bộ `TR-AUD-031` (`BaseRailBlock` -> `VOXEL_NON_FULL_FALLBACK`, 26-neighbor hazard malus, `mob.getMaxFallDistance()`, hỗ trợ `accuracy` Manhattan & trả partial best-effort path, hitbox `< 1.0 × < 2.0` + nhánh 2×2 riêng, hỗ trợ `targets.size() <= 8`).
- **2 lớp True-Disable:** Layer 1 (`core_astar_pathfinding = false`); Layer 2 (`RuntimeFlags` + xóa memoizer & giải phóng cửa sổ Rust trên Server thread).

##### 6. Tác động dự kiến (i5-7300HQ, 8 GB RAM)
- **MSPT / P99:** Cắt **65–85%** chi phí `PathFinder.findPath` (**`-0.6 đến -1.2 ms/tick`**) và xóa sổ spike `10–40 ms` khi dân làng/mob bị kẹt phòng kín (`90.37x`).
- **GC & RAM:** Giảm `15–40 MB/phút` rác `BinaryHeap`/`Node[]` + diệt rò `12 KiB/call`; `3.0 MiB` off-heap cố định (tự co sau 60s nhàn rỗi).

##### 7. Xếp hạng Ưu tiên
- **Impact:** `CRITICAL (9.5/10)` | **Effort:** `Trung bình (6/10)` | **Risk:** `Trung bình (4/10)`.

---

#### Đề xuất P3: Async `.poi` Column Prefetch & Non-Blocking `PoiManager` Chunk-Load Pipeline

##### 1. Vấn đề & Nút cổ chai mục tiêu
- **Spark thật (Nút cổ chai Vanilla đơn lẻ LỚN NHẤT trên TickRust v2.0.0!):**
  - `aq3DM173ln` (`ihp3`, TickRust v2.0.0): `ChunkSerializer.read` = **`11,064 ms` (`20.12%` tick)**, trong đó **`10,784 ms` (`19.61%` tick = 97.5% thời gian tải chunk!)** chết kẹt trong `PoiManager.checkConsistencyWithBlocks -> SectionStorage.readColumn -> CompletableFuture.join()`, đẩy **`Thread.yield0`** lên #1 self-time toàn game (**`9,764 ms` / `17.76%`**)!
  - `rZA9H4MMuX` (`ntm`): `SectionStorage.readColumn` = **`18,484 ms` (`43.52%`)**, `FileDispatcherImpl.pread0` = `4,572 ms` self-time.
- **Bytecode `javap` (`neoforge-21.1.268-merged.jar`):** `ChunkMap#scheduleChunkLoad` đọc `.mca` bất đồng bộ trên `IOWorker` nhưng không đọc song song `.poi`; khi về Main Server Thread, `checkConsistencyWithBlocks` (bc `0..5`) gọi `this.tryRead(pos).join()` **chặn cứng Server thread** chờ đĩa!

##### 2. Giải pháp & Quyết định Rust vs Pure Java 21
- **Quyết định:** **100% Pure Java 21 (KHÔNG dùng Rust)**.
- **Lý do:** Nút cổ chai là độ trễ chờ I/O đồng bộ (`CompletableFuture.join()`), không phải tính toán CPU. Tái sử dụng trực tiếp `IOWorker` sẵn có của Vanilla để đọc trước `.poi` song song với `.mca` tốn ~`0 ns`, **0 luồng mới** (bảo vệ 4C/4T i5-7300HQ).

##### 3. Thiết kế kỹ thuật chi tiết
- **Exact Mixin Hooks (`javap` verified):**
  1. `CoreChunkMapPoiPrefetchMixin` (`@Mixin(ChunkMap.class)`): `@Inject(method = "scheduleChunkLoad(ChunkPos)CompletableFuture;", at = @At("HEAD"))` gọi `((TickRustPoiPrefetchAccess) this.poiManager).tickrust$prefetchColumn(chunkPos)`.
  2. `CoreSectionStoragePrefetchMixin` (`@Mixin(SectionStorage.class)`): duy trì `ConcurrentHashMap<Long, CompletableFuture<Optional<CompoundTag>>> tickrust$prefetchMap` (trần cứng **`MAX_PREFETCH_INFLIGHT = 512`** bảo vệ 8 GB RAM). Khi `tryRead(ChunkPos)` được gọi ở `HEAD`, trả ngay future đã đọc sẵn (`prefetchMap.remove(key)`).
  3. **Chống stale-read tuyệt đối:** Tiêm `HEAD` vào `writeColumn(ChunkPos)`, `flush(ChunkPos)`, và `close()` để xóa ngay khóa khỏi `prefetchMap`; quét dọn future quá hạn >10s mỗi 200 ticks trên `ServerTickEvent.Post`.

##### 4. Kiểm tra xung đột hệ sinh thái & compat mod tối ưu
- **Lithium (`0.15.4`):** `SectionStorageMixin`/`PoiManagerMixin` chỉ chạm `onEntryAdded`/`Removed`/`getInChunk` — **0 xung đột** với `tryRead` & `scheduleChunkLoad`.
- **ModernFix (`5.28.0`):** `ChunkMapLoadMixin` móc ở `INVOKE`, tương thích hoàn toàn `HEAD`.
- **ForgeRust (`0.1.7.4`):** ForgeRust đọc song song `.mca` (`ParallelRegionReadHelper`) nhưng chưa prefetch `.poi` -> P3 ghép khít mảnh ghép còn thiếu!
- **C2ME:** Tự động stand-down nếu phát hiện `c2me_threading_chunkio`.

##### 5. Đảm bảo Gameplay Parity & Hai lớp True-Disable
- **Parity:** 100% — `checkConsistencyWithBlocks` vẫn chạy đầy đủ mọi kiểm tra POI, chỉ đọc trước gói `CompoundTag` sớm hơn vài ms; chặn hoàn toàn stale-read khi ghi.
- **2 lớp True-Disable:** Layer 1 (`core_async_poi_prefetch = false`); Layer 2 (`RuntimeFlags` ngừng prefetch mới và dọn `prefetchMap`).

##### 6. Tác động dự kiến (i5-7300HQ, 8 GB RAM)
- **MSPT / P99:** Giảm **60–85%** thời gian chờ Main Thread khi tải chunk (**`-2.5 đến -3.0 ms/tick`** khi khám phá trên `ihp3`), cắt cú khựng `150–600 ms` gần làng.
- **GC & RAM:** Tối đa `512` `CompoundTag` tạm (~`0.5–2 MiB`), tự giải phóng ngay khi tiêu thụ.

##### 7. Xếp hạng Ưu tiên
- **Impact:** `CRITICAL (9.5/10)` | **Effort:** `Thấp–Trung bình (3/10)` | **Risk:** `Thấp (2/10)`.

---

#### Đề xuất P4: Shared `u64[64]` Bit-Packed Section Bitmasks (`512 B/Mask`) & AVX2 `NaturalSpawner` + Persistent SoA `PotentialCalculator`

##### 1. Vấn đề & Nút cổ chai mục tiêu
- **Spark thật (`audit_core_lab.md` §1):** `NaturalSpawner.spawnForChunk` chiếm **`2.3%` (`988 ms`)** trên `rZA9H4MMuX`, **`4.9%` (`6,076 ms`)** trên `NMUGMfoSCv`, và **`7.4%` (`4,076 ms`)** trên `aq3DM173ln` (**TickRust v2.0.0**). Trong khi đó v2.0.0 bỏ qua bước quét bề mặt spawn và chỉ tăng tốc `PotentialCalculator` với ROI âm `0.57x`!

##### 2. Giải pháp & Quyết định Rust vs Pure Java 21
- **Quyết định:** **Kiến trúc Hai Tầng (Hybrid)** — **Rust AVX2 JNI (`BitVoxelWorld` + `nativeCoreNaturalSpawnBatch`)** cho lô lớn (`C >= 16` chunk sections & broadphase `Q >= 64` + Persistent SoA `PotentialCalculator` `N >= 32`) kết hợp **Java `long[64]` Mirror** cho truy vấn đơn lẻ `Q < 64` (dùng bởi P5).
- **Chứng minh thực nghiệm i5-7300HQ (`audit_core_lab.md` §3.1, §4 B1 & B4A):**
  - Bố cục `word = (y << 2) | (z >> 2)` khớp **chính xác 1 lát Y 16×16 = 1 thanh ghi AVX2 `__m256i` (`4 × u64`)** -> trích 256 ô spawn hợp lệ chỉ bằng **6 lệnh AVX2**!
  - **`NaturalSpawner` + 64-charge Potential:** `16` sec: `21.75 µs` (**`2.82x`** Vanilla, `1.11x` Java); `256` sec (`simDist=8`): **`218.37 µs`** (**`3.16x`** Vanilla, **`1.47x`** Java); `441` sec (`simDist=10`): **`448.82 µs`** (**`3.07x`** Vanilla, `1.34x` Java — trên MC thật **`>8x`** vì bỏ qua `ChunkAccess.getBlockState` + `LightEngine`!).
  - **Persistent SoA `PotentialCalculator` AVX2:** Hòa vốn từ **`N >= 32`** (`1.41x` Java ở `64`, **`2.06x`** Java ở `512`).
  - **B1 Broadphase:** Rust AVX2 thắng Java bits từ **`Q >= 64`** (`1.07x` -> **`2.26x`** ở `Q=1024`).

##### 3. Thiết kế kỹ thuật chi tiết
- **`BitSection` (`native/src/core/bit_voxel.rs`):** 4 mặt nạ `u64[64]` (`solid`, `complex`, `fluid`, `random_tick` = **`2.0 KiB/section`** -> `8.0 MiB` ở 4,096 section, phục vụ đồng thời 4 hệ thống P2/P4/P5/LOS!) + `rtick_count`, `complex_count`, `mutation_epoch`; mặt nạ `dark[64]` chỉ cập nhật ngắn hạn quanh người chơi.
- **Exact Hooks (`javap` verified):** Cập nhật tăng dần qua `CoreLevelChunkSyncMixin` (chỉ gọi `section.getBlockState()` công khai); tiền lọc danh sách ứng viên ở `NaturalSpawner#spawnForChunk` `HEAD` (tuyệt đối **0 `@Redirect`** trong `NaturalSpawner.*`!); đổi `PotentialCalculatorMixin` sang `PinnedDirectBuffer` SoA persistent chỉ append 32B trong `addCharge` (+ sửa `distSq==0 -> +Infinity` `TR-AUD-034`).
- **Vòng đời:** Rust độc quyền LRU và trả khóa evicted về Java (diệt hoàn toàn `TR-AUD-022`).

##### 4. Kiểm tra xung đột hệ sinh thái & compat mod tối ưu
- **ForgeRust (`0.1.7.4`):** Kiểm tra `forgerust$isCompacted()` trước khi tải section cho spawner — không giải nén section lạnh ngoài bán kính 24–128 block!
- **Lithium / ServerCore / CoO / APT / ScalableLux:** Không `@Redirect` bên trong `NaturalSpawner.spawnCategoryFor*`, đọc mức sáng qua API công khai -> **0 xung đột** với cả 5 mod!

##### 5. Đảm bảo Gameplay Parity & Hai lớp True-Disable
- **Parity:** Bitmask chỉ làm bộ lọc bảo thủ (conservative pre-filter): mọi ô `complex` hoặc `FluidLogged` chuyển đầy đủ về `NaturalSpawner.isValidSpawnPostitionForType` gốc -> giữ nguyên 100% mob farm & mod spawn (`Spore`, `Born in Chaos`, `ImprovedMobs`).
- **2 lớp True-Disable:** Layer 1 (`core_bitmask_spawner = false`, `core_potential_simd = false`); Layer 2 (`RuntimeFlags` + giải phóng trên Server thread).

##### 6. Tác động dự kiến (i5-7300HQ, 8 GB RAM)
- **MSPT / P99:** Cắt **40–65%** chi phí `NaturalSpawner` (**`-0.6 đến -1.4 ms/tick`**), xóa spike quét spawn ban đêm.
- **GC & RAM:** Giảm mạnh rác `BlockPos`/`Holder<Biome>`; trần off-heap `8.0 MiB` (tự co về `2.0 MiB` dưới áp lực RAM qua P8).

##### 7. Xếp hạng Ưu tiên
- **Impact:** `HIGH (9.0/10)` | **Effort:** `Trung bình (6/10)` | **Risk:** `Thấp–Trung bình (3/10)`.

---

#### Đề xuất P5: Pure Java 21 Inline `long[64]` Swept-AABB Collider (`Entity.collideBoundingBox`) & Zero-Alloc `RandomTick` Bitmask Skip

##### 1. Vấn đề & Nút cổ chai mục tiêu
- **Spark thật (`audit_core_lab.md` §1):** `Entity.move`/`collide`/`BlockCollisions` đốt **`2.8–5.4%` tick** (`1,372–3,472 ms`, 0% bao phủ bởi v2.0.0 ngay cả khi đã cài Lithium!); `ServerLevel.tickChunk`/`RandomTick` đốt **`1.0–4.1%` tick** (`680–2,256 ms`, trong đó riêng `FluidLogged getFluidStateForRandomTick` chiếm `588 ms` self-time trên `aq3DM173ln`).

##### 2. Giải pháp & Quyết định Rust vs Pure Java 21
- **Quyết định:** **100% Pure Java 21 Inline (TỪ CHỐI Rust Batch JNI!)**, dùng chung bản sao `JavaBitSectionCache` (`long[64]`) của P4.
- **Chứng minh thực nghiệm i5-7300HQ (`audit_core_lab.md` §4 B2 & B4B):**
  - **Entity Collide (`B2`):** Pure Java 21 inline `long[64]` đạt **`2.88x–7.36x` nhanh hơn Vanilla `BlockCollisions`** (`5.48 µs` ở `N=64`, `38.81 µs` vs `285.61 µs` ở `N=512`, `~70–95 ns/entity`, **0 GC allocs**!). Rust AVX2 JNI E2E chỉ hòa Java (`0.78x–1.08x`), nhưng **batching phá thứ tự tick tuần tự của Minecraft** (mob A giẫm nút mở cửa trước khi mob B di chuyển!).
  - **`RandomTick` (`B4B`):** Tổng chi phí lọc 512 section chỉ `4.15 µs` Java vs `3.02 µs` Rust (không đáng gọi JNI); thắng lợi thực (`0.5–1.5 ms/tick`) đến từ bỏ qua **>95%** lời gọi `getBlockState`/`getFluidState` khi `rtick_count == 0` hoặc `(randomTickMask[w] & bit) == 0`!

##### 3. Thiết kế kỹ thuật chi tiết
- **Exact Mixin Hooks (`javap` verified):**
  1. `CoreEntityBlockCollideMixin` (`@Mixin(value = Entity.class, priority = 1100)`): `@Inject(method = "collideBoundingBox(Entity,Vec3,AABB,Level,List)Vec3;", at = @At("HEAD"), cancellable = true)`. Chỉ kích trên `ServerLevel` khi `potentialHits.isEmpty()`, không cắt `WorldBorder`, mọi section đều resident: kiểm tra `complex[64]` (`!= 0` -> rơi về Lithium/Vanilla ngay!), kiểm tra `solid[64]` (`== 0` -> trả thẳng `vec` trong ~15 ns, 0 alloc!), ngược lại giải giải tích trục `Y -> (|dx| >= |dz| ? X -> Z : Z -> X)` khớp 100% Vanilla `Shapes.collide` (~65 ns).
  2. `CoreRandomTickSkipMixin`: **KHÔNG `@Redirect` trong `ServerLevel.tickChunk`** (`RULES.md` §4); dùng `rtick_count` (tính cả lớp `FluidLogged`) tại `LevelChunkSection.isRandomlyTicking()` để cắt ngay các section toàn đá/khí.
- **Vòng đời:** `JavaBitSectionCache` giới hạn 2,048 section hoạt động (`~3.0 MiB` heap), dọn theo `ChunkEvent.Unload`/`LevelEvent.Unload`.

##### 4. Kiểm tra xung đột hệ sinh thái & compat mod tối ưu
- **Lithium (`0.15.4`):** `lithium` dùng `@Overwrite` trên `Entity.collideBoundingBox` ở `priority = 1000`. Đặt TickRust ở `priority = 1100` (`@Inject(HEAD)`) chạy sạch ở đầu phương thức của Lithium — **0 xung đột** và nhường ngay khối phức tạp cho `ChunkAwareBlockCollisionSweeper`!
- **Sable (`2.0.6`) / FluidLogged (`2.0.1`) / ForgeRust (`0.1.7.4`):** Bỏ qua fast-path khi thực thể gần Sable SubLevel; `rtick_count` bao gồm cả `fluidlogged$getFluidStates()` nên cắt **>70%** self-time của `FluidLogged` mà giữ nguyên 100% random-tick chất lỏng.

##### 5. Đảm bảo Gameplay Parity & Hai lớp True-Disable
- **Parity:** Mọi block không phải lập phương đặc `1×1×1` hoặc có `dynamicShape()`/hiệu ứng đặc biệt (slime/honey/soul sand/powder snow/scaffolding/web) đều mang cờ `complex = 1` -> nhường 100% Vanilla/Lithium; giữ nguyên `EPSILON = 1.0E-7` và thứ tự trục Vanilla.
- **2 lớp True-Disable:** Layer 1 (`core_inline_block_collision = false`, `core_random_tick_bitmask = false`); Layer 2 (`RuntimeFlags` + giải phóng cache `long[64]`).

##### 6. Tác động dự kiến (i5-7300HQ, 8 GB RAM)
- **MSPT / P99:** Cắt **45–65%** `Entity.collide` và **30–50%** `ServerLevel.tickChunk`, tổng tiết kiệm **`0.8–1.8 ms/tick`**.
- **GC & RAM:** Giảm `30–80 MB/phút` rác `BlockCollisions`/`MutableBlockPos`/`ArrayList<VoxelShape>`; ~`3.0 MiB` heap cố định.

##### 7. Xếp hạng Ưu tiên
- **Impact:** `HIGH (8.8/10)` | **Effort:** `Trung bình (5/10)` | **Risk:** `Trung bình (3.5/10)`.

---

#### Đề xuất P6: De-JNI Các Negative-ROI Core Kernels (`SpatialPush`, `SpatialMerge`, `VoxelRaycastLos`, `TelemetryHdr`) + `NearestLiving` Thực + `Level.getProfiler()` Fast-Path

##### 1. Vấn đề & Nút cổ chai mục tiêu
- **Bằng chứng thực nghiệm (`audit_core_lab.md` §2 & Spark thật):**
  1. `CoreEntitySpatialEngine.onLevelPreTick` tự đốt **`648–736 ms` (`1.2–1.7%` tick)** trên Spark so với `92–220 ms` Vanilla `pushEntities`; Pure Java 21 Spatial Hash thắng v2 DLL **`1.6x–2.2x`** ở mọi `N=4..1024`; `TelemetryHdr` chậm hơn Java **`7.8x`** (`42.0 vs 5.39 ns`); `VoxelRaycastLos` chậm hơn Java **`1.5x–3.1x`** (`138.7 vs 44.1 ns`).
  2. `tryQueryNearestLiving` hiện trả `null` cứng (`TR-AUD-090`).
  3. **`Level.getProfiler()` là #1 self-time trên `create-only`:** **`13,528 ms` (`10.92%` `tickServer`!)** trên `NMUGMfoSCv`, `10,848 ms` (`7.78%`) trên `UdcrGXLTBC`, `6,012 ms` (`6.07%`) trên `40EMOrE6h2` (vì `lithium.mixins.json` không bật `profiler.ServerLevelMixin`!).

##### 2. Giải pháp & Quyết định Rust vs Pure Java 21
- **Quyết định:** **100% Pure Java 21** — gỡ bỏ JNI khỏi 4 nhóm kernel lỗ, từ chối Morton Radix Sort (`B3` thua ở `N < 1,500`), và devirtualize `ServerLevel.getProfiler()`.
- **Chứng minh:** Số liệu lab i5-7300HQ khẳng định Java 21 C2 nhanh hơn Rust JNI `1.5x–7.8x` trên cả 4 kernel và cắt ngay `648–736 ms` self-overhead + `6–13.5 s` self-time `getProfiler()`.

##### 3. Thiết kế kỹ thuật chi tiết
- **A. `CoreEntitySpatialEngine` v2 (Pure Java 2-Block Spatial Hash):** Không gọi `level.getAllEntities()` khi thưa (đếm qua `EntityJoin/LeaveLevelEvent`, chỉ dựng lưới mảng nguyên thủy `int[] head/next` khi `>= 128` pushables/items); vá toàn bộ `TR-AUD-005`, `033`, `040` (gọi `doPush`, `Team.CollisionRule`, lực 2×, cramming chuẩn, xóa `scratchEntities` trong `finally`); triển khai thật `tryQueryNearestLiving` bằng lưới thô 8-block.
- **B. Pure Java `long[64]` LOS & Pure Java HDR Telemetry:** Amanatides-Woo DDA trên `JavaBitSectionCache` (`44.1 ns`, kèm sửa `TR-AUD-032` vô hiệu hóa theo `sectionMutationEpoch` & `ImprovedMobs`/`Sable`); thay HDR/EWMA JNI bằng mảng phẳng `long[64*64]` (`5.39 ns`, xóa 8 exports JNI thừa).
- **C. `CoreLevelProfilerFastPathMixin` (`@Mixin(ServerLevel.class)` — `javap` verified):** Duy trì cờ `volatile boolean tickrust$profilingActive` (cập nhật tại `startTimeProfiler`/`stopTimeProfiler`/`startRecordingMetrics` và kiểm tra đầu tick `server.getProfiler() != InactiveProfiler.INSTANCE`). Khi `!profilingActive`, `getProfiler()` trả thẳng `InactiveProfiler.INSTANCE` (1 chu kỳ CPU thay vì `Supplier.get()` megamorphic!).

##### 4. Kiểm tra xung đột hệ sinh thái & compat mod tối ưu
- **Lithium (`0.15.4`):** Thêm `standDownIfClassExists` nếu Lithium tương lai bật `profiler.ServerLevelMixin`.
- **GetItTogetherDrops (`1.4`) & Clumps (`19.0.0.1`):** Thêm tự động stand-down `ItemEntityMergeMixin` khi có `getittogetherdrops` (`TR-AUD-033`).
- **ImprovedMobs / Sable / BadOptimizations:** Bảo vệ LOS với `ImprovedMobs`/`Sable`; `BadOptimizations` chỉ chạy Client nên 0 đụng độ với `ServerLevel.getProfiler()`.

##### 5. Đảm bảo Gameplay Parity & Hai lớp True-Disable
- **Parity:** Khôi phục 100% Warden/IronGolem, `Team.CollisionRule`, lực đẩy Vanilla, `GetItTogetherDrops`, và hoạt động bình thường của `/debug` / Spark profiler khi bật (`tickrust$profilingActive = true`).
- **2 lớp True-Disable:** Cờ riêng cho `core_entity_spatial_push`, `core_item_xp_merge`, `core_symmetric_los`, `core_profiler_fastpath` ở cả Layer 1 & Layer 2.

##### 6. Tác động dự kiến (i5-7300HQ, 8 GB RAM)
- **MSPT:** Xóa **`648–736 ms` (`1.2–1.7%`)** tự chi phí `CoreEntitySpatialEngine`, cắt **`5–10%` self-time** (`6.0–13.5 s`) từ `Level.getProfiler()`, tăng tốc `NearestLiving` ~`2–3x`.
- **GC & RAM:** **GIẢM `-2.25 MiB` off-heap RAM mỗi dimension** (bỏ 4 `PinnedDirectBuffer` của Spatial Engine) + giảm rác `List<LivingEntity>`.

##### 7. Xếp hạng Ưu tiên
- **Impact:** `HIGH (9.0/10)` | **Effort:** `Thấp–Trung bình (4/10)` | **Risk:** `Thấp (2/10)`.

---

#### Đề xuất P7: Predictive Adaptive Governor v2 (256-Slot Per-Chunk Heat Map, Pure Java 21) & `ImmersiveOptimization` Tier-0 Reactor Shield

##### 1. Vấn đề & Nút cổ chai mục tiêu
- **Bằng chứng thực nghiệm (`audit_core_lab.md` §4 B6, `TR-AUD-007`, `035`, `066`):**
  1. Tier-0 của v2.0.0 bỏ sót phụ kiện làm mát lò hạt nhân (bơm, ống, pylon, AMS, AE2 bus), `Ad Astra OxygenLoader`/`CryoFreezer`, `PistonMovingBlockEntity`, `Beacon`/`Conduit`, thú cưng `TamableAnimal`, boss mod -> nguy cơ nổ lò/hỏng máy khi bật Governor.
  2. Governor v2.0.0 áp chung 1 stride toàn thế giới (kéo 97 chunk yên bình tụt xuống `13.80 TPS`), trễ phản ứng `3 ticks`, P99 vọt `63.35 ms`, một cú GC 30s làm kẹt EWMA 30–32 tick, `GovernorEntityMixin` dính cộng hưởng `tickCount % K == 0`.
  3. **`ImmersiveOptimization 0.3.0`** (cài trên **cả 3 modpack**!): `javap` chứng minh `Config.isBlacklisted(BlockEntity)` mặc định **KHÔNG có danh sách bảo vệ lò hạt nhân/hỗ trợ sự sống** của HBM/Mekanism/NuclearCraft/Draconic/Ad Astra/AE2, và gây bóp kép nếu bật chung với TickRust Governor!

##### 2. Giải pháp & Quyết định Rust vs Pure Java 21
- **Quyết định:** **100% Pure Java 21 (TỪ CHỐI Rust JNI!)**.
- **Chứng minh thực nghiệm i5-7300HQ (`audit_core_lab.md` §2.1 & §4 B6 — mô phỏng 2,000 tick bursty 3 chunk nóng + 97 chunk yên bình):**
  - **P99 MSPT:** `63.35 ms` -> **`49.76 ms`** (**`-13.59 ms`**, giữ dưới ngưỡng 50 ms / 20 TPS!).
  - **Max Spike MSPT:** `103.48 ms` -> **`75.96 ms`** (**`-27.52 ms` / `-26.6%`**!).
  - **Độ trễ phản ứng Spike:** `3 ticks` -> **`0 ticks`** (Dual-EWMA + đạo hàm `ewma_fast - ewma_slow`).
  - **Calm-Chunk TPS:** `13.80 TPS` -> **`15.49 TPS` (`+1.69 TPS`)**, dồn bóp có mục tiêu vào 3 chunk nóng (`12.03 TPS`).
  - **JNI vs Java:** Tra cứu `b6GovStrideForChunk` qua JNI tốn `37.2 ns/call` vs **`~2–4 ns/call`** bằng mảng phẳng Java `long[256]` + `float[256]` (nhanh hơn **10x–15x**!).

##### 3. Thiết kế kỹ thuật chi tiết
- **A. `CoreMsptGovernorV2` (Pure Java 21):** Kẹp trần `clampedMs = Math.min(rawMs, 250.0)` trước khi cập nhật `ewma_fast (α=0.35)` & `ewma_slow (α=0.10)`, dự báo `predMs = ewma_fast + 0.5 * max(0, ewma_fast - ewma_slow)` kèm hysteresis 2–3 ms; bảng nhiệt chunk `long[256]` + `float[256]` (phân rã `0.85f`/tick, 0 alloc); thay modulo bằng deficit accumulator triệt tiêu nhảy pha & đổi `GovernorEntityMixin` sang `@Inject(HEAD, cancellable=true)` (`TR-AUD-035`); mở rộng toàn diện Tier-0 allowlist và bỏ miễn trừ 64-block Chest-GUI (`TR-AUD-007`).
- **B. `ImmersiveOptimization` Tier-0 Shield (`compat.eco.ImmersiveOptBridge` — `javap` verified):**
  - Tiêm `@Inject(HEAD, cancellable=true)` vào `net.conczin.immersive_optimization.config.Config#isBlacklisted(BlockEntity)Z` và `isBlacklisted(EntityType)Z` trả `true` cho mọi mục `TIER_0_PROTECTED`; tăng `Config.BLOCK_ENTITY_RULE_VERSION.incrementAndGet()` khi đổi cấu hình.
  - Khi phát hiện `immersive_optimization` đang bật, TickRust Governor (nếu người dùng bật từ mặc định OFF) tự động chuyển sang `COORDINATED_HOT_CHUNK_ONLY` tránh bóp kép.

##### 4. Kiểm tra xung đột hệ sinh thái & compat mod tối ưu
- **ImmersiveOptimization (`0.3.0`):** Chủ động nâng cấp an toàn lò hạt nhân/hỗ trợ sự sống cho IO (hoạt động ngay cả khi TickRust Governor OFF!).
- **ServerCore (`1.5.19`) & CoO (`1.1.6`) & TT20:** Đọc trạng thái `activation_range` của ServerCore để không bóp trùng; bổ sung cảnh báo `CoO` & `TT20` trong YACL (`TR-AUD-067`).

##### 5. Đảm bảo Gameplay Parity & Hai lớp True-Disable
- **Parity:** Governor giữ **mặc định OFF**; lá chắn Tier-0 cho `ImmersiveOptimization` bật mặc định (`compat_immersive_opt_shield = true`, chỉ tăng an toàn, không làm chậm khối nào).
- **2 lớp True-Disable:** Layer 1 (`core_adaptive_mspt_governor = false`, `compat_immersive_opt_shield = false`); Layer 2 (`RuntimeFlags` đặt `CALM`, xóa bảng nhiệt, gọi `BLOCK_ENTITY_RULE_VERSION.incrementAndGet()`).

##### 6. Tác động dự kiến (i5-7300HQ, 8 GB RAM)
- **P99 & Stability:** Cắt P99 **`-13.6 ms`**, cắt đỉnh **`-27.5 ms`**, tăng **`+1.69 TPS`** khu vực yên bình, và chặn 100% nguy cơ nổ lò hạt nhân khi dùng `ImmersiveOptimization`.
- **GC & RAM:** 0 alloc/tick; `~4 KiB` heap tĩnh (xóa 2 JNI exports).

##### 7. Xếp hạng Ưu tiên
- **Impact:** `HIGH (8.5/10)` | **Effort:** `Trung bình (5/10)` | **Risk:** `Thấp (2/10)`.

---

#### Đề xuất P8: Zero-UB FFI ABI v2, Dynamic 8 GB RAM / `ForgeRust` Off-Heap Pressure Governor & SMP `ChunkMap` Tracker Matrix

##### 1. Vấn đề & Nút cổ chai mục tiêu
- Tổng hợp toàn bộ lỗ hổng nền tảng đã tái hiện (`TR-AUD-001` 18/18 aliasing UB, `TR-AUD-002` cross-thread teardown + `+86.88 MiB` drift, `TR-AUD-003` re-entrancy clobber `117->0`, `TR-AUD-014..019` boot DLL load / Windows 80% quad-process lock fail / ABI=1 / `DirectBufferPool` 100% cap leak / `12288` non-pow2 trap / `asReadOnlyBuffer`), cộng với `TR-AUD-020` (Rust TLS giữ `+8.25 MiB` RSS, `HbmRadWorld` vô trần, thiếu phối hợp RAM với `ForgeRust` trên 8 GB RAM), và `TR-AUD-004` (`ChunkMapTrackerMixin` P0 ghost entity + `ChunkMap.tick` `556–872 ms` + Netty `NioEventLoop.wakeup` `508–816 ms`).

##### 2. Giải pháp & Quyết định Rust vs Pure Java 21
- **Quyết định:** **Hybrid Rust (`ABI_VERSION = 2`) + Pure Java 21 Coordinator**.
  - **Rust:** Aliasing overlap guard `ERR_ALIASING_OVERLAP (-7)`, `nativeCoreTrimMemory(int targetCap)`, bỏ 3 `Vec` alloc trong `tracker.rs` + nối SMP `E * P >= 2,048` (nơi lab đo thắng **`1.20x–1.38x`**).
  - **Pure Java 21:** `ServerThreadDisableQueue`, `PinnedDirectBuffer` 2-slot chống tái nhập + pow2, `DirectBufferPool` `Cleaner` + CAS, `NativeBridgeLoader` atomic + tái sử dụng file đích khớp SHA-256, `TickRustMemoryGovernor` phối hợp `ForgeRust`, và nhánh Singleplayer (`P == 1`) Pure Java thuần (vì lab chứng minh `P = 1` không bao giờ hòa vốn JNI).

##### 3. Thiết kế kỹ thuật chi tiết
- **A. Zero-UB FFI ABI v2 (`ffi.rs`, `ABI_VERSION = 2`):** Kiểm tra chồng lấn con trỏ trước mọi `from_raw_parts(_mut)`, kiểm tra `buf.isReadOnly()` phía Java, xóa sạch 13 dead JNI exports & chuyển 11–12 negative-ROI exports sang Pure Java 21.
- **B. Safe Buffers, Server-Thread Queue & Atomic Windows Loader:** `PinnedDirectBuffer` tự làm tròn pow2 + lease `inUse` fallback về `DirectBufferPool` khi đệ quy; mọi disable callback từ YACL/NightConfig xếp vào `ConcurrentLinkedQueue<Runnable>` xả đầu `ServerTickEvent.Pre`; dời `NativeBridgeLoader.init()` sang `ModConfigEvent.Loading` + kiểm tra SHA-256 file đích khi `ATOMIC_MOVE` gặp `AccessDeniedException` (và xóa `staging` trong `finally`).
- **C. Dynamic 8 GB RAM & `ForgeRust` Coordinator (`TickRustMemoryGovernor`):** 0 luồng nền — mỗi 100 ticks trong `ServerTickEvent.Post`, đọc `OperatingSystemMXBean.getFreeMemorySize()`, `OldGen` ratio, và phản chiếu 1 lần (`MethodHandle` tĩnh) `net.forgerust.runtime.AdaptiveMemorySupervisor#getTelemetry()[J`: dưới `1.2 GiB` OS free hoặc `OldGen >= 75%` gọi `nativeCoreTrimMemory(1024)` (cắt 75% LRU + shrink TLS scratch + nhả `PinnedDirectBuffer`); dưới `600 MiB` cắt về `256` sections (`~1 MiB`) tránh Windows pagefile swap!
- **D. SMP `ChunkMap` Tracker Matrix (`CoreTrackerDiff` v2):** Vá triệt để `TR-AUD-004` (dùng live positions trong `ChunkMap.tick()`, `Math.min(getEffectiveRange(), playerViewDist * 16)`, kiểm tra `broadcastToPlayer` & `isChunkTracked`); chỉ gọi Rust `nativeCoreTrackerDiff` khi `P >= 4 && E * P >= 2,048`; gom flush Netty nhẹ ở `ChunkMap.tick()` HEAD/TAIL chỉ khi `players <= 64` (tránh đụng `TrackerSendBatches` `>= 400` của ForgeRust).

##### 4. Kiểm tra xung đột hệ sinh thái & compat mod tối ưu
- **ForgeRust (`0.1.7.4`):** **Hiệp lực trực tiếp!** Tuân thủ `RULES.md` §1.4 (KHÔNG gọi `SetPriorityClass`, `SetProcessWorkingSetSizeEx`, `System.gc()`), chỉ đọc telemetry của `AdaptiveMemorySupervisor` để chủ động co RAM off-heap của chính TickRust; không đụng `TrackerSendBatches >= 400`.
- **Krypton FNP (`0.2.28.1`) / Lithium / CoO:** Tuyệt đối không chạm codec/compression của Krypton hay nội bộ `TrackedEntity.updatePlayer` của CoO/Lithium.

##### 5. Đảm bảo Gameplay Parity & Hai lớp True-Disable
- **Parity:** Diệt 100% lỗi ghost-entity (`TR-AUD-004`), Spectator, passenger range, và gói dừng vận tốc (`TR-AUD-037`).
- **2 lớp True-Disable:** Layer 1 (`core_tracker_diff`, `core_memory_governor`, và thêm `native_enabled = false` ngay trong `tickrust-startup.toml` để chặn giải nén DLL từ đầu!); Layer 2 qua `ServerThreadDisableQueue` đảm bảo `activeHandles == 0` và 0 race.

##### 6. Tác động dự kiến (i5-7300HQ, 8 GB RAM)
- **An toàn & Ổn định:** Diệt 100% P0 UB / Re-entrancy / Multi-JVM DLL Race / Ghost Entity.
- **MSPT & RAM:** Giảm `~0.3–0.6 ms/tick` trên SMP (`NioEventLoop.wakeup` giảm 40–60%); giữ trần off-heap **`<= 16 MiB` thường / `<= 4 MiB` lúc thiếu RAM**, triệt tiêu đơ pagefile 1–4s khi chạy Minecraft + trình duyệt trên 8 GB RAM.

##### 7. Xếp hạng Ưu tiên
- **Impact:** `HIGH (9.0/10)` | **Effort:** `Trung bình (6/10)` | **Risk:** `Thấp (2/10)`.

---

### 7.3 Chi tiết 12 Đề xuất (Phần II: Hiệp lực Mod Tối ưu & Compat ROI Cao Nhất — `P9` .. `P12`)

---

#### Đề xuất P9: `Regrowth` `(0,0,0)` Blocking Chunk-Load Bugfix & `RegrowthCompat` Non-Blocking POI Census Guard

##### 1. Vấn đề & Nút cổ chai mục tiêu
- **Bằng chứng Spark thật (ĐIỂM NGHẼN LỚN NHẤT TOÀN BỘ 7 SPARK PROFILES — CÒN NGUYÊN TRÊN TICKRUST v2.0.0!):**
  - `aq3DM173ln` (`ihp3`, TickRust v2.0.0): `Regrowth.handleEntityMoveEvents -> RoadActionHelpers.roadFixPotholes -> ServerChunkCache.getChunkBlocking` = **`23,952 ms` (`43.56%` toàn bộ `tickServer`!)**, đỉnh đứng hình **`6,876.05 ms`** (`jYeY9CTUc9`: `49,376 ms` / `57.02%`, spike `11,703 ms`)!
  - `rZA9H4MMuX` (`ntm`, TickRust): `RegrowthCompat VillagePopulationScanner.scan` = **`17,628 ms` (`41.50%` `tickServer`!)**, spike **`9,039.75 ms`**, kéo `SectionStorage.readColumn` (`18,484 ms`) + `Regrowth WallActionHelpers` (`2,504 ms` / `5.90%`).
- **Bằng chứng Bytecode `javap -p -c` ("Smoking Gun"):**
  1. `com.mactso.regrowth.actions.RoadActionHelpers#isRoadPotHole` (bc `0..10` trong `neo21.1_regrowth_CC-21.34.7.jar`): khởi tạo `new MutableBlockPos()` **(tọa độ `(0, 0, 0)`, QUÊN GỌI `.set(pos)`!)** rồi gọi ngay `serverLevel.getBlockState(mpos)` -> **mọi dân làng đi trên đường ở bất kỳ đâu đều cưỡng ép tải đồng bộ chunk `(0, 0)` từ ổ đĩa trên Main Server Thread!**
  2. `me.thanhtnt2.regrowthcompat.core.expansion.VillagePopulationScanner#scan` (bc `283..313`): gọi `poiManager.getInRange(..., centerPos, radius, ANY)` quét tràn sang các chunk chưa nạp, ép đọc `.poi` đồng bộ từ ổ đĩa!

##### 2. Giải pháp & Quyết định Rust vs Pure Java 21
- **Quyết định:** **100% Pure Java 21** — lỗi gọi chặn I/O đồng bộ, chỉ cần 2 guard Java `O(1)` để xóa sổ **41–44% thời gian tick** và **cú đứng hình 6.8–9.0 giây**!

##### 3. Thiết kế kỹ thuật chi tiết
- **Exact Mixin Hooks (`javap` verified, 0 chồng lấn 4 Mixin của `regrowthcompat`):**
  1. `RegrowthRoadSafeMixin` (`@Mixin(value = RoadActionHelpers.class, remap = false)`): `@Inject(method = "isRoadPotHole(ServerLevel,BlockPos,Block)Z", at = @At("HEAD"), cancellable = true)` -> kiểm tra `level.hasChunk` tại `pos` và 4 ô ngang lân cận (trả `false` nếu chạm chunk chưa nạp), rồi kiểm tra hố đường đúng tại **`pos`** thay vì `(0, 0, 0)`! Bổ sung guard `hasChunk` cho `hasAdjacentMuchHigher/LowerRoadBlock`.
  2. `RegrowthCompatCensusCacheMixin` (`@Mixin(targets = "me.thanhtnt2.regrowthcompat.core.expansion.VillagePopulationScanner", remap = false)`): cache `(level, villageId)` TTL `100` ticks (vô hiệu hóa sớm khi dân làng/giường đổi); khi quét mới, chỉ gọi `poiManager.getInChunk(...)` trên các chunk thỏa `level.getChunkSource().hasChunk(cx, cz)` thay vì `getInRange(...)` tải chunk từ đĩa!
  3. Gỡ bỏ lỗi nerf 4x trong `RegrowthActionCoordinatorMixin` (`TR-AUD-079`) và thay bằng cache `EntityType<?>` `O(1)`.

##### 4. Kiểm tra xung đột hệ sinh thái & compat mod tối ưu
- **RegrowthCompat (`1.0.2`):** `regrowthcompat.mixins.json` chỉ chạm `ActionContext`, `ActionTests`, `VillagerActions`, `WallActionHelpers` — **0 xung đột** với `RoadActionHelpers`!
- **Lithium (`0.15.4`) / ForgeRust / ModernFix:** Hiệp lực trực tiếp với `PoiManagerMixin.getInChunk` của Lithium, giải phóng I/O pool cho ForgeRust.

##### 5. Đảm bảo Gameplay Parity & Hai lớp True-Disable
- **Parity:** Sửa lỗi upstream giúp tính năng vá ổ gà đường làng hoạt động **ĐÚNG tại vị trí dân làng đang đứng**; điều tra dân số làng chỉ đếm trên các chunk đang nạp nơi dân làng thực sự tồn tại -> 100% chính xác.
- **2 lớp True-Disable:** Layer 1 (`compat_regrowth = false`); Layer 2 (`RuntimeFlags` + xóa `WeakHashMap<ServerLevel, Long2ObjectOpenHashMap<CachedCensus>>`).

##### 6. Tác động dự kiến (i5-7300HQ, 8 GB RAM)
- **MSPT:** **GIẢM `40–43%` TỔNG `tickServer`** trên cả `ihp3` (**`-7.1 ms/tick`**!) và `ntm-1-21-1` (**`-5.3 ms/tick`**!).
- **P99 / Max Spike & RAM:** Xóa sổ đứng hình **`6,876 ms`** (`ihp3`) và **`9,039 ms`** (`ntm`), cắt hàng nghìn lần tải chunk rác `.mca`/`.poi` trên laptop 8 GB RAM.

##### 7. Xếp hạng Ưu tiên
- **Impact:** `CRITICAL (10/10)` | **Effort:** `Rất thấp (2/10)` | **Risk:** `Rất thấp (1/10)`.

---

#### Đề xuất P10: `Adaptive Performance Tweaks` (`APT 12.10.0`) + `CreateStructuresArise` Hot-Path `debug.log` & `String.format` Spam Mitigator

##### 1. Vấn đề & Nút cổ chai mục tiêu
- **Bằng chứng Spark thật + `debug.log` Forensics trên CẢ 3 MODPACK:**
  - `aq3DM173ln` (`ihp3`, TickRust v2.0.0): `APT SpawnManager.shouldDenyNaturalSpawn` = **`2,344 ms` (`4.26%` `tickServer`!)**, trong đó `1,932 ms` ở `AbstractLogger.debug` (**`1,112 ms` `RandomAccessFile.writeBytes0` ghi đĩa ĐỒNG BỘ trên Main Server Thread!**) + `304 ms` ở `String.format`. `NMUGMfoSCv` (`create-only`): **`3,544 ms` (`2.86%` tick)**.
  - **`debug.log` thật:** `ntm`: **`52.21 MB`** (`94.6%` = `274,816` dòng spam APT); `ihp3`: **`35.24 MB`** (`85.8%` = `153,729` dòng spam APT); `create-only`: **`166.42 MB` (`1,059,736` dòng!)** gồm `289,148` dòng APT trên Server thread + **`748,350` dòng (`70.6%`)** từ `CreateStructuresAriseMod` trên 3 luồng worldgen!
- **Bytecode `javap`:** `APT SpawnManager` (bc `134..195`) kiểm tra `log.isDebugEnabled()` — nhưng NeoForge bật mặc định mức `DEBUG` cho mọi logger để ghi `debug.log`!

##### 2. Giải pháp & Quyết định Rust vs Pure Java 21
- **Quyết định:** **100% Pure Java 21, ZERO-MIXIN** (điều khiển trực tiếp Log4j2 `LoggerContext`).
- **Lý do:** Nâng mức của các logger spam lên `Level.INFO` khiến `log.isDebugEnabled()` tại bc `137` của APT trả **`false` trong 1 lệnh đọc trường `int`**, cắt đồng thời cả `String.format` lẫn `RandomAccessFile.writeBytes0` mà không chạm 1 byte Mixin nào!

##### 3. Thiết kế kỹ thuật chi tiết
- **`CoreLogSpamGuard` (Zero-Mixin, kích hoạt tại `FMLLoadCompleteEvent`/`ServerStartingEvent`):**
  - Danh sách logger cấu hình trong `tickrust-common.toml` (mặc định `["Adaptive Performance Tweaks.spawn", "createstructuresarise.CreateStructuresAriseMod"]`).
  - Lưu mức gốc vào `Map<String, Level> originalLevels`, đặt `LoggerConfig` riêng ở `Level.INFO`, gọi `ctx.updateLoggers()`.
  - Tùy chọn gắn `BurstDebugRateFilter` (`AbstractFilter`) trên appender `DebugFile` (chỉ áp cho `DEBUG`/`TRACE`, **KHÔNG BAO GIỜ chặn `INFO`/`WARN`/`ERROR`**), giới hạn `50` dòng `DEBUG`/giây/logger kèm tóm tắt mỗi 60s.

##### 4. Kiểm tra xung đột hệ sinh thái & compat mod tối ưu
- **APT (`12.10.0`) & CreateStructuresArise:** 0 Mixin -> tương thích 100% mọi phiên bản, giữ nguyên toàn bộ logic thống kê/giới hạn spawn của APT (`PerformanceStats`).
- **CrashAssistant / Spark / ModernFix / ForgeRust / Jasione:** `latest.log` và mọi mức `INFO`/`WARN`/`ERROR` nguyên vẹn 100%.

##### 5. Đảm bảo Gameplay Parity & Hai lớp True-Disable
- **Parity:** **100% tuyệt đối** — không đổi bất kỳ hành vi game nào.
- **2 lớp True-Disable:** Layer 1 (`compat_log_spam_guard = false`); Layer 2 (`RuntimeFlags` khôi phục ngay `originalLevels` & gỡ filter để xem lại đầy đủ `debug.log` chỉ bằng 1 click).

##### 6. Tác động dự kiến (i5-7300HQ, 8 GB RAM)
- **MSPT / P99:** Cắt ngay **`2.86–4.26%` `tickServer`** (**`-0.7 đến -1.1 ms/tick`**) và xóa khựng ghi đĩa `RandomAccessFile.writeBytes0` (`1,112 ms`).
- **GC, Disk & RAM:** Xóa `40–80 MB` rác `String.format`/`Formatter`; giảm `debug.log` **85–95%** (`166 MB -> ~6 MB`), cứu SSD & Windows page cache trên 8 GB RAM!

##### 7. Xếp hạng Ưu tiên
- **Impact:** `HIGH (9.0/10)` | **Effort:** `Rất thấp (1/10)` | **Risk:** `Rất thấp (0.5/10)`.

---

#### Đề xuất P11: `FluidLogged` Dual-Layer Native Fluid Engine & `FlowingFluids` × `ForgeRust LazyTickPositionSet` Coalesced Commit Bridge

##### 1. Vấn đề & Nút cổ chai mục tiêu
- **Spark thật & Codebase v2.0.0:**
  1. `TickRustMixinPlugin:177-178` buộc `FlowingFluidTickFastPathMixin` đứng xuống hoàn toàn trên `ihp3` vì có `fluidlogged-2.0.1-beta.8.jar` -> để lọt `getFluidStateForRandomTick` (`588 ms` self), `LevelChunk.getFluidState` (`492 ms`), và `FFFluidUtils.placeConnected...` (`440 + 412 ms`).
  2. Trên `create-only` (`NMUGMfoSCv`), khi lũ chất lỏng (`FlowingFluid.tick` `70.62%`), **`net.forgerust.optimization.chunk.LazyTickPositionSet.add/remove` đốt tới `5,464 ms` (`4.41%` tick!)** do bị đẩy trùng lặp lịch tick cùng vị trí.
  3. `flowing_fluids.rs` v2.0.0 còn bị lỗi trần 64 fluid (`TR-AUD-023`) và eviction O(2048) tuyến tính (`TR-AUD-058`).

##### 2. Giải pháp & Quyết định Rust vs Pure Java 21
- **Quyết định:** **Hybrid Rust (`flowing_fluids.rs` v2 O(1) LRU + bit cờ `0x40`) + Pure Java 21 (`FluidLogged` Sparse Overlay & Tick-Schedule Coalescer)**.
- **Lý do:** BFS tìm dốc & đặt chất lỏng nối thông trong Rust tận dụng mảng `[u8; 4096]` off-heap không GC; lớp thưa `FluidLogged` rỗng ở >98% sections nên kiểm tra `.isEmpty()` và khử trùng lịch tick trong Pure Java tốn `~1 ns`.

##### 3. Thiết kế kỹ thuật chi tiết
- **Rust (`flowing_fluids.rs` v2):** Đổi sang O(1) doubly-linked LRU + bỏ giới hạn 64 `fluid_id` (`FxHashMap<(SectionKey, u16), u32>`); tận dụng bit **`VOXEL_FLUIDLOGGED = 0x40`** trong byte có sẵn (**0 byte RAM thêm!**) để Rust trả `STATUS_FALLBACK_JAVA` chỉ khi đường chảy thực sự đụng ô fluidlogged.
- **Java (`javap` verified trên `fluidlogged-2.0.1-beta.8.jar`):**
  1. Trong `FFRustWorldBridge.uploadSection`: kiểm tra `section instanceof LevelChunkSectionExtension ext` -> `Short2ObjectMap<FluidState> extra = ext.fluidlogged$getFluidStates()`; nếu rỗng (99% sections) tốn `0 ns`, ngược lại gắn cờ `0x80 | 0x40` cho đúng các ô fluidlogged.
  2. `FluidLoggedSectionSyncMixin` móc `@At("TAIL")` của `fluidlogged$setFluidState` đẩy bản vá vào `FFRustWorldBridge` patch queue.
  3. Bỏ stand-down cứng `fluidlogged` ở `TickRustMixinPlugin` (chỉ nhường từng ô khi `!(currentState.getBlock() instanceof LiquidBlock)`), kết hợp nhánh `if (fluidlogged$fluidStates.isEmpty()) return;` trên `LevelChunkSection.getFluidState`.
  4. **Coalesce `scheduleFluidTick` cho `ForgeRust LazyTickPositionSet`:** `LongOpenHashSet` tái sử dụng per-tick khử trùng lặp `(pos, fluidId, exactTargetTick)` trước khi đẩy vào `LevelChunkTicks` / `LazyTickPositionSet.add()`.

##### 4. Kiểm tra xung đột hệ sinh thái & compat mod tối ưu
- **FluidLogged (`2.0.1-beta.8`):** Nâng cấp từ Stand-Down sang tương thích native đầy đủ qua interface công khai `LevelChunkSectionExtension`.
- **ForgeRust (`0.1.7.4`):** Không thay thế `LazyTickPositionSet` (giữ tiết kiệm RAM của ForgeRust!), chỉ giảm 60–75% lượt `add()` trùng lặp tràn vào nó.
- **Sable / FluidCompat / Saro's Slopes / Lithium:** Giữ nguyên đứng ngoài trên `SubLevel` và thứ tự tương thích hiện hành.

##### 5. Đảm bảo Gameplay Parity & Hai lớp True-Disable
- **Parity:** 100% ô fluidlogged rơi về logic gốc `FluidLogged` + `FlowingFluids`; coalescer chỉ khử các lịch tick trùng khớp hoàn toàn `(pos, fluid, exactTargetTick)`.
- **2 lớp True-Disable:** Layer 1 (`compat_flowing_fluids = false`, `compat_fluidlogged_bridge = false`); Layer 2 (`RuntimeFlags` + giải phóng `FFWorldCache` trên Server thread).

##### 6. Tác động dự kiến (i5-7300HQ, 8 GB RAM)
- **MSPT:** Mở khóa toàn bộ `FlowingFluids` native trên `ihp3` + cắt ~`700 ms` `getFluidStateForRandomTick`; cắt **50–70%** chi phí `ForgeRust LazyTickPositionSet` trên `create-only` (`5,464 ms -> ~1.8–2.5 s`, **`-0.8 đến -1.1 ms/tick`** khi lũ!).
- **GC & RAM:** **0 byte off-heap thêm/section**, giảm mạnh GC từ `ObjectOpenCustomHashSet.rehash`.

##### 7. Xếp hạng Ưu tiên
- **Impact:** `HIGH (8.5/10)` | **Effort:** `Cao (7/10)` | **Risk:** `Trung bình (4/10)`.

---

#### Đề xuất P12: Gói Diệt Vòng Lặp Nóng Xuyên Modpack (`NR`, `Quark`, `DE`/`Artifacts`, `Hamsters`, `Lootr`) + Client Rust AVX2 Acoustic DDA tùy chọn (`Sound Physics Remastered`)

##### 1. Vấn đề & Nút cổ chai mục tiêu
- **Spark thật + `javap -p -c` trên cả 3 modpack (tổng `4.5–7.5%` tick):**
  1. **`NuclearRadiation 1.0.26` (`MutationProcessor.tryMutate`, cả 3 pack, `848–2,056 ms` / `1.54–1.66%`):** bc `104..124` gọi `EntityIngredient.test(entity)` -> **`entity.saveWithoutId(new CompoundTag())` (`228 ms`)** serialize toàn bộ thực thể ra NBT *TRƯỚC KHI* kiểm tra ngưỡng phóng xạ `recipe.inRange(...)`!
  2. **`Quark 4.1-490` (`FeedingTroughModule$TroughPointer.find`, `create-only`, `1,484–2,456 ms` / `1.20–2.48%`):** Mọi động vật gọi `PoiManager.findClosest(...)` ngay cả khi vùng 3×3 chunk có **0 máng ăn**!
  3. **`Draconic Evolution 3.1.4` (`ModularArmorEventHandler.livingTick`, `568 ms` / `1.03%`) & `Artifacts 13.2.5`/`ArtifactsAddon` (cả 3 pack, `740–784 ms`):** Quét giáp/capability & cấp phát `ArmorAbilities` trên **mọi mob thường** không mặc đồ Draconic/Artifacts!
  4. **`Adorable Hamster Pets 3.7.0` (cả 3 pack, `548–3,068 ms` / `1.16–2.03%`):** `RedstoneFeverUtil` cấp phát `new DustParticleOptions(new Vector3f(...))` mỗi lần gọi + boxing `ValidatedInt.get()`.
  5. **`Lootr 1.11.38` (`ntm`/`create-only`, `432–668 ms` / `0.54%`):** `MixinPoiTypes` gọi `DeferredHolder.value()` trên mọi `Level.setBlock -> PoiTypes.forState`.
  6. **Client Audio v3.0 (`Sound Physics Remastered 1.5.5`, cả 3 pack):** `SoundPhysics.evaluateEnvironment` bắn `32–64` tia × `4` bounce (`128–256` đoạn tia 3D) qua `BlockGetter.clip` trên luồng âm thanh -> cạnh tranh CPU trực tiếp với Server + Render trên 4C/4T!

##### 2. Giải pháp & Quyết định Rust vs Pure Java 21
- **Quyết định:** **100% Pure Java 21** cho 5 idle-loop killers (`O(1)` nhánh `2–10 ns`, gọi JNI sẽ lỗ); **Client-Only Rust AVX2 JNI (v3.0 opt-in)** cho `Sound Physics Remastered` (`128–256` đoạn tia phản xạ trong 1 JNI call: `~15–25 µs` vs `1–4 ms` Java `BlockGetter.clip`).

##### 3. Thiết kế kỹ thuật chi tiết
- **5 Mixin Pure Java (`javap` verified):**
  1. `NrMutationOrderMixin`: Cache `minCareerSv`/`minRateSv` & `Set<EntityType<?>> mutatableTypes` (làm mới trên `RecipesUpdatedEvent`); hủy ở `HEAD` trước khi gọi `entity.saveWithoutId` nếu loại mob hoặc liều không đạt!
  2. `QuarkFeedingTroughFastMixin`: `WeakHashMap<ServerLevel, Long2IntOpenHashMap>` đếm `FeedingTroughBlockEntity` theo `ChunkPos`; tổng 3×3 chunk `== 0` -> trả `null` trong `~15 ns`.
  3. `EquipmentCleanBitsetMixin`: Theo dõi `LivingEquipmentChangeEvent` (+ `CurioChangeEvent`) giữ bit sạch trên `LivingEntity`; thực thể không mặc đồ Draconic/Artifacts thoát `HEAD` trong `~3 ns`.
  4. `HamsterFeverCacheMixin`: Tái sử dụng 1 `static final DustParticleOptions` + cache config 40 ticks.
  5. `LootrBarrelCacheMixin`: Cache `volatile Block cachedBarrel` sau `LootrRegistry.isReady()`.
- **Client Rust AVX2 Acoustic DDA (v3.0, cô lập tuyệt đối trong `.client.*` & mảng `"client"` của `tickrust.mixins.json`):** Tái sử dụng `BitVoxelWorld` cỡ nhỏ (`<= 512` sections = `<= 1.5 MiB`) + bảng LUT 256B `(reflectivity, occlusion)` -> 1 JNI `nativeClientAcousticTrace(...)` (dọn sạch trong `ClientPlayerNetworkEvent.LoggingOut`).

##### 4. Kiểm tra xung đột hệ sinh thái & compat mod tối ưu
- **NuclearRadiationCompatibility (`1.5.0`):** Tự động đứng xuống ở `NrMutationOrderMixin` nếu `nuclearradiationcompatibility` đã patch `MutationProcessor`.
- **CoO (`1.1.6`):** Không chạm `Curios` nội bộ (`MixinLivingEntityCurioPresence`).
- **ForgeRust (`0.1.7.4`):** ForgeRust `AudioChannelOptimizer` tự đứng xuống khi có `sound_physics_remastered` -> nhánh Client v3.0 lấp đúng khoảng trống này!
- **Dedicated Server:** 0 tham chiếu từ Server/Common sang `SoundPhysics` (`client` array riêng).

##### 5. Đảm bảo Gameplay Parity & Hai lớp True-Disable
- **Parity:** Mọi mob đạt ngưỡng phóng xạ/đúng loại vẫn đột biến; đếm máng ăn Quark chính xác theo vòng đời BE; khi cởi đồ Draconic/Artifacts vẫn chạy 1 tick cuối gỡ `AttributeModifier`; `SoundPhysics` opt-in mặc định `OFF` (sai số reverb `< 1e-3`).
- **2 lớp True-Disable:** Cờ độc lập từng mod (`compat_nr_mutation_fast`, `compat_quark_trough`, `compat_equipment_dirty_guard`, `compat_hamsters`, `compat_lootr_cache`, `client_sound_physics_rust`) ở Layer 1 & Layer 2.

##### 6. Tác động dự kiến (i5-7300HQ, 8 GB RAM)
- **MSPT:** Tiết kiệm tích lũy **`~1.0–2.2 ms/tick`** (`~3–6%` `tickServer` xuyên cả 3 pack); giảm **70–85%** CPU luồng Audio của `SoundPhysics` trên 4C/4T.
- **GC & RAM:** Xóa hàng chục nghìn `CompoundTag` (`saveWithoutId`), `ArmorAbilities`, `DustParticleOptions`; `< 200 KiB` heap (hoặc `<= 1.5 MiB` off-heap khi bật Client Acoustic v3.0).

##### 7. Xếp hạng Ưu tiên
- **Impact:** `MEDIUM–HIGH (8.0/10)` | **Effort:** `Trung bình (4/10 cho 5 bản Java; 7/10 kèm SoundPhysics v3.0)` | **Risk:** `Thấp (2/10 Java; 3.5/10 SoundPhysics)`.

---

### 7.4 Các Phương án Bị LOẠI BỎ Dựa Trên Thực Nghiệm (5 Rejected Anti-Proposals — DO NOT BUILD)

Từ số liệu đo trực tiếp trên i5-7300HQ (`audit_core_lab.md` §2, §4) và phân tích hệ sinh thái (`audit_p8_roadmap.md` Phụ lục A), **5 hướng tối ưu tưởng chừng hấp dẫn nhưng bị TỪ CHỐI thẳng thắn**:

| # | Phương án bị loại bỏ | Bằng chứng Thực nghiệm / Hệ sinh thái | Thay thế Chính xác |
| :-: | :--- | :--- | :--- |
| **R1** | **2.5D Jump Point Search (JPS) trong Rust cho A\*** | Chậm hơn **`30x–250x`** so với `FlatUni`/`FlatBiDir` (`10,027 µs` vs `40.34 µs` ở Factory 3-Wall; `4,253 µs` vs `7.30 µs` ở Trap) vì bậc thang Y±1 & trụ cột phá vỡ cắt tỉa JPS 2D. | **P2** (`FlatUni`/`FlatBiDir` A\*) |
| **R2** | **Rust Batch Entity Block-Collision JNI (`B2`)** | Ngay cả với AVX2 `VROUNDSD`, Rust JNI chỉ **hòa** Pure Java `long[64]` (`0.78x–1.08x`), đồng thời lô hóa va chạm **phá vỡ thứ tự tick tuần tự của Vanilla** (nút bấm/cửa/piston). | **P5** (Pure Java 21 inline `long[64]`, `2.88x–7.36x` vs Vanilla) |
| **R3** | **Rust 1-Pass Morton Radix Spatial Grid (`B3`) cho `N < 1,500`** | Chậm hơn v2 ở mọi `N=64..1000` (`0.82x–0.98x`) do 3 lượt radix sort 1,024 bucket + ô 4-block quét dư trong chuồng mob; chỉ hòa vốn ở `N >= 2,000` (`1.32x`). | **P6** (Pure Java 21 2-block Spatial Hash) |
| **R4** | **Cold Chunk Compactor / Đọc-ghi trực tiếp `PalettedContainer` nội bộ / `SetPriorityClass` / `System.gc()`** | Xung đột trực tiếp với **`ForgeRust`** (`CompactedBitStorage`, `AdaptiveMemorySupervisor`, `ClientFpsOptimizer`) và `MemorySweep`; vi phạm `RULES.md` §1.4 & §4. | **P4 & P8** (chỉ đọc qua `getBlockState()`, tôn trọng `forgerust$isCompacted()` & `getTelemetry()`) |
| **R5** | **Đột biến Entity / World Ngoài Main Server Thread & Giữ JNI cho `TelemetryHdr` / `Governor` / `Spatial` / `LOS`** | Vi phạm Thread-Safety Law của Minecraft (`TR-AUD-002`) và chậm hơn Java 21 C2 **`1.5x–7.8x`** (`TelemetryHdr`: `42 vs 5.39 ns`; `RaycastLos`: `138.7 vs 44.1 ns`). | **P6, P7 & P8** (`ServerThreadDisableQueue` + Pure Java 21) |

---

## 8. Lộ trình Thực thi theo Milestone

### 8.1 Tổng quan 3 Milestone (`v2.0.1` -> `v2.1.0` -> `v3.0.0`)

| Milestone | Mục tiêu Cốt lõi | Mã Lỗi `TR-AUD-*` Giải quyết (Phân hoạch rời `56 + 33 + 13 = 102`) | Đề xuất `P#` & Test `T#` | Tiêu chí Nghiệm thu (Release Gate) |
| :--- | :--- | :--- | :--- | :--- |
| **Milestone 0 (`v2.0.1` — Pre-Release Safety & Parity Hotfix)** | **CHẶN PHÁT HÀNH:** Vá toàn bộ 12 `P0-Critical` + nhóm `P1-High` an toàn/bộ nhớ/gameplay/Lithium/AVX2 + thắng lợi tức thì (`P1`, `P9`, `P10`) | **12/12 P0:** `TR-AUD-001` .. `TR-AUD-012`<br>**P1 Khẩn cấp (37 mục):** `TR-AUD-013` .. `TR-AUD-030`, `TR-AUD-032` .. `TR-AUD-040`, `TR-AUD-042`, `TR-AUD-043`, `TR-AUD-050` .. `TR-AUD-054`, **`TR-AUD-099`**, **`TR-AUD-100`**, **`TR-AUD-101`**<br>**P2 An toàn (7 mục):** `TR-AUD-056`, `TR-AUD-061`, `TR-AUD-062`, `TR-AUD-065`, `TR-AUD-074`, `TR-AUD-084`, **`TR-AUD-102`** | **P1** (AVX2 dispatch), **P8A/B** (ABI v2 + Alias guard + Re-entrancy + ServerThreadQueue + Win DLL loader), **P9** (`Regrowth`), **P10** (`APT`/`CSA` log spam); Test **`T-01`..`T-08`**, **`T-13`** | `0` P0 mở; `ABI_VERSION=2`; `0` alias UB / `0` re-entrancy clobber; 4/4 quad-JVM DLL race PASS; 0 data loss HBM Rad/TileEntity; Create upward chute PASS; `ExplosionDDA` AVX2 `>= 1.6x` Java; **tái chạy Mass-Scale S1–S5 đạt `5/5 PASS` dưới Supreme Law** (`>= 18 TPS`, **`0` `DIRECT_LEAK_OVERFLOW`**, **`23/23` dynamic + `1/1` static ASM PASS**, **`0` hồi quy với Default Lithium `0.15.4`**); `runServer` headless smoke test PASS trên 3 modpack; `debug.log` giảm `>85%`. |
| **Milestone 1 (`v2.1.0` — Core Rust AVX2 & Vanilla TPS Flagship — Người dùng đã PHÊ DUYỆT `P1`–`P6`)** | **Core-First Engine:** Triển khai toàn bộ **Top 5 Core-First Proposals (`P1`–`P6`, đã được người dùng phê duyệt)** + De-JNI negative-ROI + Hiệp lực `ImmersiveOptimization` & `ForgeRust` + 5 Idle-Loop Killers | **P1 còn lại (8 mục):** `TR-AUD-031`, `TR-AUD-041`, `TR-AUD-044` .. `TR-AUD-049`<br>**P2 còn lại (25 mục):** `TR-AUD-055`, `TR-AUD-057` .. `TR-AUD-060`, `TR-AUD-063`, `TR-AUD-064`, `TR-AUD-066` .. `TR-AUD-073`, `TR-AUD-075` .. `TR-AUD-083`, `TR-AUD-085` | **Đã phê duyệt: `P1`–`P6`** (`P2` `FlatBiDir` A\*, `P3` Async `.poi`, `P4` `u64[64]` + AVX2 `NaturalSpawner` + SoA Potential, `P5` Java `long[64]` Collide + `RandomTick`, `P6` De-JNI + Section-Scoped Push/Merge + `NearestLiving` + `getProfiler`), **P7** (Predictive Gov v2 + IO Shield), **P8C/D** (8 GB RAM Gov + SMP Tracker), **P12** (5 bản Java); Test **`T-09`..`T-12`**, **`T-14`** | `0` P1 mở; xóa toàn bộ 13 dead JNI exports & chuyển sạch 11–12 negative-ROI exports sang Pure Java 21; Spark kiểm chứng giảm `>= 25%` `tickServer` trên `ihp3`/`ntm`/`create-only` và dương tốc độ cùng Default Lithium `0.15.4`; `World A->B × 10` 0 leak; `InstanceBytecodeCompatTest` 9/9 blind spots đóng *(cập nhật tài liệu chi tiết theo dõi ở M2)*. |
| **Milestone 2 (`v3.0.0` — Deep Ecosystem & Optional Native Extensions)** | **Mở rộng Native chuyên sâu:** Dual-Layer `FluidLogged` + `ForgeRust LazyTickPositionSet` Coalescer + Client Rust AVX2 Acoustic DDA + Đánh bóng toàn bộ P3 & CI Gates | **Toàn bộ P3 còn lại (13 mục):** `TR-AUD-086` .. `TR-AUD-098` *(riêng `TR-AUD-086` giữ làm Create 6.0.10 parity doc)* | **P11** (`FluidLogged` Dual-Layer + `LazyTickPositionSet`), **P12** (Client Rust AVX2 `SoundPhysics` opt-in), CI chaos + JNI-crossover Criterion/JMH gates | Gỡ stand-down `FluidLogged` trên `ihp3` với 0 lỗi tràn khối fluidlogged; cắt `>= 50%` `LazyTickPositionSet` khi lũ trên `create-only`; Client Acoustic opt-in giảm `>= 70%` audio CPU và giữ `0` client ref trên Dedicated Server; 100% CI chaos/parity/perf-regression gates tự động. |

### 8.2 Checklist Thực thi Bắt buộc cho Milestone 0 (`v2.0.1` — Release Blocker Checklist)

1. **[ ] Rust FFI, Pool & ABI v2 (`TR-AUD-001`, `013`, `016`, `019`, `024`–`028`, `056`, `102`):**
   - Tăng `ABI_VERSION = 2`; thêm `ffi::check_no_overlap(...)` trên 18/18 multi-buffer exports; kiểm tra `isReadOnly()` phía Java; thêm `OnceLock` runtime `#[target_feature(enable = "avx2", enable = "fma")]` (`P1`).
   - Kiểm tra `.is_finite()` đầu vào/ra cho `pipes_solver::solve_network` (`flows`, `net_inflow`, `cap>=0`, `crest_floor`, `crest_pos`, `prime_allowance`), `obb_voxel`, `mek_heat`, `smog_stencil`, `nr_dda`; thêm kiểm tra biên bitfield `<=256`/`<=1024` (`explosion.rs`, `floodfill3d.rs`, `hbm_nuke.rs`); sửa `hbm_rad::with_world_ref` O(1) (`TR-AUD-021`); sửa race `Release/Acquire` ở `pool.rs` và kẹp mặc định `rustWorkerThreads = 1` trên CPU `<= 4` luồng (`TR-AUD-102`).
2. **[ ] Off-Heap Memory, Re-Entrancy, Concurrency & Windows Loader (`TR-AUD-002`, `003`, `014`, `015`, `017`, `018`, `030`, `038`, `039`, `040`, `101`):**
   - Dời `NativeBridgeLoader.init()` sang `onConfigLoading` sau config bake; thêm `finally` xóa `staging` + tái sử dụng DLL đích khớp SHA-256 khi `AccessDeniedException`.
   - Thêm `ServerThreadDisableQueue` xả đầu `ServerTickEvent.Pre`; sửa `PinnedDirectBuffer` tự làm tròn pow2 (`12288 -> 16384`, `5120 -> 8192`) + lease chống tái nhập; chặn tràn trần cap `pushInBuf > 1 MB` & gỡ/chia lô 4 TLS buffer của `CoreTrackerDiffEngine` (`TR-AUD-101`); gắn `Cleaner` + CAS + `LOCAL.remove()` cho `DirectBufferPool`.
   - Sửa `RuntimeFlags.MODULE_FLAGS` sang `AtomicBooleanArray`/`VarHandle`, `CoreVoxelGridBridge.stateCodeLut` sang `volatile`, xóa `scratchEntities/Items/Xp` trong `finally`, đổi `CableFacadesCache.CachedIndex.savedData` sang `WeakReference`, gỡ eager `.compat.*` trong `TickRust.java`.
3. **[ ] Core Vanilla P0/P1 Parity, Security & Default Lithium `0.15.4` Coexistence (`TR-AUD-004`, `005`, `006`, `007`, `032`–`037`, `099`, `100`):**
   - Gỡ/sửa triệt để `ChunkMapTrackerMixin` ghost entities; sửa `LivingEntityPushMixin` (bảo toàn `Warden`/`IronGolem` `doPush`, `Team.CollisionRule`, lực 2×, cramming `>= maxCram`); sửa `ExplosionDdaMixin` (`shouldBlockExplode`, `EventHooks.getExplosionKnockback`, `EntityBasedExplosionDamageCalculator`, `hasChunkAt`, priority `1100`, đứng ngoài Sable SubLevel).
   - Xóa nhánh đi trên không khí phía trên mặt nước ở `voxel_grid.rs:988` + nâng ngưỡng `CoreAStarEngine.java:62` `48.0f -> 64.0f` (`TR-AUD-100`, tạm tắt mặc định `CORE_ASTAR_PATHFINDING` cho tới khi P2 hoàn tất).
   - Áp dụng **targeted Lithium `0.15.4` stand-down (`TR-AUD-099`)**: đứng xuống `LivingEntityPushMixin`, `ExplosionDdaMixin`, `LivingEntityLosMixin` cho các quy tắc Default-ON của Lithium (`unpushable_cramming`, `fast_retrieval`, `world.explosions.*`, `world.raycast`), rate-limit `LevelTickBlockEntitiesClusterMixin` sort, và **chỉ đứng xuống `PathFinderMixin`/`ItemEntityMergeMixin` khi `LithiumConfig` báo opt-in `mixin.ai.pathing=true` hoặc `mixin.experimental.entity.item_entity_merging=true`**.
   - Mở rộng Tier-0 Governor (coolant pumps/pipes/pylons/AMS/OxygenLoader/CryoFreezer/Piston/Beacon/Conduit/tamed pets/ElderGuardian/modded bosses), bỏ miễn trừ 64-block GUI, đổi `GovernorEntityMixin` sang `HEAD` cancellable.
   - Stand-down `ItemEntityMergeMixin` trên `GetItTogetherDrops` + sửa star-pair head; vá `SensingMixin`/`LivingEntityLosMixin` với `ImprovedMobs`/Sable/block-change; vá `PotentialCalculator` `distSq==0 -> +Inf`; vá `CollectingNeighborUpdaterMixin` redstone/Observer/key collision.
4. **[ ] Heavy & Remaining Compat Data-Loss / Gameplay P0/P1 (`TR-AUD-008`–`012`, `022`, `023`, `042`, `043`, `050`–`054`, `074`):**
   - Sửa `HbmCompatBootstrap.onServerStopping()` gọi `uninstallAndFlush()`, móc `ChunkEvent.Load/Unload` + `LevelEvent.Save/Unload` + MUT stand-down + `RadiationWalls.isWall` + `Protection.gate` cho HBM VNT & MK5 + xóa dòng 72 trong `TileEntityLoadedBaseMixin` + thêm `share >= total` trong `DistributionMixin`.
   - **Xóa bỏ `ChuteBlockEntityMixin.java`** (gỡ khỏi `src/`, `tickrust.mixins.json`, `TickRustMixinPlugin` vì Create 6.0.10 `findEntities(F)V` `bc 0..42` đã có sẵn guard `bottomPullDistance <= 0.0f && !getItem().isEmpty()`); sửa `CreateFluidGuard` impact tick; sửa `SubLevelEntityCollisionMixin` giữ `worldMotion`; bỏ trần 64 fluid & FIFO `evictionRing` trong `FlowingFluids` + đảo dấu `!` trong `isBlockedByNoRandomTicks`; vá 3 đồng hồ `DivineRpgTickerMixin`, `BurntRainCacheMixin`, và `AdAstraGravityCache`.
5. **[ ] Instant High-ROI Wins & Gate Verification (`P9`, `P10`, `T-01`..`T-08`, `T-13`, Mass-Scale Supreme Law Re-Run):**
   - Triển khai `P9` (`Regrowth` `(0,0,0)` & `RegrowthCompat` POI guard) và `P10` (`APT`/`CSA` Log4j2 spam guard).
   - Sửa ABI `ChaosStressSandboxTest` (`TR-AUD-084`), thêm bộ kiểm thử `T-01`..`T-08`, tái chạy **Mass-Scale Sandbox S1–S5 đạt `5/5 PASS` dưới Supreme Law** (`0` `DIRECT_LEAK_OVERFLOW`, `23/23` dynamic + `1/1` static ASM PASS, `0` hồi quy Lithium), và xác minh khởi chạy thực `runServer` headless trên cả 3 modpack (`ntm-1-21-1`, `ihp3`, `create-only`).


---

## 9. Tái Kiểm toán Phản ánh Benchmark Người dùng (`v1.0.1` vs `v2.0.0`) & Mô phỏng Mass-Scale (10 → 20.000 Đối tượng)

> **KẾT LUẬN TỔNG QUÁT VÒNG 2 (LUẬT CHẤM TỐI THƯỢNG — SUPREME LAW):**
> - **Phản ánh người dùng trên `v1.0.1` (`17a2e7c`):** **3 / 3 điểm đều ĐÚNG 100%** khi đối chiếu mã nguồn gốc (`git show 17a2e7c`), và sang `v2.0.0` nhiều nguyên nhân gốc vẫn tồn tại hoặc biến dạng thành hồi quy mới (gây hồi quy đo trực tiếp **`+2.532 ms` / `0.65×`** ở `2,000` Husks và **`+2.297 ms` / `0.74×`** ở `5,700` thực thể hỗn hợp khi đi cùng Default Lithium NeoForge `0.15.4`, `TR-AUD-099`).
> - **Mô phỏng Mass-Scale (`10 → 20.000` đối tượng, 5 kịch bản trên i5-7300HQ 4C/4T + 8 GB RAM, `-Xmx4G -XX:MaxDirectMemorySize=512m`):** **`0 / 5` kịch bản ĐẠT (`FAIL (GAMEPLAY_BROKEN + DIRECT_LEAK_OVERFLOW + TPS/STABILITY FAILURES)`)** — **`21 / 23` dynamic runtime parity probes FAIL** + **`1 / 1` ASM static bytecode check FAIL** (`STATIC-BYTECODE-5.4`); **100% Scenario 1 (9/9)**, **100% Scenario 5 (12/12)**, `2C-20k All-Pushable`, và `S3 DeadRust 10k × P8/P20` đều **`FAIL (DIRECT_LEAK_OVERFLOW)`**; và 0 JVM crash / 0 Rust panic.

---

### 9.1 Đối chiếu Pháp y Phản ánh Người dùng (`v1.0.1` `17a2e7c` vs `v2.0.0`) & Ma trận Lithium `0.15.4`

#### 9.1.1 Ma trận Kiểm chứng 3 Phản ánh Benchmark Người dùng (`git show 17a2e7c` vs `v2.0.0` Working Tree)

| Điểm Phản ánh Người dùng (trên `v1.0.1`) | Xác nhận ở `v1.0.1` (`17a2e7c`)? | Trạng thái ở `v2.0.0` | Nguyên nhân Gốc & Bằng chứng Định lượng ở `v2.0.0` |
| :--- | :--- | :--- | :--- |
| **1A. `CoreAStarEngine` `maxRange > 32` loại bỏ Zombies/Husks (`follow_range=35`)** | **100% XÁC NHẬN** (`17a2e7c:.../CoreAStarEngine.java:50` `maxRange > 32.0f`; chỉ nhận **`1.8%`** Hard Zombies) | **SỬA MỘT PHẦN (`32.0f -> 48.0f`)** | `CoreAStarEngine.java:62` cho phép Zombie/Husk thường (`35.0`, tăng lên **`65.4%`**), **nhưng VẪN loại** ~50% `Villager`/`Blaze` (`48.0 ± 11.5%`, Probe `1.2`: `50.4%`), ≤33% Hard bonus `Zombie`/`Husk`/`Drowned`/`ZombifiedPiglin` (`61.96–97.55`), `100%` `EnderMan` (`64.0`), `dy > 24` (`L81`), `targets.size() != 1` (`L59`), và `Spider`/`IronGolem`/`Warden`/`WitherSkeleton` (`W > 1.0f \|\| H > 2.1f`) (`TR-AUD-100`). |
| **1B. `CoreAStarEngine` chậm hơn `10–13.5%` (`211.8 vs 192.7 ms`) do `evaluator.getPathType(mob, new BlockPos(...))`** | **100% XÁC NHẬN** (`17a2e7c:.../CoreAStarEngine.java:137-149`, `L145` cấp phát tới `64×24×64 = 98,304` `new BlockPos` [`L25-26,92`], `L151` gọi `nativeCoreSolveAStar`; `astar.rs:222-224` cấp phát 3 Rust `Vec` tới `~884 KB`/lần) | **BỎ LỖI CŨ, THAY BẰNG 3 HỒI QUY MỚI** | (i) **`PinnedDirectBuffer(12288)` non-pow2 trap** (`CoreAStarEngine.java:26,30,103` + `PinnedDirectBuffer.java:31-35`) cấp phát 1 `DirectByteBuffer` 12 KiB mới trên **MỌI LẦN GỌI A\*** (`+46.9 MB/s` ở `1B`, `TR-AUD-018`); (ii) **~97% fallback + double A\* work** (`voxel_grid.rs:569,810,858-860`, Spark `aq3DM173ln`: `PathFinder = 2,352 ms` vs `CoreAStarEngine = 68 ms`; `1B-fb` tụt còn `1.24×`); (iii) `PathNavigationRegion` đã bị cấp phát trước khi `PathFinderMixin` chạy (`PathNavigation.java:168`). Ngoài ra `astar.rs` (433L) vẫn là dead code (`TR-AUD-055`). |
| **2A. `NearestLivingEntitySensorMixin` + `CoreEntitySpatialEngine` quét tuyến tính `O(N)` thay vì chunk sections** | **100% XÁC NHẬN** (`17a2e7c:.../CoreEntitySpatialEngine.java` 257L: `L100-122` `tryQueryNearestLiving` quét `snap.livingEntities` tại `L113-119` [`O(N^2)`]; `L190-210` `rebuild` quét `level.getAllEntities()` tại `L197` + cấp phát lambda `EntitySelector.pushableBy(e).test(e)` tại `L205`) | **SỬA NỬA VỜI / VẪN `O(N_all)` MỖI TICK** | `tryQueryNearestLiving` bị xóa ruột thành `return null;` (`L177-179`) nhưng **`NearestLivingEntitySensorMixin` vẫn bị tiêm vô ích** (`TR-AUD-090`). **NGHIÊM TRỌNG:** `CoreEntitySpatialEngine.rebuild` (`L454`) **VẪN duyệt tuyến tính `level.getAllEntities()` toàn chiều MỖI TICK** thay vì `EntitySectionStorage`, tự đốt `648–736 ms` trên Spark so với `92–220 ms` Vanilla `pushEntities`. |
| **2B. `spatial.rs` dựng lại `FxHashMap` vô hướng mỗi tick; chuồng `1,000` cừu `5×5` không đổi (`28.2 -> 28.0 ms`, `1.01×`)** | **100% XÁC NHẬN** (`17a2e7c:.../spatial.rs:38-46,88-96`: 7 `Vec::with_capacity` `L38-44`, `FxHashMap<i64, Vec<u32>>` `L46`, `grid.entry(...).or_default().push(...)` `L91-93`; `L99` là `seen_stamp`) | **HẾT ALLOC, VẪN CHẬM (`0.61×` vs JAVA)** | `v2.0.0` viết lại `spatial.rs:34-174` thành bảng băm mở `thread_local!` `PushScratch` (0 heap alloc sau warmup), **NHƯNG**: (i) gọi `f64::floor()` 12×/entity -> `12,000` lời gọi DLL ngoài `ucrtbase!floor`/tick, làm Rust chậm hơn Java 21 Spatial Hash **`0.49×–0.61×`** (`481.6 vs 295.7 µs` ở `N=1,024`, `TR-AUD-013`); (ii) `1,000` cừu trong hố `5×5` chỉ chiếm `3×1×3 = 9` ô 2-block nên cả Vanilla lẫn Rust vẫn chạy **`O(K^2) ≈ 500k–1M` phép kiểm tra AABB** (trong game thật `Entity.move`/`BlockCollisions` & `hurt` chi phối, lý giải mức `28.2 -> 28.0 ms` của người dùng). |
| **2C. Ghép cặp Lithium `0.15.4` trên `2,000` husks cộng thêm `+18.8 ms` (`223.9 -> 242.7 ms`)** | **100% XÁC NHẬN** (xác minh `javap -p -c` trên `lithium-neoforge-0.15.4+mc1.21.1.jar`) | **VẪN HỒI QUY VỚI LITHIUM `0.15.4` Ở `v2.0.0`** | Đo không reflection ở Rev 2: `2B_2000Husks` hồi quy **`+2.532 ms` (`0.65×` vs Lithium)**; `2B_World` (`5,700` ent) hồi quy **`+2.297 ms` (`0.74×` vs Lithium; `+3.845 ms` chậm hơn Vanilla!)** do 7 quy tắc Default-ON của Lithium bị đè bởi `level.getAllEntities()` + JNI + `ucrtbase!floor` + `HEAD` cancel (`TR-AUD-099`). |
| **3. Dead code: `CoreTrackerDiffEngine` không được gọi từ `ChunkMapTrackerMixin`** | **100% XÁC NHẬN** (`ChunkMapTrackerMixin` ở `17a2e7c` thậm chí không import `CoreTrackerDiffEngine`) | **NỐI MỘT PHẦN, RUST KERNEL VẪN CHẾT 100%** | `v2.0.0` chỉ nối `getPrecomputedPlayerHash()` (`ChunkMapTrackerMixin:55` -> gây P0 `TR-AUD-004`!) và `shouldCoalesceServerEntity()` (`ServerEntityCoalesceMixin:53` -> `TR-AUD-037`), còn **`computeVisibilityDeltas` / `nativeCoreTrackerDiff` / `tracker.rs` (102L) vẫn có 0 caller production** trong khi giữ 4 `ThreadLocal<PinnedDirectBuffer>` tĩnh (`TR-AUD-055`, `TR-AUD-101`). |

#### 9.1.2 Bảng Tóm tắt `Attributes.FOLLOW_RANGE` & Hitbox Vanilla 1.21.1 (`neoforge-21.1.268-sources.jar`)

*(Mọi `Mob` tự nhiên chạy `Mob.finalizeSpawn` [`Mob.java:1193-1200`] cộng `triangle(0.0, 0.11485)`; họ `Zombie` chạy thêm `Zombie.handleAttributes` [`Zombie.java:527-537`] nhân `(2.0..2.5)×` tới `33.3%` lượt spawn ở Hard.)*

| Nhóm Mob Vanilla 1.21.1 | `FOLLOW_RANGE` Gốc | `FOLLOW_RANGE` Thực tế | Hitbox (`W × H`) | `v1.0.1` (`<=32`) | `v2.0.0` (`<=48`, `W<=1`, `H<=2.1`) |
| :--- | ---: | ---: | :---: | :--- | :--- |
| **Zombie / Husk / Drowned / ZombieVillager / ZombifiedPiglin** | `35.0` | `30.98–39.02`; Hard bonus **`61.96–97.55`** | `0.6 × 1.95` | **~97% BỊ LOẠI** (Probe `1.2`: `1.8%` nhận) | Thường OK (`65.4%` nhận); **Hard bonus (≤33%) BỊ LOẠI** |
| **Villager / Blaze** | **`48.0`** | **`42.49–53.51`** | `0.6 × 1.95` / `1.8` | **100% BỊ LOẠI** | **~50% BỊ LOẠI** (Probe `1.2`: `50.4%` nhận) |
| **EnderMan** | **`64.0`** | **`56.65–71.35`** | `0.6 × 2.9` | **100% BỊ LOẠI** | **100% BỊ LOẠI** (`H>2.1` & `R>48`) |
| **Llama / Pillager / Fox** | `40.0` / `32.0` | `35.41–44.59` / `28.32–35.68` | `<=0.9 × 1.87` | `50%–100%` BỊ LOẠI | Được nhận |
| **PolarBear / Spider / IronGolem / Ravager / Warden / WitherSkeleton** | `16.0–32.0` | `14.16–35.68` | `W>1` hoặc `H>2.1` | **100% BỊ LOẠI** | **100% BỊ LOẠI** |

#### 9.1.3 Ma trận Tương tác Lithium NeoForge `0.15.4+mc1.21.1` (Default-ON vs Opt-In — Xác minh `javap -p -c`) & 3rd-Party Mods

*(Xác minh trực tiếp trên `lithium-neoforge-0.15.4+mc1.21.1.jar` có mặt ở cả 3 instance `ntm-1-21-1`, `ihp3`, `create-only` với `config/lithium.properties` mặc định; `LithiumConfig.getEffectiveOptionForMixin` `bc 54..64` & `Option.isEnabledRecursive` `bc 0..32`.)*

| Quy tắc Lithium `0.15.4` | Mặc định | Bytecode / Lớp Lithium | Tương tác với TickRust `v2.0.0` | Chính sách Vá Chuẩn (`TR-AUD-099`) |
| :--- | :---: | :--- | :--- | :--- |
| **`mixin.ai.pathing`** | **`false` (OFF)** | `BlockStatePathingCache`, `WalkNodeEvaluatorMixin`, `PathNodeCache` | **KHÔNG bật mặc định!** Hồi quy A\* dưới Default Lithium là do tự TickRust (`12288` leak + ~97% double-A\*). Chỉ xung đột khi user bật thủ công `true`. | **KHÔNG blanket stand-down!** Truy vấn `LithiumConfig` -> chỉ nhường khi opt-in `true`; tạm tắt `CORE_ASTAR_PATHFINDING` mặc định ở `v2.0.1` tới khi P2 xong. |
| **`mixin.experimental`** (`item_entity_merging`) | **`false` (OFF)** | `ItemEntityMixin.consumeItemEntitiesForMerge` (`bc 0..163`, `ItemEntityList`) | **BỊ NGẮT MẠCH MẶC ĐỊNH** bởi `mixin.experimental=false`! Chỉ đụng `ItemEntityMergeMixin` khi user bật `mixin.experimental=true`. | **KHÔNG blanket stand-down cho Lithium!** Chỉ nhường Lithium khi `LithiumConfig` báo opt-in `true` (vẫn stand-down cho `GetItTogetherDrops`, `TR-AUD-033`). |
| **`mixin.entity.fast_retrieval`** + **`collisions.unpushable_cramming`** + **`collections.entity_{by_type,filtering}`** | **`true` (ON)** | `EntitySectionStorageMixin.forEachInBox` (`bc 0..126`), `EntitySectionMixin.lithium$collectPushableEntities` (`bc 0..147`, `ReferenceMaskedList`) | **XUNG ĐỘT TRỰC TIẾP:** `CoreEntitySpatialEngine.rebuild` (`L454`) quét `level.getAllEntities()` + JNI + `ucrtbase!floor` và `LivingEntityPushMixin` hủy `HEAD`, gây **`+2.532 ms` (`0.65×`)** ở `2B` và **`+2.297 ms` (`0.74×`)** ở `2B-World`! | **Targeted stand-down `LivingEntityPushMixin`** khi nạp `lithium`, và thay `getAllEntities()` bằng duyệt `EntitySectionStorage` cục bộ (P6). |
| **`mixin.world.explosions.{block_raycast,cache_exposure}`** | **`true` (ON)** | `ExplosionMixin.performRayCast`/`traverseBlock`/`returnCachedExposure` | `ExplosionDdaMixin` hủy `HEAD` để chạy quét lập phương eager + SSE2 `ucrtbase!floor` (`0.63×` vs Java) & bỏ `shouldBlockExplode`. | **Stand-down `ExplosionDdaMixin`** khi nạp `lithium` ở `v2.0.1` cho tới khi P1 AVX2 + lazy section lookup hoàn tất. |
| **`mixin.world.raycast`** | **`true` (ON)** | `BlockGetterMixin.clip` (`bc 0..152`, chunk-cached section read) | `LivingEntityLosMixin` hủy `HEAD` để chạy JNI DDA chậm hơn Java `1.5×–3.1×`. | **Stand-down `LivingEntityLosMixin`** khi nạp `lithium` / chuyển sang Pure Java (P6). |
| **`mixin.world.block_entity_ticking.sleeping`** | **`true` (ON)** | `sleeping/LevelMixin.shouldTickBlockPosFilterNull` | Đánh thức BE ngủ kích hoạt **`O(N log N)`** `blockEntityTickers.sort(...)` tại `LevelTickBlockEntitiesClusterMixin:59`. | Rate-limit sort tối đa 1 lần / 200 ticks (P6). |
| **`mixin.alloc.entity_tracker`** + **`entity.inactive_navigations`** | **`true` (ON)** | `ChunkMap$TrackedEntityMixin`, `PathNavigationMixin` | `ChunkMapTrackerMixin` hủy `updatePlayers` gây P0 `19/19` ghost entities (`TR-AUD-004`). | Gỡ bỏ nhánh `ci.cancel()` trong `ChunkMapTrackerMixin`. |
| *3rd-Party khác (`javap`)* | Mặc định | `ServerCore 1.5.19` / `ForgeRust 0.1.7.4` / `ModernFix 5.28.0` | `ServerCore` `ItemEntityMixin` giữ Y=`0.0` nhưng `activation_range` bóp trùng Governor; `ForgeRust` tối ưu BE/Tracker/Item nhưng TickRust vẫn quét `getAllEntities()`; **`ModernFix 5.28.0` sạch 0 xung đột Core**. | Thêm auto stand-down giữa Governor và `ServerCore` `activation_range`; tôn trọng `ForgeRust` (`P4`/`P8`). |

---

### 9.2 Mô phỏng Mass-Scale (10 → 20.000 Đối tượng) & Luật Chấm Tối thượng (Supreme Law)

#### 9.2.1 Cấu hình Phần cứng, Chứng thực Nhị phân & Luật Chấm Tối thượng (`SimBootstrap.java:348-359`)

- **Phần cứng & JVM:** Intel Core i5-7300HQ @ 2.50 GHz (4C/4T, AVX2/FMA `cpuMask=0x7`), GTX 1050 Mobile (4 GB), **8,075.6 MB RAM**; OpenJDK `21.0.13`; cờ đo chính xác: `-Xms256m -Xmx4G -XX:MaxDirectMemorySize=512m -XX:+UseG1GC`.
- **Tệp thực thi thật:** `tickrust-2.0.0.jar` (`1,530,526 B`, SHA-256 `75045449...BB21D`) + `tickrust_native.dll` (`684,544 B`, `ABI=1`, SHA-256 `3BB15268...3B93`) + `neoforge-21.1.268.jar` + `pipesnphysics-3.4.0.jar` + ASM `ClassReader` trên `create-1.21.1-6.0.10.jar`.
- **Vệ sinh vòng đo (Rev 2 — Zero Reflection):** Mọi vòng đo nóng loại bỏ 100% reflection (`super.setDeltaMovement`, `super.setPosRaw`, tái sử dụng `PathFinder` + dựng `PathNavigationRegion` mỗi lượt cho cả hai bên, chu kỳ nghỉ `ItemEntity.java:162` `(i + tick) % 40 == 0`); theo dõi off-heap qua `BufferPoolMXBean("direct")`, `TickRustNative.nativeArenaBytesEstimate()`, `PinnedDirectBuffer.totalPinnedBytes()`, `DirectBufferPool.pooledBytesEstimate()`, và `ClientRenderLoadSim` (~1.0–1.55 core tải đồ họa nền trên 4C/4T).
- **Luật Chấm Tối thượng (Supreme Law):**
  - `FAIL (TPS/STABILITY)`: Mean `> 100.0 ms` hoặc P95 `> 100.0 ms` (`TPS < 10.0`), hoặc crash/panic/watchdog (`max > 5,000 ms`).
  - `FAIL (DIRECT_LEAK_OVERFLOW)`: Rò rỉ đơn điệu `DirectByteBuffer` không ghim (`directCountAfter > directCountBefore` & `directMbDelta >= 0.5 MB`, làm cạn `-XX:MaxDirectMemorySize=512m` nếu không có Full-GC cứu).
  - `WARN (DEGRADED)`: `55.6 < max(Mean, P95) <= 100.0 ms` (`10.0 <= TPS < 18.0`), không rò rỉ/crash.
  - `PASS (STABLE)`: `max(Mean, P95) <= 55.6 ms` (`TPS >= 18.0`), 0 rò rỉ, 0 crash/panic.
  - **Gameplay Parity Gate:** `PASS` **CHỈ KHI** `0` lỗi gameplay; **BẤT KỲ** sai lệch nào (kể cả ở `20.00 TPS`) => **`FAIL (GAMEPLAY_BROKEN)`**. **Combined Verdict = `PASS` chỉ khi ĐỒNG THỜI đạt cả Stability & Parity.**

#### 9.2.2 Scenario 1 — Pathfinding (`CoreAStarEngine` + `CoreVoxelGridBridge` + `nativeCoreVoxelSolveAStar`)
*Peak OS WorkingSet: `877.30 MB`, Peak Private: `921.90 MB`, ExitCode: `0`, Panics: `0`, FinalHandles: `0` (nhịp repath 10%: `2 / 20 / 40 / 200 / 1,000` mỗi tick).*

| Case / Tier | Variant | Batch/t | Mean MSPT | P50 | P95 | P99 / Max | TPS (Mean / P95) | Speedup | Direct Buf Δ (`cnt`, `MB`) | Rust Off-Heap | Stability Verdict | Parity Verdict | Combined Verdict |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: | :---: | ---: | :---: | ---: | :--- | :--- | :--- |
| **1A** `400` Husks (`R=20`, Open+Maze) | Vanilla | 40 | 14.048 ms | 13.892 | 15.545 | 27.570 | 20.00 / 20.00 | 1.00× | `-208` (`-2.41 MB`) | 0.02 MB | `PASS (STABLE)` | `PASS` (ref) | `PASS` |
| **1A** `400` Husks (`R=20`, Open+Maze) | **TickRust v2** (`98.8%` hit) | 40 | **1.877 ms** | 1.596 | 2.667 | 3.167 | 20.00 / 20.00 | **7.49×** | **`+2400` (`+28.13 MB`)** | 0.43 MB | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **1B** `2,000` Husks (`R=24`, Open+Maze) | Vanilla | 200 | 90.372 ms | 86.933 | 117.125 | 124.750 | 11.07 / 8.54 | 1.00× | `0` (`+0.00 MB`) | 0.43 MB | `FAIL (TPS/STABILITY)` | `PASS` (ref) | `FAIL` |
| **1B** `2,000` Husks (`R=24`, Open+Maze) | **TickRust v2** (`99.0%` hit) | 200 | **8.854 ms** | 8.728 | 10.408 | 10.851 | 20.00 / 20.00 | **10.21×** | **`+7000` (`+82.03 MB`)** | 0.43 MB | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **1B-alt** `2,000` Husks (`R=24`, Mixed/Trapped, `acc=1`) | Vanilla | 200 | 64.299 ms | 63.333 | 70.952 | 91.988 | 15.55 / 14.09 | 1.00× | GC (`9004->4`) | 0.43 MB | `WARN (DEGRADED)` | `PASS` (ref) | `WARN` |
| **1B-alt** `2,000` Husks (`R=24`, Mixed/Trapped, `acc=1`) | **TickRust v2** (`54.4%` hit) | 200 | **18.618 ms** | 18.290 | 20.549 | 24.443 | 20.00 / 20.00 | **3.45×** | **`+5400` (`+63.28 MB`)** | 0.59 MB | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **1B-fb** `2,000` Husks (`R=24`, HighFallback 85% Base) | Vanilla | 200 | 25.907 ms | 25.578 | 30.999 | 44.268 | 20.00 / 20.00 | 1.00× | GC (`7205->5`) | 0.59 MB | `PASS (STABLE)` | `PASS` (ref) | `PASS` |
| **1B-fb** `2,000` Husks (`R=24`, HighFallback 85% Base) | **TickRust v2** (`15.0%` hit) | 200 | **20.922 ms** | 20.783 | 22.567 | 22.999 | 20.00 / 20.00 | **1.24×** | **`+6000` (`+70.31 MB`)** | 0.39 MB | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **1C** `2,000` Zombies (`R=35` Hard Dist.) | Vanilla | 200 | 51.658 ms | 55.294 | 63.155 | 65.550 | 19.36 / 15.83 | 1.00× | GC (`8006->5`) | 0.39 MB | `WARN (DEGRADED)` | `PASS` (ref) | `WARN` |
| **1C** `2,000` Zombies (`R=35` Hard Dist.) | **TickRust v2** (`66.3%` hit) | 200 | **25.505 ms** | 26.774 | 36.645 | 37.007 | 20.00 / 20.00 | **2.03×** | **`+4047` (`+47.43 MB`)** | 0.28 MB | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **1D-Tens** `20` Mixed (`10%` = 2/t) | Vanilla / **TickRust v2** | 2 | 0.622 / **0.172 ms** | 0.314 / 0.155 | 1.981 / 0.448 | 2.309 / 0.556 | 20.00 / 20.00 | **3.62×** | **`+216` (`+2.53 MB`)** | 0.12 MB | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **1D-Hundreds** `200` Mixed (`10%` = 20/t) | Vanilla / **TickRust v2** | 20 | 6.291 / **1.690 ms** | 6.235 / 1.670 | 6.798 / 1.926 | 7.849 / 2.123 | 20.00 / 20.00 | **3.72×** | **`+1080` (`+12.66 MB`)** | 0.53 MB | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **1D-Thousands** `2,000` Mixed (`10%` = 200/t) | Vanilla / **TickRust v2** | 200 | 65.952 / **18.506 ms** | 66.293 / 18.127 | 72.803 / 21.398 | 73.362 / 21.780 | 20.00 / 20.00 | **3.56×** | **`+5400` (`+63.28 MB`)** | 0.59 MB | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **1D-10k** `10,000` Mixed (`10%` = 1,000/t) | Vanilla / **TickRust v2** | 1000 | 354.280 / **102.048 ms** | 352.578 / 97.318 | 418.823 / **149.685** | 418.823 / 149.685 | **9.80 / 6.68** | **3.47×** | **`+2055` (`+24.08 MB`, post-GC)** | 0.59 MB | **`FAIL (TPS/STABILITY)`** | **`FAIL`** | **`FAIL (TPS + LEAK + GAMEPLAY)`** |

#### 9.2.3 Scenario 2 — Entity Spatial / Cramming / Sensor & Default Lithium `0.15.4` Coexistence (Reflection-Free)
*Peak OS WorkingSet: `484.18 MB`, Peak Private: `520.77 MB`, ExitCode: `0`, Panics: `0`, FinalHandles: `0`.*

| Case / Tier | Variant | Mean MSPT | P50 | P95 | P99 / Max | TPS (Mean / P95) | Speedup vs Base | Direct Buf Δ (`cnt`, `MB`) | Rust Off-Heap | Stability Verdict | Parity Verdict | Combined Verdict |
| :--- | :--- | ---: | ---: | ---: | ---: | :---: | ---: | :---: | ---: | :--- | :--- | :--- |
| **2A** `1,000` Sheep in `5×5` Pit | Vanilla | 80.084 ms | 70.672 | 152.348 | 154.036 | 12.49 / 6.56 | 1.00× | `0` (`+0.00 MB`) | 0.00 MB | `FAIL (TPS/STABILITY)` | `PASS` (ref) | `FAIL` |
| **2A** `1,000` Sheep in `5×5` Pit | **TickRust v2** | **22.965 ms** | 12.347 | **69.959** | **109.158** | 20.00 / **14.29** | **3.49×** | `0` (`+0.00 MB`) | 0.09 MB | **`WARN (DEGRADED)`** | **`FAIL`** (6/7) | **`FAIL (GAMEPLAY_BROKEN)`** |
| **2B** `2,000` Husks Spread (`totalEnt=2,400`) | Vanilla | 7.135 ms | 3.919 | 29.855 | 40.076 | 20.00 / 20.00 | 1.00× | `0` (`+0.00 MB`) | 0.00 MB | `PASS (STABLE)` | `PASS` (ref) | `PASS` |
| **2B** `2,000` Husks Spread (`totalEnt=2,400`) | Default Lithium `0.15.4` | **4.679 ms** | 1.930 | 11.351 | 58.103 | 20.00 / 20.00 | 1.52× vs Van | `0` (`+0.00 MB`) | 0.00 MB | `PASS (STABLE)` | `PASS` (ref) | `PASS` |
| **2B** `2,000` Husks Spread (`totalEnt=2,400`) | **TickRust v2** alone | **8.303 ms** | 3.256 | 30.353 | 80.833 | 20.00 / 20.00 | **0.86× vs Van** | `0` (`+0.00 MB`) | 0.20 MB | `PASS (STABLE)` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| **2B** `2,000` Husks Spread (`totalEnt=2,400`) | **Lithium + TickRust v2** | **7.211 ms** | 3.740 | 24.245 | 43.565 | 20.00 / 20.00 | **`0.65×` (`+2.53 ms` vs Lith!)** | `0` (`+0.00 MB`) | 0.20 MB | `PASS (STABLE)` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| **2B-World** `2k` Active + `3k` Inert (`totalEnt=5,700`) | Vanilla | 5.062 ms | 4.675 | 7.482 | 10.805 | 20.00 / 20.00 | 1.00× | `0` (`+0.00 MB`) | 0.00 MB | `PASS (STABLE)` | `PASS` (ref) | `PASS` |
| **2B-World** `2k` Active + `3k` Inert (`totalEnt=5,700`) | Default Lithium `0.15.4` | 6.610 ms | 4.393 | 18.519 | 37.657 | 20.00 / 20.00 | 0.77× vs Van | `0` (`+0.00 MB`) | 0.00 MB | `PASS (STABLE)` | `PASS` (ref) | `PASS` |
| **2B-World** `2k` Active + `3k` Inert (`totalEnt=5,700`) | **TickRust v2** alone | **9.491 ms** | 4.974 | 33.287 | 67.761 | 20.00 / 20.00 | **0.53× vs Van** | `0` (`+0.00 MB`) | 0.39 MB | `PASS (STABLE)` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| **2B-World** `2k` Active + `3k` Inert (`totalEnt=5,700`) | **Lithium + TickRust v2** | **8.907 ms** | 4.789 | 32.842 | 46.446 | 20.00 / 20.00 | **`0.74×` (`+2.30 ms` vs Lith!)** | `0` (`+0.00 MB`) | 0.39 MB | `PASS (STABLE)` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| **2C-Spread** `N=20` (14 liv / 4 it / 2 xp) | Vanilla / **TickRust v2** | 0.015 / **0.037 ms** | 0.003 / 0.006 | 0.012 / 0.082 | 0.762 / 1.387 | 20.00 / 20.00 | **0.40× (SLOWER)** | `0` (`+0.00 MB`) | 0.00 MB | `PASS (STABLE)` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| **2C-Spread** `N=200` (140/40/20) | Vanilla / **TickRust v2** | 0.088 / **0.129 ms** | 0.047 / 0.067 | 0.252 / 0.232 | 1.260 / 2.532 | 20.00 / 20.00 | **0.68× (SLOWER)** | `0` (`+0.00 MB`) | 0.02 MB | `PASS (STABLE)` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| **2C-Spread** `N=2,000` (1400/400/200) | Vanilla / **TickRust v2** | 2.090 / **1.938 ms** | 1.546 / 0.850 | 3.935 / 1.454 | 17.867 / 34.150 | 20.00 / 20.00 | 1.08× | `0` (`+0.00 MB`) | 0.18 MB | `PASS (STABLE)` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| **2C-Spread** `N=10,000` (7k/2k/1k) | Vanilla / **TickRust v2** | 30.338 / **7.041 ms** | 25.791 / 6.280 | 57.036 / 10.650 | 64.971 / 15.930 | 20.00 / 20.00 | 4.31× | `0` (`+0.00 MB`) | 0.83 MB | `PASS (STABLE)` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| **2C-Spread** `N=20,000` (14k/4k/2k) | Vanilla / **TickRust v2** | 51.952 / **11.520 ms** | 47.543 / 10.417 | 86.084 / 15.950 | 116.914 / 23.832 | 20.00 / 20.00 | 4.51× | `0` (`+0.00 MB`) | 1.66 MB | `PASS (STABLE)` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| **2C-Spread** `N=20,000` **All-Pushable** | Vanilla / **TickRust v2** | 55.599 / **11.308 ms** | 66.226 / 10.564 | 73.431 / 13.820 | 73.637 / 29.488 | 20.00 / 20.00 | 4.92× | **`+20` (`+21.36 MB`)** | 0.50 MB | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **2C-Clustered** `N=20` Pit | Vanilla / **TickRust v2** | 0.003 / **0.003 ms** | 0.003 / 0.003 | 0.003 / 0.003 | 0.006 / 0.006 | 20.00 / 20.00 | **0.81× (SLOWER)** | `0` (`+0.00 MB`) | 0.00 MB | `PASS (STABLE)` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| **2C-Clustered** `N=200` Pit | Vanilla / **TickRust v2** | 0.325 / **0.052 ms** | 0.321 / 0.052 | 0.354 / 0.055 | 0.447 / 0.068 | 20.00 / 20.00 | 6.23× | `0` (`+0.00 MB`) | 0.02 MB | `PASS (STABLE)` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| **2C-Clustered** `N=2,000` Pit | Vanilla / **TickRust v2** | 37.252 / **3.906 ms** | 36.287 / 3.876 | 44.422 / 4.205 | 46.046 / 4.208 | 20.00 / 20.00 | 9.54× | `0` (`+0.00 MB`) | 0.18 MB | `PASS (STABLE)` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| **2C-Clustered** `N=10,000` Pit | Vanilla / **TickRust v2** | 1268.780 / **103.676 ms** | 1228.736 / 102.869 | 1662.954 / **119.738** | 1662.954 / 119.738 | **9.65 / 8.35** | 12.24× | `0` (`+0.00 MB`) | 0.83 MB | **`FAIL (TPS/STABILITY)`** | **`FAIL`** | **`FAIL (TPS + GAMEPLAY)`** |

#### 9.2.4 Scenario 3 — Entity Visibility Tracking & Packet Coalescing (Reflection-Free)
*Peak OS WorkingSet: `469.88 MB`, Peak Private: `505.51 MB`, ExitCode: `0`, Panics: `0`, FinalHandles: `0` (`LiveMixin` chậm hơn Vanilla ở **9 / 12** cấu hình!).*

| Scale (`E × P`) | Vanilla Mean | **Live `ChunkMapTrackerMixin`** Mean (P95 / P99) | Live Mixin Speedup | **Dead `nativeCoreTrackerDiff`** Mean (P95) | Dead Rust Direct Δ | Stability Verdict (Live / Dead) | Parity Verdict | Combined Verdict |
| :--- | ---: | ---: | ---: | ---: | :---: | :--- | :--- | :--- |
| `E=20 × P=1` | 0.002 ms | **0.012 ms** (0.016 / 0.037) | **0.20× (SLOWER)** | 0.003 ms (0.003) | `+0.00 MB` | `PASS` / `PASS` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| `E=20 × P=8` | 0.005 ms | **0.015 ms** (0.027 / 0.071) | **0.32× (SLOWER)** | 0.017 ms (0.025) | `+0.00 MB` | `PASS` / `PASS` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| `E=20 × P=20` | 0.008 ms | **0.019 ms** (0.021 / 0.124) | **0.45× (SLOWER)** | 0.015 ms (0.020) | `+0.00 MB` | `PASS` / `PASS` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| `E=200 × P=1` | 0.006 ms | **0.021 ms** (0.025 / 0.044) | **0.28× (SLOWER)** | 0.009 ms (0.016) | `+0.00 MB` | `PASS` / `PASS` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| `E=200 × P=8` | 0.011 ms | **0.043 ms** (0.046 / 0.076) | **0.26× (SLOWER)** | 0.013 ms (0.018) | `+0.00 MB` | `PASS` / `PASS` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| `E=200 × P=20` | 0.017 ms | **0.028 ms** (0.038 / 0.135) | **0.61× (SLOWER)** | 0.020 ms (0.029) | `+0.00 MB` | `PASS` / `PASS` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| `E=2,000 × P=1` | 0.093 ms | **0.089 ms** (0.149 / 0.217) | 1.04× | 0.048 ms (0.064) | `+0.00 MB` | `PASS` / `PASS` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| `E=2,000 × P=8` | 0.157 ms | **0.168 ms** (0.172 / 0.189) | **0.94× (SLOWER)** | 0.093 ms (0.106) | `+0.00 MB` | `PASS` / `PASS` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| `E=2,000 × P=20` | 0.260 ms | **0.327 ms** (0.360 / 0.387) | **0.80× (SLOWER)** | 0.183 ms (0.238) | `+0.00 MB` | `PASS` / `PASS` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| `E=10,000 × P=1` | 1.085 ms | **0.706 ms** (1.040 / 1.173) | 1.54× | 0.066 ms (0.068) | `+0.00 MB` | `PASS` / `PASS` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| `E=10,000 × P=8` | 1.435 ms | **1.280 ms** (1.649 / 1.917) | 1.12× | 0.652 ms (0.906) | **`+30` (`+22.50 MB`)** | `PASS` / **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| `E=10,000 × P=20` | 1.969 ms | **2.051 ms** (2.233 / 2.242) | **0.96× (SLOWER)** | 1.072 ms (1.376) | **`+30` (`+22.50 MB`)** | `PASS` / **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |

#### 9.2.5 Scenario 4 — Explosion 3D DDA (`CoreExplosionDdaEngine` + `nativeCoreExplosionDda`)
*Peak OS WorkingSet: `593.91 MB`, Peak Private: `632.82 MB`, ExitCode: `0`, Panics: `0`, FinalHandles: `0`.*

| Case / Scale | Variant | Mean MSPT | P50 | P95 | P99 / Max | TPS (Mean / P95) | Speedup | Direct Δ / Rust Off-Heap | Stability Verdict | Parity Verdict | Combined Verdict |
| :--- | :--- | ---: | ---: | ---: | ---: | :---: | ---: | :---: | :--- | :--- | :--- |
| **R=4 TNT** × `1` | Vanilla / **TickRust v2** | 2.020 / **0.970 ms** | 1.300 / 0.834 | 5.187 / 1.667 | 16.230 / 4.299 | 20.00 / 20.00 | 2.08× | `0` / 1.00 MB | `PASS (STABLE)` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| **R=4 TNT** × `10` | Vanilla / **TickRust v2** | 10.544 / **5.336 ms** | 9.771 / 5.239 | 14.573 / 6.123 | 22.292 / 6.379 | 20.00 / 20.00 | 1.98× | `0` / 1.00 MB | `PASS (STABLE)` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| **R=4 TNT** × `100` | Vanilla / **TickRust v2** | 127.092 / **60.346 ms** | 125.075 / 61.363 | 162.779 / **65.103** | 162.779 / 65.103 | **16.57 / 15.36** | 2.11× | `0` / 1.00 MB | **`WARN (DEGRADED)`** | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| **R=4 TNT** × `1,000` | Vanilla / **TickRust v2** | 1254.868 / **621.397 ms** | 1247.331 / 597.289 | 1421.706 / **724.765** | 1421.706 / 724.765 | **1.61 / 1.38** | 2.02× | `0` / 1.00 MB | **`FAIL (TPS/STABILITY)`** | **`FAIL`** | **`FAIL (TPS + GAMEPLAY)`** |
| **R=8 NTM** × `1` | Vanilla / **TickRust v2** | 1.717 / **1.592 ms** | 1.605 / 1.486 | 2.391 / 1.862 | 3.178 / 4.919 | 20.00 / 20.00 | 1.08× | `0` / 1.00 MB | `PASS (STABLE)` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| **R=8 NTM** × `10` | Vanilla / **TickRust v2** | 16.621 / **14.485 ms** | 15.994 / 14.094 | 20.233 / 16.546 | 21.945 / 17.304 | 20.00 / 20.00 | 1.15× | `0` / 1.00 MB | `PASS (STABLE)` | **`FAIL`** | **`FAIL (GAMEPLAY_BROKEN)`** |
| **R=8 NTM** × `100` | Vanilla / **TickRust v2** | 215.369 / **153.015 ms** | 173.739 / 156.155 | 410.408 / **169.112** | 410.408 / 169.112 | **6.54 / 5.91** | 1.41× | `0` / 1.00 MB | **`FAIL (TPS/STABILITY)`** | **`FAIL`** | **`FAIL (TPS + GAMEPLAY)`** |
| **R=8 NTM** × `1,000` | Vanilla / **TickRust v2** | 1878.569 / **1424.608 ms** | 1758.891 / 1395.188 | 2185.454 / **1520.153** | 2185.454 / 1520.153 | **0.70 / 0.66** | 1.32× | `0` / 1.00 MB | **`FAIL (TPS/STABILITY)`** | **`FAIL`** | **`FAIL (TPS + GAMEPLAY)`** |

#### 9.2.6 Scenario 5 — Extreme Composite Server Tick (4C/4T i5-7300HQ + 8 GB RAM Budget, Reflection-Free)
*Peak OS WorkingSet: `561.73 MB`, Peak Private: `854.11 MB`, ExitCode: `0`, Panics: `0`, FinalHandles: `0` (TOÀN BỘ 12/12 cấu hình TickRust đều **`FAIL (DIRECT_LEAK_OVERFLOW)`**).*

| Composite Tier | Mode | BG Load (Cores) | Mean MSPT | P50 | P95 | P99 / Max | TPS (Mean / P95) | Direct Buf Δ (`cnt`, `MB`) | Rust Off-Heap | Gov Pressure & Measured Skips | Stability Verdict | Parity Verdict | Combined Verdict |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: | :---: | :---: | ---: | :--- | :--- | :--- | :--- |
| **Tier 1 Light** (`50`m, `20`i, `50`BE, `100`ch) | Vanilla | 0.00 | 1.285 ms | 1.178 | 2.289 | 4.154 | 20.00 / 20.00 | `0` (`+0.00 MB`) | 0.03 MB | `CALM` (0 skips) | `PASS (STABLE)` | `PASS` (ref) | `PASS` |
| **Tier 1 Light** | **TickRust Gov-OFF** | 0.00 | **0.952 ms** | 0.889 | 1.525 | 1.805 | 20.00 / 20.00 | **`+60` (`+0.70 MB`)** | 0.98 MB | `CALM` (0 skips) | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **Tier 1 Light** | **TickRust Gov-BAL** | 0.00 | **5.533 ms** | 1.166 | 16.677 | 164.116 | 20.00 / 20.00 | **`+60` (`+0.70 MB`)** | 1.22 MB | `CALM` (0 skips) | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **Tier 1 Light** | **TickRust Gov-AGG** | 0.00 | **1.568 ms** | 1.012 | 2.677 | 11.824 | 20.00 / 20.00 | **`+60` (`+0.70 MB`)** | 1.39 MB | `CALM` (0 skips) | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **Tier 2 Mid Base** (`250`m, `200`i, `50`xp, `500`BE, `256`ch) | Vanilla | 0.00 | 1.854 ms | 1.772 | 2.480 | 2.683 | 20.00 / 20.00 | `0` (`+0.00 MB`) | 0.09 MB | `CALM` (0 skips) | `PASS (STABLE)` | `PASS` (ref) | `PASS` |
| **Tier 2 Mid Base** | **TickRust Gov-OFF** | 0.00 | **2.068 ms** | 1.962 | 2.756 | 4.916 | 20.00 / 20.00 | **`+250` (`+2.93 MB`)** | 2.45 MB | `CALM` (0 skips) — **1.12× slower** | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **Tier 2 Mid Base** | **TickRust Gov-BAL** | 0.00 | **2.096 ms** | 2.033 | 2.492 | 3.795 | 20.00 / 20.00 | **`+250` (`+2.93 MB`)** | 2.81 MB | `CALM` (0 skips) — **1.13× slower** | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **Tier 2 Mid Base** | **TickRust Gov-AGG** | 0.00 | **4.112 ms** | 2.673 | 6.926 | 41.063 | 20.00 / 20.00 | **`+250` (`+2.93 MB`)** | 3.22 MB | Transient spike: **3,225 mobs, 3,032 BEs, `520` Coolant/Piston skips!** | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **Tier 3 Heavy Ind.** (`2k`m, `1k`i, `200`xp, `2.5k`BE, `625`ch + 4C/4T) | Vanilla | 1.02 | 12.165 ms | 9.118 | 18.711 | 74.784 | 20.00 / 20.00 | GC (`1236->3`) | 0.32 MB | `CALM` (0 skips, 1 GC 15ms) | `PASS (STABLE)` | `PASS` (ref) | `PASS` |
| **Tier 3 Heavy Ind.** | **TickRust Gov-OFF** | 0.98 | **11.685 ms** | 8.130 | 18.064 | 63.794 | 20.00 / 20.00 | **`+1600` (`+18.75 MB`)** | 7.16 MB | `CALM` (0 skips, `+9.38 MB/s` leak) | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **Tier 3 Heavy Ind.** | **TickRust Gov-BAL** | 1.18 | **8.805 ms** | 6.910 | 18.724 | 31.863 | 20.00 / 20.00 | **`+1600` (`+18.75 MB`)** | 8.18 MB | `CALM` (0 skips, `+9.38 MB/s` leak) | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **Tier 3 Heavy Ind.** | **TickRust Gov-AGG** | 1.38 | **7.516 ms** | 7.194 | 9.024 | 10.258 | 20.00 / 20.00 | **`+1600` (`+18.75 MB`)** | 9.10 MB | `CALM` (0 skips, `+9.38 MB/s` leak) | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **Tier 4 Apocalypse 10k** (`6k`m, `2.5k`i, `1.5k`xp, `5k`BE, `1024`ch, `2`expl/t + 4C/4T) | Vanilla | 1.29 | 29.257 ms | 27.216 | 35.192 | 48.503 | 20.00 / 20.00 | GC (`6019->4`) | 0.64 MB | `CALM` (0 skips, 1 GC 14ms) | `PASS (STABLE)` | `PASS` (ref) | `PASS` |
| **Tier 4 Apocalypse 10k** | **TickRust Gov-OFF** | 1.00 | **26.248 ms** | 21.886 | 52.486 | 64.599 | 20.00 / 19.05 | **`+3000` (`+35.16 MB`)** | 12.90 MB | `CALM` (0 skips, `+28.13 MB/s` leak) | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **Tier 4 Apocalypse 10k** | **TickRust Gov-BAL** | 1.20 | **18.023 ms** | 16.397 | 24.322 | 28.558 | 20.00 / 20.00 | **`+3000` (`+35.16 MB`)** | 14.26 MB | `ELEVATED (1/1,1/2)`: **147,910 mobs, 69,775 BEs, `14,660` Coolant/Piston skips!** | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |
| **Tier 4 Apocalypse 10k** | **TickRust Gov-AGG** | 1.40 | **17.415 ms** | 16.718 | 20.998 | 21.749 | 20.00 / 20.00 | **`+3000` (`+35.16 MB`)** | 14.77 MB | Transient heavy throttle: **109,282 mobs, 49,709 BEs, `10,428` Coolant/Piston skips!** | **`FAIL (DIRECT_LEAK_OVERFLOW)`** | **`FAIL`** | **`FAIL (LEAK + GAMEPLAY)`** |

---

### 9.3 Sổ cái Kiểm chứng Parity Động (23 Probes: `21 FAIL / 2 PASS`) & Chẩn đoán / ASM Tĩnh (5 Mục)

#### 9.3.1 23 Phép đo Runtime Parity Động

| ID | Phép đo Runtime Parity Động | Chuẩn Vanilla MC 1.21.1 | Kết quả Thực nghiệm TickRust `v2.0.0` | Mã Lỗi `TR-AUD-*` | Kết quả |
| :-: | :--- | :--- | :--- | :---: | :---: |
| **1.1** | `CoreAStarEngine` `OUT_BUF` DirectByteBuffer pinning | 0 unpinned off-heap alloc/lần | `pinnedCap=0`; 200 lần -> **`+201` DirectByteBuffers (`+2.35 MB`)** | `TR-AUD-018` | **`FAIL`** |
| **1.3** | Tránh mép dung nham (`DANGER_FIRE` malus = `8.0`) | 11 nodes, **`adjLava=0`** | 11 nodes, **`adjLava=9`** (đi sát mép dung nham) | `TR-AUD-031` | **`FAIL`** |
| **1.4** | Kênh nước kín rộng 5 block (`canFloat=true`) | 10 nodes, **`airOverWater=0`** (bơi ở `y=63`) | 10 nodes, **`airOverWater=5`**, toàn bộ `WALKABLE` (**đi trên không khí `y=64`**) | `TR-AUD-100` | **`FAIL`** |
| **1.5** | Mob máu yếu `maxFallDistance=1` trước vực 3 block | **`canReach=false`** | **`canReach=true`** (nhảy vực chết 3 block) | `TR-AUD-031` | **`FAIL`** |
| **2.1** | Callback `Warden` / `IronGolem` `doPush(other)` | `doPush=(1, 1)` | `handled=(true, true)`, **`doPush=(0, 0)`** | `TR-AUD-005` | **`FAIL`** |
| **2.2** | Biên độ vận tốc đẩy giữa 2 thực thể | `dx = -0.054772` | `dx = -0.027386` (**đúng `0.500×`!**) | `TR-AUD-005` | **`FAIL`** |
| **2.3** | `Team.CollisionRule.NEVER` (30 cừu × 20 tick) | **`cramHurts = 0`** | **`cramHurts = 159`** (giết mob được bảo vệ team) | `TR-AUD-005` | **`FAIL`** |
| **2.4** | `maxEntityCramming = 24` off-by-one (24 bò × 20 tick) | **`hurts = 0`** | **`hurts = 130`** (giết trang trại 24 con hợp lệ) | `TR-AUD-005` | **`FAIL`** |
| **2.5** | Phương tiện + hành khách (`Horse`+`Skeleton`) đẩy bystander | `bystanderDx = -0.054772` | **`bystanderDx = 0.000000`** | `TR-AUD-005` | **`FAIL`** |
| **2.6** | Gộp `ItemEntity` (`64×1` kim cương + 2 item có tên) | `aliveStacks=1`, `total=64`, `namedSep=true` | **`aliveStacks=63`**, `total=64`, `namedSep=true`, `handledSkipped=1` | `TR-AUD-033` | **`FAIL`** |
| **2.7** | Gộp `ExperienceOrb` (`80` orb cùng giá trị mod-40) | `aliveOrbs=1`, `totalCount=80` | `aliveOrbs=1`, `totalCount=80` | — | **`PASS`** |
| **3.1** | Hiển thị thực thể khi nạp chunk | `ghostTicks = 0/19` | **`ghostTicks = 19/19`** (tàng hình 19 tick) | `TR-AUD-004` | **`FAIL`** |
| **3.2** | Hiển thị thực thể khi đổi view-distance | `desyncTicks = 0/19` | **`desyncTicks = 19/19`** | `TR-AUD-004` | **`FAIL`** |
| **3.3** | Hiển thị thực thể khi bật Spectator / `broadcastToPlayer` | `desyncTicks = 0/19` | **`desyncTicks = 19/19`** | `TR-AUD-004` | **`FAIL`** |
| **3.4** | Người chơi teleport giữa tick (`P0-01` stale pre-tick hash) | `VanillaSeen = false` | `preHash == postHash = true`, **`MixinSeen = true`** | `TR-AUD-004` | **`FAIL`** |
| **3.5** | `ServerEntityCoalesceMixin` (`ewma >= 32 ms`, `> 48` block) | Gửi đủ gói dừng & di chuyển | Projectile OK (`false`), nhưng **`FarMob(0.98b/s)=true`** & **`FarMobStop(v=0)=true`** | `TR-AUD-037` | **`FAIL`** |
| **4.1** | Tập block bị phá ở 1 vụ nổ R=4 base-calculator đơn lẻ | `all=728`, **`nonAir=84`** | **`TickRust=84`**, **`nonAirSymDiff=0`** | — | **`PASS`** |
| **4.2** | Nổ tái nhập cùng luồng (`R=8` ngoài + `R=4` lồng trong) | `expectedOuter = 304` blocks | **`reentrantOuter = 0`**, **`corruptedDiff = 304` (xóa sạch 100%)** | `TR-AUD-003` | **`FAIL`** |
| **4.3** | `shouldBlockExplode()` & `EntityBasedExplosionDamageCalculator` | Gọi `shouldBlockExplode`; phủ TNT/Creeper/Wither | `EntityCalc accepted = false` (**0% phủ TNT/Creeper/Wither**); `shouldBlockExplode = false` | `TR-AUD-006` | **`FAIL`** |
| **4.4** | Cưỡng ép đọc chunk chưa nạp (`R=8` trong hộp Obsidian kín) | **`unloadedChunkHits = 0`** | **`unloadedChunkHits = 15,312`** | `TR-AUD-006` | **`FAIL`** |
| **5.1** | Governor Tier-0 Safety Allowlist (`EMERGENCY 1/4`) | 0 skips | `RBMK=true`, nhưng **`HbmCoolantPump/MekFluidPipe/CreatePump/Piston=false (45/60)`**, **`TamedWolf=TIER_3 (45/60)`**, **`ElderGuardian=TIER_2 (45/60)`** | `TR-AUD-007` | **`FAIL`** |
| **5.2** | Lưu bền phóng xạ HBM qua chunk unload & dừng server | Bảo toàn qua unload & stop | `radBefore=1500.0` -> **`afterChunkUnloadReload=0.0`** -> **`afterServerStopShutdown(freed=1)=0.0`** | `TR-AUD-008` | **`FAIL`** |
| **5.3** | PipesNPhysics `Inf`/`NaN` escape tại `dt = 0.05` | Chặn hữu hạn & chặn đỉnh đồi | `normalDiff=0.0`, nhưng **Exploit A** (`h0=1.47e308`): **`flow0=Infinity`**, **`netInflow0=-Infinity`**; **Exploit B** (`crestH=100`, `NaN`): **`crestBlocked=false`**! | `TR-AUD-024` | **`FAIL`** |

#### 9.3.2 5 Kiểm chứng Chẩn đoán, Độ phủ & ASM Bytecode Tĩnh (Tách riêng khỏi điểm 23 Parity Động)

| ID | Loại | Quan sát Định lượng & Trích dẫn Chính xác | Mã Lỗi |
| :-: | :--- | :--- | :---: |
| **1.2** | Dynamic Coverage | Tỷ lệ nhận `FOLLOW_RANGE` (`N=2,000`): Hard Zombies/Husks `v1.0.1` (`<=32`) = **`1.8%`**, `v2.0.0` (`<=48` tại `CoreAStarEngine.java:62`) = **`65.4%`**; Villager/Blaze (`48 ± 11.5%`) `v2.0.0` = **`50.4%`**. | `TR-AUD-100` |
| **1.6 / 1.7** | Dynamic Fallback | Hộp kẹt (`Vanilla nodes=3, canReach=false`) & Cửa/Hàng rào/Slab (`Zone D`) đều trả `null`, gây double-A\* fallback về Vanilla. | `TR-AUD-031` |
| **3.6** | Dynamic Dead-Code | `CoreTrackerDiffEngine.computeVisibilityDeltas` khớp Java (`deltasRust=4 == deltasJava=4, bitsetEq=true`) nhưng có **0 caller production** trong `ChunkMapTrackerMixin` dù giữ 4 `ThreadLocal<PinnedDirectBuffer>`. | `TR-AUD-055`, `101` |
| **4.5** | Dynamic Design Cap | `CoreExplosionDdaEngine.java:22,62,66,80` công bố `radius <= 16.0f`, nhưng `MAX_DIM=48` từ chối `R=13.0` (`false`) và `R=16.0` (`false`), cắt âm thầm ở `~12.11f` (`R=12.0` nhận `606` block). | `TR-AUD-091` |
| **STATIC-BYTECODE-5.4** | **Static ASM Bytecode Check** | Kiểm định `org.objectweb.asm.ClassReader` trên `create-1.21.1-6.0.10.jar` (`ChuteBlockEntity.findEntities`) & `tickrust-2.0.0.jar` (`ChuteBlockEntityMixin.class`): `Create.findEntities` đọc `bottomPullDistance=true`; `ChuteBlockEntityMixin` đọc **`bottomPullDistance=false`**, kiểm tra **`canPickUpItems=true`** (`L26`) -> **`FAIL (STATIC BYTECODE VERIFIED)`**. | `TR-AUD-012` |

---

### 9.4 Thực nghiệm Tranh chấp Luồng Rayon trên CPU 4C/4T (i5-7300HQ + Client Render Load)

*Đo trực tiếp trên `HBM Rad 512 active sections` kết hợp tải nền `ClientRenderLoadSim` (~1.25–1.55 core đồ họa trên 4C/4T, `TR-AUD-102`):*

| Cấu hình `rustWorkerThreads` (`native/src/pool.rs`) | Tải Client Nền | Mean | P50 | P95 | **P99** | Nhận định trên 4C/4T |
| :---: | :---: | ---: | ---: | ---: | ---: | :--- |
| **`T = 1` (Mặc định trên 4C)** | `1.55` cores | **`2.310 ms`** | **`2.261 ms`** | **`2.619 ms`** | **`2.708 ms`** | **Tối ưu nhất trên mọi phân vị** (0 tranh chấp lịch trình OS với Server + Render + GC). |
| **`T = 2`** | ~`1.25–1.55` cores | `2.687 ms` | — | `3.057 ms` | **`7.124 ms`** | **Xấu hơn `2.63×` ở P99** do tranh chấp luồng với Render/Main thread! |
| **`T = 4`** | ~`1.25–1.55` cores | **`2.863 ms`** | `2.832 ms` | `3.024 ms` | `3.437 ms` | **Chậm hơn `1.24×` ở trung bình** (cả 4 luồng phần cứng đều bão hòa). |

> **Khuyến nghị dứt khoát (`TR-AUD-102`):** Duy trì kẹp cứng mặc định `rustWorkerThreads = 1` trên mọi máy `<= 4` luồng phần cứng (đặc biệt chế độ Integrated Singleplayer trên i5-7300HQ), đồng thời cảnh báo rõ trong YACL và `README.md:128-130`.
