package me.thanhtnt2.tickrust.mixinplugin;

import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.config.TickRustStartupConfig;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;

import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

// kept outside mixin.*: SpongePowered forbids non-mixin/inner classes there
public final class TickRustMixinPlugin implements IMixinConfigPlugin {
    private static final Logger LOGGER = LoggerFactory.getLogger("TickRust/MixinPlugin");

    private static final Map<String, Rule> MIXIN_RULES = new HashMap<>();

    private record Rule(
            TickRustModuleId module,
            String requiredTargetClass,
            String requiredModId,
            String standDownIfModLoaded,
            String standDownIfClassExists
    ) {
    }

    static {
        registerCore("core.PathFinderMixin", TickRustModuleId.CORE_ASTAR_PATHFINDING);
        registerCore("core.LivingEntityPushMixin", TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH);
        registerCore("core.NearestLivingEntitySensorMixin", TickRustModuleId.CORE_ENTITY_SPATIAL_PUSH);
        registerCore("core.SensingMixin", TickRustModuleId.CORE_SYMMETRIC_LOS);
        registerCore("core.ChunkMapTrackerMixin", TickRustModuleId.CORE_TRACKER_DIFF);
        registerCore("core.LevelTickBlockEntitiesClusterMixin", TickRustModuleId.CORE_CHUNK_CLUSTER_BE);
        registerCore("core.ExplosionDdaMixin", TickRustModuleId.CORE_EXPLOSION_DDA);
        registerCore("core.CollectingNeighborUpdaterMixin", TickRustModuleId.CORE_NEIGHBOR_COALESCER);
        registerCore("core.PotentialCalculatorMixin", TickRustModuleId.CORE_POTENTIAL_SIMD);

        registerCompat("compat.hbm.TileEntityLoadedBaseMixin", TickRustModuleId.HBM_IDLE_SYNC_AND_PACK,
                "com.hbm.tileentity.TileEntityLoadedBase", "hbm", null, null);
        registerCompat("compat.hbm.GolemAttributesMixin", TickRustModuleId.HBM_IDLE_SYNC_AND_PACK,
                "dev.golem.core.world.Attributes", "golemcore", null, null);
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
        registerCompat("compat.adpother.AdPotherWorldDataMixin", TickRustModuleId.COMPAT_ADPOTHER_AND_SMOG,
                "com.endertech.minecraft.mods.adpother.pollution.WorldData", "adpother", null, null);
        registerCompat("compat.adpother.AdPotherChunkEventsMixin", TickRustModuleId.COMPAT_ADPOTHER_AND_SMOG,
                "com.endertech.minecraft.mods.adpother.events.ChunkEvents", "adpother", null, null);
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
                null, "flowing_fluids", null, null);
        registerCompat("compat.flowingfluids.FFLevelChunkSyncMixin", TickRustModuleId.COMPAT_FLOWING_FLUIDS,
                null, "flowing_fluids", null, null);
        registerCompat("compat.flowingfluids.CreateFluidContactMixin", TickRustModuleId.COMPAT_FLOWING_FLUIDS,
                "com.adonis.fluid.handler.FluidContactEffectHandler", "fluid", null, null);
        registerCompat("compat.create.AirCurrentMixin", TickRustModuleId.COMPAT_CREATE_AND_SABLE,
                "com.simibubi.create.content.kinetics.fan.AirCurrent", "create", null, null);
        registerCompat("compat.create.ChuteBlockEntityMixin", TickRustModuleId.COMPAT_CREATE_AND_SABLE,
                "com.simibubi.create.content.logistics.chute.ChuteBlockEntity", "create", null, null);
        registerCompat("compat.create.ContinuousObbColliderMixin", TickRustModuleId.COMPAT_CREATE_AND_SABLE,
                "com.simibubi.create.foundation.collision.ContinuousOBBCollider", "create", null, null);
        registerCompat("compat.create.OxidationPropertiesMixin", TickRustModuleId.COMPAT_CREATE_AND_SABLE,
                "dev.mrmulle.createoxidized.OxidationProperties", "createoxidized", null, null);
        registerCompat("compat.sable.SubLevelEntityCollisionMixin", TickRustModuleId.COMPAT_CREATE_AND_SABLE,
                "dev.ryanhcode.sable.sublevel.entity_collision.SubLevelEntityCollision", "sable", null, null);
        registerCompat("compat.sable.SubLevelPhysicsSystemMixin", TickRustModuleId.COMPAT_CREATE_AND_SABLE,
                "dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem", "sable", null, null);
        registerCompat("compat.sable.SubLevelInclusiveLevelEntityGetterMixin", TickRustModuleId.COMPAT_CREATE_AND_SABLE,
                "dev.ryanhcode.sable.util.SubLevelInclusiveLevelEntityGetter", "sable", null, null);
        registerCompat("compat.sable.ActiveSableCompanionMixin", TickRustModuleId.COMPAT_CREATE_AND_SABLE,
                "dev.ryanhcode.sable.ActiveSableCompanion", "sable", null, null);
        registerCompat("compat.sable.RapierPhysicsPipelineMixin", TickRustModuleId.COMPAT_CREATE_AND_SABLE,
                "dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline", "sable", null, null);
        registerCompat("compat.sable.RapierBoxHandleMixin", TickRustModuleId.COMPAT_CREATE_AND_SABLE,
                "dev.ryanhcode.sable.physics.impl.rapier.box.RapierBoxHandle", "sable", null, null);
        registerCompat("compat.sable.RapierRopeHandleMixin", TickRustModuleId.COMPAT_CREATE_AND_SABLE,
                "dev.ryanhcode.sable.physics.impl.rapier.rope.RapierRopeHandle", "sable", null, null);
        registerCompat("compat.sable.MobRagdollSourceRecoveryMixin", TickRustModuleId.COMPAT_CREATE_AND_SABLE,
                "dev.leo.sableplayerragdoll.mob.MobRagdollSourceRecovery", "sable_player_ragdoll", null, null);

