# Changelog

## [2.1.2]
- Fixed version mismatch issue.

## [2.1.1]

### Mod Compatibility
- **Generator Accelerator 2 (`generatoraccelerator2`) Coexistence:** Auto stand-down `CoreChunkMapPoiPrefetchMixin` and `CoreSectionStoragePrefetchMixin` in `TickRustMixinPlugin` when `generatoraccelerator2` is loaded so GA2 keeps `storage.loadPrepUnchanged` and `chunkLoad.poiPrefetch` active.
- Added `Generator Accelerator 2` entry to `ECOSYSTEM_MODS` status reporting.

## [2.1.0]

### Security, FFI & Memory
- **ABI v2 & Runtime AVX2/FMA Dispatch:** Bumped native ABI to `2` with runtime `is_x86_feature_detected!` AVX2/FMA dispatch (SSE2 baseline fallback) across Explosion DDA, `PotentialCalculator` SoA, and `NaturalSpawner`; eliminated `floor`/`hypot` CRT math imports from `tickrust_native.dll`.
- **Aliasing & Buffer Contract Guards:** Added `ffi::check_no_overlap` returning `ERR_ALIASING_OVERLAP (-7)` across all 9 multi-buffer JNI exports (`in == out` and overlapping `.slice()`), plus `TickRustNative.checkWritableDirect` / `checkReadableDirect` enforcing writable Little-Endian `DirectByteBuffer` boundaries.
- **Direct Memory Leak & Re-Entrancy Fixes:** Upgraded `PinnedDirectBuffer` to round `maxCapacityBytes` up to the next power of two and introduced re-entrant `PinnedDirectBuffer.Lease` (diverting nested same-thread calls to `DirectBufferPool` without clobbering outer buffers). Added `RuntimeFlags` server-thread deferred cleanup queue (`enqueueServerCleanup`/`drainServerCleanupQueue`) and `Cleaner`-backed `DirectBufferPool` accounting for cross-thread `Lease.close()` and exited worker threads.
- **True `nativeEnabled = false` & Multi-Process DLL Extraction:** Deferred `NativeBridgeLoader.init()` to `onConfigLoading` so `nativeEnabled = false` skips DLL extraction and `System.load()` completely; hardened concurrent Windows extraction with PID-scoped staging files and atomic move fallback.
- **Multiplayer Exploit & Config Hardening:** Enforced `Protection.gate` in HBM `ExplosionVNT` and chunked persistent MK5 nuke rays, guarded `PipesNPhysics` against `NaN`/`±Inf` poisoning and dry-crest teleportation, raised OP requirement to level `3` for mutating/disk-writing `/tickrust` subcommands, and replaced `TickRustStartupConfig` parsing/saving with BOM/quote-safe strict boolean parsing and atomic temp-file renames.
- **4C/4T Thread-Pool Default:** Changed auto `rustWorkerThreads` (`0`) to `1` on `<= 4` hardware threads to prevent Rayon thread oversubscription.

### Core Gameplay Parity
- **Entity Spatial Push & Merge:** Added `OVERRIDES_DO_PUSH` `ClassValue` preserving custom `doPush` (`Warden`, `IronGolem`), restored full `1.000x` Vanilla living-living push impulse (`0.10` vs `0.05`), enforced `Team.CollisionRule` and vehicle/passenger guards, fixed cramming threshold (`cram > maxCram - 1`), and fixed item-merge chaining (`64x1 -> 1x64`).
- **Explosion DDA Parity:** Whitelisted `EntityBasedExplosionDamageCalculator`, enforced `calculator.shouldBlockExplode(...)`, fired NeoForge `EventHooks.getExplosionKnockback`, separated `NaN` air from finite negative block resistance and `+Inf` unloaded-chunk sentinels (zero force-loads via `getChunkNow`), and bypassed Sable `SubLevel`s.
- **Potential, BitA\* & NaturalSpawner Parity:** Fixed `PotentialCalculator` zero-distance singularity (`distSq == 0 -> ±Inf`) and `count > 4,096` unpinned overflow corruption; fixed `bit_astar` sunken lava (`by - 1`), water-air (`airOverWater == 0`), `maxFallDistance` enforcement, and trapped-box exit; fixed `NaturalSpawner` Y-boundary floor lookups, missing-neighbor conservative fallback, and Spectator exclusion.
- **Adaptive MSPT Governor Parity:** Removed the 64-block open-GUI (`containerMenu`) bypass, expanded Tier-0 protection to moving pistons, hoppers, beacons, conduits, crafters, sculk sensors/shriekers, tamed pets, leashed/named mobs, villagers, iron golems, bosses, coolant pumps/pipes/cables, and conduits; added `250 ms` EWMA freeze clamp, `2.5 ms` down-shift hysteresis, and non-resonant `ServerLevel.tickNonPassenger` HEAD injection.
- **Neighbor Coalescer Safety:** Expanded `CollectingNeighborUpdaterMixin` sensitivity exclusions to cover all redstone, piston, rail, door, trapdoor, fence gate, observer, dispenser, hopper, crafter, and block-entity targets.

