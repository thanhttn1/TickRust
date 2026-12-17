package me.thanhtnt2.tickrust.sandbox;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.thanhtnt2.tickrust.mixinplugin.TickRustMixinPlugin;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

final class InstanceBytecodeCompatTest {
    private static final List<Path> INSTANCE_MOD_DIRS = List.of(
            Path.of("D:/Sklauncher/instances/ntm-1-21-1/mods"),
            Path.of("D:/Sklauncher/instances/industrialization-hard-part-3/mods"),
            Path.of("D:/Sklauncher/instances/create-only/mods")
    );

    private static final Set<String> FORBIDDEN_THIRD_PARTY_TARGETS = Set.of(
            "com/tom/storagemod/block/entity/InventoryConnectorBlockEntity",
            "aztech/modern_industrialization/machines/components/CrafterComponent"
    );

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
        assertFalse(jsonMixins.isEmpty());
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
    void everyMixinTargetClassMethodAndShadowFieldVerifiedAgainstRealJars() throws IOException {
        List<String> jsonMixins = loadMixinsFromJson();
        Path clsRoot = classesRoot();

        List<ClassNode> mixinNodes = new ArrayList<>();
        Set<String> neededInternalNames = new HashSet<>();
        for (String m : jsonMixins) {
            ClassNode cn = readClassNode(clsRoot.resolve(m.replace('.', '/') + ".class"));
            mixinNodes.add(cn);
            List<String> targets = extractMixinTargets(cn);
            assertFalse(targets.isEmpty(), "Mixin has no @Mixin target: " + m);
            neededInternalNames.addAll(targets);
        }

        List<Path> jarPool = new ArrayList<>();
        Path artifactsDir = Path.of("build/moddev/artifacts");
        if (Files.isDirectory(artifactsDir)) {
            try (Stream<Path> s = Files.list(artifactsDir)) {
                s.filter(p -> p.getFileName().toString().endsWith(".jar")).forEach(jarPool::add);
            }
        }
        int foundInstanceDirs = 0;
        for (Path modDir : INSTANCE_MOD_DIRS) {
            if (Files.isDirectory(modDir)) {
                foundInstanceDirs++;
                try (Stream<Path> s = Files.list(modDir)) {
                    s.filter(p -> p.getFileName().toString().endsWith(".jar")).forEach(jarPool::add);
                }
            }
        }
        assertEquals(3, foundInstanceDirs, "Expected all 3 SKLauncher instance mod directories to be readable");

        Map<String, Path> classToJar = new HashMap<>();
        for (Path jarPath : jarPool) {
            try (JarFile jf = new JarFile(jarPath.toFile())) {
                Enumeration<JarEntry> en = jf.entries();
                while (en.hasMoreElements()) {
                    JarEntry je = en.nextElement();
                    String name = je.getName();
                    if (name.endsWith(".class")) {
                        String internal = name.substring(0, name.length() - 6);
                        classToJar.putIfAbsent(internal, jarPath);
                    }
                }
            } catch (IOException ignored) {
            }
        }

        Map<String, ClassNode> loadedTargets = new HashMap<>();
        List<String> failures = new ArrayList<>();
        int verifiedInjects = 0;
        int verifiedShadows = 0;
        int verifiedInvokeAt = 0;

        for (ClassNode mixin : mixinNodes) {
            for (MethodNode mn : mixin.methods) {
                if (hasAnnotation(mn.visibleAnnotations, "Lorg/spongepowered/asm/mixin/Overwrite;")
                        || hasAnnotation(mn.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/Overwrite;")) {
                    failures.add(mixin.name + "." + mn.name + ": FORBIDDEN @Overwrite detected!");
                }
            }

            List<String> targets = extractMixinTargets(mixin);
            for (String targetInternal : targets) {
                if (FORBIDDEN_THIRD_PARTY_TARGETS.contains(targetInternal)) {
                    failures.add(mixin.name + ": targets forbidden third-party class " + targetInternal);
                }
                ClassNode targetNode = loadClassFromPool(targetInternal, classToJar, loadedTargets);
                if (targetNode == null) {
                    failures.add(mixin.name + ": target class NOT FOUND in NeoForge or 3 instance JARs: " + targetInternal);
                    continue;
                }

                for (FieldNode fn : mixin.fields) {
                    if (hasAnnotation(fn.visibleAnnotations, "Lorg/spongepowered/asm/mixin/Shadow;")
                            || hasAnnotation(fn.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/Shadow;")) {
                        if (!hasFieldInHierarchy(targetNode, fn.name, fn.desc, classToJar, loadedTargets)) {
                            failures.add(mixin.name + ": @Shadow field not found on " + targetInternal + ": " + fn.name + " " + fn.desc);
                        } else {
                            verifiedShadows++;
                        }
                    }
                }

                for (MethodNode mn : mixin.methods) {
                    if (hasAnnotation(mn.visibleAnnotations, "Lorg/spongepowered/asm/mixin/Shadow;")
                            || hasAnnotation(mn.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/Shadow;")) {
                        if (!hasMethodInHierarchy(targetNode, mn.name, mn.desc, classToJar, loadedTargets)) {
                            failures.add(mixin.name + ": @Shadow method not found on " + targetInternal + ": " + mn.name + mn.desc);
                        } else {
                            verifiedShadows++;
                        }
                    }

                    List<AnnotationNode> allAnns = new ArrayList<>();
                    if (mn.visibleAnnotations != null) allAnns.addAll(mn.visibleAnnotations);
                    if (mn.invisibleAnnotations != null) allAnns.addAll(mn.invisibleAnnotations);

                    for (AnnotationNode ann : allAnns) {
                        if ("Lorg/spongepowered/asm/mixin/injection/Inject;".equals(ann.desc)
                                || "Lorg/spongepowered/asm/mixin/injection/Redirect;".equals(ann.desc)
                                || "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;".equals(ann.desc)) {
                            List<String> methodSpecs = getStringListAnnotationValue(ann, "method");
                            List<AnnotationNode> atNodes = getAtAnnotations(ann);
                            for (String spec : methodSpecs) {
                                MethodNode matched = findDeclaredMethod(targetNode, spec);
                                if (matched == null) {
                                    failures.add(mixin.name + "." + mn.name + ": target method NOT FOUND on " + targetInternal + ": " + spec);
                                } else {
                                    verifiedInjects++;
                                    for (AnnotationNode at : atNodes) {
                                        String atVal = getStringAnnotationValue(at, "value");
                                        String atTarget = getStringAnnotationValue(at, "target");
                                        if ("INVOKE".equals(atVal) && atTarget != null) {
                                            if (!methodContainsInvoke(matched, atTarget)) {
                                                failures.add(mixin.name + "." + mn.name + ": @At(INVOKE) target NOT FOUND in "
                                                        + targetInternal + "." + spec + " -> " + atTarget);
                                            } else {
                                                verifiedInvokeAt++;
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        System.out.printf(
                "[TickRust 3-Instance ASM Audit] Checked %d mixins across %d JARs (3 instances + NeoForge): %d @Injects, %d @Shadows, %d @At(INVOKE) verified, %d failures.%n",
                mixinNodes.size(), jarPool.size(), verifiedInjects, verifiedShadows, verifiedInvokeAt, failures.size()
        );
        assertTrue(failures.isEmpty(), "ASM Mixin Bytecode Audit FAILED:\n - " + String.join("\n - ", failures));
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
                    violations.add(cn.name + ": directly references YACL class " + ref + " (would crash when YACL is absent!)");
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
                    violations.add(cn.name + ": inner/nested class inside declared mixin package causes Sponge Mixin IllegalClassLoadError");
                    continue;
                }
                boolean isMixin = hasAnnotation(cn.visibleAnnotations, "Lorg/spongepowered/asm/mixin/Mixin;")
                        || hasAnnotation(cn.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/Mixin;");
                if (!isMixin) {
                    violations.add(cn.name + ": non-@Mixin class inside declared mixin package");
                }
                for (MethodNode mn : cn.methods) {
                    if ("<clinit>".equals(mn.name)) {
                        violations.add(cn.name + ": @Mixin contains static initializer <clinit> (move caches/callbacks outside mixin package)");
                    }
                    if (mn.instructions != null) {
                        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                            if (insn instanceof org.objectweb.asm.tree.InvokeDynamicInsnNode) {
                                violations.add(cn.name + "." + mn.name + ": @Mixin contains invokedynamic/lambda (move helper outside mixin package)");
                                break;
                            }
                        }
                    }
                }
            }
        }
        System.out.printf("[TickRust Mixin Isolation Audit] Scanned %d classes in me.thanhtnt2.tickrust.mixin.*: %d violations.%n", scanned, violations.size());
        assertTrue(violations.isEmpty(), "Mixin Package Strict Isolation Audit FAILED:\n - " + String.join("\n - ", violations));
    }

    @Test
    void optimizationModEcosystemCoexistenceAuditAcrossAll3Instances() throws IOException {
        List<String> jsonMixins = loadMixinsFromJson();
        Path clsRoot = classesRoot();

        Map<String, Set<String>> tickRustTargetMethods = new HashMap<>();
        List<String> destructiveViolations = new ArrayList<>();
        for (String m : jsonMixins) {
            ClassNode cn = readClassNode(clsRoot.resolve(m.replace('.', '/') + ".class"));
            List<String> targets = extractMixinTargets(cn);
            Set<String> injectedNames = extractInjectedMethodNames(cn);
            for (String t : targets) {
                tickRustTargetMethods.computeIfAbsent(t, k -> new HashSet<>()).addAll(injectedNames);
            }
            for (MethodNode mn : cn.methods) {
                if (hasAnnotation(mn.visibleAnnotations, "Lorg/spongepowered/asm/mixin/Overwrite;")
                        || hasAnnotation(mn.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/Overwrite;")
                        || hasAnnotation(mn.visibleAnnotations, "Lorg/spongepowered/asm/mixin/injection/Redirect;")
                        || hasAnnotation(mn.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/injection/Redirect;")) {
                    destructiveViolations.add(m + "." + mn.name + " uses @Overwrite or @Redirect");
                }
            }
        }
        assertTrue(destructiveViolations.isEmpty(), "TickRust must use only non-destructive @Inject hooks: " + destructiveViolations);

        List<String> guardedPrefixes = List.of(
                "forgerust", "modernfix", "ferritecore", "sodium", "jasione", "lithium",
                "servercore", "createadvancedoptimization", "toms_storage_star_optimized",
                "industrialization_overdrive", "regrowthcompat", "nuclearradiationcompatibility", "fluidcompat"
        );
        Set<String> exclusiveCompatPrefixes = Set.of(
                "createadvancedoptimization", "toms_storage_star_optimized",
                "industrialization_overdrive", "regrowthcompat", "nuclearradiationcompatibility", "fluidcompat"
        );

        int scannedOptJars = 0;
        int sharedVanillaTargets = 0;
        int disjointCompatClassShares = 0;
        List<String> exclusiveMethodCollisions = new ArrayList<>();

        for (Path dir : INSTANCE_MOD_DIRS) {
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> s = Files.list(dir)) {
                for (Path jarPath : s.filter(p -> p.getFileName().toString().endsWith(".jar")).toList()) {
                    String lower = jarPath.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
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
                    try (JarFile jf = new JarFile(jarPath.toFile())) {
                        Enumeration<JarEntry> en = jf.entries();
                        while (en.hasMoreElements()) {
                            JarEntry je = en.nextElement();
                            if (!je.getName().endsWith(".class")) continue;
                            try (InputStream is = jf.getInputStream(je)) {
                                ClassReader cr = new ClassReader(is.readAllBytes());
                                ClassNode cn = new ClassNode();
                                cr.accept(cn, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
                                List<String> otherTargets = extractMixinTargets(cn);
                                if (otherTargets.isEmpty()) continue;
                                Set<String> otherMethods = extractInjectedMethodNames(cn);
                                for (String target : otherTargets) {
                                    Set<String> ourMethods = tickRustTargetMethods.get(target);
                                    if (ourMethods != null) {
                                        if (isExclusive && !target.startsWith("net/minecraft/")) {
                                            boolean methodOverlap = false;
                                            for (String om : otherMethods) {
                                                if (ourMethods.contains(om)) {
                                                    methodOverlap = true;
                                                    exclusiveMethodCollisions.add(matchedMod + " (" + cn.name + ") vs TickRust on " + target + "." + om);
                                                }
                                            }
                                            if (!methodOverlap) {
                                                disjointCompatClassShares++;
                                            }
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
        }
        System.out.printf(
                "[TickRust Ecosystem Audit] Scanned %d optimization/compat JARs across 3 instances: %d safe @Inject-only shared vanilla targets, %d disjoint-method compat shares, %d exclusive method collisions.%n",
                scannedOptJars, sharedVanillaTargets, disjointCompatClassShares, exclusiveMethodCollisions.size()
        );
        assertTrue(scannedOptJars >= 10, "Expected to find ForgeRust/ModernFix/FerriteCore/Sodium/Jasione/etc. in the 3 instances");
        assertTrue(exclusiveMethodCollisions.isEmpty(), "Exclusive compat method collision detected:\n - " + String.join("\n - ", exclusiveMethodCollisions));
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

    private static ClassNode readClassNode(Path classFile) throws IOException {
        byte[] bytes = Files.readAllBytes(classFile);
        ClassReader cr = new ClassReader(bytes);
        ClassNode cn = new ClassNode();
        cr.accept(cn, 0);
        return cn;
    }

    private static ClassNode loadClassFromPool(String internalName, Map<String, Path> classToJar, Map<String, ClassNode> cache) {
        if (cache.containsKey(internalName)) {
            return cache.get(internalName);
        }
        Path jarPath = classToJar.get(internalName);
        if (jarPath == null) {
            try (InputStream is = InstanceBytecodeCompatTest.class.getClassLoader().getResourceAsStream(internalName + ".class")) {
                if (is != null) {
                    ClassReader cr = new ClassReader(is.readAllBytes());
                    ClassNode cn = new ClassNode();
                    cr.accept(cn, 0);
                    cache.put(internalName, cn);
                    return cn;
                }
            } catch (IOException ignored) {
            }
            cache.put(internalName, null);
            return null;
        }
        try (JarFile jf = new JarFile(jarPath.toFile())) {
            JarEntry je = jf.getJarEntry(internalName + ".class");
            if (je != null) {
                try (InputStream is = jf.getInputStream(je)) {
                    ClassReader cr = new ClassReader(is.readAllBytes());
                    ClassNode cn = new ClassNode();
                    cr.accept(cn, 0);
                    cache.put(internalName, cn);
                    return cn;
                }
            }
        } catch (IOException ignored) {
        }
        cache.put(internalName, null);
        return null;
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

    private static MethodNode findDeclaredMethod(ClassNode target, String spec) {
        int paren = spec.indexOf('(');
        String name = paren >= 0 ? spec.substring(0, paren) : spec;
        String desc = paren >= 0 ? spec.substring(paren) : null;
        for (MethodNode mn : target.methods) {
            if (mn.name.equals(name) && (desc == null || mn.desc.equals(desc))) {
                return mn;
            }
        }
        return null;
    }

    private static boolean hasFieldInHierarchy(ClassNode cur, String name, String desc, Map<String, Path> pool, Map<String, ClassNode> cache) {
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
            node = loadClassFromPool(node.superName, pool, cache);
        }
        return false;
    }

    private static boolean hasMethodInHierarchy(ClassNode cur, String name, String desc, Map<String, Path> pool, Map<String, ClassNode> cache) {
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
            node = loadClassFromPool(node.superName, pool, cache);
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
                    } else if (insn instanceof org.objectweb.asm.tree.FieldInsnNode fin) {
                        refs.add(fin.owner);
                        addTypeRef(Type.getType(fin.desc), refs);
                    } else if (insn instanceof org.objectweb.asm.tree.TypeInsnNode tin) {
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
