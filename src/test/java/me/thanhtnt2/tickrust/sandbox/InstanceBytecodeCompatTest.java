package me.thanhtnt2.tickrust.sandbox;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.thanhtnt2.tickrust.config.TickRustModuleId;
import me.thanhtnt2.tickrust.config.TickRustStartupConfig;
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
    private static final int EXPECTED_MIXIN_COUNT = 91;

    private static final String MIXIN_EXPERIENCE_ORB = "me.thanhtnt2.tickrust.mixin.core.ExperienceOrbMergeMixin";
    private static final String MIXIN_GOVERNOR_BE = "me.thanhtnt2.tickrust.mixin.core.GovernorBlockEntityMixin";
    private static final String MIXIN_GOVERNOR_ENTITY = "me.thanhtnt2.tickrust.mixin.core.GovernorEntityMixin";
    private static final String MIXIN_FF_FAST_PATH = "me.thanhtnt2.tickrust.mixin.compat.flowingfluids.FlowingFluidTickFastPathMixin";
    private static final String MIXIN_BIC_ANIM = "me.thanhtnt2.tickrust.mixin.compat.mobs.BornInChaosAnimationMixin";
    private static final String MIXIN_AD_ASTRA_GRAV = "me.thanhtnt2.tickrust.mixin.compat.industrial.AdAstraGravityApiMixin";
    private static final String MIXIN_RATS_HARVEST = "me.thanhtnt2.tickrust.mixin.compat.mobs.RatsRebornHarvestMixin";

    private static final String ANN_WRAP_WITH_CONDITION = "Lcom/llamalad7/mixinextras/injector/v2/WrapWithCondition;";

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
        final Path modsDir;
        final List<Path> modJars;
        final Set<String> modIds;
        final Map<String, ClassSource> classSources;
        final Set<String> dotClasses;
        final Map<String, ClassNode> loadedCache = new HashMap<>();

        InstanceIndex(
                String name,
                Path modsDir,
                List<Path> modJars,
                Set<String> modIds,
                Map<String, ClassSource> classSources,
                Set<String> dotClasses
        ) {
            this.name = name;
            this.modsDir = modsDir;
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
    void mixinsJsonAndPluginRulesStay1To1AndAllClassesExist() throws IOException {
        List<String> jsonMixins = loadMixinsFromJson();
        assertEquals(EXPECTED_MIXIN_COUNT, jsonMixins.size(), "Expected exactly 91 mixins in tickrust.mixins.json");
        Set<String> jsonSet = new HashSet<>(jsonMixins);
        assertEquals(jsonMixins.size(), jsonSet.size(), "Duplicate entries in tickrust.mixins.json");

        Set<String> pluginSet = TickRustMixinPlugin.registeredMixins();
        List<String> missingInPlugin = new ArrayList<>();
        for (String m : jsonSet) {
            if (!pluginSet.contains(m)) {
                missingInPlugin.add(m);
            }
        }
        List<String> extraInPlugin = new ArrayList<>();
        for (String m : pluginSet) {
            if (!jsonSet.contains(m)) {
                extraInPlugin.add(m);
            }
        }
        assertTrue(missingInPlugin.isEmpty(), "Mixins in tickrust.mixins.json missing from TickRustMixinPlugin: " + missingInPlugin);
        assertTrue(extraInPlugin.isEmpty(), "Orphan rules in TickRustMixinPlugin not in tickrust.mixins.json: " + extraInPlugin);

        Path clsRoot = classesRoot();
        for (String m : jsonSet) {
            Path clsFile = clsRoot.resolve(m.replace('.', '/') + ".class");
            assertTrue(Files.exists(clsFile), "Compiled mixin class missing: " + clsFile);
        }
        System.out.printf("[TickRust Bytecode Audit] Verified 1-to-1 sync for %d mixins.%n", jsonSet.size());
    }

    @Test
    void everyMixinTargetVerifiedPerInstanceAcrossAll3Instances(@TempDir Path tempDir) throws IOException {
        List<String> jsonMixins = loadMixinsFromJson();
        Path clsRoot = classesRoot();

        Map<String, ClassNode> mixinByName = new LinkedHashMap<>();
        for (String m : jsonMixins) {
            ClassNode cn = readClassNode(clsRoot.resolve(m.replace('.', '/') + ".class"));
            assertFalse(extractMixinTargets(cn).isEmpty(), "Mixin has no @Mixin target: " + m);
            mixinByName.put(m, cn);
        }

        Map<String, ClassSource> baseArtifacts = indexBaseArtifacts();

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
            InstanceIndex idx = buildInstanceIndex(spec, baseArtifacts);
            indexedInstances.put(spec.name(), idx);

            int appliedCount = 0;
            int[] counters = new int[4];

            for (Map.Entry<String, ClassNode> entry : mixinByName.entrySet()) {
                String mixinName = entry.getKey();
                ClassNode mixinNode = entry.getValue();
                if (!TickRustMixinPlugin.evaluateRuleForTest(mixinName, allEnabledCfg, idx.modIds, idx.dotClasses)) {
                    continue;
                }
                appliedCount++;
                verifyMixinAgainstInstance(idx, mixinNode, counters, failures);
                verifiedUniqueMixins.add(mixinName);
            }

            System.out.printf(
                    "[TickRust Per-Instance ASM :: %s] %d/%d mixins applied across %d mod JARs (%d modIds): %d @Inject, %d @WrapWithCondition, %d @Shadow, %d @At(INVOKE), %d failures.%n",
                    spec.name(), appliedCount, mixinByName.size(), idx.modJars.size(), idx.modIds.size(),
                    counters[0], counters[1], counters[2], counters[3], failures.size()
            );
            assertTrue(appliedCount >= 17, "Expected core+compat mixins to apply in " + spec.name());
        }

        InstanceIndex ntm = indexedInstances.get("ntm-1-21-1");
        InstanceIndex createOnly = indexedInstances.get("create-only");
        InstanceIndex ihp3 = indexedInstances.get("industrialization-hard-part-3");

        assertTrue(ihp3.modIds.contains("flowing_fluids") && ihp3.modIds.contains("fluidlogged"));
        assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_FF_FAST_PATH, allEnabledCfg, ihp3.modIds, ihp3.dotClasses),
                "FlowingFluidTickFastPathMixin must stand down on fluidlogged in ihp3");
        assertTrue(createOnly.modIds.contains("flowing_fluids") && !createOnly.modIds.contains("fluidlogged"));
        assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_FF_FAST_PATH, allEnabledCfg, createOnly.modIds, createOnly.dotClasses),
                "FlowingFluidTickFastPathMixin must apply in create-only");

        assertTrue(ntm.modIds.contains("collections_of_optimizations"));
        assertTrue(ntm.modIds.contains("born_in_chaos_v1"));
        assertTrue(ntm.modIds.contains("ad_astra"));
        assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_BIC_ANIM, allEnabledCfg, ntm.modIds, ntm.dotClasses),
                "BornInChaosAnimationMixin must stand down on collections_of_optimizations in ntm");
        assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_AD_ASTRA_GRAV, allEnabledCfg, ntm.modIds, ntm.dotClasses),
                "AdAstraGravityApiMixin must stand down on collections_of_optimizations in ntm");

        assertTrue(ihp3.modIds.contains("collections_of_optimizations") && ihp3.modIds.contains("ad_astra"));
        assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_AD_ASTRA_GRAV, allEnabledCfg, ihp3.modIds, ihp3.dotClasses),
                "AdAstraGravityApiMixin must stand down on collections_of_optimizations in ihp3");

        assertTrue(ntm.modIds.contains("clumps"));
        assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_EXPERIENCE_ORB, allEnabledCfg, ntm.modIds, ntm.dotClasses),
                "ExperienceOrbMergeMixin must stand down on clumps in ntm");
        assertTrue(ihp3.modIds.contains("clumps"));
        assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_EXPERIENCE_ORB, allEnabledCfg, ihp3.modIds, ihp3.dotClasses),
                "ExperienceOrbMergeMixin must stand down on clumps in ihp3");
        assertFalse(createOnly.modIds.contains("clumps"));
        assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_EXPERIENCE_ORB, allEnabledCfg, createOnly.modIds, createOnly.dotClasses),
                "ExperienceOrbMergeMixin must apply in create-only (no clumps)");

        assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_RATS_HARVEST, allEnabledCfg, createOnly.modIds, createOnly.dotClasses),
                "RatsRebornHarvestMixin must apply in create-only (rats@9.0.0)");
        assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_RATS_HARVEST, allEnabledCfg, ntm.modIds, ntm.dotClasses),
                "RatsRebornHarvestMixin must apply on ntm when BaseRatHarvestGoal is present");
        assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_RATS_HARVEST, allEnabledCfg, ihp3.modIds, ihp3.dotClasses),
                "RatsRebornHarvestMixin must apply on ihp3 when BaseRatHarvestGoal is present");
        assertFalse(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_RATS_HARVEST, allEnabledCfg, Set.of("rats"), Set.of()),
                "RatsRebornHarvestMixin must skip cleanly when BaseRatHarvestGoal is absent");

        Set<String> ntmWithoutCoo = new HashSet<>(ntm.modIds);
        ntmWithoutCoo.remove("collections_of_optimizations");
        assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_BIC_ANIM, allEnabledCfg, ntmWithoutCoo, ntm.dotClasses));
        assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_AD_ASTRA_GRAV, allEnabledCfg, ntmWithoutCoo, ntm.dotClasses));
        int[] standDownCounters = new int[4];
        verifyMixinAgainstInstance(ntm, mixinByName.get(MIXIN_BIC_ANIM), standDownCounters, failures);
        verifyMixinAgainstInstance(ntm, mixinByName.get(MIXIN_AD_ASTRA_GRAV), standDownCounters, failures);
        verifiedUniqueMixins.add(MIXIN_BIC_ANIM);
        verifiedUniqueMixins.add(MIXIN_AD_ASTRA_GRAV);

        Set<String> ihp3WithoutFluidlogged = new HashSet<>(ihp3.modIds);
        ihp3WithoutFluidlogged.remove("fluidlogged");
        assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_FF_FAST_PATH, allEnabledCfg, ihp3WithoutFluidlogged, ihp3.dotClasses));
        verifyMixinAgainstInstance(ihp3, mixinByName.get(MIXIN_FF_FAST_PATH), standDownCounters, failures);

        Set<String> ihp3WithoutCoo = new HashSet<>(ihp3.modIds);
        ihp3WithoutCoo.remove("collections_of_optimizations");
        assertTrue(TickRustMixinPlugin.evaluateRuleForTest(MIXIN_AD_ASTRA_GRAV, allEnabledCfg, ihp3WithoutCoo, ihp3.dotClasses));
        verifyMixinAgainstInstance(ihp3, mixinByName.get(MIXIN_AD_ASTRA_GRAV), standDownCounters, failures);

        List<String> unverified = new ArrayList<>();
        for (String m : jsonMixins) {
            if (!verifiedUniqueMixins.contains(m)) {
                unverified.add(m);
            }
        }
        assertTrue(unverified.isEmpty(), "Some mixins were never verified against any real instance JAR: " + unverified);
        assertEquals(EXPECTED_MIXIN_COUNT, verifiedUniqueMixins.size());
        assertTrue(failures.isEmpty(), "Per-Instance ASM Mixin Bytecode Audit FAILED:\n - " + String.join("\n - ", failures));
    }

    @Test
    void jasione110BytecodeSafetyAuditAllCompiledClasses() throws IOException {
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

                for (MethodNode mn : cn.methods) {
                    if (!isEnum
                            && (mn.access & Opcodes.ACC_STATIC) != 0
                            && "values".equals(mn.name)
                            && mn.desc.equals("()[L" + cn.name + ";")) {
                        violations.add(cn.name + ": non-enum declares static values() returning Self[] (breaks Jasione 1.1.0)");
                    }

                    if (isMixin && !"<clinit>".equals(mn.name) && mn.instructions != null) {
                        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                            if (insn instanceof MethodInsnNode min
                                    && min.getOpcode() == Opcodes.INVOKESTATIC
                                    && "values".equals(min.name)
                                    && min.desc.startsWith("()[L")) {
                                violations.add(cn.name + "." + mn.name + ": calls " + min.owner + ".values() inside Mixin (unsafe under Jasione 1.1.0)");
                            }
                        }
                    }
                }
            }
        }
        System.out.printf("[TickRust Jasione 1.1.0 Audit] Scanned %d compiled classes: %d violations.%n", scanned, violations.size());
        assertTrue(violations.isEmpty(), "Jasione 1.1.0 Bytecode Audit FAILED:\n - " + String.join("\n - ", violations));
    }

    @Test
    void apiBoundaryAndYaclClientIsolationAudit() throws IOException {
        Path clsRoot = classesRoot();
        List<String> violations = new ArrayList<>();

        Path apiDir = clsRoot.resolve("me/thanhtnt2/tickrust/api");
        assertTrue(Files.isDirectory(apiDir));
        try (Stream<Path> walk = Files.walk(apiDir)) {
            for (Path cf : walk.filter(p -> p.toString().endsWith(".class")).toList()) {
                ClassNode cn = readClassNode(cf);
                for (String ref : collectReferencedInternalClasses(cn)) {
                    if (ref.startsWith("me/thanhtnt2/tickrust/") && !ref.startsWith("me/thanhtnt2/tickrust/api/")) {
                        violations.add(cn.name + ": API class leaks internal dependency " + ref);
                    }
                }
            }
        }

        for (String rel : List.of(
                "me/thanhtnt2/tickrust/client/TickRustConfigScreenRouter.class",
                "me/thanhtnt2/tickrust/client/TickRustClient.class",
                "me/thanhtnt2/tickrust/TickRust.class"
        )) {
            ClassNode cn = readClassNode(clsRoot.resolve(rel));
            for (String ref : collectReferencedInternalClasses(cn)) {
                if (ref.startsWith("dev/isxander/yacl3/")) {
                    violations.add(cn.name + ": directly references YACL class " + ref + " (would crash when YACL is absent)");
                }
            }
        }

        assertTrue(violations.isEmpty(), "API / YACL Isolation Audit FAILED:\n - " + String.join("\n - ", violations));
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
        System.out.printf("[TickRust Mixin Isolation Audit] Scanned %d classes in me.thanhtnt2.tickrust.mixin.*: %d violations.%n", scanned, violations.size());
        assertEquals(EXPECTED_MIXIN_COUNT, scanned, "Expected exactly 91 classes in mixin package");
        assertTrue(violations.isEmpty(), "Mixin Package Strict Isolation Audit FAILED:\n - " + String.join("\n - ", violations));
    }

    @Test
    void optimizationModEcosystemCoexistenceAuditAcrossAll3Instances(@TempDir Path tempDir) throws IOException {
        List<String> jsonMixins = loadMixinsFromJson();
        Path clsRoot = classesRoot();

        Map<String, ClassNode> mixinNodes = new LinkedHashMap<>();
        List<String> destructiveViolations = new ArrayList<>();
        for (String m : jsonMixins) {
            ClassNode cn = readClassNode(clsRoot.resolve(m.replace('.', '/') + ".class"));
            mixinNodes.put(m, cn);
            for (MethodNode mn : cn.methods) {
                if (hasAnnotation(mn.visibleAnnotations, "Lorg/spongepowered/asm/mixin/Overwrite;")
                        || hasAnnotation(mn.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/Overwrite;")
                        || hasAnnotation(mn.visibleAnnotations, "Lorg/spongepowered/asm/mixin/injection/Redirect;")
                        || hasAnnotation(mn.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/injection/Redirect;")) {
                    destructiveViolations.add(m + "." + mn.name + " uses @Overwrite or @Redirect");
                }
            }
        }
        assertTrue(destructiveViolations.isEmpty(), "TickRust must use only non-destructive @Inject/@WrapWithCondition hooks: " + destructiveViolations);

        List<String> guardedPrefixes = List.of(
                "forgerust", "modernfix", "ferritecore", "sodium", "jasione", "lithium",
                "servercore", "createadvancedoptimization", "toms_storage_star_optimized",
                "industrialization_overdrive", "regrowthcompat", "nuclearradiationcompatibility",
                "fluidcompat", "collections-of-optimizations", "fluidlogged", "clumps",
                "immersive_optimization", "krypton_fnp", "invasiveopts", "myuniversaltweaks",
                "adaptive_performance_tweaks"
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
        int sharedVanillaTargets = 0;
        int disjointCompatClassShares = 0;
        List<String> exclusiveMethodCollisions = new ArrayList<>();

        for (InstanceSpec spec : INSTANCES) {
            if (!Files.isDirectory(spec.modsDir())) {
                continue;
            }
            InstanceIndex idx = buildInstanceIndex(spec, baseArtifacts);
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

            for (Path jarPath : idx.modJars) {
                String lower = jarPath.getFileName().toString().toLowerCase(Locale.ROOT);
                String matchedMod = null;
                for (String pfx : guardedPrefixes) {
                    if (lower.contains(pfx)) {
                        matchedMod = pfx;
                        break;
                    }
                }
                if (matchedMod == null) {
                    continue;
                }
                scannedOptJars++;
                boolean isExclusive = exclusiveCompatPrefixes.contains(matchedMod);
                try (JarFile jf = new JarFile(jarPath.toFile())) {
                    Enumeration<JarEntry> en = jf.entries();
                    while (en.hasMoreElements()) {
                        JarEntry je = en.nextElement();
                        if (!je.getName().endsWith(".class")) {
                            continue;
                        }
                        try (InputStream is = jf.getInputStream(je)) {
                            ClassReader cr = new ClassReader(is.readAllBytes());
                            ClassNode cn = new ClassNode();
                            cr.accept(cn, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
                            List<String> otherTargets = extractMixinTargets(cn);
                            if (otherTargets.isEmpty()) {
                                continue;
                            }
                            Set<String> otherMethods = extractInjectedMethodNames(cn);
                            for (String target : otherTargets) {
                                Set<String> ourMethods = appliedTargetMethods.get(target);
                                if (ourMethods != null) {
                                    if (isExclusive && !target.startsWith("net/minecraft/")) {
                                        boolean methodOverlap = false;
                                        for (String om : otherMethods) {
                                            if (ourMethods.contains(om)) {
                                                methodOverlap = true;
                                                exclusiveMethodCollisions.add(spec.name() + ": " + matchedMod
                                                        + " (" + cn.name + ") vs TickRust on " + target + "." + om);
                                            }
                                        }
                                        if (!methodOverlap) {
                                            disjointCompatClassShares++;
                                        }
                                    } else if ("collections-of-optimizations".equals(matchedMod) && !target.startsWith("net/minecraft/")) {
                                        Set<String> headOrOverwriteMethods = extractHeadOrOverwriteMethodNames(cn);
                                        for (String hm : headOrOverwriteMethods) {
                                            if (ourMethods.contains(hm)) {
                                                exclusiveMethodCollisions.add(spec.name() + ": " + matchedMod
                                                        + " (" + cn.name + ") HEAD/@Overwrite vs TickRust on " + target + "." + hm);
                                            }
                                        }
                                        sharedVanillaTargets++;
                                    } else {
                                        sharedVanillaTargets++;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        System.out.printf(
                "[TickRust Ecosystem Audit] Scanned %d optimization/compat JARs across 3 instances: %d safe shared vanilla targets, %d disjoint-method compat shares, %d exclusive method collisions.%n",
                scannedOptJars, sharedVanillaTargets, disjointCompatClassShares, exclusiveMethodCollisions.size()
        );
        assertTrue(scannedOptJars >= 15, "Expected optimization/compat JARs across all 3 instances, got " + scannedOptJars);
        assertTrue(exclusiveMethodCollisions.isEmpty(), "Exclusive compat method collision detected:\n - " + String.join("\n - ", exclusiveMethodCollisions));
    }

    private static void verifyMixinAgainstInstance(
            InstanceIndex inst,
            ClassNode mixin,
            int[] counters,
            List<String> failures
    ) {
        for (MethodNode mn : mixin.methods) {
            if (hasAnnotation(mn.visibleAnnotations, "Lorg/spongepowered/asm/mixin/Overwrite;")
                    || hasAnnotation(mn.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/Overwrite;")) {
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

            for (FieldNode fn : mixin.fields) {
                if (hasAnnotation(fn.visibleAnnotations, "Lorg/spongepowered/asm/mixin/Shadow;")
                        || hasAnnotation(fn.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/Shadow;")) {
                    if (!hasFieldInHierarchy(targetNode, fn.name, fn.desc, inst)) {
                        failures.add(inst.name + " :: " + mixin.name + ": @Shadow field not found on " + targetInternal + ": " + fn.name + " " + fn.desc);
                    } else {
                        counters[2]++;
                    }
                }
            }

            for (MethodNode mn : mixin.methods) {
                if (hasAnnotation(mn.visibleAnnotations, "Lorg/spongepowered/asm/mixin/Shadow;")
                        || hasAnnotation(mn.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/Shadow;")) {
                    if (!hasMethodInHierarchy(targetNode, mn.name, mn.desc, inst)) {
                        failures.add(inst.name + " :: " + mixin.name + ": @Shadow method not found on " + targetInternal + ": " + mn.name + mn.desc);
                    } else {
                        counters[2]++;
                    }
                }

                List<AnnotationNode> allAnns = new ArrayList<>();
                if (mn.visibleAnnotations != null) allAnns.addAll(mn.visibleAnnotations);
                if (mn.invisibleAnnotations != null) allAnns.addAll(mn.invisibleAnnotations);

                for (AnnotationNode ann : allAnns) {
                    boolean isWrapCond = ANN_WRAP_WITH_CONDITION.equals(ann.desc);
                    boolean isStdInject = "Lorg/spongepowered/asm/mixin/injection/Inject;".equals(ann.desc)
                            || "Lorg/spongepowered/asm/mixin/injection/Redirect;".equals(ann.desc)
                            || "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;".equals(ann.desc);
                    if (!isStdInject && !isWrapCond) {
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
                        if (isWrapCond) {
                            counters[1]++;
                        } else {
                            counters[0]++;
                        }
                        for (AnnotationNode at : atNodes) {
                            String atVal = getStringAnnotationValue(at, "value");
                            String atTarget = getStringAnnotationValue(at, "target");
                            if ("INVOKE".equals(atVal) && atTarget != null) {
                                boolean foundInvoke = false;
                                for (MethodNode matched : matchedList) {
                                    if (methodContainsInvoke(matched, atTarget)) {
                                        foundInvoke = true;
                                        break;
                                    }
                                }
                                if (!foundInvoke) {
                                    failures.add(inst.name + " :: " + mixin.name + "." + mn.name
                                            + ": @At(INVOKE) target NOT FOUND in " + targetInternal + "." + spec + " -> " + atTarget);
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

    private static InstanceIndex buildInstanceIndex(InstanceSpec spec, Map<String, ClassSource> baseArtifacts) throws IOException {
        List<Path> modJars;
        try (Stream<Path> s = Files.list(spec.modsDir())) {
            modJars = s.filter(p -> p.getFileName().toString().endsWith(".jar")).sorted().toList();
        }
        Set<String> modIds = new HashSet<>();
        Map<String, ClassSource> classSources = new HashMap<>(baseArtifacts);

        for (Path jarPath : modJars) {
            try (JarFile jf = new JarFile(jarPath.toFile())) {
                Enumeration<JarEntry> en = jf.entries();
                while (en.hasMoreElements()) {
                    JarEntry je = en.nextElement();
                    String name = je.getName();
                    if (name.endsWith(".class")) {
                        String internal = name.substring(0, name.length() - 6);
                        classSources.putIfAbsent(internal, new ClassSource(jarPath, null));
                    } else if ("META-INF/neoforge.mods.toml".equals(name) || "META-INF/mods.toml".equals(name)) {
                        try (InputStream is = jf.getInputStream(je)) {
                            parseModIdsFromToml(new String(is.readAllBytes(), StandardCharsets.UTF_8), modIds);
                        }
                    } else if (name.startsWith("META-INF/jarjar/") && name.endsWith(".jar")) {
                        indexNestedJar(jf, je, jarPath, name, classSources, modIds);
                    }
                }
            } catch (IOException ignored) {
            }
        }

        Set<String> dotClasses = new HashSet<>(classSources.size() * 2);
        for (String internal : classSources.keySet()) {
            dotClasses.add(internal.replace('/', '.'));
        }
        return new InstanceIndex(spec.name(), spec.modsDir(), modJars, modIds, classSources, dotClasses);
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
            if (n > 0) {
                out.write(buf, 0, n);
            }
        }
        return out.toByteArray();
    }

    private static void parseModIdsFromToml(String toml, Set<String> outModIds) {
        boolean inModsBlock = false;
        String[] lines = toml.split("\\r?\\n");
        for (String raw : lines) {
            int hash = raw.indexOf('#');
            String line = (hash >= 0 ? raw.substring(0, hash) : raw).trim();
            if (line.isEmpty()) {
                continue;
            }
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
            if (internalName.startsWith(pfx)) {
                return true;
            }
        }
        return false;
    }

    private static ClassNode parseClassBytes(byte[] bytes) {
        ClassReader cr = new ClassReader(bytes);
        ClassNode cn = new ClassNode();
        cr.accept(cn, 0);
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
                        || ann.desc.equals("Lorg/spongepowered/asm/mixin/Overwrite;")
                        || ann.desc.startsWith("Lcom/llamalad7/mixinextras/injector/")) {
                    for (String spec : getStringListAnnotationValue(ann, "method")) {
                        int paren = spec.indexOf('(');
                        names.add(paren >= 0 ? spec.substring(0, paren) : spec);
                    }
                    if (ann.desc.equals("Lorg/spongepowered/asm/mixin/Overwrite;")) {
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
                if ("Lorg/spongepowered/asm/mixin/Overwrite;".equals(ann.desc)) {
                    names.add(mn.name);
                } else if ("Lorg/spongepowered/asm/mixin/injection/Inject;".equals(ann.desc)) {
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
                            if (o instanceof Type t) {
                                targets.add(t.getInternalName());
                            }
                        }
                    } else if ("targets".equals(k) && v instanceof List<?> list) {
                        for (Object o : list) {
                            if (o instanceof String s) {
                                targets.add(s.replace('.', '/'));
                            }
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
                if (v instanceof String s) {
                    out.add(s);
                } else if (v instanceof List<?> list) {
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

    private static List<AnnotationNode> getAtAnnotations(AnnotationNode ann) {
        List<AnnotationNode> out = new ArrayList<>();
        if (ann.values == null) return out;
        for (int i = 0; i < ann.values.size(); i += 2) {
            if ("at".equals(ann.values.get(i))) {
                Object v = ann.values.get(i + 1);
                if (v instanceof AnnotationNode a) {
                    out.add(a);
                } else if (v instanceof List<?> list) {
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

    private static boolean hasFieldInHierarchy(ClassNode cur, String name, String desc, InstanceIndex inst) {
        ClassNode node = cur;
        int depth = 0;
        while (node != null && depth++ < 16) {
            for (FieldNode fn : node.fields) {
                if (fn.name.equals(name) && fn.desc.equals(desc)) {
                    return true;
                }
            }
            if (node.superName == null || "java/lang/Object".equals(node.superName)) {
                break;
            }
            node = inst.loadClass(node.superName);
        }
        return false;
    }

    private static boolean hasMethodInHierarchy(ClassNode cur, String name, String desc, InstanceIndex inst) {
        ClassNode node = cur;
        int depth = 0;
        while (node != null && depth++ < 16) {
            for (MethodNode mn : node.methods) {
                if (mn.name.equals(name) && mn.desc.equals(desc)) {
                    return true;
                }
            }
            if (node.superName == null || "java/lang/Object".equals(node.superName)) {
                break;
            }
            node = inst.loadClass(node.superName);
        }
        return false;
    }

    private static boolean methodContainsInvoke(MethodNode method, String targetSpec) {
        int semi = targetSpec.indexOf(';');
        int paren = targetSpec.indexOf('(');
        if (semi < 0 || paren < 0 || !targetSpec.startsWith("L")) {
            return true;
        }
        String owner = targetSpec.substring(1, semi);
        String name = targetSpec.substring(semi + 1, paren);
        String desc = targetSpec.substring(paren);
        if (method.instructions == null) return false;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode min
                    && min.owner.equals(owner)
                    && min.name.equals(name)
                    && min.desc.equals(desc)) {
                return true;
            }
        }
        return false;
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
            for (Type arg : mt.getArgumentTypes()) {
                addTypeRef(arg, refs);
            }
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
