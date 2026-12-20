package me.thanhtnt2.tickrust.config;

import java.lang.reflect.Method;
import java.util.Locale;
import java.util.function.Predicate;

public enum TickRustModuleId {
    CORE_ASTAR_PATHFINDING("core_astar_pathfinding", "core", "Core: BitVoxel Grid & FlatBiDir Rust A* Pathfinding", true, true),
    CORE_ENTITY_SPATIAL_PUSH("core_entity_spatial_push", "core", "Core: Section-Scoped Pure-Java Spatial Entity Push", true, true),
    CORE_ITEM_XP_MERGE("core_item_xp_merge", "core", "Core: Section-Scoped Batch Item & XP Spatial Merge", true, true),
    CORE_SYMMETRIC_LOS("core_symmetric_los", "core", "Core: BitVoxel 3D-DDA Line-of-Sight & Symmetric Cache", true, true),
    CORE_TRACKER_DIFF("core_tracker_diff", "core", "Core: ServerEntity Far-Slow Update Coalescing", true, true),
    CORE_CHUNK_CLUSTER_BE("core_chunk_cluster_be", "core", "Core: Chunk-Clustered BE Ordering & Pure-Java HDR Profiler", true, true),
    CORE_EXPLOSION_DDA("core_explosion_dda", "core", "Core: AVX2 1352-Ray Explosion DDA", true, true),
    CORE_NEIGHBOR_COALESCER("core_neighbor_coalescer", "core", "Core: Zero-Alloc Neighbor Update Coalescer", true, true),
    CORE_POTENTIAL_SIMD("core_potential_simd", "core", "Core: Persistent SoA AVX2 PotentialCalculator", true, true),
    CORE_ASYNC_POI_PREFETCH("core_async_poi_prefetch", "core", "Core: Async .poi Column Prefetch (Non-Blocking Chunk Load)", true, true),
    CORE_BITMASK_SPAWNER("core_bitmask_spawner", "core", "Core: AVX2 Bitmask NaturalSpawner Fast-Skip", true, true),
    CORE_INLINE_BLOCK_COLLISION("core_inline_block_collision", "core", "Core: Inline Bitmask Block Collision & RandomTick Skip", true, true),
    CORE_PROFILER_FASTPATH("core_profiler_fastpath", "core", "Core: Server Level.getProfiler() Inactive Fast-Path", true, true),
    CORE_ADAPTIVE_MSPT_GOVERNOR("core_adaptive_mspt_governor", "core", "Core: Adaptive MSPT Governor (Opt-In, Default OFF)", false, true),

    HBM_RADIATION_RUST("hbm_radiation_rust", "hbm", "HBM: Rust Chunk Radiation Engine (Official Hook)", true, false, "hbm"),
    HBM_NUKE_MK5_RUST("hbm_nuke_mk5_rust", "hbm", "HBM: Rust Nuke MK5 Fibonacci Raymarch (Official Hook)", true, false, "hbm"),
    HBM_EXPLOSION_VNT_RUST("hbm_explosion_vnt_rust", "hbm", "HBM: Rust ExplosionVNT Batch Raymarch (Official Hook)", true, false, "hbm"),
    HBM_IDLE_SYNC_AND_PACK("hbm_idle_sync_and_pack", "hbm", "HBM/GolemCore: Zero-Alloc networkPackNT, GolemSync & SavedData", true, true, "hbm", "golemcore"),
    HBM_ENTITY_AND_HAZARD("hbm_entity_and_hazard", "hbm", "HBM: EntityEffectHandler, HazardSystem & Pollution", true, true, "hbm"),
    HBM_NETWORKS_RUST("hbm_networks_rust", "hbm", "HBM: Power/Fluid/Pneumatic Cache & Weighted Share", true, true, "hbm"),
    HBM_RBMK_AND_MACHINES("hbm_rbmk_and_machines", "hbm", "HBM: RBMK & Heavy Machine Idle Guards", true, true, "hbm"),

