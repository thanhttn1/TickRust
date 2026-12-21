package me.thanhtnt2.tickrust.mixinplugin;

import me.thanhtnt2.tickrust.config.TickRustLogLevel;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.config.TickRustStartupConfig;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

// kept outside mixin.*: SpongePowered forbids non-mixin/inner classes there
public final class TickRustMixinPlugin implements IMixinConfigPlugin {
    public enum MixinDecision {
        APPLIED,
        DISABLED_STARTUP,
        MISSING_MOD,
        STOOD_DOWN
    }

    public record MixinReport(
            String mixinName,
            TickRustModuleId module,
            String requiredModId,
            MixinDecision decision,
            String detail
    ) {
    }

    public record EcosystemModStatus(
            String modId,
            String displayName,
            boolean loaded,
            String version,
            String state,
            String note
    ) {
    }

    private record Rule(
            TickRustModuleId module,
            TickRustModuleId[] anyEnabledModules,
            String requiredTargetClass,
            String requiredModId,
            String[] standDownIfModsLoaded,
            String lithiumStandDownRule,
            String standDownIfClassExists
    ) {
    }

    private record EcosystemDef(String modId, String displayName, String note) {
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("TickRust/MixinPlugin");
    private static final String MIXIN_PREFIX = "me.thanhtnt2.tickrust.mixin.";
    private static final String[] NO_MODS = new String[0];
    private static final String[] C2ME_CHUNK_IO_MODS = new String[]{
            "c2me", "c2me_rewrites_chunk_system", "c2me_rewrites_chunkio", "c2me_threading_chunkio",
            "generatoraccelerator2"
    };

    private static final TickRustModuleId[] VOXEL_SYNC_CONSUMERS = new TickRustModuleId[]{
            TickRustModuleId.CORE_ASTAR_PATHFINDING,
            TickRustModuleId.CORE_SYMMETRIC_LOS,
            TickRustModuleId.CORE_BITMASK_SPAWNER,
            TickRustModuleId.CORE_INLINE_BLOCK_COLLISION,
            TickRustModuleId.COMPAT_FLOWING_FLUIDS,
            TickRustModuleId.COMPAT_BURNT,
            TickRustModuleId.COMPAT_SERENE_SEASONS,
            TickRustModuleId.COMPAT_LEAF_EVENTS,
            TickRustModuleId.COMPAT_SAROSSLOPES
    };

    private static final TickRustModuleId[] SPATIAL_ENTITY_CONSUMERS = new TickRustModuleId[]{
            TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH,
            TickRustModuleId.CORE_ITEM_XP_MERGE
    };

    private static final Map<String, Rule> MIXIN_RULES = new LinkedHashMap<>();
    private static final Map<String, MixinReport> LIVE_REPORTS = new LinkedHashMap<>();

    private static final List<EcosystemDef> ECOSYSTEM_MODS = List.of(
            new EcosystemDef("forgerust", "ForgeRust", "Cold chunk sections respected; safe @Inject seams"),
            new EcosystemDef("modernfix", "ModernFix", "0 collisions"),
            new EcosystemDef("ferritecore", "FerriteCore", "0 collisions"),
            new EcosystemDef("sodium", "Sodium", "Client-only; 0 collisions"),
            new EcosystemDef("iris", "Iris Shaders", "Client-only renderer; 0 collisions"),
            new EcosystemDef("jasione", "Jasione", "Zero Enum.values() in Mixins"),
            new EcosystemDef("lithium", "Lithium", "Default-ON vs Opt-In auto stand-down via LithiumCompatProbe"),
            new EcosystemDef("c2me", "C2ME", "Async .poi stand-down; off-thread chunk sync safe"),
            new EcosystemDef("generatoraccelerator2", "Generator Accelerator 2", "Async .poi & loadPrep stand-down"),
            new EcosystemDef("doespotatotick", "DoesPotatoTick", "Safety-entity guard, Governor freeze synergy & claim cache"),
            new EcosystemDef("scalablelux", "ScalableLux", "Lighting engine untouched; 0 collisions"),
            new EcosystemDef("toms_storage_star_optimized", "Tom's Storage Star Optimized", "Tom's Storage untouched; 0 collisions"),
            new EcosystemDef("getittogetherdrops", "Get It Together, Drops!", "Auto stand-down on Core Item Merge"),
            new EcosystemDef("servercore", "ServerCore", "Respects merge radius; watch overlap if Governor ON"),
            new EcosystemDef("createadvancedoptimization", "Create Advanced Optimization", "24 patched Create classes avoided"),
            new EcosystemDef("fluidcompat", "FluidCompat", "0 collisions"),
            new EcosystemDef("industrialization_overdrive", "Industrialization Overdrive", "MI CrafterComponent untouched"),
            new EcosystemDef("collections_of_optimizations", "Collections of Optimizations", "Auto stand-down on BiC Animation & AdAstra Gravity; watch overlap if Governor ON"),
            new EcosystemDef("immersive_optimization", "Immersive Optimization", "Watch overlap if Governor ON"),
            new EcosystemDef("clumps", "Clumps", "Auto stand-down on Core XP Orb Merge"),
            new EcosystemDef("krypton_fnp", "Krypton FNP", "Netty compression untouched"),
            new EcosystemDef("fluidlogged", "FluidLogged", "Auto stand-down on FlowingFluids tick & RandomTick skip"),
            new EcosystemDef("invasiveopts", "InvasiveOpts", "0 collisions"),
            new EcosystemDef("myuniversaltweaks", "MyUniversalTweaks", "Disjoint HBM hooks; RadiationTakeover checked in diag"),
            new EcosystemDef("adaptive_performance_tweaks", "Adaptive Performance Tweaks", "0 collisions"),
            new EcosystemDef("nuclearradiationcompatibility", "NR Compatibility", "4 NR mixins avoided"),
            new EcosystemDef("regrowthcompat", "RegrowthCompat", "Disjoint ActionCoordinator HEAD guard")
    );