        registerCompat("compat.mobs.BornInChaosAnimationMixin", TickRustModuleId.COMPAT_BORN_IN_CHAOS,
                "net.mcreator.borninchaosv.init.EntityAnimationFactory", "born_in_chaos_v1", null, null);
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
                "earth.terrarium.adastra.common.systems.GravityApiImpl", "ad_astra", null, null);
        registerCompat("compat.industrial.XNetEnergyChannelMixin", TickRustModuleId.COMPAT_XNET,
                "mcjty.xnet.apiimpl.energy.EnergyChannelSettings", "xnet", null, null);
        registerCompat("compat.industrial.NuclearCraftHxMixin", TickRustModuleId.COMPAT_NUCLEARCRAFT,
                "com.nred.nuclearcraft.multiblock.hx.HeatExchangerLogic", "nuclearcraftneohaul", null, null);
    }

    private static void registerCore(String suffix, TickRustModuleId module) {
        MIXIN_RULES.put("me.thanhtnt2.tickrust.mixin." + suffix, new Rule(module, null, null, null, null));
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
                "me.thanhtnt2.tickrust.mixin." + suffix,
                new Rule(module, requiredTargetClass, requiredModId, standDownIfModLoaded, standDownIfClassExists)
        );
    }

    @Override
    public void onLoad(String mixinPackage) {
        TickRustStartupConfig cfg = TickRustStartupConfig.get();
        boolean forgeRustLoaded = isModPresentEarly("forgerust");
        boolean jasioneLoaded = isModPresentEarly("jasione");
        boolean lithiumLoaded = isModPresentEarly("lithium");
        boolean createAdvOptLoaded = isModPresentEarly("createadvancedoptimization");
        LOGGER.info("[TickRust] MixinPlugin loaded (master={}, ForgeRust={}, Jasione={}, Lithium={}, CreateAdvOpt={}).",
                cfg.isMasterEnabled(), forgeRustLoaded, jasioneLoaded, lithiumLoaded, createAdvOptLoaded);
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        TickRustStartupConfig cfg = TickRustStartupConfig.get();
        if (!cfg.isMasterEnabled()) {
            return false;
        }
        Rule rule = MIXIN_RULES.get(mixinClassName);
        if (rule == null) {
            return true;
        }
        if (!cfg.isModuleMixinEnabled(rule.module())) {
            return false;
        }
        if (rule.requiredModId() != null && !isModPresentEarly(rule.requiredModId())) {
            return false;
        }
        if (rule.standDownIfModLoaded() != null && isModPresentEarly(rule.standDownIfModLoaded())) {
            return false;
        }
        if (rule.standDownIfClassExists() != null && classResourceExists(rule.standDownIfClassExists())) {
            return false;
        }
        if (rule.requiredTargetClass() != null && !classResourceExists(rule.requiredTargetClass())) {
            return false;
        }
        return true;
    }

    public static Set<String> registeredMixins() {
        return java.util.Collections.unmodifiableSet(MIXIN_RULES.keySet());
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
        if (!cfg.isModuleMixinEnabled(rule.module())) {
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
