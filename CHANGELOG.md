# Changelog

## [1.0.0]

### Added
- **Hybrid Java 21 + Rust Native Engine:** Bundled Windows x64 `tickrust_native.dll` (`ABI v1`) using pooled Little-Endian `DirectByteBuffer` (16 MiB cap), `catch_unwind` panic safety, and automatic pure-Java fallback on non-Windows platforms or when disabled.
- **Core Server Optimizations:** Flat-grid A* pathfinding, entity spatial push/cramming, symmetric tick-scoped line-of-sight caching, SIMD entity tracker visibility diffing, chunk-clustered block entity scheduling with `/tickrust top` profiler, 1352-ray explosion marching, neighbor update coalescing, and `PotentialCalculator` evaluation.
- **HBM Continuum (`1.0.8+`) & NTM: Space Continuum (`1.0.5+`) Acceleration:** Official zero-mixin native backends for `RadiationSystemNT`, `EntityNukeExplosionMK5`, and `ExplosionVNT`; Rust RBMK 2D heat diffusion, `u128` network distribution, 3D atmosphere flood-fill, FNV-1a idle sync hashing, and hazard/breathing/neutron/orbital idle guards.
- **Modpack Compatibility (30+ Mods):** Optional modules for PipesNPhysics, NuclearRadiation, AdPother, Smog, Flowing Fluids, Create, Sable, Mekanism, Modern Industrialization, Ad Astra, XNet, NuclearCraft, Born in Chaos, Burnt, Serene Seasons, Regrowth, Fungal Infection: Spore, Zombie Awareness, Rats (`8.3.x` & `9.0.x`), BioForge, Villager Guard Gunners, Mowzie's Mobs, DivineRPG, Ragdoll Reactions, and more.
- **Two-Layer True-Disable Configuration & UI:** Live runtime toggles with instant cache/native cleanup (`config/tickrust-common.toml`), startup mixin disable gates (`config/tickrust-startup.toml`), optional YACL `3.6+` config screen, and `/tickrust` OP commands (`status`, `mode`, `toggle`, `top`, `bench`).
- **Optimization Ecosystem Coexistence:** Strictly non-destructive `@Inject`-only mixins designed to run alongside ForgeRust, ModernFix, FerriteCore, Sodium, Jasione, Lithium, ServerCore, CreateAdvancedOptimization, Industrialization Overdrive, and FluidCompat.
- **Mod Metadata & Branding:** Added `TickRust` logo (`assets/tickrust/icon.png`) and MIT License.