    static {
        registerCoreGroup("core.CoreLevelChunkSyncMixin", VOXEL_SYNC_CONSUMERS, NO_MODS, null);
        registerCore("core.PathFinderMixin", TickRustModuleId.CORE_ASTAR_PATHFINDING, NO_MODS, "mixin.ai.pathing");
        registerCore("core.PathNavigationMemoMixin", TickRustModuleId.CORE_ASTAR_PATHFINDING, NO_MODS, "mixin.ai.pathing");
        registerCoreGroup("core.ServerLevelEntityManagerAccessor", SPATIAL_ENTITY_CONSUMERS, NO_MODS, null);
        registerCoreGroup("core.EntitySectionManagerAccessor", SPATIAL_ENTITY_CONSUMERS, NO_MODS, null);
        registerCore("core.LivingEntityPushMixin", TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH, NO_MODS, "mixin.entity.collisions.unpushable_cramming");
        registerCore("core.NearestLivingEntitySensorMixin", TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH, NO_MODS, null);
        registerCore("core.ItemEntityMergeMixin", TickRustModuleId.CORE_ITEM_XP_MERGE,
                new String[]{"getittogetherdrops"}, "mixin.experimental.entity.item_entity_merging");
        registerCore("core.ExperienceOrbMergeMixin", TickRustModuleId.CORE_ITEM_XP_MERGE, new String[]{"clumps"}, null);
        registerCore("core.SensingMixin", TickRustModuleId.CORE_SYMMETRIC_LOS, NO_MODS, null);
        registerCore("core.LivingEntityLosMixin", TickRustModuleId.CORE_SYMMETRIC_LOS,
                new String[]{"improvedmobs"}, "mixin.world.raycast");
        registerCore("core.ServerEntityCoalesceMixin", TickRustModuleId.CORE_TRACKER_DIFF, NO_MODS, null);
        registerCore("core.LevelTickBlockEntitiesClusterMixin", TickRustModuleId.CORE_CHUNK_CLUSTER_BE, NO_MODS, null);
        registerCore("core.CoreBlockEntityProfilerMixin", TickRustModuleId.CORE_CHUNK_CLUSTER_BE, NO_MODS, null);
        registerCore("core.ExplosionDdaMixin", TickRustModuleId.CORE_EXPLOSION_DDA, NO_MODS, null);
        registerCore("core.CollectingNeighborUpdaterMixin", TickRustModuleId.CORE_NEIGHBOR_COALESCER, NO_MODS, null);
        registerCore("core.PotentialCalculatorMixin", TickRustModuleId.CORE_POTENTIAL_SIMD, NO_MODS, null);
        registerCore("core.CoreChunkMapPoiPrefetchMixin", TickRustModuleId.CORE_ASYNC_POI_PREFETCH, C2ME_CHUNK_IO_MODS, null);
        registerCore("core.CoreSectionStoragePrefetchMixin", TickRustModuleId.CORE_ASYNC_POI_PREFETCH, C2ME_CHUNK_IO_MODS, null);
        registerCore("core.CoreNaturalSpawnerMixin", TickRustModuleId.CORE_BITMASK_SPAWNER, NO_MODS, null);
        registerCore("core.CoreEntityBlockCollideMixin", TickRustModuleId.CORE_INLINE_BLOCK_COLLISION, NO_MODS, null);
        registerCore("core.CoreRandomTickSkipMixin", TickRustModuleId.CORE_INLINE_BLOCK_COLLISION, new String[]{"fluidlogged"}, null);
        registerCore("core.CoreLevelProfilerFastPathMixin", TickRustModuleId.CORE_PROFILER_FASTPATH, NO_MODS, "mixin.profiler");
        registerCore("core.GovernorBlockEntityMixin", TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR, NO_MODS, null);
        registerCore("core.GovernorEntityMixin", TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR, NO_MODS, null);

        registerCompat("compat.hbm.TileEntityLoadedBaseMixin", TickRustModuleId.HBM_IDLE_SYNC_AND_PACK,
                "com.hbm.tileentity.TileEntityLoadedBase", "hbm", null, null);
        registerCompat("compat.hbm.GolemAttributesMixin", TickRustModuleId.HBM_IDLE_SYNC_AND_PACK,
                "dev.golem.core.world.Attributes", "golemcore", null, null);
        registerCompat("compat.hbm.GolemSavedDataCacheMixin", TickRustModuleId.HBM_IDLE_SYNC_AND_PACK,
                "dev.golem.core.world.CompatSavedData", "golemcore", null, null);
        registerCompat("compat.hbm.EntityEffectHandlerMixin", TickRustModuleId.HBM_ENTITY_AND_HAZARD,
                "com.hbm.handler.EntityEffectHandler", "hbm", null, null);
        registerCompat("compat.hbm.HazardSystemMixin", TickRustModuleId.HBM_ENTITY_AND_HAZARD,
                "com.hbm.hazard.HazardSystem", "hbm", null, null);
        registerCompat("compat.hbm.PollutionHandlerMixin", TickRustModuleId.HBM_ENTITY_AND_HAZARD,
                "com.hbm.handler.pollution.PollutionHandler", "hbm", null, null);
        registerCompat("compat.hbm.DistributionMixin", TickRustModuleId.HBM_NETWORKS_RUST,
                "com.hbm.uninos.graph.Distribution", "hbm", null, null);
        registerCompat("compat.hbm.BlockEntityRBMKBaseMixin", TickRustModuleId.HBM_RBMK_AND_MACHINES,
                "com.hbm.tileentity.machine.rbmk.BlockEntityRBMKBase", "hbm", null, null);
        registerCompat("compat.hbm.TileEntityHeatBoilerMixin", TickRustModuleId.HBM_RBMK_AND_MACHINES,
                "com.hbm.tileentity.machine.TileEntityHeatBoiler", "hbm", null, null);
        registerCompat("compat.hbm.TileEntityReactorZirnoxMixin", TickRustModuleId.HBM_RBMK_AND_MACHINES,
                "com.hbm.tileentity.machine.TileEntityReactorZirnox", "hbm", null, null);
        registerCompat("compat.hbm.HbmRadarIdleMixin", TickRustModuleId.HBM_RBMK_AND_MACHINES,
                "com.hbm.tileentity.machine.TileEntityMachineRadarNT", "hbm", null, null);
        registerCompat("compat.hbm.HbmAbmRadarSyncMixin", TickRustModuleId.HBM_RBMK_AND_MACHINES,
                "com.hbm.entity.missile.EntityMissileAntiBallistic", "hbm", null, null);
        registerCompat("compat.hbm.HbmSatelliteRadarSyncMixin", TickRustModuleId.HBM_RBMK_AND_MACHINES,
                "com.hbm.saveddata.satellites.SatelliteRadar", "hbm", null, null);

        registerCompat("compat.ntmspace.AtmosphereHandlerMixin", TickRustModuleId.NTMSPACE_ATMOSPHERE_RUST,
                "com.ntmspace.atmosphere.AtmosphereHandler", "ntmspace", null, null);
        registerCompat("compat.ntmspace.BreathingMixin", TickRustModuleId.NTMSPACE_BREATHING_AND_NEUTRON,
                "com.ntmspace.breathing.Breathing", "ntmspace", null, null);
        registerCompat("compat.ntmspace.NeutronActivationMixin", TickRustModuleId.NTMSPACE_BREATHING_AND_NEUTRON,
                "com.ntmspace.fork.neutron.NeutronActivation", "ntmspace", null, null);
        registerCompat("compat.ntmspace.TileEntityDysonReceiverMixin", TickRustModuleId.NTMSPACE_ORBITAL_AND_MACHINES,
                "com.ntmspace.tileentity.dyson.TileEntityDysonReceiver", "ntmspace", null, null);
        registerCompat("compat.ntmspace.SatelliteSkyMixin", TickRustModuleId.NTMSPACE_ORBITAL_AND_MACHINES,
                "com.ntmspace.satellite.SatelliteSky", "ntmspace", null, null);
        registerCompat("compat.ntmspace.OrbitalStationMixin", TickRustModuleId.NTMSPACE_ORBITAL_AND_MACHINES,
                "com.ntmspace.orbit.OrbitalStation", "ntmspace", null, null);

        registerCompat("compat.pipes.NetworkSolverMixin", TickRustModuleId.COMPAT_PIPESNPHYSICS_RUST,
                "de.devin.pipesnphysics.engine.solve.NetworkSolver", "pipesnphysics", null, null);
        registerCompat("compat.nr.ShieldingRaycastMixin", TickRustModuleId.COMPAT_NUCLEAR_RADIATION_RUST,
                "igentuman.nr.radiation.shielding.world.ShieldingRaycast", "nuclear_radiation", null, null);
        registerCompat("compat.nr.NrBlockSourceMixin", TickRustModuleId.COMPAT_NUCLEAR_RADIATION_RUST,
                "igentuman.nr.radiation.source.BlockSourceChangeProcessor", "nuclear_radiation", null, null);
        registerCompat("compat.nr.NrEntityDoseMixin", TickRustModuleId.COMPAT_NUCLEAR_RADIATION_RUST,
                "igentuman.nr.radiation.simulation.entity.EntityDoseProcessor", "nuclear_radiation", null, null);
        registerCompat("compat.adpother.AdPotherWorldDataMixin", TickRustModuleId.COMPAT_ADPOTHER_AND_SMOG,
                "com.endertech.minecraft.mods.adpother.pollution.WorldData", "adpother", null, null);
        registerCompat("compat.adpother.AdPotherChunkEventsMixin", TickRustModuleId.COMPAT_ADPOTHER_AND_SMOG,
                "com.endertech.minecraft.mods.adpother.events.ChunkEvents", "adpother", null, null);
        registerCompat("compat.adpother.AdPotherWorldEventsMixin", TickRustModuleId.COMPAT_ADPOTHER_AND_SMOG,
                "com.endertech.minecraft.mods.adpother.events.WorldEvents", "adpother", null, null);
        registerCompat("compat.adpother.AdChimneysEventsMixin", TickRustModuleId.COMPAT_ADPOTHER_AND_SMOG,
                "com.endertech.minecraft.mods.adchimneys.world.Events", "adchimneys", null, null);
        registerCompat("compat.smog.SmogSimulationMixin", TickRustModuleId.COMPAT_ADPOTHER_AND_SMOG,
                "dev.eecler.smog.Simulation", "smog", null, null);

        registerCompat("compat.flowingfluids.FFFluidUtilsMixin", TickRustModuleId.COMPAT_FLOWING_FLUIDS,
                "traben.flowing_fluids.FFFluidUtils", "flowing_fluids", null, null);
        registerCompat("compat.flowingfluids.FFConfigMixin", TickRustModuleId.COMPAT_FLOWING_FLUIDS,
                "traben.flowing_fluids.config.FFConfig", "flowing_fluids", null, null);
        registerCompat("compat.flowingfluids.FFWaterloggingMixin", TickRustModuleId.COMPAT_FLOWING_FLUIDS,
                "traben.flowing_fluids.FFWaterlogging", "flowing_fluids", null, null);
        registerCompat("compat.flowingfluids.WaterFluidBeforeDestroyMixin", TickRustModuleId.COMPAT_FLOWING_FLUIDS,
                null, "flowing_fluids", null, null);
        registerCompat("compat.flowingfluids.FlowingFluidTickFastPathMixin", TickRustModuleId.COMPAT_FLOWING_FLUIDS,
                null, "flowing_fluids", "fluidlogged", null);

        registerCompat("compat.flowingfluids.CreateFluidContactMixin", TickRustModuleId.COMPAT_CREATE,
                "com.adonis.fluid.handler.FluidContactEffectHandler", "fluid", null, null);
        registerCompat("compat.create.AirCurrentMixin", TickRustModuleId.COMPAT_CREATE,
                "com.simibubi.create.content.kinetics.fan.AirCurrent", "create", null, null);
        registerCompat("compat.create.ContinuousObbColliderMixin", TickRustModuleId.COMPAT_CREATE,
                "com.simibubi.create.foundation.collision.ContinuousOBBCollider", "create", null, null);
        registerCompat("compat.create.OxidationPropertiesMixin", TickRustModuleId.COMPAT_CREATE,
                "dev.mrmulle.createoxidized.OxidationProperties", "createoxidized", null, null);

        registerCompat("compat.sable.SubLevelEntityCollisionMixin", TickRustModuleId.COMPAT_SABLE,
                "dev.ryanhcode.sable.sublevel.entity_collision.SubLevelEntityCollision", "sable", null, null);
        registerCompat("compat.sable.SubLevelPhysicsSystemMixin", TickRustModuleId.COMPAT_SABLE,
                "dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem", "sable", null, null);
        registerCompat("compat.sable.SubLevelInclusiveLevelEntityGetterMixin", TickRustModuleId.COMPAT_SABLE,
                "dev.ryanhcode.sable.util.SubLevelInclusiveLevelEntityGetter", "sable", null, null);
        registerCompat("compat.sable.ActiveSableCompanionMixin", TickRustModuleId.COMPAT_SABLE,
                "dev.ryanhcode.sable.ActiveSableCompanion", "sable", null, null);
        registerCompat("compat.sable.RapierPhysicsPipelineMixin", TickRustModuleId.COMPAT_SABLE,
                "dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline", "sable", null, null);
        registerCompat("compat.sable.RapierBoxHandleMixin", TickRustModuleId.COMPAT_SABLE,
                "dev.ryanhcode.sable.physics.impl.rapier.box.RapierBoxHandle", "sable", null, null);
        registerCompat("compat.sable.RapierRopeHandleMixin", TickRustModuleId.COMPAT_SABLE,
                "dev.ryanhcode.sable.physics.impl.rapier.rope.RapierRopeHandle", "sable", null, null);
        registerCompat("compat.sable.MobRagdollSourceRecoveryMixin", TickRustModuleId.COMPAT_SABLE,
                "dev.leo.sableplayerragdoll.mob.MobRagdollSourceRecovery", "sable_player_ragdoll", null, null);

        registerCompat("compat.world.HydraV1CapabilityOverlayMixin", TickRustModuleId.COMPAT_HYDRAKERNEL,
                "me.thanhtnt2.hydrakernel.bridge.v1.V1CapabilityOverlay", "hydrakernel", null, null);
        registerCompat("compat.world.HydraDirtyGraphTrackerMixin", TickRustModuleId.COMPAT_HYDRAKERNEL,
                "me.thanhtnt2.hydrakernel.kernel.graph.DirtyGraphTracker", "hydrakernel", null, null);
        registerCompat("compat.world.HydraCreateFluidCompatMixin", TickRustModuleId.COMPAT_HYDRAKERNEL,
                "me.thanhtnt2.hydrakernel.compat.modules.createfluid.CreateFluidCompatModule", "hydrakernel", null, null);
        registerCompat("compat.world.HydraChunkNodeAttachmentMixin", TickRustModuleId.COMPAT_HYDRAKERNEL,
                "me.thanhtnt2.hydrakernel.kernel.graph.ChunkNodeAttachment", "hydrakernel", null, null);
        registerCompat("compat.world.SarosSlopesFluidMixin", TickRustModuleId.COMPAT_SAROSSLOPES,
                "me.thanhtnt2.saros.slopes.core.fluid.SlopeFluidFlowEngine", "sarosslopes", null, null);
        registerCompat("compat.world.CableFacadeUtilsMixin", TickRustModuleId.COMPAT_CABLE_FACADES,
                "com.portingdeadmods.cable_facades.utils.FacadeUtils", "cable_facades", null, null);
        registerCompat("compat.world.CableFacadeSavedDataMixin", TickRustModuleId.COMPAT_CABLE_FACADES,
                "com.portingdeadmods.cable_facades.data.CableFacadeSavedData", "cable_facades", null, null);
        registerCompat("compat.world.FastLeafDecayMixin", TickRustModuleId.COMPAT_LEAF_EVENTS,
                "net.olafski.fastleafdecay.FastLeafDecay", "fastleafdecay", null, null);
        registerCompat("compat.world.TreeHarvesterMixin", TickRustModuleId.COMPAT_LEAF_EVENTS,
                "com.serilum.treeharvester.neoforge.events.NeoForgeLeafEvents", "treeharvester", null, null);

        registerCompat("compat.mobs.BornInChaosAnimationMixin", TickRustModuleId.COMPAT_BORN_IN_CHAOS,
                "net.mcreator.borninchaosv.init.EntityAnimationFactory", "born_in_chaos_v1", "collections_of_optimizations", null);
        registerCompat("compat.mobs.BurntRainCacheMixin", TickRustModuleId.COMPAT_BURNT,
                "net.pixelbank.burnt.procedures.IsRainingProcedure", "burnt", null, null);
        registerCompat("compat.mobs.SereneSeasonsMeltMixin", TickRustModuleId.COMPAT_SERENE_SEASONS,
                "sereneseasons.season.RandomUpdateHandler", "sereneseasons", null, null);
        registerCompat("compat.mobs.RegrowthActionCoordinatorMixin", TickRustModuleId.COMPAT_REGROWTH,
                "com.mactso.regrowth.actions.ActionCoordinator", "regrowth", null, null);
        registerCompat("compat.mobs.SporeLivingTickMixin", TickRustModuleId.COMPAT_SPORE,
                "com.Harbinger.Spore.Sevents.LivingTickEvent", "spore", null, null);
        registerCompat("compat.mobs.ZombieAwarenessScentMixin", TickRustModuleId.COMPAT_ZOMBIE_AWARENESS,
                "com.corosus.zombieawareness.ZAUtil", "zombieawareness", null, null);
        registerCompat("compat.mobs.RatsForgeEventsMixin", TickRustModuleId.COMPAT_RATS,
                "com.github.alexthe666.rats.server.events.ForgeEvents", "rats", null, null);
        registerCompat("compat.mobs.RatsRebornHarvestMixin", TickRustModuleId.COMPAT_RATS,
                "com.github.alexthe666.rats.server.entity.ai.goal.harvest.BaseRatHarvestGoal", "rats", null, null);
        registerCompat("compat.mobs.BioForgeNaturalRuleMixin", TickRustModuleId.COMPAT_BIOFORGE,
                "net.jenkimods.bioforge.infection.natural.NaturalInfectionManager", "bioforge", null, null);
        registerCompat("compat.mobs.MowziesServerEventMixin", TickRustModuleId.COMPAT_MISC_IDLE_GUARDS,
                "com.bobmowzie.mowziesmobs.server.ServerEventHandler", "mowziesmobs", null, null);
        registerCompat("compat.mobs.DivineRpgTickerMixin", TickRustModuleId.COMPAT_MISC_IDLE_GUARDS,
                "divinerpg.events.Ticker", "divinerpg", null, null);
        registerCompat("compat.mobs.RagdollImpactMixin", TickRustModuleId.COMPAT_MISC_IDLE_GUARDS,
                "dev.leo.ragdollreactions.physics.MobImpactReactionHandler", "ragdoll_reactions", null, null);

        registerCompat("compat.ecosystem.DoesPotatoTickClaimCacheMixin", TickRustModuleId.COMPAT_DOESPOTATOTICK,
                "me.kall.doespotatotick.integration.ClaimManager", "doespotatotick", null, null);

        registerCompat("compat.industrial.MekanismHeatNetworkMixin", TickRustModuleId.COMPAT_MEKANISM,
                "mekanism.common.content.network.HeatNetwork", "mekanism", null, null);
        registerCompat("compat.industrial.MiItemNetworkMixin", TickRustModuleId.COMPAT_MODERN_INDUSTRIALIZATION,
                "aztech.modern_industrialization.pipes.item.ItemNetwork", "modern_industrialization", null, null);
        registerCompat("compat.industrial.AdAstraFloodFillMixin", TickRustModuleId.COMPAT_AD_ASTRA,
                "earth.terrarium.adastra.common.utils.floodfill.FloodFill3D", "ad_astra", null, null);
        registerCompat("compat.industrial.AdAstraGravityApiMixin", TickRustModuleId.COMPAT_AD_ASTRA,
                "earth.terrarium.adastra.common.systems.GravityApiImpl", "ad_astra", "collections_of_optimizations", null);
        registerCompat("compat.industrial.XNetEnergyChannelMixin", TickRustModuleId.COMPAT_XNET,
                "mcjty.xnet.apiimpl.energy.EnergyChannelSettings", "xnet", null, null);
        registerCompat("compat.industrial.NuclearCraftHxMixin", TickRustModuleId.COMPAT_NUCLEARCRAFT,
                "com.nred.nuclearcraft.multiblock.hx.HeatExchangerLogic", "nuclearcraftneohaul", null, null);
    }