    NTMSPACE_ATMOSPHERE_RUST("ntmspace_atmosphere_rust", "ntmspace", "NTM Space: 0-Alloc getAtmosphere & Zero-Blob Cache", true, true, "ntmspace"),
    NTMSPACE_BREATHING_AND_NEUTRON("ntmspace_breathing_and_neutron", "ntmspace", "NTM Space: Breathing Corrosion & NeutronActivation Cache", true, true, "ntmspace"),
    NTMSPACE_ORBITAL_AND_MACHINES("ntmspace_orbital_and_machines", "ntmspace", "NTM Space: Dyson, SatelliteSky, Station & DustStorm Idle", true, true, "ntmspace"),

    COMPAT_PIPESNPHYSICS_RUST("compat_pipesnphysics_rust", "industrial", "PipesNPhysics: Rust Active-Set/LU Linear Solver", true, true, "pipesnphysics"),
    COMPAT_NUCLEAR_RADIATION_RUST("compat_nuclear_radiation_rust", "industrial", "NuclearRadiation: Tracked Entities, Source Filter & Shielding Cache", true, true, "nuclear_radiation"),
    COMPAT_ADPOTHER_AND_SMOG("compat_adpother_and_smog", "industrial", "AdPother, AdChimneys & Smog: O(1) Tick Gate & Absorption Cache", true, true, "adpother", "adchimneys", "smog"),
    COMPAT_FLOWING_FLUIDS("compat_flowing_fluids", "industrial", "Flowing Fluids: Persistent Rust Section Cache & Slope BFS", true, true, "flowing_fluids"),
    COMPAT_CREATE("compat_create", "industrial", "Create & CreateOxidized: Rust OBB-Voxel SIMD & AirCurrent", true, true, "create", "createoxidized", "fluid"),
    COMPAT_SABLE("compat_sable", "industrial", "Sable & SablePlayerRagdoll: Fast SubLevel Guard & Physics Idle", true, true, "sable", "sable_player_ragdoll"),
    COMPAT_HYDRAKERNEL("compat_hydrakernel", "industrial", "HydraKernel: Chunk Node Guard & Cached CreateFluid Check", true, true, "hydrakernel"),
    COMPAT_SAROSSLOPES("compat_sarosslopes", "industrial", "Saro's Slopes: Section Slope Flag Fast-Reject", true, true, "sarosslopes"),
    COMPAT_CABLE_FACADES("compat_cable_facades", "industrial", "Cable Facades: Weak SavedData & Occupied-Chunk Index", true, true, "cable_facades"),
    COMPAT_MEKANISM("compat_mekanism", "industrial", "Mekanism: Acceptor Pool, HeatNetwork & Idle Tile", true, true, "mekanism"),
    COMPAT_MODERN_INDUSTRIALIZATION("compat_modern_industrialization", "industrial", "Modern Industrialization: Pipe Cache & Recipe Cache", true, true, "modern_industrialization"),
    COMPAT_AD_ASTRA("compat_ad_astra", "industrial", "Ad Astra: Dirty-AABB & Gravity Cache", true, true, "ad_astra"),
    COMPAT_XNET("compat_xnet", "industrial", "XNet: Channel Scratch Pool & countItems Fast-Path", true, true, "xnet"),
    COMPAT_NUCLEARCRAFT("compat_nuclearcraft", "industrial", "NuclearCraft: HeatExchanger Zero-Stream Proposals", true, true, "nuclearcraftneohaul"),

