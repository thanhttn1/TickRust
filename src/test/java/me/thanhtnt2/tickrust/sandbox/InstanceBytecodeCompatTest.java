package me.thanhtnt2.tickrust.sandbox;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.config.TickRustStartupConfig;
import me.thanhtnt2.tickrust.mixinplugin.LithiumCompatProbe;
import me.thanhtnt2.tickrust.mixinplugin.TickRustMixinPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarInputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

final class InstanceBytecodeCompatTest {
    private static final int EXPECTED_MIXIN_COUNT = 98;

    private static final String MIXIN_EXPERIENCE_ORB = "me.thanhtnt2.tickrust.mixin.core.ExperienceOrbMergeMixin";
    private static final String MIXIN_ITEM_MERGE = "me.thanhtnt2.tickrust.mixin.core.ItemEntityMergeMixin";
    private static final String MIXIN_LIVING_PUSH = "me.thanhtnt2.tickrust.mixin.core.LivingEntityPushMixin";
    private static final String MIXIN_LIVING_LOS = "me.thanhtnt2.tickrust.mixin.core.LivingEntityLosMixin";
    private static final String MIXIN_PATHFINDER = "me.thanhtnt2.tickrust.mixin.core.PathFinderMixin";
    private static final String MIXIN_PATH_MEMO = "me.thanhtnt2.tickrust.mixin.core.PathNavigationMemoMixin";
    private static final String MIXIN_EXPLOSION_DDA = "me.thanhtnt2.tickrust.mixin.core.ExplosionDdaMixin";
    private static final String MIXIN_INLINE_COLLIDE = "me.thanhtnt2.tickrust.mixin.core.CoreEntityBlockCollideMixin";
    private static final String MIXIN_RANDOM_TICK_SKIP = "me.thanhtnt2.tickrust.mixin.core.CoreRandomTickSkipMixin";
    private static final String MIXIN_PROFILER_FAST = "me.thanhtnt2.tickrust.mixin.core.CoreLevelProfilerFastPathMixin";
    private static final String MIXIN_POI_CHUNKMAP = "me.thanhtnt2.tickrust.mixin.core.CoreChunkMapPoiPrefetchMixin";
    private static final String MIXIN_POI_SECTION = "me.thanhtnt2.tickrust.mixin.core.CoreSectionStoragePrefetchMixin";
    private static final String MIXIN_GOVERNOR_BE = "me.thanhtnt2.tickrust.mixin.core.GovernorBlockEntityMixin";
    private static final String MIXIN_GOVERNOR_ENTITY = "me.thanhtnt2.tickrust.mixin.core.GovernorEntityMixin";
    private static final String MIXIN_FF_FAST_PATH = "me.thanhtnt2.tickrust.mixin.compat.flowingfluids.FlowingFluidTickFastPathMixin";
    private static final String MIXIN_BIC_ANIM = "me.thanhtnt2.tickrust.mixin.compat.mobs.BornInChaosAnimationMixin";
    private static final String MIXIN_AD_ASTRA_GRAV = "me.thanhtnt2.tickrust.mixin.compat.industrial.AdAstraGravityApiMixin";
    private static final String MIXIN_RATS_HARVEST = "me.thanhtnt2.tickrust.mixin.compat.mobs.RatsRebornHarvestMixin";
    private static final String MIXIN_DPT_CLAIM = "me.thanhtnt2.tickrust.mixin.compat.ecosystem.DoesPotatoTickClaimCacheMixin";

    private static final String ANN_INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String ANN_REDIRECT = "Lorg/spongepowered/asm/mixin/injection/Redirect;";
    private static final String ANN_OVERWRITE = "Lorg/spongepowered/asm/mixin/Overwrite;";
    private static final String ANN_MODIFY_VAR = "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;";
    private static final String ANN_ACCESSOR = "Lorg/spongepowered/asm/mixin/gen/Accessor;";
    private static final String ANN_SHADOW = "Lorg/spongepowered/asm/mixin/Shadow;";
    private static final String ANN_WRAP_WITH_CONDITION = "Lcom/llamalad7/mixinextras/injector/v2/WrapWithCondition;";
    private static final String ANN_WRAP_OPERATION = "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;";

    private static final String DESC_CALLBACK_INFO = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";
    private static final String DESC_CALLBACK_INFO_RET = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;";
    private static final String DESC_ME_OPERATION = "Lcom/llamalad7/mixinextras/injector/wrapoperation/Operation;";

    private static final Path C2ME_JAR = Path.of("C:/Users/namba/Downloads/c2me-neoforge-mc1.21.1-0.3.0+alpha.0.21.jar");
    private static final Path DPT_JAR = Path.of("C:/Users/namba/Downloads/doespotatotick-1.21.1-5.6.4.jar");
    private static final Path CAO_JAR = Path.of("D:/Sklauncher/instances/create-only/mods/createadvancedoptimization-1.7.jar");

    private static final List<InstanceSpec> INSTANCES = List.of(
            new InstanceSpec("ntm-1-21-1", Path.of("D:/Sklauncher/instances/ntm-1-21-1/mods")),
            new InstanceSpec("create-only", Path.of("D:/Sklauncher/instances/create-only/mods")),
            new InstanceSpec("industrialization-hard-part-3", Path.of("D:/Sklauncher/instances/industrialization-hard-part-3/mods"))
    );

    private static final Set<String> FORBIDDEN_THIRD_PARTY_TARGETS = Set.of(
            "com/tom/storagemod/block/entity/InventoryConnectorBlockEntity",
            "aztech/modern_industrialization/machines/components/CrafterComponent"
    );

    private static final List<String> SAFE_CLASSPATH_PREFIXES = List.of(
            "net/minecraft/",
            "net/neoforged/",
            "com/mojang/",
            "java/",
            "javax/",
            "it/unimi/",
            "io/netty/",
            "org/joml/",
            "com/google/",
            "org/slf4j/",
            "org/apache/"
    );

    private static final Pattern MOD_ID_LINE = Pattern.compile("^modId\\s*=\\s*[\"']([^\"']+)[\"']");

    private record InstanceSpec(String name, Path modsDir) {
    }

    private record ClassSource(Path jarPath, String nestedJarEntry) {
    }

    private static final class InstanceIndex {
        final String name;
        final List<Path> modJars;
        final Set<String> modIds;
        final Map<String, ClassSource> classSources;
        final Set<String> dotClasses;
        final Map<String, ClassNode> loadedCache = new HashMap<>();

        InstanceIndex(
                String name,
                List<Path> modJars,
                Set<String> modIds,
                Map<String, ClassSource> classSources,
                Set<String> dotClasses
        ) {
            this.name = name;
            this.modJars = modJars;
            this.modIds = modIds;
            this.classSources = classSources;
            this.dotClasses = dotClasses;
        }

        ClassNode loadClass(String internalName) {
            if (loadedCache.containsKey(internalName)) {
                return loadedCache.get(internalName);
            }
            ClassSource src = classSources.get(internalName);
            if (src != null) {
                ClassNode cn = readFromSource(src, internalName);
                loadedCache.put(internalName, cn);
                return cn;
            }
            if (isSafePlatformClass(internalName)) {
                try (InputStream is = InstanceBytecodeCompatTest.class.getClassLoader()
                        .getResourceAsStream(internalName + ".class")) {
                    if (is != null) {
                        ClassNode cn = parseClassBytes(is.readAllBytes());
                        loadedCache.put(internalName, cn);
                        return cn;
                    }
                } catch (IOException ignored) {
                }
            }
            loadedCache.put(internalName, null);
            return null;
        }
    }

    private Path classesRoot() {
        String prop = System.getProperty("tickrust.classes.dir");
        assertNotNull(prop, "tickrust.classes.dir system property must be set by build.gradle");
        String first = prop.split(java.io.File.pathSeparator)[0];
        return Path.of(first);
    }

    private Path resourcesRoot() {
        String prop = System.getProperty("tickrust.resources.dir");
        assertNotNull(prop, "tickrust.resources.dir system property must be set by build.gradle");
        return Path.of(prop);
    }

    private List<String> loadMixinsFromJson() throws IOException {
        Path jsonPath = resourcesRoot().resolve("tickrust.mixins.json");
        assertTrue(Files.exists(jsonPath), "tickrust.mixins.json missing");
        JsonObject root = JsonParser.parseString(Files.readString(jsonPath, StandardCharsets.UTF_8)).getAsJsonObject();
        String pkg = root.get("package").getAsString();
        List<String> out = new ArrayList<>();
        for (String key : List.of("mixins", "client", "server")) {
            if (root.has(key)) {
                JsonArray arr = root.getAsJsonArray(key);
                for (JsonElement el : arr) {
                    out.add(pkg + "." + el.getAsString());
                }
            }
        }
        return out;
    }