    private static void registerCore(
            String suffix,
            TickRustModuleId module,
            String[] standDownMods,
            String lithiumRule
    ) {
        MIXIN_RULES.put(
                MIXIN_PREFIX + suffix,
                new Rule(module, null, null, null, standDownMods, lithiumRule, null)
        );
    }

    private static void registerCoreGroup(
            String suffix,
            TickRustModuleId[] anyEnabledModules,
            String[] standDownMods,
            String lithiumRule
    ) {
        MIXIN_RULES.put(
                MIXIN_PREFIX + suffix,
                new Rule(null, anyEnabledModules, null, null, standDownMods, lithiumRule, null)
        );
    }

    private static void registerCompat(
            String suffix,
            TickRustModuleId module,
            String requiredTargetClass,
            String requiredModId,
            String standDownIfModLoaded,
            String standDownIfClassExists
    ) {
        String[] standDowns = standDownIfModLoaded == null ? NO_MODS : new String[]{standDownIfModLoaded};
        MIXIN_RULES.put(
                MIXIN_PREFIX + suffix,
                new Rule(module, null, requiredTargetClass, requiredModId, standDowns, null, standDownIfClassExists)
        );
    }

    @Override
    public void onLoad(String mixinPackage) {
        TickRustStartupConfig cfg = TickRustStartupConfig.get();
        int ecoLoaded = 0;
        for (EcosystemDef def : ECOSYSTEM_MODS) {
            if (isModPresentEarly(def.modId())) {
                ecoLoaded++;
            }
        }
        LOGGER.info("[TickRust] MixinPlugin loaded (master={}, rules={}, ecosystemMods={}, logLevel={}).",
                cfg.isMasterEnabled(), MIXIN_RULES.size(), ecoLoaded, cfg.getLogLevel());
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        TickRustStartupConfig cfg = TickRustStartupConfig.get();
        boolean logDebug = cfg.getLogLevel() != TickRustLogLevel.NORMAL;
        Rule rule = MIXIN_RULES.get(mixinClassName);
        MixinReport report = evaluateRule(
                mixinClassName,
                rule,
                cfg,
                TickRustMixinPlugin::isModPresentEarly,
                TickRustMixinPlugin::classResourceExists,
                ruleName -> LithiumCompatProbe.isRuleEnabled(ruleName, isModPresentEarly("lithium"))
        );
        recordReport(mixinClassName, report);
        if (report.decision() == MixinDecision.APPLIED) {
            if (cfg.getLogLevel() == TickRustLogLevel.VERBOSE) {
                LOGGER.info("[TickRust] Mixin {} applied -> {}.", report.mixinName(), targetClassName);
            }
            return true;
        }
        if (logDebug && report.decision() != MixinDecision.MISSING_MOD) {
            LOGGER.info("[TickRust] Mixin {} {} ({}).", report.mixinName(), report.decision(), report.detail());
        }
        return false;
    }