### Performance
- **De-JNI & Binary Diet:** Moved negative-ROI kernels (Spatial Push/Merge, Symmetric LoS, HDR Telemetry, MSPT Governor, BE Clustering) to zero-JNI Pure Java 21, deleted 5 dead compat bridges (`FloodFill3DEngine`, `NrDdaBridge`, `SmogStencilBridge`, `ObbVoxelBridge`, `MekHeatSolverBridge`) and 30 dead/redundant JNI exports while adding 16 ABI v2 exports (net `66 -> 52` live exports).
- **Shared `u64[64]` Bitmask Grid:** Replaced 4-bit voxel sections with 256-bit Y-slice `u64[64]` bitmasks (`solid`, `complex`, `fluid`, `random_tick` + optional hazard nibbles), powering `CoreInlineBlockCollider` (`CORE_INLINE_BLOCK_COLLISION`), `CoreRandomTickSkipMixin`, AVX2 `CoreNaturalSpawnEngine` (`CORE_BITMASK_SPAWNER`), and `bit_astar`.
- **FlatBiDir A\* & Negative Path Memoizer:** Upgraded pathfinding to bidirectional flat-grid A\* supporting `maxRange <= 64` and `dy <= 32`, paired with `PathNavigationMemoMixin` epoch-keyed negative path memoization.
- **Async `.poi` Prefetch & Profiler Fast-Path:** Added `CoreChunkMapPoiPrefetchMixin` + `CoreSectionStoragePrefetchMixin` (`CORE_ASYNC_POI_PREFETCH`) with write/flush/close invalidation and `WeakReference` pruning; added `CoreProfilerFastPath` (`CORE_PROFILER_FASTPATH`) skipping inactive `ProfilerFiller` work.
- **Persistent SoA `PotentialCalculator`:** Upgraded `CorePotentialEngine` to incremental Structure-of-Arrays AVX2/FMA evaluation (`NATIVE_THRESHOLD = 32`).

### Mod Compatibility & Ecosystem
- **Lithium `0.15.4` Coexistence:** Added `LithiumCompatProbe` reading `config/lithium.properties` to distinguish Default-ON stand-downs (`LivingEntityPushMixin`, `LivingEntityLosMixin`) from Opt-In stand-downs (`PathFinderMixin`, `PathNavigationMemoMixin`, `ItemEntityMergeMixin`, `CoreLevelProfilerFastPathMixin`), alongside `GetItTogetherDrops`, `ImprovedMobs`, and `FluidLogged` (`CoreRandomTickSkipMixin`, `FlowingFluidTickFastPathMixin`) stand-downs.
- **C2ME `0.3.0+` Support:** Added `C2meCompatBridge`, automatic stand-down of `CORE_ASYNC_POI_PREFETCH` when `c2me_rewrites_chunk_system` is present, and off-thread `LevelChunk.setBlockState` deferral to `CoreVoxelGridBridge.enqueueAsyncSectionInvalidation`.
- **DoesPotatoTick `5.6.4` Integration (`COMPAT_DOESPOTATOTICK`):** Added `DoesPotatoTickClaimCacheMixin` (with zero-overhead fast exit when FTB/OPAC are absent), `DoesPotatoTickBridge` external-freeze cooperation with Governor (`TickRust.isEntityExternallyFrozen`), and HBM/NTM:Space/Alex's Caves safety-entity protection.
- **ForgeRust `0.1.7.4` Support:** Added `forgerust$isCompacted()` guards in `CoreVoxelGridBridge` and `CoreNaturalSpawnEngine`.
- **Deep Compat Fixes:** Fixed HBM Radiation save/unload/stop flush (`uninstallAndFlushAll`), `IRadResistantBlock`/`RADIATION_RESISTANT` wall rebuilding, `MyUniversalTweaks` `RadiationTakeover` stand-down, `TileEntityLoadedBaseMixin` unwatched dirty saves, and `Distribution` `share >= total` cap; removed `ChuteBlockEntityMixin`, cleared `AirCurrent` caught entities at `speed == 0`, fixed Create:Fluid undeflated AABB Slime falls, preserved Sable `worldMotion`, upgraded FlowingFluids to 65k fluid IDs with `outEvicted16` LRU sync and fixed `NoRandomTicks` boolean polarity, guarded DivineRPG `TagRegistry.CLOCKS`, preserved Weather2/SimpleClouds in `BurntRainCacheMixin`, added 200-tick TTL to `AdAstraGravityCache`, and removed all eager `.compat.*` imports from `TickRust.java`.

