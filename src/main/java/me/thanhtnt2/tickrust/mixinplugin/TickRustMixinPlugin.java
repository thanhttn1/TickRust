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
            String requiredTargetClass,
            String requiredModId,
            String standDownIfModLoaded,
            String standDownIfClassExists
    ) {
    }

    private record EcosystemDef(String modId, String displayName, String note) {
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("TickRust/MixinPlugin");
    private static final String MIXIN_PREFIX = "me.thanhtnt2.tickrust.mixin.";

    private static final Map<String, Rule> MIXIN_RULES = new LinkedHashMap<>();
    private static final Map<String, MixinReport> LIVE_REPORTS = new LinkedHashMap<>();

    private static final List<EcosystemDef> ECOSYSTEM_MODS = List.of(
            new EcosystemDef("forgerust", "ForgeRust", "Cold chunk sections respected; safe @Inject seams"),
            new EcosystemDef("modernfix", "ModernFix", "0 collisions"),
            new EcosystemDef("ferritecore", "FerriteCore", "0 collisions"),
            new EcosystemDef("sodium", "Sodium", "Client-only; 0 collisions"),
            new EcosystemDef("jasione", "Jasione", "Zero Enum.values() in Mixins"),
            new EcosystemDef("lithium", "Lithium", "HEAD @Inject seams; PoiManager/Brain untouched"),
            new EcosystemDef("servercore", "ServerCore", "Respects merge radius; watch overlap if Governor ON"),
            new EcosystemDef("createadvancedoptimization", "Create Advanced Optimization", "24 patched Create classes avoided"),
            new EcosystemDef("fluidcompat", "FluidCompat", "0 collisions"),
            new EcosystemDef("industrialization_overdrive", "Industrialization Overdrive", "MI CrafterComponent untouched"),
            new EcosystemDef("collections_of_optimizations", "Collections of Optimizations", "Auto stand-down on BiC Animation & AdAstra Gravity"),
            new EcosystemDef("immersive_optimization", "Immersive Optimization", "Watch overlap if Governor ON"),
            new EcosystemDef("clumps", "Clumps", "Auto stand-down on Core XP Orb Merge"),
            new EcosystemDef("krypton_fnp", "Krypton FNP", "Netty compression untouched"),
            new EcosystemDef("fluidlogged", "FluidLogged", "Auto stand-down on FlowingFluids tick fast-path"),
            new EcosystemDef("invasiveopts", "InvasiveOpts", "0 collisions"),
            new EcosystemDef("myuniversaltweaks", "MyUniversalTweaks", "Disjoint HBM hooks; RadiationTakeover checked in diag"),
            new EcosystemDef("adaptive_performance_tweaks", "Adaptive Performance Tweaks", "0 collisions"),
            new EcosystemDef("nuclearradiationcompatibility", "NR Compatibility", "4 NR mixins avoided"),
            new EcosystemDef("regrowthcompat", "RegrowthCompat", "Disjoint ActionCoordinator HEAD guard")
    );

    static {
        registerCore("core.CoreLevelChunkSyncMixin", null);
        registerCore("core.PathFinderMixin", TickRustModuleId.CORE_ASTAR_PATHFINDING);
        registerCore("core.LivingEntityPushMixin", TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH);
        registerCore("core.NearestLivingEntitySensorMixin", TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH);
        registerCore("core.ItemEntityMergeMixin", TickRustModuleId.CORE_ITEM_XP_MERGE);
        registerCore("core.ExperienceOrbMergeMixin", TickRustModuleId.CORE_ITEM_XP_MERGE, "clumps");
        registerCore("core.SensingMixin", TickRustModuleId.CORE_SYMMETRIC_LOS);
        registerCore("core.LivingEntityLosMixin", TickRustModuleId.CORE_SYMMETRIC_LOS);
        registerCore("core.ChunkMapTrackerMixin", TickRustModuleId.CORE_TRACKER_DIFF);
        registerCore("core.ServerEntityCoalesceMixin", TickRustModuleId.CORE_TRACKER_DIFF);
        registerCore("core.LevelTickBlockEntitiesClusterMixin", TickRustModuleId.CORE_CHUNK_CLUSTER_BE);
        registerCore("core.CoreBlockEntityProfilerMixin", TickRustModuleId.CORE_CHUNK_CLUSTER_BE);
        registerCore("core.ExplosionDdaMixin", TickRustModuleId.CORE_EXPLOSION_DDA);
        registerCore("core.CollectingNeighborUpdaterMixin", TickRustModuleId.CORE_NEIGHBOR_COALESCER);
        registerCore("core.PotentialCalculatorMixin", TickRustModuleId.CORE_POTENTIAL_SIMD);
        registerCore("core.GovernorBlockEntityMixin", TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR);
        registerCore("core.GovernorEntityMixin", TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR);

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
        registerCompat("compat.create.ChuteBlockEntityMixin", TickRustModuleId.COMPAT_CREATE,
                "com.simibubi.create.content.logistics.chute.ChuteBlockEntity", "create", null, null);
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
        registerCompat("compat.mobs.VillagerGuardDutyMixin", TickRustModuleId.COMPAT_VILLAGER_GUARD_GUNNERS,
                "com.gamergaming.villagerguardgunners.ai.GuardAutomaticDutyMovementGoal", "villagerguardgunners", null, null);
        registerCompat("compat.mobs.MowziesServerEventMixin", TickRustModuleId.COMPAT_MISC_IDLE_GUARDS,
                "com.bobmowzie.mowziesmobs.server.ServerEventHandler", "mowziesmobs", null, null);
        registerCompat("compat.mobs.DivineRpgTickerMixin", TickRustModuleId.COMPAT_MISC_IDLE_GUARDS,
                "divinerpg.events.Ticker", "divinerpg", null, null);
        registerCompat("compat.mobs.RagdollImpactMixin", TickRustModuleId.COMPAT_MISC_IDLE_GUARDS,
                "dev.leo.ragdollreactions.physics.MobImpactReactionHandler", "ragdoll_reactions", null, null);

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

    private static void registerCore(String suffix, TickRustModuleId module) {
        MIXIN_RULES.put(MIXIN_PREFIX + suffix, new Rule(module, null, null, null, null));
    }

    private static void registerCore(String suffix, TickRustModuleId module, String standDownIfModLoaded) {
        MIXIN_RULES.put(MIXIN_PREFIX + suffix, new Rule(module, null, null, standDownIfModLoaded, null));
    }

    private static void registerCompat(
            String suffix,
            TickRustModuleId module,
            String requiredTargetClass,
            String requiredModId,
            String standDownIfModLoaded,
            String standDownIfClassExists
    ) {
        MIXIN_RULES.put(
                MIXIN_PREFIX + suffix,
                new Rule(module, requiredTargetClass, requiredModId, standDownIfModLoaded, standDownIfClassExists)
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
        String shortName = shortenMixinName(mixinClassName);
        if (!cfg.isMasterEnabled()) {
            recordReport(mixinClassName, new MixinReport(
                    shortName, rule == null ? null : rule.module(), rule == null ? null : rule.requiredModId(),
                    MixinDecision.DISABLED_STARTUP, "master disabled"));
            return false;
        }
        if (rule == null) {
            recordReport(mixinClassName, new MixinReport(shortName, null, null, MixinDecision.APPLIED, ""));
            return true;
        }
        if (rule.module() != null && !cfg.isModuleMixinEnabled(rule.module())) {
            recordReport(mixinClassName, new MixinReport(
                    shortName, rule.module(), rule.requiredModId(),
                    MixinDecision.DISABLED_STARTUP, "disabled in tickrust-startup.toml"));
            if (logDebug) {
                LOGGER.info("[TickRust] Mixin {} skipped (startup disabled: {}).", shortName, rule.module().key());
            }
            return false;
        }
        if (rule.requiredModId() != null && !isModPresentEarly(rule.requiredModId())) {
            recordReport(mixinClassName, new MixinReport(
                    shortName, rule.module(), rule.requiredModId(),
                    MixinDecision.MISSING_MOD, "mod not loaded: " + rule.requiredModId()));
            return false;
        }
        if (rule.standDownIfModLoaded() != null && isModPresentEarly(rule.standDownIfModLoaded())) {
            String detail = "stood down for " + rule.standDownIfModLoaded();
            recordReport(mixinClassName, new MixinReport(
                    shortName, rule.module(), rule.requiredModId(),
                    MixinDecision.STOOD_DOWN, detail));
            if (logDebug) {
                LOGGER.info("[TickRust] Mixin {} stood down ({}).", shortName, detail);
            }
            return false;
        }
        if (rule.standDownIfClassExists() != null && classResourceExists(rule.standDownIfClassExists())) {
            String detail = "stood down for class " + rule.standDownIfClassExists();
            recordReport(mixinClassName, new MixinReport(
                    shortName, rule.module(), rule.requiredModId(),
                    MixinDecision.STOOD_DOWN, detail));
            if (logDebug) {
                LOGGER.info("[TickRust] Mixin {} stood down ({}).", shortName, detail);
            }
            return false;
        }
        if (rule.requiredTargetClass() != null && !classResourceExists(rule.requiredTargetClass())) {
            recordReport(mixinClassName, new MixinReport(
                    shortName, rule.module(), rule.requiredModId(),
                    MixinDecision.MISSING_MOD, "target class absent"));
            if (logDebug) {
                LOGGER.info("[TickRust] Mixin {} skipped (target class absent: {}).", shortName, rule.requiredTargetClass());
            }
            return false;
        }
        recordReport(mixinClassName, new MixinReport(
                shortName, rule.module(), rule.requiredModId(),
                MixinDecision.APPLIED, ""));
        if (cfg.getLogLevel() == TickRustLogLevel.VERBOSE) {
            LOGGER.info("[TickRust] Mixin {} applied -> {}.", shortName, targetClassName);
        }
        return true;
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
            Rule r = entry.getValue();
            String shortName = shortenMixinName(entry.getKey());
            if (!cfg.isMasterEnabled()) {
                fallback.add(new MixinReport(shortName, r.module(), r.requiredModId(),
                        MixinDecision.DISABLED_STARTUP, "master disabled"));
            } else if (r.module() != null && !cfg.isModuleMixinEnabled(r.module())) {
                fallback.add(new MixinReport(shortName, r.module(), r.requiredModId(),
                        MixinDecision.DISABLED_STARTUP, "disabled in tickrust-startup.toml"));
            } else if (r.requiredModId() != null && !isModPresentEarly(r.requiredModId())) {
                fallback.add(new MixinReport(shortName, r.module(), r.requiredModId(),
                        MixinDecision.MISSING_MOD, "mod not loaded: " + r.requiredModId()));
            } else if (r.standDownIfModLoaded() != null && isModPresentEarly(r.standDownIfModLoaded())) {
                fallback.add(new MixinReport(shortName, r.module(), r.requiredModId(),
                        MixinDecision.STOOD_DOWN, "stood down for " + r.standDownIfModLoaded()));
            } else {
                fallback.add(new MixinReport(shortName, r.module(), r.requiredModId(),
                        MixinDecision.APPLIED, ""));
            }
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
        if (!cfg.isMasterEnabled()) {
            return false;
        }
        Rule rule = MIXIN_RULES.get(mixinClassName);
        if (rule == null) {
            return true;
        }
        if (rule.module() != null && !cfg.isModuleMixinEnabled(rule.module())) {
            return false;
        }
        if (rule.requiredModId() != null && !presentMods.contains(rule.requiredModId())) {
            return false;
        }
        if (rule.standDownIfModLoaded() != null && presentMods.contains(rule.standDownIfModLoaded())) {
            return false;
        }
        if (rule.standDownIfClassExists() != null && presentClasses.contains(rule.standDownIfClassExists())) {
            return false;
        }
        if (rule.requiredTargetClass() != null && !presentClasses.contains(rule.requiredTargetClass())) {
            return false;
        }
        return true;
    }

    private static boolean isModPresentEarly(String modId) {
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
