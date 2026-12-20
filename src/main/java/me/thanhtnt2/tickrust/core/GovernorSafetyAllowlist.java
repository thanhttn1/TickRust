package me.thanhtnt2.tickrust.core;

import me.thanhtnt2.tickrust.config.RuntimeFlags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ambient.AmbientCreature;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.ConduitBlockEntity;
import net.minecraft.world.level.block.entity.CrafterBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.SculkSensorBlockEntity;
import net.minecraft.world.level.block.entity.SculkShriekerBlockEntity;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.neoforged.neoforge.entity.PartEntity;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class GovernorSafetyAllowlist {
    public static final byte TIER_0_PROTECTED = 0;
    public static final byte TIER_2_STANDARD = 2;
    public static final byte TIER_3_LOW_PRIORITY = 3;

    private static final String[] TIER0_BE_PACKAGE_PREFIXES = new String[]{
            "com.hbm.tileentity.machine.rbmk.",
            "com.hbm.tileentity.machine.fusion.",
            "com.hbm.tileentity.machine.dfc.",
            "com.hbm.tileentity.machine.pile.",
            "com.hbm.tileentity.bomb.",
            "mekanism.generators.common.tile.fission.",
            "mekanism.generators.common.tile.fusion.",
            "mekanism.generators.common.tile.turbine.",
            "mekanism.common.tile.multiblock.",
            "fr.iglee42.evolvedmekanism.multiblock.apt.",
            "com.nred.nuclearcraft.block_entity.fission.",
            "com.nred.nuclearcraft.block_entity.hx.",
            "com.nred.nuclearcraft.block_entity.turbine.",
            "com.brandon3055.draconicevolution.blocks.reactor.tileentity.",
            "net.nuclearteam.createnuclear.content.multiblock.",
            "appeng.blockentity.crafting.",
            "appeng.blockentity.spatial.",
            "com.project.explosive.",
            "com.gregtechceu.gtceu.api.machine.steam.",
            "me.desht.pneumaticcraft.common.block.entity.",
            "igentuman.nc.block.fission.",
            "igentuman.nc.block.fusion.",
            "igentuman.nc.block.turbine.",
            "com.enderio.enderio.content.conduits."
    };

    private static final Set<String> TIER0_BE_EXACT_CLASSES = Set.of(
            "com.hbm.tileentity.machine.TileEntityReactorZirnox",
            "com.hbm.tileentity.machine.TileEntityReactorResearch",
            "com.hbm.tileentity.machine.TileEntityMachineReactorBreeding",
            "com.hbm.tileentity.machine.TileEntityWatz",
            "com.hbm.tileentity.machine.TileEntityWatzPump",
            "com.hbm.tileentity.machine.TileEntityPWRController",
            "com.hbm.tileentity.machine.TileEntityBlockPWR",
            "com.hbm.tileentity.machine.TileEntityICF",
            "com.hbm.tileentity.machine.TileEntityICFController",
            "com.hbm.tileentity.machine.TileEntityICFStruct",
            "com.hbm.tileentity.machine.TileEntityHeatBoiler",
            "com.hbm.tileentity.machine.TileEntityHeatBoilerIndustrial",
            "com.hbm.tileentity.machine.TileEntitySolarBoiler",
            "com.hbm.tileentity.machine.TileEntityMachineLargeTurbine",
            "com.hbm.tileentity.machine.TileEntityMachineIndustrialTurbine",
            "com.hbm.tileentity.machine.TileEntityMachineTurbineGas",
            "com.hbm.tileentity.machine.TileEntityRadSensor",
            "com.hbm.tileentity.machine.TileEntityLaunchpadLambda",
            "com.hbm.tileentity.machine.TileEntityLaunchpadSoyuz",
            "com.hbm.tileentity.machine.TileEntitySoyuzLauncher",
            "com.hbm.tileentity.TileEntityVolcanoCore",
            "com.hbm.tileentity.machine.struct.TileEntityFusionTorusStruct",
            "com.hbm.tileentity.machine.struct.TileEntityWatzStruct",
            "com.ntmspace.tileentity.dyson.TileEntityDysonLauncher",
            "com.ntmspace.tileentity.rocket.TileEntityLaunchPadRocket",
            "com.ntmspace.tileentity.station.TileEntityOrbitalStationLauncher",
            "com.ntmspace.tileentity.war.TileEntityMachineWarController",
            "mekanism.common.tile.machine.TileEntityFuelwoodHeater",
            "mekanism.common.tile.machine.TileEntitySolarNeutronActivator",
            "com.nred.nuclearcraft.block_entity.radiation.RadiationScrubberEntity",
            "com.nred.nuclearcraft.block_entity.machine.DecayPoolControllerEntity",
            "com.brandon3055.draconicevolution.blocks.tileentity.TileEnergyCore",
            "com.brandon3055.draconicevolution.blocks.tileentity.TileEnergyCoreStabilizer",
            "com.brandon3055.draconicevolution.blocks.tileentity.TileFusionCraftingCore",
            "com.brandon3055.draconicevolution.blocks.tileentity.TileFusionCraftingInjector",
            "aztech.modern_industrialization.machines.blockentities.multiblocks.NuclearReactorMultiblockBlockEntity",
            "aztech.modern_industrialization.machines.blockentities.multiblocks.FusionReactorBlockEntity",
            "aztech.modern_industrialization.machines.blockentities.multiblocks.SteamBoilerMultiblockBlockEntity",
            "aztech.modern_industrialization.machines.blockentities.BoilerMachineBlockEntity",
            "aztech.modern_industrialization.machines.blockentities.hatches.NuclearHatch",
            "earth.terrarium.adastra.common.blockentities.machines.OxygenDistributorBlockEntity",
            "appeng.blockentity.networking.ControllerBlockEntity",
            "com.refinedmods.refinedstorage.common.controller.ControllerBlockEntity"
    );

    private static final String[] TIER0_KEYWORDS = new String[]{
            "reactor", "rbmk", "zirnox", "watz", "fission", "fusion",
            "turbine", "boiler", "nuke", "bomb", "meltdown",
            "oxygen_distributor", "controller", "explosive",
            "pump", "coolant", "pipe", "tube", "cable", "conductor",
            "waste", "pylon", "ams", "condenser", "cooling", "heatexchanger",
            "radar", "turret", "launchpad", "fluid_tank", "blaze_burner",
            "kinetic", "cable_bus", "energy_acceptor", "quantum",
            "oxygen", "cryo", "gravity_normalizer", "chunkloader",
            "largeboilermachine", "nuclear_bomb", "nuclear_explosion", "conduit"
    };

    private static final String[] NTMSPACE_SAFETY_KEYWORDS = new String[]{
            "atmosphere", "vent", "oxygen", "seal", "airlock", "dyson", "rocket", "launcher", "station", "war"
    };

    private static final String[] TIER0_ENTITY_KEYWORDS = new String[]{
            "boss", "dragon", "wither", "warden", "nuke", "bomb", "tnt", "missile", "rocket", "explosive",
            "contraption", "carriage_contraption", "lander",
            "wroughtnaut", "frostmaw", "sieger", "pumpkinhead", "naga", "umvuthi",
            "nuclear_bomb", "nuclear_explosion", "luxtructosaurus", "tremorzilla", "hullbreaker", "forsaken", "magnetron"
    };

    private static final ConcurrentHashMap<BlockEntityType<?>, Byte> BE_TYPE_CACHE = new ConcurrentHashMap<>(128);
    private static final ConcurrentHashMap<EntityType<?>, Byte> ENTITY_TYPE_CACHE = new ConcurrentHashMap<>(128);
    private static volatile int cachedCustomVersion = -1;

    private GovernorSafetyAllowlist() {
    }

    public static void clearCaches() {
        BE_TYPE_CACHE.clear();
        ENTITY_TYPE_CACHE.clear();
        cachedCustomVersion = -1;
    }

    public static byte classifyBlockEntity(ServerLevel level, BlockEntity be) {
        if (be == null || be.isRemoved()) {
            return TIER_0_PROTECTED;
        }
        if (be instanceof PistonMovingBlockEntity
                || be instanceof BeaconBlockEntity
                || be instanceof ConduitBlockEntity
                || be instanceof HopperBlockEntity
                || be instanceof CrafterBlockEntity
                || be instanceof SculkSensorBlockEntity
                || be instanceof SculkShriekerBlockEntity) {
            return TIER_0_PROTECTED;
        }
        syncCacheVersion();
        BlockEntityType<?> type = be.getType();
        Byte cached = BE_TYPE_CACHE.get(type);
        byte staticTier;
        if (cached != null) {
            staticTier = cached;
        } else {
            ResourceLocation key = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type);
            String regId = key != null ? key.toString() : "";
            String clsName = be.getClass().getName();
            staticTier = isProtectedBlockEntityClassOrId(clsName, regId) ? TIER_0_PROTECTED : TIER_2_STANDARD;
            BE_TYPE_CACHE.put(type, staticTier);
        }
        if (staticTier == TIER_0_PROTECTED) {
            return TIER_0_PROTECTED;
        }
        List<ServerPlayer> players = level.players();
        if (!players.isEmpty()) {
            int radius = RuntimeFlags.getGovernorClosePlayerRadius();
            double closeSq = (double) radius * (double) radius;
            BlockPos pos = be.getBlockPos();
            double bx = pos.getX() + 0.5;
            double by = pos.getY() + 0.5;
            double bz = pos.getZ() + 0.5;
            double minSq = Double.MAX_VALUE;
            for (int i = 0, len = players.size(); i < len; i++) {
                ServerPlayer sp = players.get(i);
                double dx = sp.getX() - bx;
                double dy = sp.getY() - by;
                double dz = sp.getZ() - bz;
                double dSq = dx * dx + dy * dy + dz * dz;
                if (dSq <= closeSq) {
                    return TIER_0_PROTECTED;
                }
                if (dSq < minSq) {
                    minSq = dSq;
                }
            }
            if (minSq > 64.0 * 64.0) {
                return TIER_3_LOW_PRIORITY;
            }
        } else {
            return TIER_3_LOW_PRIORITY;
        }
        return staticTier;
    }

    public static byte classifyEntity(ServerLevel level, Entity entity) {
        if (entity == null || entity.isRemoved()) {
            return TIER_0_PROTECTED;
        }
        if (entity instanceof Player
                || entity instanceof Projectile
                || entity instanceof PrimedTnt
                || entity instanceof AbstractMinecart
                || entity instanceof Boat
                || entity instanceof FallingBlockEntity
                || entity instanceof LightningBolt
                || entity instanceof EndCrystal
                || entity instanceof ElderGuardian
                || entity instanceof EnderDragon
                || entity instanceof WitherBoss
                || entity instanceof Warden
                || entity instanceof AbstractVillager
                || entity instanceof IronGolem
                || entity instanceof PartEntity<?>
                || (entity instanceof TamableAnimal tamable && tamable.isTame())
                || (entity instanceof AbstractHorse horse && horse.isTamed())) {
            return TIER_0_PROTECTED;
        }
        if (entity.hasCustomName() || entity.isVehicle()) {
            if (entity.hasCustomName()) {
                return TIER_0_PROTECTED;
            }
            List<Entity> passengers = entity.getPassengers();
            for (int i = 0, len = passengers.size(); i < len; i++) {
                if (passengers.get(i) instanceof Player) {
                    return TIER_0_PROTECTED;
                }
            }
        }
        if (entity instanceof Mob mob && mob.isLeashed()) {
            return TIER_0_PROTECTED;
        }

        syncCacheVersion();
        EntityType<?> type = entity.getType();
        Byte cached = ENTITY_TYPE_CACHE.get(type);
        byte staticTier;
        if (cached != null) {
            staticTier = cached;
        } else {
            ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(type);
            String regId = key != null ? key.toString() : "";
            String clsName = entity.getClass().getName();
            if (isProtectedEntityClassOrId(clsName, regId)) {
                staticTier = TIER_0_PROTECTED;
            } else if (entity instanceof AmbientCreature || entity instanceof Animal) {
                staticTier = TIER_3_LOW_PRIORITY;
            } else {
                staticTier = TIER_2_STANDARD;
            }
            ENTITY_TYPE_CACHE.put(type, staticTier);
        }
        if (staticTier == TIER_0_PROTECTED) {
            return TIER_0_PROTECTED;
        }

        List<ServerPlayer> players = level.players();
        if (!players.isEmpty()) {
            int radius = RuntimeFlags.getGovernorClosePlayerRadius();
            double closeSq = (double) radius * (double) radius;
            double ex = entity.getX();
            double ey = entity.getY();
            double ez = entity.getZ();
            double minSq = Double.MAX_VALUE;
            for (int i = 0, len = players.size(); i < len; i++) {
                ServerPlayer sp = players.get(i);
                double dx = sp.getX() - ex;
                double dy = sp.getY() - ey;
                double dz = sp.getZ() - ez;
                double dSq = dx * dx + dy * dy + dz * dz;
                if (dSq <= closeSq) {
                    return TIER_0_PROTECTED;
                }
                if (dSq < minSq) {
                    minSq = dSq;
                }
            }
            if ((entity instanceof ItemEntity || entity instanceof ExperienceOrb) && minSq <= 16.0 * 16.0) {
                return TIER_0_PROTECTED;
            }
            if (minSq > 48.0 * 48.0) {
                return TIER_3_LOW_PRIORITY;
            }
        } else {
            return TIER_3_LOW_PRIORITY;
        }
        return staticTier;
    }

    public static boolean isProtectedBlockEntityClassOrId(String className, String registryId) {
        String cls = className == null ? "" : className;
        String reg = registryId == null ? "" : registryId;
        if (TIER0_BE_EXACT_CLASSES.contains(cls)) {
            return true;
        }
        for (int i = 0; i < TIER0_BE_PACKAGE_PREFIXES.length; i++) {
            if (cls.startsWith(TIER0_BE_PACKAGE_PREFIXES[i])) {
                return true;
            }
        }
        String clsLower = cls.toLowerCase(Locale.ROOT);
        String regLower = reg.toLowerCase(Locale.ROOT);
        if (regLower.startsWith("projectexplosive:")) {
            return true;
        }
        if (cls.startsWith("com.ntmspace.tileentity.")) {
            for (int i = 0; i < NTMSPACE_SAFETY_KEYWORDS.length; i++) {
                String kw = NTMSPACE_SAFETY_KEYWORDS[i];
                if (clsLower.contains(kw) || regLower.contains(kw)) {
                    return true;
                }
            }
        }
        for (int i = 0; i < TIER0_KEYWORDS.length; i++) {
            String kw = TIER0_KEYWORDS[i];
            if (clsLower.contains(kw) || regLower.contains(kw)) {
                return true;
            }
        }
        return matchesCustomAllowlist(clsLower, regLower);
    }

    public static boolean isProtectedEntityClassOrId(String className, String registryId) {
        String clsLower = className == null ? "" : className.toLowerCase(Locale.ROOT);
        String regLower = registryId == null ? "" : registryId.toLowerCase(Locale.ROOT);
        if (clsLower.startsWith("com.project.explosive.") || regLower.startsWith("projectexplosive:")) {
            return true;
        }
        for (int i = 0; i < TIER0_ENTITY_KEYWORDS.length; i++) {
            String kw = TIER0_ENTITY_KEYWORDS[i];
            if (clsLower.contains(kw) || regLower.contains(kw)) {
                return true;
            }
        }
        return matchesCustomAllowlist(clsLower, regLower);
    }

    private static boolean matchesCustomAllowlist(String clsLower, String regLower) {
        String[] custom = RuntimeFlags.getGovernorCustomAllowlist();
        for (int i = 0; i < custom.length; i++) {
            String entry = custom[i];
            if (!entry.isEmpty() && (clsLower.contains(entry) || regLower.contains(entry))) {
                return true;
            }
        }
        return false;
    }

    private static void syncCacheVersion() {
        int ver = RuntimeFlags.getGovernorAllowlistVersion();
        if (cachedCustomVersion != ver) {
            cachedCustomVersion = ver;
            BE_TYPE_CACHE.clear();
            ENTITY_TYPE_CACHE.clear();
        }
    }
}