    private static MixinReport evaluateRule(
            String mixinClassName,
            Rule rule,
            TickRustStartupConfig cfg,
            Predicate<String> modPresent,
            Predicate<String> classPresent,
            Predicate<String> lithiumRuleEnabled
    ) {
        String shortName = shortenMixinName(mixinClassName);
        if (!cfg.isMasterEnabled()) {
            return new MixinReport(
                    shortName, rule == null ? null : rule.module(), rule == null ? null : rule.requiredModId(),
                    MixinDecision.DISABLED_STARTUP, "master disabled");
        }
        if (rule == null) {
            return new MixinReport(shortName, null, null, MixinDecision.APPLIED, "");
        }
        if (rule.module() != null && !cfg.isModuleMixinEnabled(rule.module())) {
            return new MixinReport(
                    shortName, rule.module(), rule.requiredModId(),
                    MixinDecision.DISABLED_STARTUP, "disabled in tickrust-startup.toml");
        }
        if (rule.anyEnabledModules() != null && rule.anyEnabledModules().length > 0) {
            boolean anyOn = false;
            for (TickRustModuleId candidate : rule.anyEnabledModules()) {
                if (cfg.isModuleMixinEnabled(candidate)) {
                    anyOn = true;
                    break;
                }
            }
            if (!anyOn) {
                return new MixinReport(
                        shortName, null, null,
                        MixinDecision.DISABLED_STARTUP, "all dependent consumers disabled in tickrust-startup.toml");
            }
        }
        if (rule.requiredModId() != null && !modPresent.test(rule.requiredModId())) {
            return new MixinReport(
                    shortName, rule.module(), rule.requiredModId(),
                    MixinDecision.MISSING_MOD, "mod not loaded: " + rule.requiredModId());
        }
        if (rule.standDownIfModsLoaded() != null) {
            for (String mod : rule.standDownIfModsLoaded()) {
                if (modPresent.test(mod)) {
                    return new MixinReport(
                            shortName, rule.module(), rule.requiredModId(),
                            MixinDecision.STOOD_DOWN, "stood down for " + mod);
                }
            }
        }
        if (rule.lithiumStandDownRule() != null && lithiumRuleEnabled.test(rule.lithiumStandDownRule())) {
            return new MixinReport(
                    shortName, rule.module(), rule.requiredModId(),
                    MixinDecision.STOOD_DOWN, "stood down for lithium (" + rule.lithiumStandDownRule() + ")");
        }
        if (rule.standDownIfClassExists() != null && classPresent.test(rule.standDownIfClassExists())) {
            return new MixinReport(
                    shortName, rule.module(), rule.requiredModId(),
                    MixinDecision.STOOD_DOWN, "stood down for class " + rule.standDownIfClassExists());
        }
        if (rule.requiredTargetClass() != null && !classPresent.test(rule.requiredTargetClass())) {
            return new MixinReport(
                    shortName, rule.module(), rule.requiredModId(),
                    MixinDecision.MISSING_MOD, "target class absent");
        }
        return new MixinReport(shortName, rule.module(), rule.requiredModId(), MixinDecision.APPLIED, "");
    }

