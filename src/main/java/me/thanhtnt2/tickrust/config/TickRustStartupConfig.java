package me.thanhtnt2.tickrust.config;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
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

    public synchronized boolean isModuleMixinEnabled(TickRustModuleId id) {
        if (!masterEnabled) {
            return false;
        }
        return Boolean.TRUE.equals(moduleMixins.getOrDefault(id, id.defaultEnabled()));
    }

    public synchronized boolean getRawModuleMixinEnabled(TickRustModuleId id) {
        return Boolean.TRUE.equals(moduleMixins.getOrDefault(id, id.defaultEnabled()));
    }

    public synchronized void setModuleMixinEnabled(TickRustModuleId id, boolean enabled) {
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
            EnumSet<TickRustModuleId> foundModules = EnumSet.noneOf(TickRustModuleId.class);
            boolean firstLine = true;
            for (String raw : lines) {
                if (firstLine) {
                    firstLine = false;
                    if (!raw.isEmpty() && raw.charAt(0) == '\uFEFF') {
                        raw = raw.substring(1);
                    }
                }
                String line = stripCommentOutsideQuotes(raw).trim();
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
                    Boolean parsed = parseStrictBoolean(v);
                    if (parsed != null) {
                        masterEnabled = parsed;
                    }
                } else if ("log_level".equals(k)) {
                    logLevel = TickRustLogLevel.parseOrDefault(v, TickRustLogLevel.NORMAL);
                    hasLogLevel = true;
                } else if ("debug_logging".equals(k)) {
                    Boolean parsed = parseStrictBoolean(v);
                    if (parsed != null) {
                        legacyDebug = parsed;
                    }
                } else if ("compat_create_and_sable".equals(k)) {
                    Boolean parsed = parseStrictBoolean(v);
                    if (parsed != null) {
                        moduleMixins.put(TickRustModuleId.COMPAT_CREATE, parsed);
                        moduleMixins.put(TickRustModuleId.COMPAT_SABLE, parsed);
                        foundModules.add(TickRustModuleId.COMPAT_CREATE);
                        foundModules.add(TickRustModuleId.COMPAT_SABLE);
                    }
                    missingKeys = true;
                } else {
                    TickRustModuleId id = TickRustModuleId.byKey(k);
                    if (id != null) {
                        Boolean parsed = parseStrictBoolean(v);
                        if (parsed != null) {
                            moduleMixins.put(id, parsed);
                        }
                        foundModules.add(id);
                    }
                }
            }
            if (!hasLogLevel && legacyDebug) {
                logLevel = TickRustLogLevel.DEBUG;
                missingKeys = true;
            }
            if (!hasLogLevel || foundModules.size() < TickRustModuleId.ALL.length) {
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

        List<String> categories = new ArrayList<>();
        categories.add("core");
        categories.add("hbm");
        categories.add("ntmspace");
        categories.add("industrial");
        categories.add("mobs");
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            String cat = id.category();
            if (!categories.contains(cat)) {
                categories.add(cat);
            }
        }
        for (String cat : categories) {
            boolean hasAny = false;
            for (TickRustModuleId id : TickRustModuleId.ALL) {
                if (cat.equals(id.category())) {
                    if (!hasAny) {
                        sb.append("[").append(cat).append("]\n");
                        hasAny = true;
                    }
                    sb.append("# ").append(id.displayName()).append("\n");
                    sb.append(id.key()).append(" = ").append(getRawModuleMixinEnabled(id)).append("\n");
                }
            }
            if (hasAny) {
                sb.append("\n");
            }
        }

        Path targetDir = parent != null ? parent : Path.of(".");
        Path tmp = Files.createTempFile(targetDir, FILE_NAME + ".", ".tmp");
        try {
            Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, configPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException moveEx) {
                Files.move(tmp, configPath, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    public void saveQuietly() {
        try {
            save();
        } catch (IOException ignored) {
        }
    }

    public synchronized Map<TickRustModuleId, Boolean> snapshot() {
        return new EnumMap<>(moduleMixins);
    }

    private static Boolean parseStrictBoolean(String value) {
        if ("true".equalsIgnoreCase(value)) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(value)) {
            return Boolean.FALSE;
        }
        return null;
    }

    private static String stripCommentOutsideQuotes(String line) {
        boolean inDouble = false;
        boolean inSingle = false;
        boolean escaped = false;
        int len = line.length();
        for (int i = 0; i < len; i++) {
            char c = line.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (inDouble) {
                if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inDouble = false;
                }
                continue;
            }
            if (inSingle) {
                if (c == '\'') {
                    inSingle = false;
                }
                continue;
            }
            if (c == '"') {
                inDouble = true;
            } else if (c == '\'') {
                inSingle = true;
            } else if (c == '#') {
                return line.substring(0, i);
            }
        }
        return line;
    }

    private static String stripQuotes(String value) {
        if (value.length() >= 2) {
            char first = value.charAt(0);
            char last = value.charAt(value.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return value.substring(1, value.length() - 1);
            }
        }
        return value;
    }
}
