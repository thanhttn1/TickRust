package me.thanhtnt2.tickrust.compat.sable;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import me.thanhtnt2.tickrust.TickRust;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Collection;

public final class SableIdleCaches {
    public static final int ACTION_RUN_ORIGINAL = 0;
    public static final int ACTION_SKIP_ALL = 1;
    public static final int ACTION_WAKE_ONLY = 2;

    private static final String RAGDOLL_RECOVERY_KEY = "sable_player_ragdoll_mob_recovery";

    private static final Object SCENE_LOCK = new Object();
    private static final Long2ObjectOpenHashMap<SceneDynamicHandles> SCENE_HANDLES = new Long2ObjectOpenHashMap<>();
    private static volatile Runnable liquidCacheClearer;

    static {
        TickRust.registerTagsUpdatedHook(SableIdleCaches::clearCaches);
        TickRust.registerUnloadHook(SableIdleCaches::clearAll);
        RuntimeFlags.registerDisableCallback(TickRustModuleId.COMPAT_SABLE, SableIdleCaches::clearCaches);
    }

    private SableIdleCaches() {
    }

    static void registerLiquidCacheClearer(Runnable clearer) {
        liquidCacheClearer = clearer;
    }

    public static void clearCaches() {
        Runnable r = liquidCacheClearer;
        if (r != null) {
            r.run();
        }
    }

    public static void clearAll() {
        clearCaches();
        synchronized (SCENE_LOCK) {
            SCENE_HANDLES.clear();
        }
    }

    public static void onBoxAdded(long sceneHandle, int boxId) {
        synchronized (SCENE_LOCK) {
            SceneDynamicHandles entry = SCENE_HANDLES.get(sceneHandle);
            if (entry == null) {
                entry = new SceneDynamicHandles();
                SCENE_HANDLES.put(sceneHandle, entry);
            }
            entry.boxIds.add(boxId);
        }
    }

    public static void onBoxRemoved(long sceneHandle, int boxId) {
        synchronized (SCENE_LOCK) {
            SceneDynamicHandles entry = SCENE_HANDLES.get(sceneHandle);
            if (entry != null) {
                entry.boxIds.remove(boxId);
                if (entry.isEmpty()) {
                    SCENE_HANDLES.remove(sceneHandle);
                }
            }
        }
    }

    public static void onRopeAdded(long sceneHandle, long ropeHandle) {
        synchronized (SCENE_LOCK) {
            SceneDynamicHandles entry = SCENE_HANDLES.get(sceneHandle);
            if (entry == null) {
                entry = new SceneDynamicHandles();
                SCENE_HANDLES.put(sceneHandle, entry);
            }
            entry.ropeHandles.add(ropeHandle);
        }
    }

    public static void onRopeRemoved(long sceneHandle, long ropeHandle) {
        synchronized (SCENE_LOCK) {
            SceneDynamicHandles entry = SCENE_HANDLES.get(sceneHandle);
            if (entry != null) {
                entry.ropeHandles.remove(ropeHandle);
                if (entry.isEmpty()) {
                    SCENE_HANDLES.remove(sceneHandle);
                }
            }
        }
    }

    public static void onSceneDisposed(long sceneHandle) {
        synchronized (SCENE_LOCK) {
            SCENE_HANDLES.remove(sceneHandle);
        }
    }

    public static int activeDynamicHandles(long sceneHandle) {
        synchronized (SCENE_LOCK) {
            SceneDynamicHandles entry = SCENE_HANDLES.get(sceneHandle);
            return entry == null ? 0 : entry.size();
        }
    }

    public static void onBoxAddedObject(Object handle) {
        SableCompatSupport.onBoxAddedObject(handle);
    }

    public static void onRopeAddedObject(Object handle) {
        SableCompatSupport.onRopeAddedObject(handle);
    }

    public static boolean isIdenticalLiquidCollider(BlockState oldState, BlockState newState) {
        return SableCompatSupport.isIdenticalLiquidCollider(oldState, newState);
    }

    public static int classifyBlockChange(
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
        return SableCompatSupport.classifyBlockChange(level, ticketManager, arbitraryObjects, sectionPos, lx, ly, lz, oldState, newState);
    }

    public static boolean hasNoSubLevels(Level level) {
        return SableCompatSupport.hasNoSubLevels(level);
    }

    public static boolean hasNoSubLevelsAndNotTracking(Entity entity) {
        return SableCompatSupport.hasNoSubLevelsAndNotTracking(entity);
    }

    public static boolean isNotTrackingSubLevel(Entity entity) {
        return SableCompatSupport.isNotTrackingSubLevel(entity);
    }

    public static boolean isRagdollRecoveryAbsent(LivingEntity entity) {
        if (entity == null) {
            return false;
        }
        CompoundTag data = entity.getPersistentData();
        return data.isEmpty() || !data.contains(RAGDOLL_RECOVERY_KEY, Tag.TAG_COMPOUND);
    }

    private static final class SceneDynamicHandles {
        final IntOpenHashSet boxIds = new IntOpenHashSet(4);
        final LongOpenHashSet ropeHandles = new LongOpenHashSet(4);

        boolean isEmpty() {
            return boxIds.isEmpty() && ropeHandles.isEmpty();
        }

        int size() {
            return boxIds.size() + ropeHandles.size();
        }
    }
}