    private static void recordReport(String fullClassName, MixinReport report) {
        synchronized (LIVE_REPORTS) {
            LIVE_REPORTS.put(fullClassName, report);
        }
    }

    private static String shortenMixinName(String fullClassName) {
        if (fullClassName != null && fullClassName.startsWith(MIXIN_PREFIX)) {
            return fullClassName.substring(MIXIN_PREFIX.length());
        }
        return fullClassName == null ? "" : fullClassName;
    }

    public static Set<String> registeredMixins() {
        return Collections.unmodifiableSet(MIXIN_RULES.keySet());
    }

    public static List<MixinReport> getMixinReports() {
        synchronized (LIVE_REPORTS) {
            if (!LIVE_REPORTS.isEmpty()) {
                return List.copyOf(LIVE_REPORTS.values());
            }
        }
        TickRustStartupConfig cfg = TickRustStartupConfig.get();
        List<MixinReport> fallback = new ArrayList<>(MIXIN_RULES.size());
        for (Map.Entry<String, Rule> entry : MIXIN_RULES.entrySet()) {
            fallback.add(evaluateRule(
                    entry.getKey(),
                    entry.getValue(),
                    cfg,
                    TickRustMixinPlugin::isModPresentEarly,
                    TickRustMixinPlugin::classResourceExists,
                    ruleName -> LithiumCompatProbe.isRuleEnabled(ruleName, isModPresentEarly("lithium"))
            ));
        }
        return Collections.unmodifiableList(fallback);
    }

