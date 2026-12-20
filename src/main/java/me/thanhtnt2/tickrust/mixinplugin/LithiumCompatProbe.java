package me.thanhtnt2.tickrust.mixinplugin;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

public final class LithiumCompatProbe {
    private static final String LITHIUM_PLUGIN_CLASS = "net.caffeinemc.mods.lithium.mixin.LithiumMixinPlugin";
    private static final Map<String, Boolean> LITHIUM_0154_DEFAULTS;
    private static final ConcurrentHashMap<String, Boolean> RULE_CACHE = new ConcurrentHashMap<>(32);
    private static volatile Properties cachedProperties;
    private static volatile boolean propertiesLoaded = false;

    static {
        Map<String, Boolean> defaults = new HashMap<>(24);
        defaults.put("mixin", Boolean.TRUE);
        defaults.put("mixin.ai.pathing", Boolean.FALSE);
        defaults.put("mixin.experimental", Boolean.FALSE);
        defaults.put("mixin.experimental.entity.item_entity_merging", Boolean.FALSE);
        defaults.put("mixin.profiler", Boolean.FALSE);
        defaults.put("mixin.entity.fast_retrieval", Boolean.TRUE);
        defaults.put("mixin.entity.collisions.unpushable_cramming", Boolean.TRUE);
        defaults.put("mixin.entity.collisions.movement", Boolean.TRUE);
        defaults.put("mixin.collections.entity_by_type", Boolean.TRUE);
        defaults.put("mixin.collections.entity_filtering", Boolean.TRUE);
        defaults.put("mixin.world.explosions.block_raycast", Boolean.TRUE);
        defaults.put("mixin.world.explosions.cache_exposure", Boolean.TRUE);
        defaults.put("mixin.world.raycast", Boolean.TRUE);
        defaults.put("mixin.world.block_entity_ticking.sleeping", Boolean.TRUE);
        defaults.put("mixin.alloc.entity_tracker", Boolean.TRUE);
        defaults.put("mixin.entity.inactive_navigations", Boolean.TRUE);
        defaults.put("mixin.alloc.chunk_random", Boolean.TRUE);
        LITHIUM_0154_DEFAULTS = Collections.unmodifiableMap(defaults);
    }

    private LithiumCompatProbe() {
    }

    public static boolean isRuleEnabled(String ruleName) {
        return isRuleEnabled(ruleName, TickRustMixinPlugin.isModPresentEarly("lithium"));
    }

    public static boolean isRuleEnabled(String ruleName, boolean lithiumPresent) {
        if (!lithiumPresent || ruleName == null || ruleName.isEmpty()) {
            return false;
        }
        String normalized = ruleName.startsWith("mixin.") ? ruleName : ("mixin." + ruleName);
        Boolean live = queryLiveLithiumConfig(normalized);
        if (live != null) {
            RULE_CACHE.put(normalized, live);
            return live;
        }
        return RULE_CACHE.computeIfAbsent(normalized, LithiumCompatProbe::evaluateFromPropertiesAndDefaults);
    }

    public static void refreshFromRuntimeConfig() {
        if (!TickRustMixinPlugin.isModPresentEarly("lithium")) {
            RULE_CACHE.clear();
            return;
        }
        for (String key : LITHIUM_0154_DEFAULTS.keySet()) {
            Boolean live = queryLiveLithiumConfig(key);
            if (live != null) {
                RULE_CACHE.put(key, live);
            }
        }
    }

    public static void resetCacheForTest() {
        RULE_CACHE.clear();
        cachedProperties = null;
        propertiesLoaded = false;
    }

    private static Boolean queryLiveLithiumConfig(String normalizedRule) {
        try {
            ClassLoader cl = LithiumCompatProbe.class.getClassLoader();
            Class<?> pluginCls = Class.forName(LITHIUM_PLUGIN_CLASS, false, cl);
            Field cfgField = pluginCls.getDeclaredField("CONFIG");
            cfgField.setAccessible(true);
            Object config = cfgField.get(null);
            if (config == null) {
                return null;
            }
            Class<?> cfgCls = config.getClass();
            String stripped = normalizedRule.startsWith("mixin.") ? normalizedRule.substring(6) : normalizedRule;
            Method getOpt = cfgCls.getMethod("getEffectiveOptionForMixin", String.class);
            Object opt = getOpt.invoke(config, stripped + ".Probe");
            if (opt == null) {
                Field optsField = cfgCls.getDeclaredField("options");
                optsField.setAccessible(true);
                Object mapObj = optsField.get(config);
                if (mapObj instanceof Map<?, ?> map) {
                    opt = map.get(normalizedRule);
                }
            }
            if (opt == null) {
                return null;
            }
            Method isEnabledRec = opt.getClass().getMethod("isEnabledRecursive", cfgCls);
            Object res = isEnabledRec.invoke(opt, config);
            return res instanceof Boolean b ? b : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean evaluateFromPropertiesAndDefaults(String normalizedRule) {
        Properties props = loadLithiumPropertiesReadOnly();
        String cur = normalizedRule;
        while (true) {
            Boolean explicit = parsePropertyBool(props, cur);
            if (explicit != null) {
                if (!explicit) {
                    return false;
                }
            } else {
                Boolean def = LITHIUM_0154_DEFAULTS.get(cur);
                if (Boolean.FALSE.equals(def)) {
                    return false;
                }
            }
            int dot = cur.lastIndexOf('.');
            if (dot <= 0) {
                break;
            }
            cur = cur.substring(0, dot);
        }
        Boolean leafExplicit = parsePropertyBool(props, normalizedRule);
        if (leafExplicit != null) {
            return leafExplicit;
        }
        return LITHIUM_0154_DEFAULTS.getOrDefault(normalizedRule, Boolean.TRUE);
    }

    private static Boolean parsePropertyBool(Properties props, String key) {
        if (props == null) {
            return null;
        }
        String val = props.getProperty(key);
        if (val == null) {
            return null;
        }
        String trimmed = val.trim();
        if ("true".equalsIgnoreCase(trimmed)) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(trimmed)) {
            return Boolean.FALSE;
        }
        return null;
    }

    private static Properties loadLithiumPropertiesReadOnly() {
        if (propertiesLoaded) {
            return cachedProperties;
        }
        Properties props = new Properties();
        Path propFile = resolveLithiumPropertiesPath();
        if (propFile != null && Files.isRegularFile(propFile)) {
            try (InputStream in = Files.newInputStream(propFile)) {
                props.load(in);
            } catch (IOException ignored) {
            }
        }
        cachedProperties = props;
        propertiesLoaded = true;
        return props;
    }

    private static Path resolveLithiumPropertiesPath() {
        String override = System.getProperty("tickrust.config.dir");
        if (override != null && !override.isBlank()) {
            return Path.of(override).resolve("lithium.properties");
        }
        try {
            Class<?> fmlPaths = Class.forName("net.neoforged.fml.loading.FMLPaths");
            Object configDirField = fmlPaths.getField("CONFIGDIR").get(null);
            Path dir = (Path) configDirField.getClass().getMethod("get").invoke(configDirField);
            if (dir != null) {
                return dir.resolve("lithium.properties");
            }
        } catch (Throwable ignored) {
        }
        return Path.of("config", "lithium.properties");
    }
}
