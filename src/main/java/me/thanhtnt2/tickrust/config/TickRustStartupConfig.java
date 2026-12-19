package me.thanhtnt2.tickrust.config;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public final class TickRustStartupConfig {
    private static final String FILE_NAME = "tickrust-startup.toml";
    private static volatile TickRustStartupConfig INSTANCE;

    private volatile boolean masterEnabled = true;
    private volatile TickRustLogLevel logLevel = TickRustLogLevel.NORMAL;
    private final EnumMap<TickRustModuleId, Boolean> moduleMixins = new EnumMap<>(TickRustModuleId.class);
    private final Path configPath;

    private TickRustStartupConfig(Path configPath) {
        this.configPath = configPath;
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            moduleMixins.put(id, id.defaultEnabled());
        }
        loadOrCreate();
    }

    public static TickRustStartupConfig get() {
        TickRustStartupConfig inst = INSTANCE;
        if (inst == null) {
            synchronized (TickRustStartupConfig.class) {
                inst = INSTANCE;
                if (inst == null) {
                    inst = new TickRustStartupConfig(resolveConfigPath());
                    INSTANCE = inst;
                }
            }
        }
        return inst;
    }

    public static TickRustStartupConfig forPath(Path path) {
        return new TickRustStartupConfig(path);
    }

    private static Path resolveConfigPath() {
        String override = System.getProperty("tickrust.config.dir");
        if (override != null && !override.isBlank()) {
            return Path.of(override).resolve(FILE_NAME);
        }
        try {
            Class<?> fmlPaths = Class.forName("net.neoforged.fml.loading.FMLPaths");
            Object configDirField = fmlPaths.getField("CONFIGDIR").get(null);
            Method getMethod = configDirField.getClass().getMethod("get");
            Path dir = (Path) getMethod.invoke(configDirField);
            if (dir != null) {
                return dir.resolve(FILE_NAME);
            }
        } catch (Throwable ignored) {
        }
        return Path.of("config").resolve(FILE_NAME);
    }

    public boolean isMasterEnabled() {
        return masterEnabled;
    }

    public void setMasterEnabled(boolean enabled) {
        this.masterEnabled = enabled;
    }

    public TickRustLogLevel getLogLevel() {
        return logLevel;
    }

    public void setLogLevel(TickRustLogLevel level) {
        this.logLevel = level == null ? TickRustLogLevel.NORMAL : level;
    }

    public boolean isLogDebug() {
        return logLevel.ordinal() >= 1;
    }

    public boolean isLogVerbose() {
        return logLevel.ordinal() >= 2;
    }

    public boolean isModuleMixinEnabled(TickRustModuleId id) {
        if (!masterEnabled) {
            return false;
        }
        return Boolean.TRUE.equals(moduleMixins.getOrDefault(id, id.defaultEnabled()));
    }

    public boolean getRawModuleMixinEnabled(TickRustModuleId id) {
        return Boolean.TRUE.equals(moduleMixins.getOrDefault(id, id.defaultEnabled()));
    }

    public void setModuleMixinEnabled(TickRustModuleId id, boolean enabled) {
        moduleMixins.put(id, enabled);
    }

    public Path path() {
        return configPath;
    }

    public synchronized void loadOrCreate() {
        if (!Files.exists(configPath)) {
            saveQuietly();
            return;
        }
        try {
            List<String> lines = Files.readAllLines(configPath, StandardCharsets.UTF_8);
            boolean missingKeys = false;
            boolean hasLogLevel = false;
            boolean legacyDebug = false;
            int foundModules = 0;
            for (String raw : lines) {
                String line = stripComment(raw).trim();
                if (line.isEmpty() || line.startsWith("[")) {
                    continue;
                }
                int eq = line.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String k = line.substring(0, eq).trim();
                String v = stripQuotes(line.substring(eq + 1).trim());
                if ("master_enabled".equals(k)) {
                    masterEnabled = Boolean.parseBoolean(v);
                } else if ("log_level".equals(k)) {
                    logLevel = TickRustLogLevel.parseOrDefault(v, TickRustLogLevel.NORMAL);
                    hasLogLevel = true;
                } else if ("debug_logging".equals(k)) {
                    legacyDebug = Boolean.parseBoolean(v);
                } else if ("compat_create_and_sable".equals(k)) {
                    boolean legacyVal = Boolean.parseBoolean(v);
                    moduleMixins.put(TickRustModuleId.COMPAT_CREATE, legacyVal);
                    moduleMixins.put(TickRustModuleId.COMPAT_SABLE, legacyVal);
                    missingKeys = true;
                } else {
                    TickRustModuleId id = TickRustModuleId.byKey(k);
                    if (id != null) {
                        moduleMixins.put(id, Boolean.parseBoolean(v));
                        foundModules++;
                    }
                }
            }
            if (!hasLogLevel && legacyDebug) {
                logLevel = TickRustLogLevel.DEBUG;
                missingKeys = true;
            }
            if (!hasLogLevel || foundModules < TickRustModuleId.ALL.length) {
                missingKeys = true;
            }
            if (missingKeys) {
                saveQuietly();
            }
        } catch (IOException ignored) {
        }
    }

    public synchronized void save() throws IOException {
        Path parent = configPath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        StringBuilder sb = new StringBuilder(4096);
        sb.append("# TickRust Early Startup Mixin Configuration\n");
        sb.append("# Read by TickRustMixinPlugin BEFORE Minecraft/mod bytecode transformation.\n");
        sb.append("# Disabling a module here guarantees ZERO Mixin bytecode injection after restart.\n");
        sb.append("# Live runtime toggles are in config/tickrust-common.toml (and YACL GUI).\n\n");
        sb.append("[general]\n");
        sb.append("master_enabled = ").append(masterEnabled).append("\n");
        sb.append("log_level = \"").append(logLevel.name()).append("\"\n\n");

        String[] categories = new String[]{"core", "hbm", "ntmspace", "industrial", "mobs"};
        for (String cat : categories) {
            sb.append("[").append(cat).append("]\n");
            for (TickRustModuleId id : TickRustModuleId.ALL) {
                if (cat.equals(id.category())) {
                    sb.append("# ").append(id.displayName()).append("\n");
                    sb.append(id.key()).append(" = ").append(getRawModuleMixinEnabled(id)).append("\n");
                }
            }
            sb.append("\n");
        }
        Files.writeString(configPath, sb.toString(), StandardCharsets.UTF_8);
    }

    public void saveQuietly() {
        try {
            save();
        } catch (IOException ignored) {
        }
    }

    public Map<TickRustModuleId, Boolean> snapshot() {
        return new EnumMap<>(moduleMixins);
    }

    private static String stripComment(String line) {
        int hash = line.indexOf('#');
        return hash >= 0 ? line.substring(0, hash) : line;
    }

    private static String stripQuotes(String value) {
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }
}
