# Changelog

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
