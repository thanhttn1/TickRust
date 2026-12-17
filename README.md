<p align="center">
  <img src="src/main/resources/assets/tickrust/icon.png" alt="TickRust Logo" width="140" />
</p>

<h1 align="center">TickRust</h1>

<p align="center">
  Hybrid Java + Rust server TPS/MSPT optimization mod for <strong>Minecraft 1.21.1 (NeoForge)</strong>.
</p>

TickRust offloads heavy server-tick math to native Rust kernels and trims redundant idle ticks across vanilla and large industrial/mob modpacks while keeping gameplay behavior unchanged. Every feature can be toggled independently at runtime or disabled before mod loading, with an automatic pure-Java fallback if the native library is unavailable or turned off.

## Requirements

- **Minecraft:** 1.21.1
- **Mod Loader:** NeoForge `21.1.0+`
- **Java:** 21
- **Optional:** [YetAnotherConfigLib (YACL)](https://modrinth.com/mod/yacl) `3.6+` for the in-game config UI (falls back to NeoForge's default config screen if not installed)

> Windows x64 native library is bundled inside the JAR. Other platforms run automatically in pure-Java mode unless built locally.

## Features

### Core Server Optimizations
- Flat-grid A* pathfinding, entity spatial push/cramming, and symmetric line-of-sight caching
- Entity tracker visibility diffing and chunk-clustered block entity scheduling
- 3D DDA explosion raymarching, neighbor update coalescing, and `PotentialCalculator` evaluation
- Built-in tick-time profiler (`/tickrust top`)

### Mod Compatibility Modules
Modules activate only when the corresponding mod is present:

- **HBM Continuum (`1.0.8+`) & GolemCore:** Native chunk radiation, MK5 nuke & ExplosionVNT raymarching, RBMK 2D heat diffusion, 128-bit network distribution, idle sync/packet hashing, entity/hazard/pollution fast-paths
- **NTM: Space Continuum (`1.0.5+`):** 3D atmosphere flood-fill, zero-blob planetary atmosphere caching, breathing/neutron/Dyson/orbital idle guards
- **Industrial & Simulation:** PipesNPhysics (dense LU & sparse CG linear solvers), NuclearRadiation (shielding DDA & ray cache), AdPother, Smog, Flowing Fluids, Create (AirCurrent & Chute), Sable, Mekanism (`HeatNetwork`), Modern Industrialization, Ad Astra (`FloodFill3D` & gravity cache), XNet, NuclearCraft
- **Mobs & World:** Born in Chaos, Burnt, Serene Seasons, Regrowth, Fungal Infection: Spore, Zombie Awareness, Rats (`8.3.x` & `9.0.x`), BioForge, Villager Guard Gunners, Mowzie's Mobs, DivineRPG, Ragdoll Reactions

### Optimization Mod Compatibility
Designed to run alongside **ForgeRust**, **ModernFix**, **FerriteCore**, **Sodium**, **Jasione**, **Lithium**, **ServerCore**, **CreateAdvancedOptimization**, **Industrialization Overdrive**, **FluidCompat**, and similar optimization mods without mixin conflicts or thread oversubscription on 4-core CPUs.

## How TickRust Works

### 1. Hybrid Execution & Two-Layer Disable Gate

```mermaid
flowchart LR
    MC["Minecraft 1.21.1<br/>NeoForge 21.1.x"]
    L1["Startup Mixin Gate<br/>tickrust-startup.toml"]
    L2["Runtime Toggle & Hooks<br/>RuntimeFlags + Zero-Mixin API"]
    POOL["DirectBufferPool<br/>Little-Endian, Max 16 MiB"]
    RUST[("Rust Native Engine<br/>tickrust_native.dll<br/>catch_unwind + SIMD")]
    JAVA["Pure-Java Fallback<br/>Instant Cache Release<br/>Zero Native Calls"]

    MC -->|"Mixin & Event Entry"| L1
    L1 -->|"Active Modules Only"| L2
    L2 -->|"Native Enabled"| POOL
    POOL -->|"Batched JNI (ABI v1)"| RUST
    L2 -->|"Toggled Off / Non-Windows"| JAVA
```

### 2. Core Server-Tick Compute Pipelines

```mermaid
flowchart LR
    AI["Entity AI & Sensing<br/>PathFinder & PushEntities<br/>Line-of-Sight Checks"]
    AI_K[("Rust AI & Spatial Kernels<br/>Flat-Grid A* & SoA Push<br/>Tick-Scoped LoS Cache")]

    TRACK["Tracking & Scheduling<br/>ChunkMap Visibility<br/>BlockEntity Tick Loop"]
    TRACK_K[("Rust Tracker & Profiler<br/>SIMD Bitset Delta Diff<br/>Chunk-Clustered Timing")]

    WORLD["World & Mob Spawning<br/>Explosions & Neighbor Waves<br/>PotentialCalculator"]
    WORLD_K[("Rust World Math Kernels<br/>1352-Ray Explosion March<br/>SIMD Mob Density Eval")]

    AI -->|"Flat Grid + Spatial Hash"| AI_K
    TRACK -->|"Bitset Diff + Grouping"| TRACK_K
    WORLD -->|"Batch Grid + Wave Dedupe"| WORLD_K
```

### 3. HBM Continuum & NTM: Space Acceleration Pipeline

```mermaid
flowchart LR
    SRC[("HBM & NTM: Space<br/>Radiation, MK5 Nuke, RBMK<br/>Networks & Atmosphere")]
    GATE["Zero-Mixin Hooks & Idle Guards<br/>Dirty-Only & Zero-Blob Filter<br/>Pooled SoA Batching"]
    KERN[("Rust Nuclear & Space Kernels<br/>Chunk Rad & MK5 Raymarch<br/>RBMK 2D, u128 Net, 3D BFS")]
    COMMIT["Exact Parity Writeback<br/>FNV-1a Sync Hash<br/>Dirty-Only Network Packets"]

    SRC -->|"Official Backends & Mixins"| GATE
    GATE -->|"Single-Call JNI"| KERN
    KERN -->|"Deterministic Results"| COMMIT
```

### 4. Modpack Compat & Safe Tick Lifecycle

```mermaid
flowchart LR
    IND["Industrial & Physics<br/>PipesNPhysics, Mekanism<br/>Create / Sable, NuclearRad<br/>AdPother / Smog, Ad Astra"]
    MOB["Mobs & World Loops<br/>Born in Chaos, Spore<br/>Rats 8/9, DivineRPG<br/>Burnt, Serene Seasons"]
    OPT["Optimization Ecosystem<br/>ForgeRust, ModernFix<br/>FerriteCore, Sodium<br/>Jasione, Lithium, ServerCore"]

    COORD["TickRust Compat Layer<br/>Non-Destructive @Inject<br/>Version Probes & External Caches"]

    TICK[("Stable Server Tick<br/>Server-Thread JNI &<br/>Bounded Burst Pool")]

    IND --> COORD
    MOB --> COORD
    OPT --> COORD
    COORD -->|"Zero Mixin Collisions &<br/>Unload Arena Cleanup"| TICK
```

## Configuration

- **In-game GUI:** `Mods -> TickRust -> Config` (YACL or NeoForge screen)
- **Live config:** `config/tickrust-common.toml` — toggles take effect immediately and release active caches/native state when turned off
- **Startup config:** `config/tickrust-startup.toml` — disables specific mixins completely on next restart

## Commands

Requires OP level 2:

| Command | Description |
| :--- | :--- |
| `/tickrust status` | Show native engine status, CPU features, off-heap usage, and active module count |
| `/tickrust mode <native\|java>` | Switch between Rust native kernels and pure-Java fallback |
| `/tickrust toggle <module\|all> <on\|off>` | Enable or disable a module (or everything) live and persist to config |
| `/tickrust top` | Display top block entity tick timings |
| `/tickrust bench` | Run a quick bridge latency check |

## Building from Source

Prerequisites: **JDK 21** and **Rust stable** (`cargo`).

```bash
./gradlew build
```

The output JAR (with the release native library bundled) is placed in `build/libs/`.

## License

Licensed under the [MIT License](LICENSE.md).