## [2.0.0]

### Added
- **Persistent Off-Heap Rust Voxel Collision Grid:** Added a lazy 4-bit `16x16x16` section cache (`voxel_grid.rs`, `CoreVoxelGridBridge`, shared `CoreLevelChunkSyncMixin`) synced via `LevelChunk.setBlockState` and `ChunkEvent.Unload`. Powers on-demand Rust A\* pathfinding (removing eager `NodeEvaluator.getPathType` scans) and Rust 3D DDA line-of-sight raycasting (`Sensing` / `LivingEntity`).
- **Batched Rust Item & XP Orb Spatial Merge:** Added `nativeCoreEntitySpatialMerge` (`CORE_ITEM_XP_MERGE`) inside the per-tick spatial pass (`>= 32` items/orbs), respecting `ServerCore` merge radii and standing down XP merge automatically when `Clumps` is loaded.
- **Adaptive MSPT Governor (Opt-In, OFF by Default):** Added real-time Rust EWMA + 64-tick P95 tick-budget engine (`governor.rs`, `CoreMsptGovernor`) with Deficit Round-Robin pacing, hardware profiles (`BALANCED`, `LOW_END`, `HIGH_END`, `CUSTOM`), non-destructive `BoundTickingBlockEntity` / `ServerLevel.tickNonPassenger` hooks, and a strict **Tier-0 Never-Throttle Safety Allowlist** protecting players, mounts, bosses, projectiles, explosives, nearby blocks (`<= 24` blocks), open menus, nuclear reactors/boilers/turbines, life-support, and storage controllers.
- **3-Level Logging & Rust Nanosecond HDR Profiler:** Added `TickRustLogLevel` (`NORMAL` / `DEBUG` / `VERBOSE`), 64-bin log2 nanosecond HDR latency histograms (`p50/p95/p99/max`) in `telemetry.rs`, live per-`BlockEntityType` profiling during `/tickrust profile <seconds|stop>`, `/tickrust diag [dump]` report export to `logs/tickrust/`, and `/tickrust loglevel`.
- **Zero-Overhead Native Bridge Infrastructure:** Added server-thread `PinnedDirectBuffer` (zero `Lease`, zero per-call CAS) and sharded Rust `ArenaRegistry` (`RwLock<Vec<Mutex<Slot>>>`).
- **Tracker & Neighbor Pipeline Upgrades:** Added distance-adaptive `ServerEntity.sendChanges` coalescing (`ServerEntityCoalesceMixin`) and extended `CollectingNeighborUpdaterMixin` with same-cascade dedup for `MultiNeighborUpdate` and `ShapeUpdate`.
- **Live Mixin Status & Automatic Ecosystem Stand-Down:** Recorded per-mixin decisions (`APPLIED`, `DISABLED_STARTUP`, `MISSING_MOD`, `STOOD_DOWN`) in `TickRustMixinPlugin`; added automatic stand-downs for `FluidLogged` (FlowingFluids mixins), `Collections of Optimizations` (`BornInChaosAnimationMixin`, `AdAstraGravityApiMixin`), and `Clumps` (`ExperienceOrbMergeMixin`).
- **New Optional Compat Modules:** Added `HydraKernel` zero-node chunk guards (`COMPAT_HYDRAKERNEL`), `SarosSlopes` section-indexed fluid fast-reject (`COMPAT_SAROSSLOPES`), `Cable Facades` weak per-level/chunk cache (`COMPAT_CABLE_FACADES`), `FastLeafDecay` + `TreeHarvester` leaf-section guards (`COMPAT_LEAF_EVENTS`), `AdChimneys` emitter-block cache + `AdPother` non-BE skip, `NuclearRadiation` block-source/entity-dose fast paths, and `HBM` radar idle skip + `GolemCore` saved-data cache.

