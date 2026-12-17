package me.thanhtnt2.tickrust.config;

public enum TickRustModuleId {
    CORE_ASTAR_PATHFINDING("core_astar_pathfinding", "core", "Core: Rust Flat-Grid A* Pathfinding", true, true),
    CORE_ENTITY_SPATIAL_PUSH("core_entity_spatial_push", "core", "Core: Rust Entity Spatial Hash & Push/Sensor", true, true),
    CORE_SYMMETRIC_LOS("core_symmetric_los", "core", "Core: Symmetric Line-of-Sight Cache", true, true),
    CORE_TRACKER_DIFF("core_tracker_diff", "core", "Core: Rust SIMD Entity Tracker Visibility Diff", true, true),
    CORE_CHUNK_CLUSTER_BE("core_chunk_cluster_be", "core", "Core: Chunk-Clustered BE Ordering & Telemetry", true, true),
    CORE_EXPLOSION_DDA("core_explosion_dda", "core", "Core: Rust 3D-DDA Explosion Raymarcher", true, true),
    CORE_NEIGHBOR_COALESCER("core_neighbor_coalescer", "core", "Core: Zero-Alloc Neighbor Update Coalescer", true, true),
    CORE_POTENTIAL_SIMD("core_potential_simd", "core", "Core: PotentialCalculator SIMD Evaluator", true, true),

    HBM_RADIATION_RUST("hbm_radiation_rust", "hbm", "HBM: Rust Chunk Radiation Engine (Official Hook)", true, false),
    HBM_NUKE_MK5_RUST("hbm_nuke_mk5_rust", "hbm", "HBM: Rust Nuke MK5 Fibonacci Raymarch (Official Hook)", true, false),
    HBM_EXPLOSION_VNT_RUST("hbm_explosion_vnt_rust", "hbm", "HBM: Rust ExplosionVNT Batch Raymarch (Official Hook)", true, false),
    HBM_IDLE_SYNC_AND_PACK("hbm_idle_sync_and_pack", "hbm", "HBM/GolemCore: Zero-Alloc networkPackNT & GolemSync", true, true),
    HBM_ENTITY_AND_HAZARD("hbm_entity_and_hazard", "hbm", "HBM: EntityEffectHandler, HazardSystem & Pollution", true, true),
    HBM_NETWORKS_RUST("hbm_networks_rust", "hbm", "HBM: Power/Fluid/Pneumatic Cache & Rust u128 Solver", true, true),
    HBM_RBMK_AND_MACHINES("hbm_rbmk_and_machines", "hbm", "HBM: RBMK Rust Flux/Heat & Heavy Machine Idle Guards", true, true),

    NTMSPACE_ATMOSPHERE_RUST("ntmspace_atmosphere_rust", "ntmspace", "NTM Space: Rust 3D AtmosphereBlob & 0-Alloc getAtmosphere", true, true),
    NTMSPACE_BREATHING_AND_NEUTRON("ntmspace_breathing_and_neutron", "ntmspace", "NTM Space: Breathing Corrosion & NeutronActivation Cache", true, true),
    NTMSPACE_ORBITAL_AND_MACHINES("ntmspace_orbital_and_machines", "ntmspace", "NTM Space: Dyson, SatelliteSky, Station & DustStorm Idle", true, true),

    COMPAT_PIPESNPHYSICS_RUST("compat_pipesnphysics_rust", "industrial", "PipesNPhysics: Rust Active-Set/CG/LU Linear Solver", true, true),
    COMPAT_NUCLEAR_RADIATION_RUST("compat_nuclear_radiation_rust", "industrial", "NuclearRadiation: Tracked Entities & Rust 3D DDA", true, true),
    COMPAT_ADPOTHER_AND_SMOG("compat_adpother_and_smog", "industrial", "AdPother & Smog: O(1) Tick Gate & Rust 2D Stencil", true, true),
    COMPAT_FLOWING_FLUIDS("compat_flowing_fluids", "industrial", "Flowing Fluids: Scratch Map Pool & Rust Slope BFS", true, true),
    COMPAT_CREATE_AND_SABLE("compat_create_and_sable", "industrial", "Create & Sable: Rust OBB-Voxel SIMD, AirCurrent & Chute", true, true),
    COMPAT_MEKANISM("compat_mekanism", "industrial", "Mekanism: Acceptor Pool, Rust HeatNetwork & Idle Tile", true, true),
    COMPAT_MODERN_INDUSTRIALIZATION("compat_modern_industrialization", "industrial", "Modern Industrialization: Pipe Cache & Recipe Cache", true, true),
    COMPAT_AD_ASTRA("compat_ad_astra", "industrial", "Ad Astra: Dirty-AABB, Rust FloodFill3D & 1.0g Skip", true, true),
    COMPAT_XNET("compat_xnet", "industrial", "XNet: Channel Scratch Pool & countItems Fast-Path", true, true),
    COMPAT_NUCLEARCRAFT("compat_nuclearcraft", "industrial", "NuclearCraft: HeatExchanger Zero-Stream Proposals", true, true),
    COMPAT_STORAGE_AND_MULTIBLOCKS("compat_storage_and_multiblocks", "industrial", "AE2 / RS2 / MMR / MBD2 / Draconic / Sophisticated", true, true),

    COMPAT_SPORE("compat_spore", "mobs", "Fungal Infection Spore: Spatial Index & Config Cache", true, true),
    COMPAT_BORN_IN_CHAOS("compat_born_in_chaos", "mobs", "Born in Chaos: O(1) EntityType Animation Dispatch", true, true),
    COMPAT_BURNT("compat_burnt", "mobs", "Burnt Basic: Weather Cache & Fire Protection Index", true, true),
    COMPAT_SERENE_SEASONS("compat_serene_seasons", "mobs", "Serene Seasons: Chunk Snow/Ice Palette Skip", true, true),
    COMPAT_REGROWTH("compat_regrowth", "mobs", "Regrowth: O(1) EntityType Action Fast-Reject", true, true),
    COMPAT_BIOFORGE("compat_bioforge", "mobs", "BioForge: Clean-Entity Bitset Fast-Path", true, true),
    COMPAT_VILLAGER_GUARD_GUNNERS("compat_villager_guard_gunners", "mobs", "VillagerGuardGunners: Active Gate & Staggered Tick", true, true),
    COMPAT_ZOMBIE_AWARENESS("compat_zombie_awareness", "mobs", "Zombie Awareness: Scent Spatial List & Path Budget", true, true),
    COMPAT_RATS("compat_rats", "mobs", "Rats (8.3.0 & 9.0.0): LivingUpdate Gate & Harvest Backoff", true, true),
    COMPAT_MISC_IDLE_GUARDS("compat_misc_idle_guards", "mobs", "Misc Idle Guards: Hamsters, Mowzie, DivineRPG, Ragdoll, ImprovedMobs", true, true);

    public static final TickRustModuleId[] ALL = values();

    private final String key;
    private final String category;
    private final String displayName;
    private final boolean defaultEnabled;
    private final boolean hasMixin;

    TickRustModuleId(String key, String category, String displayName, boolean defaultEnabled, boolean hasMixin) {
        this.key = key;
        this.category = category;
        this.displayName = displayName;
        this.defaultEnabled = defaultEnabled;
        this.hasMixin = hasMixin;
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

    public static TickRustModuleId byKey(String key) {
        if (key == null) {
            return null;
        }
        String norm = key.trim().toLowerCase(java.util.Locale.ROOT);
        for (TickRustModuleId id : ALL) {
            if (id.key.equals(norm)) {
                return id;
            }
        }
        return null;
    }
}
