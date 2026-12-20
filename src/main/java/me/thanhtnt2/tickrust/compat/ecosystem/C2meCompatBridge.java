package me.thanhtnt2.tickrust.compat.ecosystem;

import me.thanhtnt2.tickrust.config.TickRustModuleId;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

public final class C2meCompatBridge {
    public static final boolean C2ME_LOADED = TickRustModuleId.isModLoadedSafe("c2me");
    public static final boolean CHUNK_SYSTEM_REWRITE = TickRustModuleId.isModLoadedSafe("c2me_rewrites_chunk_system");
    public static final boolean CHUNK_IO_REWRITE = TickRustModuleId.isModLoadedSafe("c2me_rewrites_chunkio");
    public static final boolean NO_TICK_VD = TickRustModuleId.isModLoadedSafe("c2me_notickvd");
    public static final boolean MID_TICK_SCHEDULING = TickRustModuleId.isModLoadedSafe("c2me_opts_scheduling");
    public static final boolean OPTS_CHUNK_ACCESS = TickRustModuleId.isModLoadedSafe("c2me_opts_chunk_access");
    public static final boolean CHUNK_ACCESS_ASYNC = CHUNK_SYSTEM_REWRITE || CHUNK_IO_REWRITE || OPTS_CHUNK_ACCESS;

    private C2meCompatBridge() {
    }

    public static boolean isC2meLoaded() {
        return C2ME_LOADED;
    }

    public static boolean isChunkSystemRewriteLoaded() {
        return CHUNK_SYSTEM_REWRITE;
    }

    public static boolean isMidTickSchedulingLoaded() {
        return MID_TICK_SCHEDULING;
    }

    public static boolean isSafeMainThread(ServerLevel level) {
        if (level == null) {
            return false;
        }
        MinecraftServer server = level.getServer();
        return server != null && server.isSameThread();
    }

    public static String summary() {
        if (!C2ME_LOADED && !CHUNK_ACCESS_ASYNC) {
            return "absent";
        }
        return "active(chunkSystem=" + CHUNK_SYSTEM_REWRITE
                + ",chunkIo=" + CHUNK_IO_REWRITE
                + ",midTick=" + MID_TICK_SCHEDULING
                + ",noTickVd=" + NO_TICK_VD
                + ",chunkAccess=" + OPTS_CHUNK_ACCESS + ")";
    }
}