### Changed
- **YACL 3.8.2 Config UI Overhaul & Localization:** Rebuilt the config screen into a Core-first 5-tab layout (`Overview & Status`, `Core Engine`, `Adaptive MSPT Governor`, `Logging & Diagnostics`, and dynamically hidden `Mod Compatibility (Loaded)`) with live Optimization Ecosystem & Supported Compat Mods status tables, collapsed advanced/not-installed sections, and full `en_us.json` localization.
- **Zero-Allocation Entity Spatial Hash:** Rewrote `spatial.rs` to a `thread_local!` intrusive open-addressed hash table; gated `CoreEntitySpatialEngine` on active-player dimensions (`>= 64` pushable entities), removed per-entity `EntitySelector.pushableBy` lambda allocations, and removed the full-world `NearestLivingEntitySensor` scan.
- **Module Config Cleanup:** Bound explicit `requiredModIds` onto every `TickRustModuleId`, split `COMPAT_CREATE_AND_SABLE` into `COMPAT_CREATE` and `COMPAT_SABLE`, removed unused `COMPAT_STORAGE_AND_MULTIBLOCKS`, and updated `COMPAT_MISC_IDLE_GUARDS` descriptions.
- **Core Micro-Optimizations:** Upgraded `DirectBufferPool` to O(1) power-of-two stacks, precomputed 1352 explosion ray directions in a Rust `OnceLock` LUT without copying attenuation buffers, and raised `CorePotentialEngine` native threshold from `8` to `64`.
- **Release Metadata:** Bumped mod version, Rust crate version, and `NativeBridgeLoader` fallback version to `2.0.0`.

### Fixed
- **Flowing Fluids 1-Tick Cache Wipe:** Fixed `FFRustWorldBridge` and `flowing_fluids.rs` invalidating resident sections every tick; cached fluid sections now persist across ticks via LRU eviction with multi-fluid patching, O(1) state-ID voxel LUTs, batched dirty patches, and zero-buffer packed `jlong` slope responses.
- **Redundant Cache-Hit Locking:** Fixed `@At("RETURN")` in `SensingMixin` executing and acquiring locks after a `HEAD` cache hit, and made `FFFluidCaches` (`infiniteBiome` CoW map and `nonDisplacer` state-ID LUT) lock-free on cache hits.
- **Sable & Serene Seasons Compat Overhead:** Replaced generic `MethodHandle.invoke` in `SableCompatSupport` with `invokeExact` plus empty-scene fast exit, and added a chunk snow/ice cache invalidated on block changes for `SereneSeasonsMeltMixin`.
- **Tracker Player-Hash Scaling:** Precomputed quantized player position hashes once per tick per level instead of `O(E*P)` per entity in `ChunkMapTrackerMixin`.
- **WaterFluid Destroy Fast-Path:** Fast-checked vanilla `Blocks.WATER` / `Blocks.LAVA` ahead of `getLootTable()` in `WaterFluidBeforeDestroyMixin`.

## [1.0.1]

### Added
- **Flowing Fluids (`2.0.3+`) Rust Acceleration & Caching:** Added off-heap `FFWorldCache` section cache (capped at 2,048 sections / ~8.4 MiB with epoch/LRU eviction and O(1) `LevelChunk.setBlockState` voxel patching), allocation-free Rust multi-source BFS slope solver (`nativeCompatFFSolveSlope`), and Y-layer-aware Rust 3D pressure placement solver (`nativeCompatFFSolveConnectedPlace`). Added `FFFluidUtils` 9-entry state LUTs and identity `isSame` fast-path, `FFConfig.isFluidAllowed` cache, `FFWaterlogging` per-block cache, `WaterFluid.beforeDestroyingBlock` empty-loot liquid skip, and sky-light-before-biome fast path in `FlowingFluid.tick`.
- **PipesNPhysics (`3.4.0+`) Full Rust Active-Set Solver:** Added `nativeCompatPipesSolveNetwork` implementing the complete `NetworkSolver.solve` pipeline in Rust (capacitance-free subgraph pruning, two-pass active-set check-valve/saturation loop, flat dense Gaussian elimination for `n <= 128` and edge-list Jacobi-PCG for `n > 128`, SPFA friction-free potentials, and wet crest tapering).
- **Create (`6.0.10+`), Create: Fluid & CreateOxidized Optimizations:** Added Rust `nativeCompatCreateCollideMany` OBB-vs-voxel collision solver for `ContinuousOBBCollider.collideMany` (`>= 16` shapes, SoA `DirectByteBuffer` transfer), `AirCurrent.findEntities` idle/zero-speed short-circuit, `Create: Fluid` dry-entity `FluidContactEffectHandler` skip, and O(1) per-block `CreateOxidized` `OxidationProperties.hasProperties` cache.
- **Sable (`2.0.6+`) & Sable Player Ragdoll (`0.8.1+`) Idle Guards:** Added idle-scene `prePhysicsTicks`/`physicsTick` bypass when no sublevels, contraptions, queued wake-ups, or dynamic box/rope handles are active; Tier-1 identical-state/untracked-section and Tier-2 identical-liquid-signature `handleBlockChange` skips; zero-sublevel fast-rejects for entity collision, entity getter, and companion queries; and zero-allocation NBT presence checks for `MobRagdollSourceRecovery`.