    public static boolean isAnyMixinStoodDownForModule(TickRustModuleId module) {
        if (module == null) {
            return false;
        }
        for (MixinReport r : getMixinReports()) {
            if (r.module() == module && r.decision() == MixinDecision.STOOD_DOWN) {
                return true;
            }
        }
        return false;
    }

    public static String getStandDownDetail(TickRustModuleId module) {
        if (module == null) {
            return "";
        }
        StringBuilder sb = null;
        for (MixinReport r : getMixinReports()) {
            if (r.module() == module && r.decision() == MixinDecision.STOOD_DOWN) {
                if (sb == null) {
                    sb = new StringBuilder();
                } else {
                    sb.append("; ");
                }
                sb.append(r.mixinName());
                if (r.detail() != null && !r.detail().isEmpty()) {
                    sb.append(" (").append(r.detail()).append(')');
                }
            }
        }
        return sb == null ? "" : sb.toString();
    }

    public static Map<String, EcosystemModStatus> getEcosystemStatus() {
        List<MixinReport> reports = getMixinReports();
        Map<String, EcosystemModStatus> out = new LinkedHashMap<>(ECOSYSTEM_MODS.size());
        for (EcosystemDef def : ECOSYSTEM_MODS) {
            boolean loaded = isModPresentEarly(def.modId());
            if (!loaded) {
                out.put(def.modId(), new EcosystemModStatus(
                        def.modId(), def.displayName(), false, "", "NOT LOADED", ""));
                continue;
            }
            String version = getModVersionEarly(def.modId());
            boolean causedStandDown = false;
            for (MixinReport r : reports) {
                if (r.decision() == MixinDecision.STOOD_DOWN
                        && r.detail() != null
                        && r.detail().contains(def.modId())) {
                    causedStandDown = true;
                    break;
                }
            }
            String state = causedStandDown ? "STAND-DOWN" : "COEXISTING";
            out.put(def.modId(), new EcosystemModStatus(
                    def.modId(), def.displayName(), true, version == null ? "" : version, state, def.note()));
        }
        return Collections.unmodifiableMap(out);
    }

