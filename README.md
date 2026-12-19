<p align="center">
  <img src="src/main/resources/assets/tickrust/icon.png" alt="TickRust Logo" width="140" />
</p>

<h1 align="center">TickRust</h1>

<p align="center">
  General-purpose hybrid <strong>Java 21 + Rust</strong> server TPS/MSPT optimization engine for <strong>Minecraft 1.21.1 (NeoForge)</strong>.
</p>

TickRust accelerates core Minecraft server-tick math, AI pathfinding, line-of-sight raycasting, entity spatial push/merge, packet/neighbor coalescing, and opt-in MSPT budgeting through native Rust kernels backed by pinned off-heap `DirectByteBuffer` memory. Every module supports two-layer disabling (instant runtime toggle with cache release, or full startup mixin removal) and automatic pure-Java fallback when the native library is unavailable or turned off. Optional compatibility modules for heavy industrial, nuclear, fluid, and mob mods activate—and appear in the config UI—only when those mods are installed.

## Requirements

- **Minecraft:** 1.21.1
- **Mod Loader:** NeoForge `21.1.0+`
- **Java:** 21
- **Optional:** [YetAnotherConfigLib (YACL)](https://modrinth.com/mod/yacl) `3.6+` for the in-game config UI (falls back cleanly to NeoForge's default config screen if not installed)

> Windows x64 native library is bundled inside the JAR. Other platforms run automatically in pure-Java mode unless built locally.

## Features

### Core Vanilla 1.21.1 Engine (Rust + Java 21)
- **Persistent Off-Heap Voxel Collision Grid:** Lazy 4-bit `16x16x16` section cache kept coherent via `LevelChunk.setBlockState` and `ChunkEvent.Unload`, eliminating eager `NodeEvaluator` scans for Rust flat-grid **A\* pathfinding** and powering **3D DDA line-of-sight** (`Sensing` / `LivingEntity`).
- **Zero-Allocation Intrusive Spatial Hash:** Persistent `thread_local!` spatial grid for entity push/cramming (`>= 64` pushable entities, active-player dimensions only) plus batched **`ItemEntity` & `ExperienceOrb` merging** (`>= 32` items/orbs; automatically stands down XP merge when `Clumps` is loaded and respects `ServerCore` merge radii).
- **World & Tick Pipeline:** Precomputed per-tick `ChunkMap` player-hash visibility diffing, distance-adaptive `ServerEntity.sendChanges` coalescing, chunk-clustered `BlockEntity` scheduling, extended same-cascade neighbor update coalescing (`Simple`, `Multi`, `Shape`), 1352-ray LUT explosion DDA, and `PotentialCalculator` SIMD evaluation.
- **Zero-Overhead Native Bridge:** Server-thread pinned reusable `DirectByteBuffer`s, O(1) power-of-two fallback buffer pool, sharded Rust handle registry (`RwLock<Vec<Mutex<Slot>>>`), and `catch_unwind` panic firewall.

### Adaptive MSPT Governor (Opt-In — OFF by Default)
- Real-time Rust EWMA + 64-tick P95 tick-budget engine with Deficit Round-Robin (DRR) pacing (`CALM` / `ELEVATED` / `THROTTLING` / `EMERGENCY`) designed to hold `18–20 TPS` under extreme megabase load without starving distant machines or mobs.
- **Strict Tier-0 Never-Throttle Safety Allowlist:** Always protects players, ridden mounts, bosses, projectiles, explosives, pickup-range items/XP, blocks within `24` blocks of any player, open menus, nuclear reactors/boilers/turbines (HBM, NTM:Space, Mekanism, NuclearCraft, Draconic Evolution, Modern Industrialization, Create Nuclear), life-support (`Ad Astra` Oxygen Distributor), and storage controllers (AE2, RS2), plus a configurable registry/class keyword guard.
- Hardware preset profiles (`LOW_END`, `BALANCED`, `HIGH_END`, `CUSTOM`) and live coexistence warnings when `Immersive Optimization` or `ServerCore` is present.

### 3-Level Logging, Nanosecond Profiler & Smart Config UI
- **3-Level Logging (`NORMAL` / `DEBUG` / `VERBOSE`):** Clean single-line boot summary at `NORMAL`, mixin/loader/toggle diagnostics at `DEBUG`, and per-kernel fallback/cache tracing at `VERBOSE` with zero string allocation when gated.
- **Rust Nanosecond HDR Telemetry:** Fixed 64-bin log2 latency histograms (`p50 / p95 / p99 / max`) per kernel, live `/tickrust profile <seconds|stop>` per-`BlockEntityType` sampling, and `/tickrust diag [dump]` report export to `logs/tickrust/`.
- **Loaded-Only YACL Config UI:** Clean 5-tab Core-first layout with live **Optimization Ecosystem** and **Supported Compat Mods** status tables; unloaded mod options are completely hidden from the GUI while `tickrust-common.toml` preserves all keys across pack switches.

### Optional Mod Compatibility & Ecosystem Coexistence
Compat modules stay dormant and hidden unless the target mod is installed:
- **HBM Continuum (`1.0.8+`) & GolemCore:** Zero-mixin official hooks for chunk radiation, MK5 nuke & `ExplosionVNT` raymarching; Rust RBMK 2D heat diffusion, `u128` networks, idle sync/packet hashing, radar idle skip, saved-data cache, and hazard/pollution fast paths.
- **NTM: Space Continuum (`1.0.5+`):** Rust 3D atmosphere flood-fill, zero-blob atmosphere caching, breathing/neutron/Dyson/orbital idle guards.
- **Industrial, Fluids & Physics:** `PipesNPhysics` (full Rust active-set/LU/CG solver), `Flowing Fluids` (persistent cross-tick section cache, packed `jlong` slope solver, auto stand-down with `FluidLogged`), `Create` / `Create: Fluid` / `CreateOxidized`, `Sable` / `Sable Player Ragdoll`, `NuclearRadiation`, `Mekanism`, `Modern Industrialization`, `Ad Astra`, `XNet`, `NuclearCraft`, `AdPother` / `AdChimneys` / `Smog`, `HydraKernel`, `SarosSlopes`, `Cable Facades`.
- **Mobs & World:** `Born in Chaos`, `Burnt`, `Serene Seasons`, `Regrowth`, `Fungal Infection: Spore`, `Zombie Awareness`, `Rats` (`8.3.x` & `9.0.x`), `BioForge`, `Villager Guard Gunners`, `FastLeafDecay`, `TreeHarvester`, `Mowzie's Mobs`, `DivineRPG`, `Ragdoll Reactions`.
- **Optimization Ecosystem:** Strictly non-destructive `@Inject` / MixinExtras hooks engineered to coexist with **ForgeRust**, **ModernFix**, **FerriteCore**, **Sodium**, **Jasione**, **Lithium**, **ServerCore**, **CreateAdvancedOptimization**, **Industrialization Overdrive**, **FluidCompat**, **Collections of Optimizations** (auto stand-down on duplicate hooks), **Immersive Optimization**, **Clumps**, and **Krypton**.

## How TickRust Works

### 1. Hybrid Runtime, Pinned Off-Heap Bridge & Two-Layer Disable Gate

```mermaid
flowchart LR
    MC["Minecraft 1.21.1<br/>NeoForge 21.1.x Server"]
    L1["Layer 1: Startup Mixin Gate<br/>TickRustMixinPlugin +<br/>Auto Stand-Down Rules"]
    L2["Layer 2: Runtime Gate<br/>RuntimeFlags Volatile Checks<br/>Instant Cache Release"]
    PIN["Pinned Off-Heap Buffers<br/>Zero-Alloc Server-Thread LE<br/>+ O(1) Power-of-2 Pool"]
    RUST[("Rust Native Engine<br/>Sharded Arena Registry<br/>catch_unwind + SIMD")]
    JAVA["Pure-Java Fallback<br/>Exact Parity Kernels<br/>Zero Native Calls"]

    MC -->|"Mixin & Event Entry"| L1
    L1 -->|"Applied Modules Only"| L2
    L2 -->|"Native Enabled"| PIN
    PIN -->|"Batched JNI (LE)"| RUST
    L2 -->|"Toggled Off / Non-Windows"| JAVA
```

### 2. Core Vanilla 1.21.1 Rust + Java Pipelines

```mermaid
flowchart LR
    CHUNK["LevelChunk.setBlockState<br/>Shared Observer + Unload"]
    VOX[("Rust Persistent Voxel Grid<br/>4-Bit 16x16x16 Sections<br/>A* Pathing + 3D DDA LoS")]

    ENT["Entity Tick & Spawns<br/>Pushable Entities (64+)<br/>Item / XP Orbs (32+)"]
    SPA[("Rust Intrusive Spatial Hash<br/>Zero-Alloc Thread-Local Grid<br/>Push + Item/XP Batch Merge")]

    WORLD["Tick & World Pipeline<br/>ChunkMap & ServerEntity<br/>Neighbor, Explosion, Potential"]
    WKERN[("Core World Kernels<br/>Cached Player Hash + Coalesce<br/>1352-Ray LUT + SIMD Eval")]

    CHUNK -->|"Batched Dirty Patch"| VOX
    ENT -->|"Pinned SoA Buffer"| SPA
    WORLD -->|"Fast-Path + Batch JNI"| WKERN
```

### 3. Opt-In Adaptive MSPT Governor & Rust Nanosecond Profiler

```mermaid
flowchart LR
    TICK["Server Tick Timing<br/>Pre/Post Nanoseconds"]
    GOV[("Rust MSPT Governor<br/>EWMA + 64-Tick P95<br/>CALM to EMERGENCY")]
    ALLOW["Tier-0 Safety Allowlist<br/>Players, Nearby, Open UI<br/>Reactors, Boilers, Life-Support"]
    DRR["Deficit Round-Robin Pacing<br/>Fair Stride (1/2 to 1/4)<br/>Distant BE & Entity Ticks"]

    HDR[("Rust 64-Bin HDR Profiler<br/>p50 / p95 / p99 / max ns<br/>Zero Idle Allocation")]
    OUT["3-Level Logs & Reports<br/>NORMAL / DEBUG / VERBOSE<br/>logs/tickrust/*.txt"]

    TICK -->|"When Opted-In"| GOV
    GOV -->|"Pressure & Stride"| ALLOW
    ALLOW -->|"Non-Tier-0 Only"| DRR
    TICK -->|"Kernel & /tickrust profile"| HDR
    HDR --> OUT
```

### 4. Optional Mod Compatibility & Ecosystem Coexistence

```mermaid
flowchart LR
    HBM["HBM Continuum & NTM:Space<br/>Zero-Mixin Rad / Nuke / VNT<br/>RBMK, u128 Net, 3D Atmos"]
    IND["Industrial, Fluids & Physics<br/>PipesNPhysics, FlowingFluids<br/>Create, Sable, HydraKernel<br/>Mekanism, MI, AdAstra, NR"]
    MOB["Mobs & World Loops<br/>Born in Chaos, Spore, Rats<br/>SereneSeasons, SarosSlopes<br/>CableFacades, Leaf Events"]
    ECO["Optimization Ecosystem<br/>ForgeRust, ModernFix, Sodium<br/>Lithium, ServerCore, Jasione<br/>CoO, Clumps, FluidLogged"]

    GATE["Loaded-Only Compat Layer<br/>Auto-Hidden YACL UI<br/>Live Mixin Stand-Down"]

    HBM --> GATE
    IND --> GATE
    MOB --> GATE
    ECO -->|"Coexistence & Stand-Down"| GATE
```

## Recommended Configuration by PC Tier

The **Adaptive MSPT Governor is OFF by default** for pure-vanilla fidelity. Enable it on heavy megabases or dense modpacks using the hardware profile matching your system (calibrated for 2025–2026 Minecraft/Steam PC tiers):

| PC Tier | Typical Hardware | `rustWorkerThreads` | `maxOffheapBufferMb` | Governor Profile (when opted in) |
| :--- | :--- | :---: | :---: | :--- |
| **Low-End / Laptop** | 4-core CPU, 8 GB RAM (`-Xmx4G`), GTX 1050 / iGPU | `1` (or `0` Auto) | `12–16` MiB | `LOW_END` (`target 40ms / Tier-2 34ms / Tier-3 43ms / stride 4`) |
| **Mid-Range (Most Common)** | 6–8 core CPU, 16 GB RAM (`-Xmx6G–8G`), RTX 3060/4060 | `2` (or `0` Auto) | `16` MiB | `BALANCED` (`target 44ms / Tier-2 38ms / Tier-3 46ms / stride 3`) |
| **High-End / Dedicated Server** | 8–16+ core CPU, 32 GB+ RAM (`-Xmx8G–12G`), Ryzen X3D / i7 / i9 | `3–4` | `32` MiB | `HIGH_END` (`target 46ms / Tier-2 42ms / Tier-3 48ms / stride 2`) |

## Configuration

- **In-game GUI:** `Mods -> TickRust -> Config` (YACL `3.6+` recommended, or NeoForge default screen)
- **Live config:** `config/tickrust-common.toml` — toggles take effect immediately and release active caches/native state when turned off
- **Startup config:** `config/tickrust-startup.toml` — disables specific mixins completely on next restart and mirrors the active log level

## Commands

Requires OP level 2:

| Command | Description |
| :--- | :--- |
| `/tickrust status` | Show native engine status, ABI, CPU SIMD features, off-heap usage, Governor state, and active modules |
| `/tickrust diag [dump]` | Print full diagnostics (native/pinned/pooled off-heap split, per-module hit/fallback/p50/p95/max, ecosystem & compat status, warnings) and optionally write `logs/tickrust/diag-*.txt` |
| `/tickrust profile <seconds\|stop>` | Run live per-`BlockEntityType` / per-module / Rust HDR profiling (`1–300s`, default `15s`) and export to `logs/tickrust/profile-*.txt` |
| `/tickrust top [n]` | Display top `n` block entity types by measured tick time |
| `/tickrust loglevel <normal\|debug\|verbose>` | Switch runtime and startup diagnostic logging verbosity live |
| `/tickrust mode <native\|java>` | Switch between Rust native kernels and pure-Java fallback |
| `/tickrust toggle <module\|all> <on\|off>` | Enable or disable a module (or everything) live and persist to config |
| `/tickrust bench` | Run a quick native bridge latency check |

## Building from Source

Prerequisites: **JDK 21** and **Rust stable** (`cargo`).

```bash
./gradlew build
```

The output JAR (with the release native library bundled) is placed in `build/libs/`.

## License

Licensed under the [MIT License](LICENSE.md).