### Changed
- **Mod Logo:** Updated `assets/tickrust/icon.png` (`1024x1024` RGBA PNG).
- **Native Loader & Build Metadata:** Bumped mod and native crate version to `1.0.1`, updated `NativeBridgeLoader` fallback version default to `1.0.1`, and aligned `PipesNPhysics` compat target to `3.4.0`.

### Fixed
- **Serene Seasons Melt Regression:** Removed `LevelChunkSection.maybeHas` palette scans ahead of the RNG check in `SereneSeasonsMeltMixin`; now evaluates `meltChance` RNG and direct snow/ice block state checks before biome temperature lookups.
- **PipesNPhysics Singular Matrix Parity:** Aligned Rust `solve_dense_gaussian` and pure-Java fallback pivot threshold (`1e-12`, zeroing singular entries instead of failing) with `PipesNPhysics 3.4.0`.

## [1.0.0]

### Added
- **Hybrid Java 21 + Rust Native Engine:** Bundled Windows x64 `tickrust_native.dll` (`ABI v1`) using pooled Little-Endian `DirectByteBuffer` (16 MiB cap), `catch_unwind` panic safety, and automatic pure-Java fallback on non-Windows platforms or when disabled.
- **Core Server Optimizations:** Flat-grid A* pathfinding, entity spatial push/cramming, symmetric tick-scoped line-of-sight caching, SIMD entity tracker visibility diffing, chunk-clustered block entity scheduling with `/tickrust top` profiler, 1352-ray explosion marching, neighbor update coalescing, and `PotentialCalculator` evaluation.
- **HBM Continuum (`1.0.8+`) & NTM: Space Continuum (`1.0.5+`) Acceleration:** Official zero-mixin native backends for `RadiationSystemNT`, `EntityNukeExplosionMK5`, and `ExplosionVNT`; Rust RBMK 2D heat diffusion, `u128` network distribution, 3D atmosphere flood-fill, FNV-1a idle sync hashing, and hazard/breathing/neutron/orbital idle guards.
- **Modpack Compatibility (30+ Mods):** Optional modules for PipesNPhysics, NuclearRadiation, AdPother, Smog, Flowing Fluids, Create, Sable, Mekanism, Modern Industrialization, Ad Astra, XNet, NuclearCraft, Born in Chaos, Burnt, Serene Seasons, Regrowth, Fungal Infection: Spore, Zombie Awareness, Rats (`8.3.x` & `9.0.x`), BioForge, Villager Guard Gunners, Mowzie's Mobs, DivineRPG, Ragdoll Reactions, and more.
- **Two-Layer True-Disable Configuration & UI:** Live runtime toggles with instant cache/native cleanup (`config/tickrust-common.toml`), startup mixin disable gates (`config/tickrust-startup.toml`), optional YACL `3.6+` config screen, and `/tickrust` OP commands (`status`, `mode`, `toggle`, `top`, `bench`).
- **Optimization Ecosystem Coexistence:** Strictly non-destructive `@Inject`-only mixins designed to run alongside ForgeRust, ModernFix, FerriteCore, Sodium, Jasione, Lithium, ServerCore, CreateAdvancedOptimization, Industrialization Overdrive, and FluidCompat.
- **Mod Metadata & Branding:** Added `TickRust` logo (`assets/tickrust/icon.png`) and MIT License.