    COMPAT_SPORE("compat_spore", "mobs", "Fungal Infection Spore: Spatial Index & Config Cache", true, true, "spore"),
    COMPAT_BORN_IN_CHAOS("compat_born_in_chaos", "mobs", "Born in Chaos: O(1) EntityType Animation Dispatch", true, true, "born_in_chaos_v1"),
    COMPAT_BURNT("compat_burnt", "mobs", "Burnt Basic: Weather Cache & Fire Protection Index", true, true, "burnt"),
    COMPAT_SERENE_SEASONS("compat_serene_seasons", "mobs", "Serene Seasons: Cached Chunk Snow/Ice Palette Skip", true, true, "sereneseasons"),
    COMPAT_REGROWTH("compat_regrowth", "mobs", "Regrowth: O(1) EntityType Action Fast-Reject", true, true, "regrowth"),
    COMPAT_BIOFORGE("compat_bioforge", "mobs", "BioForge: Clean-Entity Bitset Fast-Path", true, true, "bioforge"),
    COMPAT_VILLAGER_GUARD_GUNNERS("compat_villager_guard_gunners", "mobs", "VillagerGuardGunners: Active Gate & Staggered Tick", true, true, "villagerguardgunners"),
    COMPAT_ZOMBIE_AWARENESS("compat_zombie_awareness", "mobs", "Zombie Awareness: Scent Spatial List & Path Budget", true, true, "zombieawareness"),
    COMPAT_RATS("compat_rats", "mobs", "Rats (8.3.0 & 9.0.0): LivingUpdate Gate & Harvest Backoff", true, true, "rats"),
    COMPAT_LEAF_EVENTS("compat_leaf_events", "mobs", "FastLeafDecay & TreeHarvester: Shared Section Leaves Fast-Skip", true, true, "fastleafdecay", "treeharvester"),
    COMPAT_DOESPOTATOTICK("compat_doespotatotick", "mobs", "DoesPotatoTick: Safety-Entity Guard, Governor Synergy & Claim Cache", true, true, "doespotatotick"),
    COMPAT_MISC_IDLE_GUARDS("compat_misc_idle_guards", "mobs", "Misc Idle Guards: Mowzie's Mobs, DivineRPG & Ragdoll Reactions", true, true, "mowziesmobs", "divinerpg", "ragdoll_reactions");

    private static final String[] EMPTY_MODS = new String[0];
    public static final TickRustModuleId[] ALL = values();

    private final String key;
    private final String category;
    private final String displayName;
    private final boolean defaultEnabled;
    private final boolean hasMixin;
    private final String[] requiredModIds;

    TickRustModuleId(
            String key,
            String category,
            String displayName,
            boolean defaultEnabled,
            boolean hasMixin,
            String... requiredModIds
    ) {
        this.key = key;
        this.category = category;
        this.displayName = displayName;
        this.defaultEnabled = defaultEnabled;
        this.hasMixin = hasMixin;
        this.requiredModIds = requiredModIds == null ? new String[0] : requiredModIds;
    }

    public String key() {
        return key;
    }

    public String category() {
        return category;
    }

    public String displayName() {
        return displayName;
    }

    public boolean defaultEnabled() {
        return defaultEnabled;
    }

    public boolean hasMixin() {
        return hasMixin;
    }

    public boolean isCore() {
        return requiredModIds.length == 0;
    }

    public String[] requiredModIds() {
        return requiredModIds.length == 0 ? EMPTY_MODS : requiredModIds.clone();
    }

    public boolean isAnyRequiredModLoaded() {
        if (requiredModIds.length == 0) {
            return true;
        }
        for (String modId : requiredModIds) {
            if (isModLoadedSafe(modId)) {
                return true;
            }
        }
        return false;
    }

    public boolean isAnyRequiredModLoaded(Predicate<String> modChecker) {
        if (requiredModIds.length == 0) {
            return true;
        }
        if (modChecker == null) {
            return false;
        }
        for (String modId : requiredModIds) {
            if (modChecker.test(modId)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isModLoadedSafe(String modId) {
        if (modId == null || modId.isEmpty()) {
            return false;
        }
        try {
            Class<?> modListCls = Class.forName("net.neoforged.fml.ModList");
            Object list = modListCls.getMethod("get").invoke(null);
            if (list != null) {
                Method isLoaded = modListCls.getMethod("isLoaded", String.class);
                return Boolean.TRUE.equals(isLoaded.invoke(list, modId));
            }
        } catch (Throwable ignored) {
        }
        try {
            Class<?> loadingModList = Class.forName("net.neoforged.fml.loading.LoadingModList");
            Object instance = loadingModList.getMethod("get").invoke(null);
            if (instance != null) {
                return loadingModList.getMethod("getModFileById", String.class).invoke(instance, modId) != null;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static TickRustModuleId byKey(String key) {
        if (key == null) {
            return null;
        }
        String norm = key.trim().toLowerCase(Locale.ROOT);
        for (TickRustModuleId id : ALL) {
            if (id.key.equals(norm)) {
                return id;
            }
        }
        return null;
    }
}
