<p align="center">
  <img src="src/main/resources/assets/tickrust/icon.png" alt="TickRust Logo" width="140" />
</p>

<h1 align="center">TickRust</h1>

<p align="center">
  Hybrid <strong>Java 21 + Rust (ABI v2, Runtime AVX2/FMA)</strong> server TPS/MSPT optimization engine for <strong>Minecraft 1.21.1 (NeoForge)</strong>.
</p>

TickRust accelerates heavy Minecraft 1.21.1 server-tick math, AI pathfinding, mob spawning, block collision, explosions, and industrial/fluid/nuclear mod solvers using a shared `u64[64]` bitmask voxel grid, zero-allocation Java 21 fast paths, and runtime-dispatched AVX2/FMA Rust kernels over pinned off-heap `DirectByteBuffer` memory. Every module supports two-layer disabling (instant runtime toggle with server-thread cache release, or startup mixin removal) and automatic pure-Java fallback. Setting `nativeEnabled = false` skips native DLL extraction and loading entirely. Optional compatibility modules stay dormant and hidden from the config UI unless their target mods are installed.

## Requirements

- **Minecraft:** 1.21.1
- **Mod Loader:** NeoForge `21.1.0+`
- **Java:** 21
- **Optional:** [YetAnotherConfigLib (YACL)](https://modrinth.com/mod/yacl) `3.6+` for the in-game config UI (falls back to NeoForge's built-in config screen when absent)

> Windows x64 native library (`ABI v2`, runtime AVX2/FMA with SSE2 baseline) is bundled inside the JAR. Other platforms run in pure-Java mode unless built locally.

## Features

### Core Vanilla 1.21.1 Engine (`v2.1.0`, Rust ABI v2 + Java 21)
- **Shared `u64[64]` Bitmask Voxel Grid:** Lazy `16x16x16` section bitmasks (`solid`, `complex`, `fluid`, `random_tick`, optional 4-bit hazard nibbles) synchronized via `LevelChunk.setBlockState` (with async invalidation queue for off-thread C2ME mutations) and `ChunkEvent.Unload`, plus ForgeRust compacted-section awareness.
- **FlatBiDir Rust A\* (`maxRange <= 64`, `dy <= 32`) + Negative Path Memoizer:** Bidirectional flat-grid pathfinder over the shared bitmask grid honoring Vanilla `maxFallDistance`, sunken lava hazards, and water/swimming rules, paired with a per-level mutation-epoch negative path memoizer (`PathNavigationMemoMixin`).
- **Async `.poi` Region Prefetch:** Prefetches `.poi` column reads ahead of chunk loading (`CoreChunkMapPoiPrefetchMixin` + `CoreSectionStoragePrefetchMixin`) with write/flush/close invalidation; automatically stands down when `c2me_rewrites_chunk_system` is active.
- **AVX2 `NaturalSpawner` & Persistent SoA `PotentialCalculator`:** Batched Rust bitmask spawn candidate screening (24-block player exclusion, Spectator filter, Y-boundary & missing-neighbor safety) and persistent Structure-of-Arrays AVX2/FMA `PotentialCalculator` evaluation (`distSq == 0 -> ±Inf` parity).
- **Pure-Java 21 Zero-JNI Fast Paths:** Inline `1x1x1` full-block AABB collision (`CoreInlineBlockCollider`), empty random-tick section skip (`CoreRandomTickSkipMixin`), section-scoped spatial entity push/cramming & `ItemEntity`/`ExperienceOrb` batch merging (preserving `Warden`/`IronGolem` `doPush`, `Team.CollisionRule`, exact `1.000x` push impulse, and standing down for `GetItTogetherDrops`, `Clumps`, and Lithium opt-in), symmetric 3D DDA line-of-sight cache, distance-adaptive `ServerEntity.sendChanges` coalescing, extended same-cascade neighbor update deduplication (excluding redstone/pistons/rails/doors/observers), chunk-clustered `BlockEntity` ticking, and `CoreProfilerFastPath` idle profiler bypass.
- **AVX2/FMA 1352-Ray Explosion DDA:** Runtime AVX2/FMA explosion raymarching honoring `EntityBasedExplosionDamageCalculator`, `shouldBlockExplode`, NeoForge `EventHooks.getExplosionKnockback`, finite negative-resistance blocks, and zero unloaded-chunk force-loads.
- **Hardened Native Bridge (`ABI v2`):** Re-entrant `PinnedDirectBuffer.Lease` with power-of-two capacity rounding, thread-safe `DirectBufferPool` with `Cleaner` accounting, multi-buffer pointer-aliasing guard (`ERR_ALIASING_OVERLAP`), atomic multi-process DLL extraction, sharded Rust handle registry, and `catch_unwind` panic firewall.

### Adaptive MSPT Governor (Opt-In — OFF by Default)
- Pure-Java EWMA + 64-tick P95 tick-budget governor (`CALM` / `ELEVATED` / `THROTTLING` / `EMERGENCY`) with `250 ms` single-tick freeze clamp, `2.5 ms` down-shift hysteresis, and non-resonant per-entity/per-BE phase striding (`ServerLevel.tickNonPassenger` HEAD + `BoundTickingBlockEntity`).
- **Expanded Tier-0 Never-Throttle Allowlist:** Always protects players, ridden mounts, tamed pets (`TamableAnimal`, `AbstractHorse`), leashed/named mobs, villagers, iron golems, bosses (`EnderDragon`, `WitherBoss`, `Warden`, `ElderGuardian`, modded bosses), projectiles, explosives, moving pistons, hoppers, beacons, conduits, crafters, sculk sensors/shriekers, pickup-range items/XP, blocks/entities within the configured close-player radius (`24` blocks default), reactors/boilers/turbines/coolant pumps/pipes/cables/conduits (HBM, NTM:Space, Mekanism, NuclearCraft, Draconic Evolution, Modern Industrialization, Create Nuclear), life-support (`Ad Astra` Oxygen Distributor), and storage controllers (AE2, RS2), plus user-defined custom allowlist keywords.
- Cooperates with **DoesPotatoTick** (externally frozen entities pass through to `EntityTickEvent.Pre` for wake-up/sync) and warns when overlapping with `Immersive Optimization` or `ServerCore`.

### 3-Level Logging, Pure-Java HDR Profiler & Loaded-Only Config UI
- **3-Level Logging (`NORMAL` / `DEBUG` / `VERBOSE`):** Single-line boot summary at `NORMAL`, mixin/loader/toggle diagnostics at `DEBUG`, and kernel fallback tracing at `VERBOSE`.
- **Zero-JNI Nanosecond HDR Telemetry:** Fixed 64-bin log2 latency histograms (`p50 / p95 / p99 / max`), live `/tickrust profile <seconds|stop>` per-`BlockEntityType` sampling, and `/tickrust diag [dump]` reports in `logs/tickrust/`.
- **Loaded-Only YACL Config UI:** 5-tab Core-first layout with live **Optimization Ecosystem** and **Supported Compat Mods** tables; unloaded mod options remain hidden while `tickrust-common.toml` preserves all keys.

### Optional Mod Compatibility & Ecosystem Coexistence
Compat modules remain dormant unless the target mod is installed (zero eager `.compat.*` class loading):
- **HBM Continuum (`1.0.8+`) & GolemCore:** Official zero-mixin Rust backends for `RadiationSystemNT` (with unload/stop save flush, `IRadResistantBlock`/`RADIATION_RESISTANT` walls, and automatic stand-down when `MyUniversalTweaks` `RadiationTakeover` is active), chunked persistent MK5 nuke arena, and `ExplosionVNT` raymarching (both enforcing `Protection.gate`), plus pure-Java `Math.unsignedMultiplyHigh` distribution math, unwatched-BE dirty save tracking, radar idle skip, saved-data cache, and hazard/pollution fast paths.
- **NTM: Space Continuum (`1.0.5+`):** Zero-blob atmosphere caching (defensive copies, server-thread guard), breathing/neutron/Dyson/orbital idle guards.
- **Industrial, Fluids & Physics:** `PipesNPhysics` (full Rust active-set/LU/CG solver with finite-input & dry-crest guards), `Flowing Fluids` (persistent cross-tick multi-fluid LRU section cache supporting 65k fluid IDs, packed `jlong` slope solver, `NoRandomTicks` guard, auto stand-down with `FluidLogged`), `Create` / `Create: Fluid` (undeflated AABB fluid check, zero-speed `AirCurrent` cleanup, Rust OBB-voxel SIMD) / `CreateOxidized`, `Sable` (preserving `worldMotion` on fast-skip) / `Sable Player Ragdoll`, `NuclearRadiation`, `Mekanism`, `Modern Industrialization`, `Ad Astra` (200-tick gravity TTL), `XNet`, `NuclearCraft`, `AdPother` / `AdChimneys` / `Smog`, `HydraKernel`, `SarosSlopes`, `Cable Facades`.
- **Mobs & World:** `DoesPotatoTick` (per-tick claim cache with fast exit when FTB/OPAC absent, Governor freeze cooperation, HBM/NTM:Space/Alex's Caves safety-entity guard), `Born in Chaos`, `Burnt` (Weather2/SimpleClouds return-value preservation), `Serene Seasons`, `Regrowth`, `Fungal Infection: Spore`, `Zombie Awareness`, `Rats` (`8.3.x` & `9.0.x`), `BioForge`, `Villager Guard Gunners`, `FastLeafDecay`, `TreeHarvester`, `Mowzie's Mobs`, `DivineRPG` (clock tag guard), `Ragdoll Reactions`.
- **Optimization Ecosystem:** Non-destructive `@Inject` / MixinExtras hooks engineered for full coexistence with **Lithium `0.15.4`** (probing Default-ON vs Opt-In rules from `config/lithium.properties`), **C2ME `0.3.0+`** (P3 auto stand-down + async chunk invalidation queue), **DoesPotatoTick `5.6.4`**, **ForgeRust `0.1.7.4`**, **ModernFix**, **FerriteCore**, **Sodium**, **Jasione** (6/6 bytecode clean), **ServerCore**, **CreateAdvancedOptimization** (0/24 target collisions), **Industrialization Overdrive**, **FluidCompat**, **Collections of Optimizations**, **GetItTogetherDrops**, **ImprovedMobs**, **Immersive Optimization**, **Clumps**, **FluidLogged**, **ScalableLux**, and **Krypton**.

## How TickRust Works

### 1. Hybrid Runtime, Pinned Off-Heap Bridge & Two-Layer Disable Gate

```mermaid
flowchart LR
    MC["Minecraft 1.21.1<br/>NeoForge 21.1.x Server"]
    L1["Layer 1: Startup Mixin Gate<br/>TickRustMixinPlugin +<br/>Lithium / C2ME / Eco Stand-Down"]
    L2["Layer 2: Runtime Gate<br/>RuntimeFlags + Server Cleanup Queue"]
    FAST["Pure-Java 21 Fast Paths<br/>Inline Collide, RandomTick, Spatial,<br/>HDR Profiler, MSPT Governor"]
    PIN["PinnedDirectBuffer.Lease<br/>Power-of-2 + Aliasing Guard"]
    RUST[("Rust Native Engine (ABI v2)<br/>Runtime AVX2/FMA + SSE2<br/>BitA*, Spawn, DDA, Potential, Compat")]

    MC -->|"Mixin & Event Entry"| L1
    L1 -->|"Applied Modules Only"| L2
    L2 -->|"Low-Cost Kernels"| FAST
    L2 -->|"Heavy Compute (Native ON)"| PIN
    PIN -->|"Batched JNI (LE)"| RUST
    L2 -->|"nativeEnabled=false / Non-Win"| FAST
```

### 2. Core Vanilla 1.21.1 Shared Bitmask & Compute Pipelines

```mermaid
flowchart LR
    CHUNK["LevelChunk.setBlockState<br/>Main Thread + Async C2ME Queue"]
    VOX[("Shared u64[64] Bitmask Grid<br/>256-Bit Y-Slices + Hazard Nibbles")]

    COLL["Java Inline Block Collide<br/>+ RandomTick Empty Skip"]
    ASTAR["Rust FlatBiDir A* (R<=64)<br/>+ Epoch Negative Memoizer"]
    SPAWN["Rust AVX2 NaturalSpawner<br/>+ Persistent SoA Potential"]
    POI["Async .poi Region Prefetch<br/>Auto Stand-Down under C2ME"]

    CHUNK -->|"Batched Patch / Evict"| VOX
    VOX --> COLL
    VOX --> ASTAR
    VOX --> SPAWN
```

## Recommended Configuration by PC Tier

The **Adaptive MSPT Governor is OFF by default** for pure-vanilla fidelity. On 4-core CPUs, `rustWorkerThreads = 1` (or `0` Auto, which resolves to `1` on `<= 4` hardware threads) avoids Rayon thread-pool oversubscription against Minecraft and C2ME workers:

| PC Tier | Typical Hardware | `rustWorkerThreads` | `maxOffheapBufferMb` | Governor Profile (when opted in) |
| :--- | :--- | :---: | :---: | :--- |
| **Low-End / Laptop** | 4-core CPU, 8 GB RAM (`-Xmx4G`), GTX 1050 / iGPU | `1` (or `0` Auto) | `12–16` MiB | `LOW_END` (`target 40ms / Tier-2 34ms / Tier-3 43ms / stride 4`) |
| **Mid-Range (Most Common)** | 6–8 core CPU, 16 GB RAM (`-Xmx6G–8G`), RTX 3060/4060 | `2` (or `0` Auto) | `16` MiB | `BALANCED` (`target 44ms / Tier-2 38ms / Tier-3 46ms / stride 3`) |
| **High-End / Dedicated Server** | 8–16+ core CPU, 32 GB+ RAM (`-Xmx8G–12G`), Ryzen X3D / i7 / i9 | `2–4` | `32` MiB | `HIGH_END` (`target 46ms / Tier-2 42ms / Tier-3 48ms / stride 2`) |

## Configuration

- **In-game GUI:** `Mods -> TickRust -> Config` (YACL `3.6+` recommended, or NeoForge default screen)
- **Live config:** `config/tickrust-common.toml` — toggles take effect immediately and queue off-thread cleanup onto the server thread
- **Startup config:** `config/tickrust-startup.toml` — disables specific mixins completely on next restart (atomic write, BOM/quote-safe TOML parser)

## Commands

Read-only diagnostics require **OP level 2**; mutating and disk-writing commands require **OP level 3**:

| Command | OP Level | Description |
| :--- | :---: | :--- |
| `/tickrust status` | `2` | Show native engine status, ABI, CPU SIMD features, off-heap usage, Governor state, and active modules |
| `/tickrust diag` | `2` | Print compact diagnostics in chat (native/pinned/pooled off-heap split, module stats, ecosystem status) |
| `/tickrust top [n]` | `2` | Display top `n` block entity types by measured tick time |
| `/tickrust bench` | `2` | Run a quick native bridge latency check |
| `/tickrust diag dump` | `3` | Write full diagnostic report to `logs/tickrust/diag-*.txt` |
| `/tickrust profile <seconds\|stop>` | `3` | Run live per-`BlockEntityType` / per-module / HDR profiling (`1–300s`, default `15s`) and export to `logs/tickrust/profile-*.txt` |
| `/tickrust loglevel <normal\|debug\|verbose>` | `3` | Switch runtime and startup diagnostic logging verbosity live |
| `/tickrust mode <native\|java>` | `3` | Switch between Rust native kernels and pure-Java fallback |
| `/tickrust toggle <module\|all> <on\|off>` | `3` | Enable or disable a module (or everything) live and persist to config |

## Building from Source

Prerequisites: **JDK 21** and **Rust stable** (`cargo`).

```bash
./gradlew build
```

The output JAR (with the release native library bundled) is placed in `build/libs/`.

## License

Licensed under the [MIT License](LICENSE.md).
