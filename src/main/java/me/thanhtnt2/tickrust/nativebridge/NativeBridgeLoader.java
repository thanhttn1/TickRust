package me.thanhtnt2.tickrust.nativebridge;

import me.thanhtnt2.tickrust.api.NativeStatus;
import me.thanhtnt2.tickrust.config.RuntimeFlags;
import me.thanhtnt2.tickrust.config.TickRustStartupConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Properties;

public final class NativeBridgeLoader {
    private static final Logger LOGGER = LoggerFactory.getLogger("TickRust/Native");
    public static final int EXPECTED_ABI_VERSION = 2;

    private static volatile NativeStatus status = NativeStatus.NOT_INITIALIZED;
    private static volatile String platform = detectPlatform();
    private static volatile String failureReason = "";
    private static volatile int abiVersion = 0;
    private static volatile int cpuFeatures = 0;

    private NativeBridgeLoader() {
    }

    public static synchronized NativeStatus init() {
        if (status == NativeStatus.ACTIVE) {
            return status;
        }
        if (!TickRustStartupConfig.get().isMasterEnabled() || !RuntimeFlags.isNativeEnabled()) {
            status = NativeStatus.FALLBACK_DISABLED_BY_CONFIG;
            failureReason = !TickRustStartupConfig.get().isMasterEnabled()
                    ? "Master switch disabled in startup config"
                    : "Native mode disabled by config";
            return status;
        }
        platform = detectPlatform();
        if (platform == null) {
            status = NativeStatus.FALLBACK_UNSUPPORTED_PLATFORM;
            failureReason = "Unsupported OS/arch: " + System.getProperty("os.name") + " / " + System.getProperty("os.arch");
            LOGGER.warn("[TickRust] {} — using Pure-Java fallback.", failureReason);
            return status;
        }

        String libFileName = libraryFileNameFor(platform);
        try {
            String overrideDir = System.getProperty("tickrust.native.dir");
            if (overrideDir != null && !overrideDir.isBlank()) {
                Path candidate = Path.of(overrideDir).resolve(libFileName);
                if (Files.isRegularFile(candidate)) {
                    if (isDebugLog()) {
                        LOGGER.info("[TickRust] Loading native library from override path: {}", candidate);
                    }
                    return loadAndVerify(candidate.toAbsolutePath().normalize());
                }
            }

            String resBase = "/natives/" + platform + "/";
            Properties meta = loadMeta(resBase + "tickrust_native.meta");
            String version = meta.getProperty("version", "2.1.0");
            String expectedSha = meta.getProperty("sha256", "").trim();
            String filename = meta.getProperty("filename", libFileName);

            byte[] libBytes;
            try (InputStream is = NativeBridgeLoader.class.getResourceAsStream(resBase + filename)) {
                if (is == null) {
                    status = NativeStatus.FALLBACK_UNSUPPORTED_PLATFORM;
                    failureReason = "Embedded native binary missing for " + platform;
                    LOGGER.warn("[TickRust] {} — using Pure-Java fallback.", failureReason);
                    return status;
                }
                libBytes = is.readAllBytes();
            }

            String actualSha = sha256Hex(libBytes);
            boolean allowUnsigned = Boolean.getBoolean("tickrust.dev.allowUnsigned");
            if (expectedSha.isEmpty() && !allowUnsigned) {
                status = NativeStatus.FALLBACK_LOAD_ERROR;
                failureReason = "Missing SHA-256 metadata for " + filename;
                LOGGER.error("[TickRust] {} — refusing to load unsigned native binary, using Pure-Java fallback.", failureReason);
                return status;
            }
            if (!expectedSha.isEmpty() && !expectedSha.equalsIgnoreCase(actualSha)) {
                status = NativeStatus.FALLBACK_LOAD_ERROR;
                failureReason = "SHA-256 mismatch for " + filename;
                LOGGER.error("[TickRust] {} — refusing to load corrupted native binary, using Pure-Java fallback.", failureReason);
                return status;
            }

            Path cacheDir = resolveExtractionBaseDir().resolve(version + "-" + actualSha.substring(0, 16));
            Files.createDirectories(cacheDir);
            Path target = cacheDir.resolve(filename);
            if (!isFileMatchingSha(target, actualSha)) {
                long pid = ProcessHandle.current().pid();
                Path staging = Files.createTempFile(cacheDir, "staging-" + pid + "-", ".tmp");
                try {
                    Files.write(staging, libBytes);
                    try {
                        Files.move(staging, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                    } catch (IOException moveEx) {
                        if (!isFileMatchingSha(target, actualSha)) {
                            try {
                                Files.move(staging, target, StandardCopyOption.REPLACE_EXISTING);
                            } catch (IOException fallbackEx) {
                                if (!isFileMatchingSha(target, actualSha)) {
                                    Path pidTarget = cacheDir.resolve(filename + ".pid" + pid + ".dll");
                                    Files.move(staging, pidTarget, StandardCopyOption.REPLACE_EXISTING);
                                    pidTarget.toFile().deleteOnExit();
                                    target = pidTarget;
                                }
                            }
                        }
                    }
                } finally {
                    Files.deleteIfExists(staging);
                }
                if (isDebugLog()) {
                    LOGGER.info("[TickRust] Extracted native binary {} (sha256={}) to {}", filename, actualSha.substring(0, 16), target);
                }
            } else if (isVerboseLog()) {
                LOGGER.info("[TickRust] Reusing cached native binary {} at {}", filename, target);
            }
            return loadAndVerify(target.toAbsolutePath().normalize());
        } catch (Throwable t) {
            status = NativeStatus.FALLBACK_LOAD_ERROR;
            failureReason = t.getClass().getSimpleName() + ": " + t.getMessage();
            LOGGER.warn("[TickRust] Failed to load native library ({}) — falling back to Pure-Java.", failureReason);
            return status;
        }
    }

    private static boolean isFileMatchingSha(Path path, String expectedSha) {
        try {
            return Files.isRegularFile(path) && expectedSha.equalsIgnoreCase(sha256Hex(Files.readAllBytes(path)));
        } catch (IOException ignored) {
            return false;
        }
    }

    private static NativeStatus loadAndVerify(Path canonicalLibPath) {
        System.load(canonicalLibPath.toString());
        int reportedAbi = TickRustNative.nativeAbiVersion();
        if (reportedAbi != EXPECTED_ABI_VERSION) {
            status = NativeStatus.FALLBACK_LOAD_ERROR;
            failureReason = "ABI mismatch: expected " + EXPECTED_ABI_VERSION + ", got " + reportedAbi;
            LOGGER.error("[TickRust] {} — using Pure-Java fallback.", failureReason);
            return status;
        }
        abiVersion = reportedAbi;
        cpuFeatures = TickRustNative.nativeCpuFeatures();
        int effThreads = TickRustNative.nativeConfigurePool(RuntimeFlags.getRustWorkerThreads());
        status = NativeStatus.ACTIVE;
        failureReason = "";
        LOGGER.info("[TickRust] Native Rust engine ACTIVE (platform={}, abi={}, cpuMask=0x{}, burstThreads={}).",
                platform, abiVersion, Integer.toHexString(cpuFeatures), effThreads);
        if (isDebugLog()) {
            LOGGER.info("[TickRust] Native binary path: {}", canonicalLibPath);
        }
        return status;
    }

    private static boolean isDebugLog() {
        return RuntimeFlags.isLogDebug() || TickRustStartupConfig.get().isLogDebug();
    }

    private static boolean isVerboseLog() {
        return RuntimeFlags.isLogVerbose() || TickRustStartupConfig.get().isLogVerbose();
    }

    public static boolean isLibraryLoaded() {
        return status == NativeStatus.ACTIVE;
    }

    public static boolean isNativeActive() {
        return status == NativeStatus.ACTIVE && RuntimeFlags.isNativeEnabled();
    }

    public static NativeStatus status() {
        if (status == NativeStatus.ACTIVE && !RuntimeFlags.isNativeEnabled()) {
            return NativeStatus.FALLBACK_DISABLED_BY_CONFIG;
        }
        return status;
    }

    public static String detectedPlatform() {
        return platform == null ? "unknown" : platform;
    }

    public static String failureReason() {
        return failureReason;
    }

    public static int abiVersion() {
        return abiVersion;
    }

    public static int cpuFeatures() {
        return cpuFeatures;
    }

    private static Properties loadMeta(String resourcePath) {
        Properties props = new Properties();
        try (InputStream is = NativeBridgeLoader.class.getResourceAsStream(resourcePath)) {
            if (is != null) {
                props.load(new java.io.InputStreamReader(is, StandardCharsets.UTF_8));
            }
        } catch (IOException ignored) {
        }
        return props;
    }

    private static Path resolveExtractionBaseDir() {
        String userHome = System.getProperty("user.home");
        if (userHome != null && !userHome.isBlank()) {
            Path homeDir = Path.of(userHome, ".tickrust", "natives");
            try {
                Files.createDirectories(homeDir);
                return homeDir;
            } catch (IOException ignored) {
            }
        }
        return Path.of(System.getProperty("java.io.tmpdir", "."), "tickrust-natives");
    }

    public static String detectPlatform() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        boolean isArm64 = arch.contains("aarch64") || arch.contains("arm64");
        boolean isX64 = arch.contains("64") && !isArm64;
        if (os.contains("win")) {
            return isX64 ? "windows-x64" : null;
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return isArm64 ? "macos-aarch64" : (isX64 ? "macos-x64" : null);
        }
        if (os.contains("linux")) {
            return isArm64 ? "linux-aarch64" : (isX64 ? "linux-x64" : null);
        }
        return null;
    }

    private static String libraryFileNameFor(String plat) {
        if (plat.startsWith("windows")) {
            return "tickrust_native.dll";
        }
        if (plat.startsWith("macos")) {
            return "libtickrust_native.dylib";
        }
        return "libtickrust_native.so";
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest(bytes);
            StringBuilder sb = new StringBuilder(dig.length * 2);
            for (byte b : dig) {
                sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
