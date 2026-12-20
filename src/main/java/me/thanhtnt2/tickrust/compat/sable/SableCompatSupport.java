package me.thanhtnt2.tickrust.compat.sable;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.block.BlockWithSubLevelCollisionCallback;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.physics.config.block_properties.PhysicsBlockPropertyHelper;
import dev.ryanhcode.sable.physics.impl.rapier.box.RapierBoxHandle;
import dev.ryanhcode.sable.physics.impl.rapier.rope.RapierRopeHandle;
import dev.ryanhcode.sable.sublevel.system.ticket.PhysicsChunkTicketManager;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

final class SableCompatSupport {
    private static final int MAX_LIQUID_CACHE = 4096;
    private static final ConcurrentHashMap<BlockState, LiquidSig> LIQUID_SIG_CACHE = new ConcurrentHashMap<>(64);
    private static final MethodHandle PHYSICS_CHUNKS_GETTER = resolvePhysicsChunksGetter();

    static {
        SableIdleCaches.registerLiquidCacheClearer(LIQUID_SIG_CACHE::clear);
    }

    private SableCompatSupport() {
    }

    private static MethodHandle resolvePhysicsChunksGetter() {
        try {
            Field f = PhysicsChunkTicketManager.class.getDeclaredField("physicsChunks");
            f.setAccessible(true);
            return MethodHandles.lookup()
                    .unreflectGetter(f)
                    .asType(MethodType.methodType(Map.class, Object.class));
        } catch (Throwable t) {
            return null;
        }
    }

    static void onBoxAddedObject(Object handle) {
        if (handle instanceof RapierBoxHandle box) {
            SableIdleCaches.onBoxAdded(box.sceneHandle(), box.id());
        }
    }

    static void onRopeAddedObject(Object handle) {
        if (handle instanceof RapierRopeHandle rope) {
            SableIdleCaches.onRopeAdded(rope.sceneHandle(), rope.handle());
        }
    }

    static boolean hasNoSubLevels(Level level) {
        if (level == null) {
            return false;
        }
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        return container == null || container.getAllSubLevels().isEmpty();
    }

    static boolean hasNoSubLevelsAndNotTracking(Entity entity) {
        if (entity == null || !hasNoSubLevels(entity.level())) {
            return false;
        }
        return Sable.HELPER.getTrackingSubLevel(entity) == null;
    }

    static boolean isNotTrackingSubLevel(Entity entity) {
        return entity != null && Sable.HELPER.getTrackingSubLevel(entity) == null;
    }

    static boolean isIdenticalLiquidCollider(BlockState oldState, BlockState newState) {
        if (oldState == newState) {
            return true;
        }
        if (oldState == null || newState == null || oldState.getBlock() != newState.getBlock()) {
            return false;
        }
        if (!oldState.liquid() || !newState.liquid()) {
            return false;
        }
        LiquidSig a = getLiquidSig(oldState);
        LiquidSig b = getLiquidSig(newState);
        return a.matches(b);
    }

    private static LiquidSig getLiquidSig(BlockState state) {
        LiquidSig cached = LIQUID_SIG_CACHE.get(state);
        if (cached != null) {
            return cached;
        }
        LiquidSig sig = new LiquidSig(
                Double.doubleToLongBits(PhysicsBlockPropertyHelper.getFriction(state)),
                Double.doubleToLongBits(PhysicsBlockPropertyHelper.getVolume(state)),
                Double.doubleToLongBits(PhysicsBlockPropertyHelper.getRestitution(state)),
                BlockWithSubLevelCollisionCallback.sable$getCallback(state)
        );
        if (LIQUID_SIG_CACHE.size() < MAX_LIQUID_CACHE) {
            LIQUID_SIG_CACHE.putIfAbsent(state, sig);
        }
        return sig;
    }

    static int classifyBlockChange(
            ServerLevel level,
            Object ticketManager,
            Collection<?> arbitraryObjects,
            SectionPos sectionPos,
            int lx,
            int ly,
            int lz,
            BlockState oldState,
            BlockState newState
    ) {
        if (oldState == newState) {
            return SableIdleCaches.ACTION_SKIP_ALL;
        }
        if (level == null || sectionPos == null || ticketManager == null || PHYSICS_CHUNKS_GETTER == null) {
            return SableIdleCaches.ACTION_RUN_ORIGINAL;
        }
        Map<?, ?> physicsChunks;
        try {
            physicsChunks = (Map<?, ?>) PHYSICS_CHUNKS_GETTER.invokeExact(ticketManager);
        } catch (Throwable t) {
            return SableIdleCaches.ACTION_RUN_ORIGINAL;
        }
        if (physicsChunks == null) {
            return SableIdleCaches.ACTION_RUN_ORIGINAL;
        }
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        boolean noSubLevels = container == null || container.getAllSubLevels().isEmpty();
        boolean noArbitrary = arbitraryObjects == null || arbitraryObjects.isEmpty();
        if (noSubLevels && physicsChunks.isEmpty()) {
            return noArbitrary ? SableIdleCaches.ACTION_SKIP_ALL : SableIdleCaches.ACTION_WAKE_ONLY;
        }
        if (!noSubLevels && container.inBounds(sectionPos.x(), sectionPos.z())) {
            return SableIdleCaches.ACTION_RUN_ORIGINAL;
        }
        boolean noBodies = noArbitrary && noSubLevels;
        if (physicsChunks.isEmpty()) {
            return noBodies ? SableIdleCaches.ACTION_SKIP_ALL : SableIdleCaches.ACTION_WAKE_ONLY;
        }
        if (isSectionOrBoundaryTracked(physicsChunks, sectionPos, lx, ly, lz)) {
            return SableIdleCaches.ACTION_RUN_ORIGINAL;
        }
        return noBodies ? SableIdleCaches.ACTION_SKIP_ALL : SableIdleCaches.ACTION_WAKE_ONLY;
    }

    private static boolean isSectionOrBoundaryTracked(Map<?, ?> physicsChunks, SectionPos pos, int lx, int ly, int lz) {
        if (physicsChunks.containsKey(pos)) {
            return true;
        }
        int sx = pos.x();
        int sy = pos.y();
        int sz = pos.z();
        if (lx == 0 && physicsChunks.containsKey(SectionPos.of(sx - 1, sy, sz))) {
            return true;
        }
        if (lx == 15 && physicsChunks.containsKey(SectionPos.of(sx + 1, sy, sz))) {
            return true;
        }
        if (ly == 0 && physicsChunks.containsKey(SectionPos.of(sx, sy - 1, sz))) {
            return true;
        }
        if (ly == 15 && physicsChunks.containsKey(SectionPos.of(sx, sy + 1, sz))) {
            return true;
        }
        if (lz == 0 && physicsChunks.containsKey(SectionPos.of(sx, sy, sz - 1))) {
            return true;
        }
        return lz == 15 && physicsChunks.containsKey(SectionPos.of(sx, sy, sz + 1));
    }

    private record LiquidSig(long frictionBits, long volumeBits, long restitutionBits, Object callback) {
        boolean matches(LiquidSig other) {
            return frictionBits == other.frictionBits
                    && volumeBits == other.volumeBits
                    && restitutionBits == other.restitutionBits
                    && Objects.equals(callback, other.callback);
        }
    }
}