    @Test
    void mixinsJsonAndPluginRulesStay1To1AndDeletedMixinsAbsent() throws IOException {
        List<String> jsonMixins = loadMixinsFromJson();
        assertEquals(EXPECTED_MIXIN_COUNT, jsonMixins.size(), "Expected exactly 98 mixins in tickrust.mixins.json");
        Set<String> jsonSet = new HashSet<>(jsonMixins);
        assertEquals(jsonMixins.size(), jsonSet.size(), "Duplicate entries in tickrust.mixins.json");

        // Confirm deleted broken/negative-ROI mixins are completely absent
        assertFalse(jsonSet.contains("me.thanhtnt2.tickrust.mixin.compat.create.ChuteBlockEntityMixin"));
        assertFalse(jsonSet.contains("me.thanhtnt2.tickrust.mixin.core.ChunkMapTrackerMixin"));
        assertFalse(jsonSet.contains("me.thanhtnt2.tickrust.mixin.compat.mobs.VillagerGuardDutyMixin"));

        Set<String> pluginSet = TickRustMixinPlugin.registeredMixins();
        List<String> missingInPlugin = new ArrayList<>();
        for (String m : jsonSet) {
            if (!pluginSet.contains(m)) missingInPlugin.add(m);
        }
        List<String> extraInPlugin = new ArrayList<>();
        for (String m : pluginSet) {
            if (!jsonSet.contains(m)) extraInPlugin.add(m);
        }
        assertTrue(missingInPlugin.isEmpty(), "Mixins in tickrust.mixins.json missing from TickRustMixinPlugin: " + missingInPlugin);
        assertTrue(extraInPlugin.isEmpty(), "Orphan rules in TickRustMixinPlugin not in tickrust.mixins.json: " + extraInPlugin);

        Path clsRoot = classesRoot();
        for (String m : jsonSet) {
            Path clsFile = clsRoot.resolve(m.replace('.', '/') + ".class");
            assertTrue(Files.exists(clsFile), "Compiled mixin class missing: " + clsFile);
        }
        assertFalse(Files.exists(clsRoot.resolve("me/thanhtnt2/tickrust/mixin/compat/create/ChuteBlockEntityMixin.class")));
        assertFalse(Files.exists(clsRoot.resolve("me/thanhtnt2/tickrust/mixin/core/ChunkMapTrackerMixin.class")));
        assertFalse(Files.exists(clsRoot.resolve("me/thanhtnt2/tickrust/mixin/compat/mobs/VillagerGuardDutyMixin.class")));
        System.out.printf("[TickRust Bytecode Audit] Verified 1-to-1 sync for %d mixins.%n", jsonSet.size());
    }