    public static boolean isModLoadedEarly(String modId) {
        return isModPresentEarly(modId);
    }

    public static String getModVersionEarly(String modId) {
        if (modId == null || modId.isEmpty()) {
            return null;
        }
        try {
            Class<?> loadingModList = Class.forName("net.neoforged.fml.loading.LoadingModList");
            Object instance = loadingModList.getMethod("get").invoke(null);
            if (instance != null) {
                Object modFile = loadingModList.getMethod("getModFileById", String.class).invoke(instance, modId);
                if (modFile != null) {
                    Method getMods = modFile.getClass().getMethod("getMods");
                    Object modsObj = getMods.invoke(modFile);
                    if (modsObj instanceof List<?> mods) {
                        for (Object modInfo : mods) {
                            if (modInfo != null) {
                                Object id = modInfo.getClass().getMethod("getModId").invoke(modInfo);
                                if (modId.equals(id)) {
                                    Object ver = modInfo.getClass().getMethod("getVersion").invoke(modInfo);
                                    if (ver != null) {
                                        return ver.toString();
                                    }
                                }
                            }
                        }
                    }
                    Object vs = modFile.getClass().getMethod("versionString").invoke(modFile);
                    if (vs != null) {
                        return vs.toString();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static boolean evaluateRuleForTest(
            String mixinClassName,
            TickRustStartupConfig cfg,
            Set<String> presentMods,
            Set<String> presentClasses
    ) {
        return evaluateRuleForTest(
                mixinClassName,
                cfg,
                presentMods,
                presentClasses,
                rule -> LithiumCompatProbe.isRuleEnabled(rule, presentMods.contains("lithium"))
        );
    }

    public static boolean evaluateRuleForTest(
            String mixinClassName,
            TickRustStartupConfig cfg,
            Set<String> presentMods,
            Set<String> presentClasses,
            Predicate<String> lithiumRuleEnabled
    ) {
        Rule rule = MIXIN_RULES.get(mixinClassName);
        MixinReport report = evaluateRule(
                mixinClassName,
                rule,
                cfg,
                presentMods::contains,
                presentClasses::contains,
                lithiumRuleEnabled
        );
        return report.decision() == MixinDecision.APPLIED;
    }

    static boolean isModPresentEarly(String modId) {
        try {
            Class<?> loadingModList = Class.forName("net.neoforged.fml.loading.LoadingModList");
            Object instance = loadingModList.getMethod("get").invoke(null);
            if (instance != null) {
                Object modFile = loadingModList.getMethod("getModFileById", String.class).invoke(instance, modId);
                return modFile != null;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean classResourceExists(String className) {
        String resource = className.replace('.', '/') + ".class";
        try (InputStream is = MixinService.getService().getResourceAsStream(resource)) {
            if (is != null) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        ClassLoader cl = TickRustMixinPlugin.class.getClassLoader();
        return cl != null && cl.getResource(resource) != null;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