    @Test
    void everyMixin98Of98StrictAsmVerifiedAcrossAll3InstancesPlusC2meAndDoesPotatoTick(@TempDir Path tempDir) throws IOException {
        List<String> jsonMixins = loadMixinsFromJson();
        Path clsRoot = classesRoot();

        Map<String, ClassNode> mixinByName = new LinkedHashMap<>();
        for (String m : jsonMixins) {
            ClassNode cn = readClassNode(clsRoot.resolve(m.replace('.', '/') + ".class"));
            assertFalse(extractMixinTargets(cn).isEmpty(), "Mixin has no @Mixin target: " + m);
            mixinByName.put(m, cn);
        }

        Map<String, ClassSource> baseArtifacts = indexBaseArtifacts();
        assertTrue(baseArtifacts.containsKey("net/minecraft/server/level/ServerLevel"),
                "neoforge-21.1.268-merged.jar must be indexed in baseArtifacts");

        TickRustStartupConfig defaultCfg = TickRustStartupConfig.forPath(tempDir.resolve("default-startup.toml"));
        assertFalse(defaultCfg.isModuleMixinEnabled(TickRustModuleId.CORE_ADAPTIVE_MSPT_GOVERNOR));
        assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_GOVERNOR_BE, defaultCfg, Set.of(), Set.of()));
        assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_GOVERNOR_ENTITY, defaultCfg, Set.of(), Set.of()));

        TickRustStartupConfig allEnabledCfg = TickRustStartupConfig.forPath(tempDir.resolve("all-enabled-startup.toml"));
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            allEnabledCfg.setModuleMixinEnabled(id, true);
        }

        Map<String, InstanceIndex> indexedInstances = new LinkedHashMap<>();
        Set<String> verifiedUniqueMixins = new HashSet<>();
        List<String> failures = new ArrayList<>();

        for (InstanceSpec spec : INSTANCES) {
            assertTrue(Files.isDirectory(spec.modsDir()), "Instance mods dir missing: " + spec.modsDir());
            InstanceIndex idx = buildInstanceIndex(spec.name(), listJarsInDir(spec.modsDir()), baseArtifacts);
            indexedInstances.put(spec.name(), idx);

            int appliedCount = 0;
            int[] counters = new int[6]; // inject, wrapCond/Op, shadow/accessor, @At, static/sig checks, accessors

            for (Map.Entry<String, ClassNode> entry : mixinByName.entrySet()) {
                String mixinName = entry.getKey();
                ClassNode mixinNode = entry.getValue();
                if (!TickRustMixinPlugin.evaluateRuleForTest(mixinName, allEnabledCfg, idx.modIds, idx.dotClasses)) {
                    continue;
                }
                appliedCount++;
                verifyMixinAgainstInstanceStrict(idx, mixinNode, counters, failures);
                verifiedUniqueMixins.add(mixinName);
            }

            System.out.printf(
                    "[TickRust Strict ASM :: %s] %d/%d mixins applied across %d mod JARs (%d modIds): %d @Inject, %d @Wrap*, %d @Shadow/@Accessor, %d @At(INVOKE/FIELD/NEW), %d failures.%n",
                    spec.name(), appliedCount, mixinByName.size(), idx.modJars.size(), idx.modIds.size(),
                    counters[0], counters[1], counters[2], counters[3], failures.size()
            );
            assertTrue(appliedCount >= 20, "Expected core+compat mixins to apply in " + spec.name());
        }

        // Index Downloads C2ME 0.3.0 + DoesPotatoTick 5.6.4 (including all 20 C2ME META-INF/jars/*.jar sub-mods!)
        assertTrue(Files.isRegularFile(C2ME_JAR), "C2ME jar missing: " + C2ME_JAR);
        assertTrue(Files.isRegularFile(DPT_JAR), "DoesPotatoTick jar missing: " + DPT_JAR);
        InstanceIndex downloadsIdx = buildInstanceIndex("downloads-c2me-dpt", List.of(C2ME_JAR, DPT_JAR), baseArtifacts);
        assertTrue(downloadsIdx.modIds.contains("c2me"), "C2ME root modId missing");
        assertTrue(downloadsIdx.modIds.contains("c2me_rewrites_chunk_system"), "C2ME nested META-INF/jars c2me_rewrites_chunk_system missing");
        assertTrue(downloadsIdx.modIds.contains("c2me_rewrites_chunkio"), "C2ME nested META-INF/jars c2me_rewrites_chunkio missing");
        assertTrue(downloadsIdx.modIds.contains("doespotatotick"), "DoesPotatoTick modId missing");
        assertTrue(downloadsIdx.dotClasses.contains("me.kall.doespotatotick.integration.ClaimManager"),
                "DoesPotatoTick ClaimManager class missing");

        // Verify DoesPotatoTickClaimCacheMixin strictly against real ClaimManager bytecode!
        assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_DPT_CLAIM, allEnabledCfg, downloadsIdx.modIds, downloadsIdx.dotClasses));
        int[] dlCounters = new int[6];
        verifyMixinAgainstInstanceStrict(downloadsIdx, mixinByName.get(MIXIN_DPT_CLAIM), dlCounters, failures);
        verifiedUniqueMixins.add(MIXIN_DPT_CLAIM);

        // Verify C2ME P3 stand-down on real C2ME 0.3.0 modIds!
        assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_POI_CHUNKMAP, allEnabledCfg, downloadsIdx.modIds, downloadsIdx.dotClasses),
                "CoreChunkMapPoiPrefetchMixin MUST stand down under C2ME 0.3.0");
        assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_POI_SECTION, allEnabledCfg, downloadsIdx.modIds, downloadsIdx.dotClasses),
                "CoreSectionStoragePrefetchMixin MUST stand down under C2ME 0.3.0");
        // Verify P3 mixins themselves strictly against neoforge-21.1.268-merged.jar when C2ME is absent
        assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_POI_CHUNKMAP, allEnabledCfg, Set.of(), downloadsIdx.dotClasses));
        assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_POI_SECTION, allEnabledCfg, Set.of(), downloadsIdx.dotClasses));

        // Verify stood-down mixins in instances explicitly against their target bytecode as well!
        InstanceIndex ntm = indexedInstances.get("ntm-1-21-1");
        InstanceIndex createOnly = indexedInstances.get("create-only");
        InstanceIndex ihp3 = indexedInstances.get("industrialization-hard-part-3");

        int[] sdCounters = new int[6];
        for (String sdMixin : List.of(MIXIN_LIVING_PUSH, MIXIN_LIVING_LOS, MIXIN_RANDOM_TICK_SKIP, MIXIN_ITEM_MERGE)) {
            verifyMixinAgainstInstanceStrict(createOnly, mixinByName.get(sdMixin), sdCounters, failures);
            verifiedUniqueMixins.add(sdMixin);
        }
        verifyMixinAgainstInstanceStrict(ntm, mixinByName.get(MIXIN_BIC_ANIM), sdCounters, failures);
        verifyMixinAgainstInstanceStrict(ntm, mixinByName.get(MIXIN_AD_ASTRA_GRAV), sdCounters, failures);
        verifyMixinAgainstInstanceStrict(ihp3, mixinByName.get(MIXIN_FF_FAST_PATH), sdCounters, failures);
        verifiedUniqueMixins.add(MIXIN_BIC_ANIM);
        verifiedUniqueMixins.add(MIXIN_AD_ASTRA_GRAV);
        verifiedUniqueMixins.add(MIXIN_FF_FAST_PATH);

        List<String> unverified = new ArrayList<>();
        for (String m : jsonMixins) {
            if (!verifiedUniqueMixins.contains(m)) unverified.add(m);
        }
        assertTrue(unverified.isEmpty(), "Some mixins were never verified against real bytecode: " + unverified);
        assertEquals(EXPECTED_MIXIN_COUNT, verifiedUniqueMixins.size(), "Must verify 98/98 mixins!");
        assertTrue(failures.isEmpty(), "Strict Per-Instance ASM Mixin Bytecode Audit FAILED:\n - " + String.join("\n - ", failures));
    }

    @Test
    void pluginShouldApplyMixinLithiumDefaultOnVsOptInC2meDptForgeRustAndEcosystemRules(@TempDir Path tempDir) throws IOException {
        String prevConfigDir = System.getProperty("tickrust.config.dir");
        try {
            // 1. Live TickRustMixinPlugin.shouldApplyMixin() invocation (closing Blind Spot #9!)
            TickRustMixinPlugin plugin = new TickRustMixinPlugin();
            plugin.onLoad("me.thanhtnt2.tickrust.mixin");
            assertTrue(plugin.shouldApplyMixin("net.minecraft.world.level.Explosion", MIXIN_EXPLOSION_DDA),
                    "Live shouldApplyMixin must apply Core ExplosionDdaMixin in default config");
            assertFalse(plugin.shouldApplyMixin("net.minecraft.server.level.ServerLevel", MIXIN_GOVERNOR_ENTITY),
                    "Live shouldApplyMixin must NOT apply opt-in GovernorEntityMixin by default");
            assertFalse(plugin.shouldApplyMixin("me.kall.doespotatotick.integration.ClaimManager", MIXIN_DPT_CLAIM),
                    "Live shouldApplyMixin must skip compat mixin when target mod is not loaded in LoadingModList");

            // 2. Lithium 0.15.4 Default-ON vs Opt-In via real LithiumCompatProbe + temp config dir
            Path defaultDir = tempDir.resolve("lithium-default");
            Files.createDirectories(defaultDir);
            System.setProperty("tickrust.config.dir", defaultDir.toString());
            LithiumCompatProbe.resetCacheForTest();

            TickRustStartupConfig cfg = TickRustStartupConfig.forPath(defaultDir.resolve("tickrust-startup.toml"));
            Set<String> withLithium = Set.of("lithium");
            assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_LIVING_PUSH, cfg, withLithium, Set.of()),
                    "Lithium Default-ON (unpushable_cramming=true) must stand down LivingEntityPushMixin");
            assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_LIVING_LOS, cfg, withLithium, Set.of()),
                    "Lithium Default-ON (world.raycast=true) must stand down LivingEntityLosMixin");
            assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_PATHFINDER, cfg, withLithium, Set.of()),
                    "Lithium Default-OFF (ai.pathing=false) must ALLOW PathFinderMixin");
            assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_PATH_MEMO, cfg, withLithium, Set.of()),
                    "Lithium Default-OFF (ai.pathing=false) must ALLOW PathNavigationMemoMixin");
            assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_ITEM_MERGE, cfg, withLithium, Set.of()),
                    "Lithium Default-OFF (experimental.item_entity_merging=false) must ALLOW ItemEntityMergeMixin");
            assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_PROFILER_FAST, cfg, withLithium, Set.of()),
                    "Lithium Default-OFF (profiler=false) must ALLOW CoreLevelProfilerFastPathMixin");
            assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_EXPLOSION_DDA, cfg, withLithium, Set.of()),
                    "v2.1.0 AVX2 ExplosionDdaMixin stays active alongside Lithium");
            assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_INLINE_COLLIDE, cfg, withLithium, Set.of()),
                    "v2.1.0 Priority-1100 CoreEntityBlockCollideMixin stays active alongside Lithium");

            // Now turn ON Lithium Opt-In rules in lithium.properties!
            Path optInDir = tempDir.resolve("lithium-optin");
            Files.createDirectories(optInDir);
            Files.writeString(optInDir.resolve("lithium.properties"),
                    "mixin.ai.pathing=true\nmixin.experimental=true\nmixin.experimental.entity.item_entity_merging=true\nmixin.profiler=true\n",
                    StandardCharsets.UTF_8);
            System.setProperty("tickrust.config.dir", optInDir.toString());
            LithiumCompatProbe.resetCacheForTest();

            assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_PATHFINDER, cfg, withLithium, Set.of()),
                    "Lithium Opt-In ai.pathing=true must stand down PathFinderMixin");
            assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_PATH_MEMO, cfg, withLithium, Set.of()),
                    "Lithium Opt-In ai.pathing=true must stand down PathNavigationMemoMixin");
            assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_ITEM_MERGE, cfg, withLithium, Set.of()),
                    "Lithium Opt-In item_entity_merging=true must stand down ItemEntityMergeMixin");
            assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_PROFILER_FAST, cfg, withLithium, Set.of()),
                    "Lithium Opt-In profiler=true must stand down CoreLevelProfilerFastPathMixin");

            // 3. C2ME, DoesPotatoTick, ForgeRust, GetItTogetherDrops, Clumps, FluidLogged, ImprovedMobs
            for (String c2meMod : List.of("c2me", "c2me_rewrites_chunk_system", "c2me_rewrites_chunkio", "c2me_threading_chunkio")) {
                assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_POI_CHUNKMAP, cfg, Set.of(c2meMod), Set.of()),
                        "C2ME sub-mod " + c2meMod + " must stand down CoreChunkMapPoiPrefetchMixin");
                assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_POI_SECTION, cfg, Set.of(c2meMod), Set.of()),
                        "C2ME sub-mod " + c2meMod + " must stand down CoreSectionStoragePrefetchMixin");
            }
            assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_DPT_CLAIM, cfg,
                    Set.of("doespotatotick"), Set.of("me.kall.doespotatotick.integration.ClaimManager")));
            assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_DPT_CLAIM, cfg, Set.of("doespotatotick"), Set.of()));
            assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_PATHFINDER, cfg, Set.of("forgerust"), Set.of()),
                    "ForgeRust coexists cleanly with Core mixins");
            assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_ITEM_MERGE, cfg, Set.of("getittogetherdrops"), Set.of()),
                    "GetItTogetherDrops must stand down ItemEntityMergeMixin");
            assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_EXPERIENCE_ORB, cfg, Set.of("clumps"), Set.of()),
                    "Clumps must stand down ExperienceOrbMergeMixin");
            assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_RANDOM_TICK_SKIP, cfg, Set.of("fluidlogged"), Set.of()),
                    "FluidLogged must stand down CoreRandomTickSkipMixin");
            assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_FF_FAST_PATH, cfg, Set.of("flowing_fluids", "fluidlogged"), Set.of()),
                    "FluidLogged must stand down FlowingFluidTickFastPathMixin");
            assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_LIVING_LOS, cfg, Set.of("improvedmobs"), Set.of()),
                    "ImprovedMobs must stand down LivingEntityLosMixin");
        } finally {
            if (prevConfigDir == null) {
                System.clearProperty("tickrust.config.dir");
            } else {
                System.setProperty("tickrust.config.dir", prevConfigDir);
            }
            LithiumCompatProbe.resetCacheForTest();
        }
    }

    @Test
    void jasione6Of6FullBytecodeAuditAllCompiledClasses() throws IOException {
        Path clsRoot = classesRoot();
        List<String> violations = new ArrayList<>();
        int scanned = 0;

        try (Stream<Path> walk = Files.walk(clsRoot)) {
            List<Path> classFiles = walk.filter(p -> p.toString().endsWith(".class")).toList();
            for (Path cf : classFiles) {
                ClassNode cn = readClassNode(cf);
                scanned++;
                boolean isEnum = (cn.access & Opcodes.ACC_ENUM) != 0;
                boolean isMixin = cn.name.contains("/mixin/")
                        || hasAnnotation(cn.visibleAnnotations, "Lorg/spongepowered/asm/mixin/Mixin;")
                        || hasAnnotation(cn.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/Mixin;");

                // Rule 4: No IExtensibleEnum implementations
                if (cn.interfaces != null) {
                    for (String iface : cn.interfaces) {
                        if (iface.endsWith("IExtensibleEnum")) {
                            violations.add(cn.name + ": implements " + iface + " (Jasione Rule 4)");
                        }
                    }
                }

                for (MethodNode mn : cn.methods) {
                    // Rule 1: Non-enum static values() returning Self[]
                    if (!isEnum
                            && (mn.access & Opcodes.ACC_STATIC) != 0
                            && "values".equals(mn.name)
                            && mn.desc.equals("()[L" + cn.name + ";")) {
                        violations.add(cn.name + ": non-enum declares static values() returning Self[] (Jasione Rule 1)");
                    }

                    if (mn.instructions == null) continue;
                    boolean sawEnumValuesArray = false;
                    for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                        // Rule 2: ZERO static Enum.values() calls outside <clinit> across ALL compiled classes!
                        if (insn instanceof MethodInsnNode min
                                && min.getOpcode() == Opcodes.INVOKESTATIC
                                && "values".equals(min.name)
                                && min.desc.startsWith("()[L")) {
                            if (!"<clinit>".equals(mn.name)) {
                                violations.add(cn.name + "." + mn.name + ": calls " + min.owner + ".values() outside <clinit> (Jasione Rule 2)");
                            }
                            if (isMixin) {
                                violations.add(cn.name + "." + mn.name + ": calls " + min.owner + ".values() inside @Mixin (Jasione Rule 6)");
                            }
                            sawEnumValuesArray = true;
                        }
                        // Rule 3: No AASTORE mutating an enum values array in same method
                        if (sawEnumValuesArray && insn.getOpcode() == Opcodes.AASTORE) {
                            violations.add(cn.name + "." + mn.name + ": AASTORE after Enum.values() (Jasione Rule 3)");
                        }
                        // Rule 5: No reflection access to synthetic $VALUES field
                        if (insn instanceof LdcInsnNode ldc && "$VALUES".equals(ldc.cst)) {
                            violations.add(cn.name + "." + mn.name + ": references synthetic $VALUES string (Jasione Rule 5)");
                        }
                        if (insn instanceof FieldInsnNode fin && "$VALUES".equals(fin.name) && !isEnum) {
                            violations.add(cn.name + "." + mn.name + ": accesses synthetic $VALUES on " + fin.owner + " (Jasione Rule 5)");
                        }
                    }
                }
            }
        }
        assertTrue(scanned >= 200, "Expected >=200 compiled classes, scanned " + scanned);
        System.out.printf("[TickRust Jasione 6/6 Audit] Scanned %d compiled classes: %d violations.%n", scanned, violations.size());
        assertTrue(violations.isEmpty(), "Jasione 6/6 Bytecode Audit FAILED:\n - " + String.join("\n - ", violations));
    }

    @Test
    void fullPackageBoundaryDedicatedServerAndZeroEagerCompatRefsAudit() throws IOException {
        Path clsRoot = classesRoot();
        List<String> violations = new ArrayList<>();
        int scanned = 0;

        try (Stream<Path> walk = Files.walk(clsRoot)) {
            for (Path cf : walk.filter(p -> p.toString().endsWith(".class")).toList()) {
                ClassNode cn = readClassNode(cf);
                scanned++;
                Set<String> refs = collectReferencedInternalClasses(cn);

                // 1. API package isolation
                if (cn.name.startsWith("me/thanhtnt2/tickrust/api/")) {
                    for (String ref : refs) {
                        if (ref.startsWith("me/thanhtnt2/tickrust/") && !ref.startsWith("me/thanhtnt2/tickrust/api/")) {
                            violations.add(cn.name + ": API class leaks internal dependency " + ref);
                        }
                    }
                }

                // 2. EVERY non-client class must have 0 net/minecraft/client, blaze3d, and yacl3 references (Blind Spot #8!)
                boolean isClientPkg = cn.name.startsWith("me/thanhtnt2/tickrust/client/");
                if (!isClientPkg) {
                    for (String ref : refs) {
                        if (ref.startsWith("net/minecraft/client/")
                                || ref.startsWith("com/mojang/blaze3d/")
                                || ref.startsWith("dev/isxander/yacl3/")) {
                            violations.add(cn.name + ": non-client class references client/YACL class " + ref);
                        }
                    }
                }

                // 3. TickRustClient & TickRustConfigScreenRouter must have 0 YACL references
                if (cn.name.equals("me/thanhtnt2/tickrust/client/TickRustClient")
                        || cn.name.equals("me/thanhtnt2/tickrust/client/TickRustConfigScreenRouter")) {
                    for (String ref : refs) {
                        if (ref.startsWith("dev/isxander/yacl3/")) {
                            violations.add(cn.name + ": directly references YACL class " + ref);
                        }
                    }
                }

                // 4. TickRust.class must have 0 direct .compat. references (TR-AUD-039!)
                if (cn.name.equals("me/thanhtnt2/tickrust/TickRust")) {
                    for (String ref : refs) {
                        if (ref.startsWith("me/thanhtnt2/tickrust/compat/")) {
                            violations.add(cn.name + ": eager direct reference to compat class " + ref + " (TR-AUD-039)");
                        }
                    }
                }
            }
        }
        System.out.printf("[TickRust Boundary & Server Isolation Audit] Scanned %d classes: %d violations.%n", scanned, violations.size());
        assertTrue(violations.isEmpty(), "Package / Dedicated Server Isolation Audit FAILED:\n - " + String.join("\n - ", violations));
    }

    @Test
    void mixinPackageStrictIsolationAudit() throws IOException {
        Path mixinDir = classesRoot().resolve("me/thanhtnt2/tickrust/mixin");
        assertTrue(Files.isDirectory(mixinDir));
        List<String> violations = new ArrayList<>();
        int scanned = 0;

        try (Stream<Path> walk = Files.walk(mixinDir)) {
            for (Path cf : walk.filter(p -> p.toString().endsWith(".class")).toList()) {
                scanned++;
                String fileName = cf.getFileName().toString();
                ClassNode cn = readClassNode(cf);
                if (fileName.contains("$")) {
                    violations.add(cn.name + ": inner/nested class inside declared mixin package");
                    continue;
                }
                boolean isMixin = hasAnnotation(cn.visibleAnnotations, "Lorg/spongepowered/asm/mixin/Mixin;")
                        || hasAnnotation(cn.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/Mixin;");
                if (!isMixin) {
                    violations.add(cn.name + ": non-@Mixin class inside declared mixin package");
                }
                for (MethodNode mn : cn.methods) {
                    if ("<clinit>".equals(mn.name)) {
                        violations.add(cn.name + ": @Mixin contains static initializer <clinit>");
                    }
                    if (mn.instructions != null) {
                        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                            if (insn instanceof InvokeDynamicInsnNode) {
                                violations.add(cn.name + "." + mn.name + ": @Mixin contains invokedynamic/lambda");
                                break;
                            }
                        }
                    }
                }
            }
        }
        assertEquals(EXPECTED_MIXIN_COUNT, scanned, "Expected exactly 98 classes in mixin package");
        assertTrue(violations.isEmpty(), "Mixin Package Strict Isolation Audit FAILED:\n - " + String.join("\n - ", violations));
    }

    @Test
    void ecosystemCoexistence24Of24CaoBlacklistC2meJijAndZeroDestructiveMixins(@TempDir Path tempDir) throws IOException {
        List<String> jsonMixins = loadMixinsFromJson();
        Path clsRoot = classesRoot();

        Map<String, ClassNode> mixinNodes = new LinkedHashMap<>();
        Set<String> allOurTargets = new HashSet<>();
        List<String> destructiveViolations = new ArrayList<>();
        for (String m : jsonMixins) {
            ClassNode cn = readClassNode(clsRoot.resolve(m.replace('.', '/') + ".class"));
            mixinNodes.put(m, cn);
            allOurTargets.addAll(extractMixinTargets(cn));
            for (MethodNode mn : cn.methods) {
                if (hasAnnotation(mn.visibleAnnotations, ANN_OVERWRITE)
                        || hasAnnotation(mn.invisibleAnnotations, ANN_OVERWRITE)
                        || hasAnnotation(mn.visibleAnnotations, ANN_REDIRECT)
                        || hasAnnotation(mn.invisibleAnnotations, ANN_REDIRECT)) {
                    destructiveViolations.add(m + "." + mn.name + " uses @Overwrite or @Redirect");
                }
            }
        }
        assertTrue(destructiveViolations.isEmpty(), "TickRust must use only non-destructive @Inject/@Wrap*: " + destructiveViolations);

        // Explicitly verify 24/24 CreateAdvancedOptimization blacklist targets from real JAR!
        assertTrue(Files.isRegularFile(CAO_JAR), "CAO jar missing: " + CAO_JAR);
        Set<String> caoBlacklistTargets = extractCaoNonAccessorTargets(CAO_JAR);
        assertEquals(24, caoBlacklistTargets.size(), "Expected 24 non-accessor CAO target classes, got " + caoBlacklistTargets.size());
        for (String caoTarget : caoBlacklistTargets) {
            assertFalse(allOurTargets.contains(caoTarget),
                    "TickRust MUST NOT target CreateAdvancedOptimization blacklisted class: " + caoTarget);
        }

        List<String> guardedPrefixes = List.of(
                "forgerust", "modernfix", "ferritecore", "sodium", "jasione", "lithium",
                "servercore", "createadvancedoptimization", "toms_storage_star_optimized",
                "industrialization_overdrive", "regrowthcompat", "nuclearradiationcompatibility",
                "fluidcompat", "collections-of-optimizations", "fluidlogged", "clumps",
                "immersive_optimization", "krypton_fnp", "invasiveopts", "myuniversaltweaks",
                "adaptive_performance_tweaks", "scalablelux", "getittogetherdrops", "c2me", "doespotatotick"
        );
        Set<String> exclusiveCompatPrefixes = Set.of(
                "createadvancedoptimization", "toms_storage_star_optimized",
                "industrialization_overdrive", "regrowthcompat", "nuclearradiationcompatibility",
                "fluidcompat"
        );

        Map<String, ClassSource> baseArtifacts = indexBaseArtifacts();
        TickRustStartupConfig allEnabledCfg = TickRustStartupConfig.forPath(tempDir.resolve("eco-startup.toml"));
        for (TickRustModuleId id : TickRustModuleId.ALL) {
            allEnabledCfg.setModuleMixinEnabled(id, true);
        }

        int scannedOptJars = 0;
        int nestedJijMixinsScanned = 0;
        List<String> collisions = new ArrayList<>();

        for (InstanceSpec spec : INSTANCES) {
            List<Path> jars = new ArrayList<>(listJarsInDir(spec.modsDir()));
            jars.add(C2ME_JAR);
            jars.add(DPT_JAR);
            InstanceIndex idx = buildInstanceIndex(spec.name(), jars, baseArtifacts);

            Map<String, Set<String>> appliedTargetMethods = new HashMap<>();
            for (Map.Entry<String, ClassNode> e : mixinNodes.entrySet()) {
                if (!TickRustMixinPlugin.evaluateRuleForTest(e.getKey(), allEnabledCfg, idx.modIds, idx.dotClasses)) {
                    continue;
                }
                Set<String> injectedNames = extractInjectedMethodNames(e.getValue());
                for (String t : extractMixinTargets(e.getValue())) {
                    appliedTargetMethods.computeIfAbsent(t, k -> new HashSet<>()).addAll(injectedNames);
                }
            }

            for (Path jarPath : jars) {
                String lower = jarPath.getFileName().toString().toLowerCase(Locale.ROOT);
                String matchedMod = null;
                for (String pfx : guardedPrefixes) {
                    if (lower.contains(pfx)) {
                        matchedMod = pfx;
                        break;
                    }
                }
                if (matchedMod == null) continue;
                scannedOptJars++;
                boolean isExclusive = exclusiveCompatPrefixes.contains(matchedMod);
                List<ClassNode> optMixins = loadAllMixinClassNodesIncludingJij(jarPath);
                nestedJijMixinsScanned += optMixins.size();

                for (ClassNode cn : optMixins) {
                    List<String> otherTargets = extractMixinTargets(cn);
                    Set<String> otherMethods = extractInjectedMethodNames(cn);
                    for (String target : otherTargets) {
                        Set<String> ourMethods = appliedTargetMethods.get(target);
                        if (ourMethods == null) continue;
                        if (isExclusive && !target.startsWith("net/minecraft/")) {
                            for (String om : otherMethods) {
                                if (ourMethods.contains(om)) {
                                    collisions.add(spec.name() + ": " + matchedMod + " (" + cn.name + ") vs TickRust on " + target + "." + om);
                                }
                            }
                        } else if ("collections-of-optimizations".equals(matchedMod) && !target.startsWith("net/minecraft/")) {
                            for (String hm : extractHeadOrOverwriteMethodNames(cn)) {
                                if (ourMethods.contains(hm)) {
                                    collisions.add(spec.name() + ": CoO (" + cn.name + ") HEAD/@Overwrite vs TickRust on " + target + "." + hm);
                                }
                            }
                        } else if ("c2me".equals(matchedMod) && (target.equals("net/minecraft/world/level/chunk/storage/SectionStorage")
                                || target.equals("net/minecraft/server/level/ChunkMap"))) {
                            for (String om : otherMethods) {
                                if (ourMethods.contains(om)) {
                                    collisions.add(spec.name() + ": C2ME (" + cn.name + ") collided with TickRust P3 on " + target + "." + om);
                                }
                            }
                        }
                    }
                }
            }
        }
        System.out.printf(
                "[TickRust Deep Ecosystem Audit] Scanned %d optimization/compat JARs (%d mixin nodes incl. JiJ), 24/24 CAO clean, %d collisions.%n",
                scannedOptJars, nestedJijMixinsScanned, collisions.size()
        );
        assertTrue(scannedOptJars >= 20, "Expected >=20 optimization JARs across instances + C2ME/DPT");
        assertTrue(nestedJijMixinsScanned >= 50, "Expected JiJ mixin nodes from C2ME/Lithium/etc.");
        assertTrue(collisions.isEmpty(), "Ecosystem collision detected:\n - " + String.join("\n - ", collisions));
    }

    private static Set<String> extractCaoNonAccessorTargets(Path caoJar) throws IOException {
        Set<String> targets = new HashSet<>();
        try (JarFile jf = new JarFile(caoJar.toFile())) {
            JarEntry jsonEntry = jf.getJarEntry("createadvancedoptimization.mixins.json");
            assertNotNull(jsonEntry, "createadvancedoptimization.mixins.json missing");
            JsonObject root;
            try (InputStream is = jf.getInputStream(jsonEntry)) {
                root = JsonParser.parseString(new String(is.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            }
            String pkg = root.get("package").getAsString().replace('.', '/');
            for (JsonElement el : root.getAsJsonArray("mixins")) {
                String rel = el.getAsString();
                if (rel.startsWith("accessor.")) continue;
                JarEntry clsEntry = jf.getJarEntry(pkg + "/" + rel.replace('.', '/') + ".class");
                if (clsEntry != null) {
                    try (InputStream is = jf.getInputStream(clsEntry)) {
                        ClassNode cn = parseClassBytes(is.readAllBytes());
                        targets.addAll(extractMixinTargets(cn));
                    }
                }
            }
        }
        return targets;
    }

    private static List<ClassNode> loadAllMixinClassNodesIncludingJij(Path jarPath) {
        List<ClassNode> out = new ArrayList<>();
        try (JarFile jf = new JarFile(jarPath.toFile())) {
            Enumeration<JarEntry> en = jf.entries();
            while (en.hasMoreElements()) {
                JarEntry je = en.nextElement();
                String name = je.getName();
                if (name.endsWith(".class")) {
                    try (InputStream is = jf.getInputStream(je)) {
                        ClassNode cn = parseClassSkipCode(is.readAllBytes());
                        if (!extractMixinTargets(cn).isEmpty()) out.add(cn);
                    }
                } else if ((name.startsWith("META-INF/jarjar/") || name.startsWith("META-INF/jars/")) && name.endsWith(".jar")) {
                    try (InputStream is = jf.getInputStream(je); JarInputStream jis = new JarInputStream(is)) {
                        JarEntry inner;
                        while ((inner = jis.getNextJarEntry()) != null) {
                            if (inner.getName().endsWith(".class")) {
                                ClassNode cn = parseClassSkipCode(readAllStreamBytes(jis));
                                if (!extractMixinTargets(cn).isEmpty()) out.add(cn);
                            }
                        }
                    } catch (IOException ignored) {
                    }
                }
            }
        } catch (IOException ignored) {
        }
        return out;
    }

    private static void verifyMixinAgainstInstanceStrict(
            InstanceIndex inst,
            ClassNode mixin,
            int[] counters,
            List<String> failures
    ) {
        for (MethodNode mn : mixin.methods) {
            if (hasAnnotation(mn.visibleAnnotations, ANN_OVERWRITE)
                    || hasAnnotation(mn.invisibleAnnotations, ANN_OVERWRITE)) {
                failures.add(inst.name + " :: " + mixin.name + "." + mn.name + ": FORBIDDEN @Overwrite detected");
            }
        }

        List<String> targets = extractMixinTargets(mixin);
        for (String targetInternal : targets) {
            if (FORBIDDEN_THIRD_PARTY_TARGETS.contains(targetInternal)) {
                failures.add(inst.name + " :: " + mixin.name + ": targets forbidden third-party class " + targetInternal);
            }
            ClassNode targetNode = inst.loadClass(targetInternal);
            if (targetNode == null) {
                failures.add(inst.name + " :: " + mixin.name + ": target class NOT FOUND in instance: " + targetInternal);
                continue;
            }

            // Verify @Shadow fields (including static flag!)
            for (FieldNode fn : mixin.fields) {
                if (hasAnnotation(fn.visibleAnnotations, ANN_SHADOW)
                        || hasAnnotation(fn.invisibleAnnotations, ANN_SHADOW)) {
                    FieldNode targetField = findFieldInHierarchy(targetNode, fn.name, fn.desc, inst);
                    if (targetField == null) {
                        failures.add(inst.name + " :: " + mixin.name + ": @Shadow field not found on " + targetInternal + ": " + fn.name + " " + fn.desc);
                    } else {
                        boolean shadowStatic = (fn.access & Opcodes.ACC_STATIC) != 0;
                        boolean targetStatic = (targetField.access & Opcodes.ACC_STATIC) != 0;
                        if (shadowStatic != targetStatic) {
                            failures.add(inst.name + " :: " + mixin.name + ": @Shadow field static mismatch on " + targetInternal + "." + fn.name);
                        }
                        counters[2]++;
                    }
                }
            }

            for (MethodNode mn : mixin.methods) {
                // Verify @Shadow methods (including static flag!)
                if (hasAnnotation(mn.visibleAnnotations, ANN_SHADOW)
                        || hasAnnotation(mn.invisibleAnnotations, ANN_SHADOW)) {
                    MethodNode targetMethod = findMethodInHierarchy(targetNode, mn.name, mn.desc, inst);
                    if (targetMethod == null) {
                        failures.add(inst.name + " :: " + mixin.name + ": @Shadow method not found on " + targetInternal + ": " + mn.name + mn.desc);
                    } else {
                        boolean shadowStatic = (mn.access & Opcodes.ACC_STATIC) != 0;
                        boolean targetStatic = (targetMethod.access & Opcodes.ACC_STATIC) != 0;
                        if (shadowStatic != targetStatic) {
                            failures.add(inst.name + " :: " + mixin.name + ": @Shadow method static mismatch on " + targetInternal + "." + mn.name);
                        }
                        counters[2]++;
                    }
                }

                List<AnnotationNode> allAnns = new ArrayList<>();
                if (mn.visibleAnnotations != null) allAnns.addAll(mn.visibleAnnotations);
                if (mn.invisibleAnnotations != null) allAnns.addAll(mn.invisibleAnnotations);

                for (AnnotationNode ann : allAnns) {
                    // Verify @Accessor targets (Blind Spot #1)
                    if (ANN_ACCESSOR.equals(ann.desc)) {
                        String fieldName = getStringAnnotationValue(ann, "value");
                        if (fieldName == null || fieldName.isEmpty()) {
                            fieldName = inferAccessorFieldName(mn.name);
                        }
                        Type mt = Type.getMethodType(mn.desc);
                        String expectedDesc = mt.getArgumentTypes().length == 0
                                ? mt.getReturnType().getDescriptor()
                                : mt.getArgumentTypes()[0].getDescriptor();
                        FieldNode tf = findFieldInHierarchy(targetNode, fieldName, expectedDesc, inst);
                        if (tf == null) {
                            failures.add(inst.name + " :: " + mixin.name + "." + mn.name
                                    + ": @Accessor field not found on " + targetInternal + ": " + fieldName + " " + expectedDesc);
                        } else {
                            counters[2]++;
                        }
                        continue;
                    }

                    boolean isInject = ANN_INJECT.equals(ann.desc);
                    boolean isWrapCond = ANN_WRAP_WITH_CONDITION.equals(ann.desc);
                    boolean isWrapOp = ANN_WRAP_OPERATION.equals(ann.desc);
                    boolean isOther = ANN_REDIRECT.equals(ann.desc) || ANN_MODIFY_VAR.equals(ann.desc);
                    if (!isInject && !isWrapCond && !isWrapOp && !isOther) {
                        continue;
                    }

                    List<String> methodSpecs = getStringListAnnotationValue(ann, "method");
                    List<AnnotationNode> atNodes = getAtAnnotations(ann);
                    for (String spec : methodSpecs) {
                        List<MethodNode> matchedList = findDeclaredMethods(targetNode, spec);
                        if (matchedList.isEmpty()) {
                            failures.add(inst.name + " :: " + mixin.name + "." + mn.name
                                    + ": target method NOT FOUND on " + targetInternal + ": " + spec);
                            continue;
                        }
                        // Overload ambiguity guard (Blind Spot #2)
                        if (spec.indexOf('(') < 0 && matchedList.size() > 1) {
                            Set<String> distinctDescs = new HashSet<>();
                            for (MethodNode m : matchedList) distinctDescs.add(m.desc);
                            if (distinctDescs.size() > 1) {
                                failures.add(inst.name + " :: " + mixin.name + "." + mn.name
                                        + ": ambiguous descriptor-less target method " + targetInternal + "." + spec + " matches " + distinctDescs);
                            }
                        }

                        MethodNode targetMethod = matchedList.get(0);
                        boolean targetStatic = (targetMethod.access & Opcodes.ACC_STATIC) != 0;
                        boolean handlerStatic = (mn.access & Opcodes.ACC_STATIC) != 0;

                        // Handler static & signature checks (Blind Spot #1)
                        if (targetStatic && !handlerStatic) {
                            failures.add(inst.name + " :: " + mixin.name + "." + mn.name
                                    + ": non-static handler targeting static method " + targetInternal + "." + spec);
                        }
                        Type handlerType = Type.getMethodType(mn.desc);
                        Type targetType = Type.getMethodType(targetMethod.desc);
                        if (isInject) {
                            counters[0]++;
                            boolean targetVoid = targetType.getReturnType().getSort() == Type.VOID;
                            boolean hasCi = false;
                            boolean hasCir = false;
                            for (Type arg : handlerType.getArgumentTypes()) {
                                if (DESC_CALLBACK_INFO.equals(arg.getDescriptor())) hasCi = true;
                                if (DESC_CALLBACK_INFO_RET.equals(arg.getDescriptor())) hasCir = true;
                            }
                            if (targetVoid && !hasCi) {
                                failures.add(inst.name + " :: " + mixin.name + "." + mn.name
                                        + ": @Inject into void method missing CallbackInfo");
                            }
                            if (!targetVoid && !hasCir) {
                                failures.add(inst.name + " :: " + mixin.name + "." + mn.name
                                        + ": @Inject into non-void method missing CallbackInfoReturnable");
                            }
                            if (handlerType.getReturnType().getSort() != Type.VOID) {
                                failures.add(inst.name + " :: " + mixin.name + "." + mn.name
                                        + ": @Inject handler must return void");
                            }
                        } else if (isWrapCond) {
                            counters[1]++;
                            if (handlerType.getReturnType().getSort() != Type.BOOLEAN) {
                                failures.add(inst.name + " :: " + mixin.name + "." + mn.name
                                        + ": @WrapWithCondition handler must return boolean");
                            }
                        } else if (isWrapOp) {
                            counters[1]++;
                            boolean hasOp = false;
                            for (Type arg : handlerType.getArgumentTypes()) {
                                if (DESC_ME_OPERATION.equals(arg.getDescriptor())) hasOp = true;
                            }
                            if (!hasOp) {
                                failures.add(inst.name + " :: " + mixin.name + "." + mn.name
                                        + ": @WrapOperation handler missing Operation parameter");
                            }
                        } else {
                            counters[0]++;
                        }

                        // Strict @At verification for INVOKE, INVOKE_ASSIGN, FIELD, NEW + ordinal bounds (Blind Spots #4 & #5)
                        for (AnnotationNode at : atNodes) {
                            String atVal = getStringAnnotationValue(at, "value");
                            String atTarget = getStringAnnotationValue(at, "target");
                            Integer ordinal = getIntAnnotationValue(at, "ordinal");
                            if (("INVOKE".equals(atVal) || "INVOKE_ASSIGN".equals(atVal)) && atTarget != null) {
                                int matchCount = countInvokeMatches(targetMethod, atTarget);
                                if (matchCount <= 0) {
                                    failures.add(inst.name + " :: " + mixin.name + "." + mn.name
                                            + ": @At(" + atVal + ") target NOT FOUND or MALFORMED in " + targetInternal + "." + spec + " -> " + atTarget);
                                } else if (ordinal != null && (ordinal < 0 || ordinal >= matchCount)) {
                                    failures.add(inst.name + " :: " + mixin.name + "." + mn.name
                                            + ": @At(" + atVal + ") ordinal=" + ordinal + " out of bounds (matches=" + matchCount + ")");
                                } else {
                                    counters[3]++;
                                }
                            } else if ("FIELD".equals(atVal) && atTarget != null) {
                                int matchCount = countFieldMatches(targetMethod, atTarget);
                                if (matchCount <= 0) {
                                    failures.add(inst.name + " :: " + mixin.name + "." + mn.name
                                            + ": @At(FIELD) target NOT FOUND or MALFORMED in " + targetInternal + "." + spec + " -> " + atTarget);
                                } else if (ordinal != null && (ordinal < 0 || ordinal >= matchCount)) {
                                    failures.add(inst.name + " :: " + mixin.name + "." + mn.name
                                            + ": @At(FIELD) ordinal=" + ordinal + " out of bounds (matches=" + matchCount + ")");
                                } else {
                                    counters[3]++;
                                }
                            } else if ("NEW".equals(atVal) && atTarget != null) {
                                int matchCount = countNewMatches(targetMethod, atTarget);
                                if (matchCount <= 0) {
                                    failures.add(inst.name + " :: " + mixin.name + "." + mn.name
                                            + ": @At(NEW) target NOT FOUND or MALFORMED in " + targetInternal + "." + spec + " -> " + atTarget);
                                } else if (ordinal != null && (ordinal < 0 || ordinal >= matchCount)) {
                                    failures.add(inst.name + " :: " + mixin.name + "." + mn.name
                                            + ": @At(NEW) ordinal=" + ordinal + " out of bounds (matches=" + matchCount + ")");
                                } else {
                                    counters[3]++;
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static String inferAccessorFieldName(String methodName) {
        String s = methodName;
        int dollar = s.indexOf('$');
        if (dollar >= 0) s = s.substring(dollar + 1);
        if (s.startsWith("get") && s.length() > 3) return Character.toLowerCase(s.charAt(3)) + s.substring(4);
        if (s.startsWith("set") && s.length() > 3) return Character.toLowerCase(s.charAt(3)) + s.substring(4);
        if (s.startsWith("is") && s.length() > 2) return Character.toLowerCase(s.charAt(2)) + s.substring(3);
        return s;
    }

    // Strict parser (Blind Spot #4): NEVER returns >0 on malformed syntax!
    private static int countInvokeMatches(MethodNode method, String targetSpec) {
        int semi = targetSpec.indexOf(';');
        int paren = targetSpec.indexOf('(');
        if (semi <= 1 || paren <= semi + 1 || !targetSpec.startsWith("L") || method.instructions == null) {
            return 0;
        }
        String owner = targetSpec.substring(1, semi);
        String name = targetSpec.substring(semi + 1, paren);
        String desc = targetSpec.substring(paren);
        int count = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode min
                    && min.owner.equals(owner)
                    && min.name.equals(name)
                    && min.desc.equals(desc)) {
                count++;
            }
        }
        return count;
    }

    private static int countFieldMatches(MethodNode method, String targetSpec) {
        int semi = targetSpec.indexOf(';');
        int colon = targetSpec.indexOf(':');
        if (semi <= 1 || colon <= semi + 1 || !targetSpec.startsWith("L") || method.instructions == null) {
            return 0;
        }
        String owner = targetSpec.substring(1, semi);
        String name = targetSpec.substring(semi + 1, colon);
        String desc = targetSpec.substring(colon + 1);
        int count = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode fin
                    && fin.owner.equals(owner)
                    && fin.name.equals(name)
                    && fin.desc.equals(desc)) {
                count++;
            }
        }
        return count;
    }

    private static int countNewMatches(MethodNode method, String targetSpec) {
        if (targetSpec == null || targetSpec.isEmpty() || method.instructions == null) {
            return 0;
        }
        String owner = targetSpec;
        int closeParen = owner.indexOf(')');
        if (closeParen >= 0) {
            owner = owner.substring(closeParen + 1);
        }
        if (owner.startsWith("L") && owner.endsWith(";")) {
            owner = owner.substring(1, owner.length() - 1);
        }
        owner = owner.replace('.', '/');
        if (owner.isEmpty() || owner.contains(";")) {
            return 0;
        }
        int count = 0;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof TypeInsnNode tin && tin.getOpcode() == Opcodes.NEW && owner.equals(tin.desc)) {
                count++;
            }
        }
        return count;
    }

    private static List<Path> listJarsInDir(Path dir) throws IOException {
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> p.getFileName().toString().endsWith(".jar")).sorted().toList();
        }
    }

    private static Map<String, ClassSource> indexBaseArtifacts() throws IOException {
        Map<String, ClassSource> map = new HashMap<>();
        Path artifactsDir = Path.of("build/moddev/artifacts");
        if (Files.isDirectory(artifactsDir)) {
            try (Stream<Path> s = Files.list(artifactsDir)) {
                for (Path jarPath : s.filter(p -> p.getFileName().toString().endsWith(".jar")).toList()) {
                    indexJarClassesOnly(jarPath, map);
                }
            }
        }
        return map;
    }

    private static InstanceIndex buildInstanceIndex(
            String name,
            List<Path> modJars,
            Map<String, ClassSource> baseArtifacts
    ) {
        Set<String> modIds = new HashSet<>();
        Map<String, ClassSource> classSources = new HashMap<>(baseArtifacts);

        for (Path jarPath : modJars) {
            try (JarFile jf = new JarFile(jarPath.toFile())) {
                Enumeration<JarEntry> en = jf.entries();
                while (en.hasMoreElements()) {
                    JarEntry je = en.nextElement();
                    String entryName = je.getName();
                    if (entryName.endsWith(".class")) {
                        String internal = entryName.substring(0, entryName.length() - 6);
                        classSources.putIfAbsent(internal, new ClassSource(jarPath, null));
                    } else if ("META-INF/neoforge.mods.toml".equals(entryName) || "META-INF/mods.toml".equals(entryName)) {
                        try (InputStream is = jf.getInputStream(je)) {
                            parseModIdsFromToml(new String(is.readAllBytes(), StandardCharsets.UTF_8), modIds);
                        }
                    } else if ((entryName.startsWith("META-INF/jarjar/") || entryName.startsWith("META-INF/jars/"))
                            && entryName.endsWith(".jar")) {
                        indexNestedJar(jf, je, jarPath, entryName, classSources, modIds);
                    }
                }
            } catch (IOException ignored) {
            }
        }

        Set<String> dotClasses = new HashSet<>(classSources.size() * 2);
        for (String internal : classSources.keySet()) {
            dotClasses.add(internal.replace('/', '.'));
        }
        return new InstanceIndex(name, modJars, modIds, classSources, dotClasses);
    }

    private static void indexJarClassesOnly(Path jarPath, Map<String, ClassSource> classSources) {
        try (JarFile jf = new JarFile(jarPath.toFile())) {
            Enumeration<JarEntry> en = jf.entries();
            while (en.hasMoreElements()) {
                JarEntry je = en.nextElement();
                String name = je.getName();
                if (name.endsWith(".class")) {
                    String internal = name.substring(0, name.length() - 6);
                    classSources.putIfAbsent(internal, new ClassSource(jarPath, null));
                }
            }
        } catch (IOException ignored) {
        }
    }

    private static void indexNestedJar(
            JarFile outerJar,
            JarEntry nestedEntry,
            Path outerPath,
            String nestedPath,
            Map<String, ClassSource> classSources,
            Set<String> modIds
    ) {
        try (InputStream is = outerJar.getInputStream(nestedEntry);
             JarInputStream jis = new JarInputStream(is)) {
            JarEntry inner;
            while ((inner = jis.getNextJarEntry()) != null) {
                String name = inner.getName();
                if (name.endsWith(".class")) {
                    String internal = name.substring(0, name.length() - 6);
                    classSources.putIfAbsent(internal, new ClassSource(outerPath, nestedPath));
                } else if ("META-INF/neoforge.mods.toml".equals(name) || "META-INF/mods.toml".equals(name)) {
                    parseModIdsFromToml(new String(readAllStreamBytes(jis), StandardCharsets.UTF_8), modIds);
                }
            }
        } catch (IOException ignored) {
        }
    }

    private static byte[] readAllStreamBytes(InputStream is) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) >= 0) {
            if (n > 0) out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static void parseModIdsFromToml(String toml, Set<String> outModIds) {
        boolean inModsBlock = false;
        for (String raw : toml.split("\\r?\\n")) {
            int hash = raw.indexOf('#');
            String line = (hash >= 0 ? raw.substring(0, hash) : raw).trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("[[mods]]")) {
                inModsBlock = true;
                continue;
            }
            if (line.startsWith("[")) {
                inModsBlock = false;
                continue;
            }
            if (inModsBlock) {
                Matcher m = MOD_ID_LINE.matcher(line);
                if (m.find()) {
                    outModIds.add(m.group(1));
                }
            }
        }
    }

    private static ClassNode readFromSource(ClassSource src, String internalName) {
        String entryName = internalName + ".class";
        try (JarFile jf = new JarFile(src.jarPath().toFile())) {
            if (src.nestedJarEntry() == null) {
                JarEntry je = jf.getJarEntry(entryName);
                if (je != null) {
                    try (InputStream is = jf.getInputStream(je)) {
                        return parseClassBytes(is.readAllBytes());
                    }
                }
            } else {
                JarEntry nested = jf.getJarEntry(src.nestedJarEntry());
                if (nested != null) {
                    try (InputStream is = jf.getInputStream(nested);
                         JarInputStream jis = new JarInputStream(is)) {
                        JarEntry inner;
                        while ((inner = jis.getNextJarEntry()) != null) {
                            if (entryName.equals(inner.getName())) {
                                return parseClassBytes(readAllStreamBytes(jis));
                            }
                        }
                    }
                }
            }
        } catch (IOException ignored) {
        }
        return null;
    }

    private static boolean isSafePlatformClass(String internalName) {
        for (String pfx : SAFE_CLASSPATH_PREFIXES) {
            if (internalName.startsWith(pfx)) return true;
        }
        return false;
    }

    private static ClassNode parseClassBytes(byte[] bytes) {
        ClassReader cr = new ClassReader(bytes);
        ClassNode cn = new ClassNode();
        cr.accept(cn, 0);
        return cn;
    }

    private static ClassNode parseClassSkipCode(byte[] bytes) {
        ClassReader cr = new ClassReader(bytes);
        ClassNode cn = new ClassNode();
        cr.accept(cn, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
        return cn;
    }

    private static ClassNode readClassNode(Path classFile) throws IOException {
        return parseClassBytes(Files.readAllBytes(classFile));
    }

    private static Set<String> extractInjectedMethodNames(ClassNode cn) {
        Set<String> names = new HashSet<>();
        for (MethodNode mn : cn.methods) {
            List<AnnotationNode> anns = new ArrayList<>();
            if (mn.visibleAnnotations != null) anns.addAll(mn.visibleAnnotations);
            if (mn.invisibleAnnotations != null) anns.addAll(mn.invisibleAnnotations);
            for (AnnotationNode ann : anns) {
                if (ann.desc.startsWith("Lorg/spongepowered/asm/mixin/injection/")
                        || ann.desc.equals(ANN_OVERWRITE)
                        || ann.desc.startsWith("Lcom/llamalad7/mixinextras/injector/")) {
                    for (String spec : getStringListAnnotationValue(ann, "method")) {
                        int paren = spec.indexOf('(');
                        names.add(paren >= 0 ? spec.substring(0, paren) : spec);
                    }
                    if (ann.desc.equals(ANN_OVERWRITE)) {
                        names.add(mn.name);
                    }
                }
            }
        }
        return names;
    }

    private static Set<String> extractHeadOrOverwriteMethodNames(ClassNode cn) {
        Set<String> names = new HashSet<>();
        for (MethodNode mn : cn.methods) {
            List<AnnotationNode> anns = new ArrayList<>();
            if (mn.visibleAnnotations != null) anns.addAll(mn.visibleAnnotations);
            if (mn.invisibleAnnotations != null) anns.addAll(mn.invisibleAnnotations);
            for (AnnotationNode ann : anns) {
                if (ANN_OVERWRITE.equals(ann.desc)) {
                    names.add(mn.name);
                } else if (ANN_INJECT.equals(ann.desc)) {
                    boolean hasHead = false;
                    for (AnnotationNode at : getAtAnnotations(ann)) {
                        if ("HEAD".equals(getStringAnnotationValue(at, "value"))) {
                            hasHead = true;
                            break;
                        }
                    }
                    if (hasHead) {
                        for (String spec : getStringListAnnotationValue(ann, "method")) {
                            int paren = spec.indexOf('(');
                            names.add(paren >= 0 ? spec.substring(0, paren) : spec);
                        }
                    }
                }
            }
        }
        return names;
    }

    private static List<String> extractMixinTargets(ClassNode cn) {
        List<String> targets = new ArrayList<>();
        List<AnnotationNode> anns = new ArrayList<>();
        if (cn.visibleAnnotations != null) anns.addAll(cn.visibleAnnotations);
        if (cn.invisibleAnnotations != null) anns.addAll(cn.invisibleAnnotations);
        for (AnnotationNode ann : anns) {
            if ("Lorg/spongepowered/asm/mixin/Mixin;".equals(ann.desc) && ann.values != null) {
                for (int i = 0; i < ann.values.size(); i += 2) {
                    String k = (String) ann.values.get(i);
                    Object v = ann.values.get(i + 1);
                    if ("value".equals(k) && v instanceof List<?> list) {
                        for (Object o : list) {
                            if (o instanceof Type t) targets.add(t.getInternalName());
                        }
                    } else if ("targets".equals(k) && v instanceof List<?> list) {
                        for (Object o : list) {
                            if (o instanceof String s) targets.add(s.replace('.', '/'));
                        }
                    }
                }
            }
        }
        return targets;
    }

    private static boolean hasAnnotation(List<AnnotationNode> anns, String desc) {
        if (anns == null) return false;
        for (AnnotationNode a : anns) {
            if (desc.equals(a.desc)) return true;
        }
        return false;
    }

    private static List<String> getStringListAnnotationValue(AnnotationNode ann, String key) {
        List<String> out = new ArrayList<>();
        if (ann.values == null) return out;
        for (int i = 0; i < ann.values.size(); i += 2) {
            if (key.equals(ann.values.get(i))) {
                Object v = ann.values.get(i + 1);
                if (v instanceof String s) out.add(s);
                else if (v instanceof List<?> list) {
                    for (Object o : list) {
                        if (o instanceof String s) out.add(s);
                    }
                }
            }
        }
        return out;
    }

    private static String getStringAnnotationValue(AnnotationNode ann, String key) {
        if (ann.values == null) return null;
        for (int i = 0; i < ann.values.size(); i += 2) {
            if (key.equals(ann.values.get(i)) && ann.values.get(i + 1) instanceof String s) {
                return s;
            }
        }
        return null;
    }

    private static Integer getIntAnnotationValue(AnnotationNode ann, String key) {
        if (ann.values == null) return null;
        for (int i = 0; i < ann.values.size(); i += 2) {
            if (key.equals(ann.values.get(i)) && ann.values.get(i + 1) instanceof Integer val) {
                return val;
            }
        }
        return null;
    }

    private static List<AnnotationNode> getAtAnnotations(AnnotationNode ann) {
        List<AnnotationNode> out = new ArrayList<>();
        if (ann.values == null) return out;
        for (int i = 0; i < ann.values.size(); i += 2) {
            if ("at".equals(ann.values.get(i))) {
                Object v = ann.values.get(i + 1);
                if (v instanceof AnnotationNode a) out.add(a);
                else if (v instanceof List<?> list) {
                    for (Object o : list) {
                        if (o instanceof AnnotationNode a) out.add(a);
                    }
                }
            }
        }
        return out;
    }

    private static List<MethodNode> findDeclaredMethods(ClassNode target, String spec) {
        int paren = spec.indexOf('(');
        String name = paren >= 0 ? spec.substring(0, paren) : spec;
        String desc = paren >= 0 ? spec.substring(paren) : null;
        List<MethodNode> out = new ArrayList<>();
        for (MethodNode mn : target.methods) {
            if (mn.name.equals(name) && (desc == null || mn.desc.equals(desc))) {
                out.add(mn);
            }
        }
        return out;
    }

    private static FieldNode findFieldInHierarchy(ClassNode cur, String name, String desc, InstanceIndex inst) {
        ClassNode node = cur;
        int depth = 0;
        while (node != null && depth++ < 16) {
            for (FieldNode fn : node.fields) {
                if (fn.name.equals(name) && fn.desc.equals(desc)) {
                    return fn;
                }
            }
            if (node.superName == null || "java/lang/Object".equals(node.superName)) break;
            node = inst.loadClass(node.superName);
        }
        return null;
    }

    private static MethodNode findMethodInHierarchy(ClassNode cur, String name, String desc, InstanceIndex inst) {
        ClassNode node = cur;
        int depth = 0;
        while (node != null && depth++ < 16) {
            for (MethodNode mn : node.methods) {
                if (mn.name.equals(name) && mn.desc.equals(desc)) {
                    return mn;
                }
            }
            if (node.superName == null || "java/lang/Object".equals(node.superName)) break;
            node = inst.loadClass(node.superName);
        }
        return null;
    }

    private static Set<String> collectReferencedInternalClasses(ClassNode cn) {
        Set<String> refs = new HashSet<>();
        if (cn.superName != null) refs.add(cn.superName);
        if (cn.interfaces != null) refs.addAll(cn.interfaces);
        for (FieldNode fn : cn.fields) {
            addTypeRef(Type.getType(fn.desc), refs);
        }
        for (MethodNode mn : cn.methods) {
            Type mt = Type.getMethodType(mn.desc);
            addTypeRef(mt.getReturnType(), refs);
            for (Type arg : mt.getArgumentTypes()) addTypeRef(arg, refs);
            if (mn.instructions != null) {
                for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (insn instanceof MethodInsnNode min) {
                        refs.add(min.owner);
                        Type t = Type.getMethodType(min.desc);
                        addTypeRef(t.getReturnType(), refs);
                        for (Type a : t.getArgumentTypes()) addTypeRef(a, refs);
                    } else if (insn instanceof FieldInsnNode fin) {
                        refs.add(fin.owner);
                        addTypeRef(Type.getType(fin.desc), refs);
                    } else if (insn instanceof TypeInsnNode tin) {
                        refs.add(tin.desc);
                    }
                }
            }
        }
        return refs;
    }

    private static void addTypeRef(Type t, Set<String> refs) {
        if (t.getSort() == Type.OBJECT) {
            refs.add(t.getInternalName());
        } else if (t.getSort() == Type.ARRAY) {
            addTypeRef(t.getElementType(), refs);
        }
    }
}
