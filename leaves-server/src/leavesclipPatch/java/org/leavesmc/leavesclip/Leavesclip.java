// Derived from LeavesMC/Leavesclip (https://github.com/LeavesMC/Leavesclip), licensed under the MIT License.
// Copyright (c) PaperMC, LeavesMC and contributors.
// Modified by Sapling: dynamically map ASM 9.x minor version from Opcodes.V* and advance MixinEnvironment to Phase.DEFAULT.
package org.leavesmc.leavesclip;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import org.leavesmc.leavesclip.logger.Logger;
import org.leavesmc.leavesclip.logger.SimpleLogger;
import org.leavesmc.leavesclip.mixin.AccessWidenerManager;
import org.leavesmc.leavesclip.mixin.MixinJarResolver;
import org.leavesmc.leavesclip.mixin.MixinServiceKnot;
import org.leavesmc.leavesclip.mixin.MixinServiceKnotBootstrap;
import org.leavesmc.leavesclip.mixin.MixinURLClassLoader;
import org.leavesmc.leavesclip.mixin.PluginResolver;
import org.leavesmc.leavesclip.mixin.plugins.condition.BuildInfoInjector;
import org.leavesmc.leavesclip.patch.DownloadContext;
import org.leavesmc.leavesclip.patch.FileEntry;
import org.leavesmc.leavesclip.patch.PatchEntry;
import org.leavesmc.leavesclip.patch.Util;
import org.leavesmc.leavesclip.update.AutoUpdate;
import org.leavesmc.plugin.mixin.condition.condition.ConditionChecker;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.FabricUtil;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.transformer.Config;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.util.asm.ASM;

public final class Leavesclip {
    public static final Logger logger = new SimpleLogger("Leavesclip");
    private static final String PHASE_PROBE_CLASS = "org.leavesmc.leavesclip.Leavesclip$PhaseProbe";

    public static void main(final String[] args) {
        if (Path.of("").toAbsolutePath().toString().contains("!")) {
            logger.error("Leavesclip may not run in a directory containing '!'. Please rename the affected folder");
            System.exit(1);
        }

        if (!isAutoUpdateDisabled()) {
            AutoUpdate.init();
        }

        final URL[] urls = setupClasspath();
        final URLClassLoader classLoader;
        if (isMixinEnabled()) {
            BuildInfoInjector.inject();
            overrideAsmVersion();
            PluginResolver.extractMixins();
            MixinJarResolver.resolveMixinJars();

            System.setProperty("mixin.bootstrapService", MixinServiceKnotBootstrap.class.getName());
            System.setProperty("mixin.service", MixinServiceKnot.class.getName());

            final URL[] mixinUrls = Arrays.copyOf(urls, urls.length + MixinJarResolver.jarUrls.length);
            System.arraycopy(MixinJarResolver.jarUrls, 0, mixinUrls, urls.length, MixinJarResolver.jarUrls.length);

            final ClassLoader parentClassLoader = Leavesclip.class.getClassLoader();
            MixinServiceKnot.classLoader = Leavesclip.class.getClassLoader();

            MixinBootstrap.init();
            MixinEnvironment.getDefaultEnvironment().setSide(MixinEnvironment.Side.SERVER);

            classLoader = new MixinURLClassLoader(mixinUrls, parentClassLoader);
            ConditionChecker.setClassLoader(classLoader);

            Mixins.addConfiguration("mixin-extras.init.mixins.json");
            MixinServiceKnot.classLoader = classLoader;
            MixinJarResolver.mixinConfigs.forEach(Mixins::addConfiguration);
            decorateMixinConfigWithPluginId();
            AccessWidenerManager.initAccessWidener(classLoader);
            advanceMixinPhases();
        } else {
            classLoader = new URLClassLoader(urls, Leavesclip.class.getClassLoader().getParent());
        }

        final String mainClassName = findMainClass();
        logger.info("Starting " + mainClassName);
        final Thread runThread = generateThread(args, mainClassName, classLoader);
        runThread.start();
    }

    private static boolean isMixinEnabled() {
        return Boolean.getBoolean("sapling.enable.mixin") || Boolean.getBoolean("leavesclip.enable.mixin");
    }

    private static boolean isAutoUpdateDisabled() {
        return Boolean.getBoolean("sapling.disable.auto-update") || Boolean.getBoolean("leavesclip.disable.auto-update");
    }

    private static boolean isPatchOnly() {
        return Boolean.getBoolean("paperclip.patchonly")
            || Boolean.getBoolean("leavesclip.patchonly")
            || Boolean.getBoolean("sapling.patchonly");
    }

    private static void decorateMixinConfigWithPluginId() {
        Mixins.getConfigs().forEach((Config config) -> {
            final String name = config.getName();
            final String pluginId = MixinJarResolver.getPluginId(name);
            if (pluginId == null) {
                return;
            }
            final IMixinConfig mixinConfig = config.getConfig();
            mixinConfig.decorate(FabricUtil.KEY_MOD_ID, pluginId);
            mixinConfig.decorate(FabricUtil.KEY_COMPATIBILITY, FabricUtil.COMPATIBILITY_LATEST);
        });
    }

    private static void advanceMixinPhases() {
        try {
            final IMixinTransformer transformer = MixinServiceKnot.transformer;
            if (transformer == null) {
                return;
            }
            // Select and prepare PREINIT configs first (mixin-extras.init + legacy @env(PREINIT) plugins)
            transformer.couldTransformClass(MixinEnvironment.getCurrentEnvironment(), PHASE_PROBE_CLASS);

            final Method gotoPhase = MixinEnvironment.class.getDeclaredMethod("gotoPhase", MixinEnvironment.Phase.class);
            gotoPhase.setAccessible(true);

            gotoPhase.invoke(null, MixinEnvironment.Phase.INIT);
            transformer.couldTransformClass(MixinEnvironment.getCurrentEnvironment(), PHASE_PROBE_CLASS);

            gotoPhase.invoke(null, MixinEnvironment.Phase.DEFAULT);
            transformer.couldTransformClass(MixinEnvironment.getCurrentEnvironment(), PHASE_PROBE_CLASS);
        } catch (final Exception e) {
            logger.error("Failed to advance Mixin environment phases", e);
        }
    }

    private static int resolveAsm9MinorVersion(final int maxClassMajor) {
        // Map highest supported Java classfile major version (from Opcodes.V*) to ASM 9.x minor release:
        // V24(68) / V25(69) -> ASM 9.8; V22(66) / V23(67) -> ASM 9.7;
        // V21(65) -> ASM 9.5; V20(64) -> ASM 9.4; V19(63) -> ASM 9.3;
        // V18(62) -> ASM 9.2; V17(61) -> ASM 9.1
        if (maxClassMajor >= 68) {
            return 8;
        }
        if (maxClassMajor >= 66) {
            return 7;
        }
        if (maxClassMajor == 65) {
            return 5;
        }
        if (maxClassMajor >= 61) {
            return maxClassMajor - 60;
        }
        return 0;
    }

    private static void overrideAsmVersion() {
        try {
            if (ASM.getApiVersionMajor() != 9) {
                return;
            }
            final int inferredMinor = resolveAsm9MinorVersion(ASM.getMaxSupportedClassVersionMajor());
            if (inferredMinor <= 0) {
                return;
            }
            final Field field = ASM.class.getDeclaredField("implMinorVersion");
            field.setAccessible(true);
            final int currentMinor = field.getInt(null);
            if (currentMinor < inferredMinor) {
                field.setInt(null, inferredMinor);
            }
        } catch (final Exception e) {
            logger.error("Failed to override asm version", e);
        }
    }

    private static Thread generateThread(final Object args, final String mainClassName, final URLClassLoader classLoader) {
        final Thread runThread = new Thread(() -> {
            try {
                final Class<?> mainClass = Class.forName(mainClassName, true, classLoader);
                final MethodHandle mainHandle = MethodHandles.lookup()
                    .findStatic(mainClass, "main", MethodType.methodType(void.class, String[].class))
                    .asFixedArity();
                mainHandle.invoke(args);
            } catch (final Throwable t) {
                throw Util.sneakyThrow(t);
            }
        }, "ServerMain");
        runThread.setContextClassLoader(classLoader);
        return runThread;
    }

    private static URL[] setupClasspath() {
        final Path repoDir = Path.of(System.getProperty("bundlerRepoDir", ""));
        final PatchEntry[] patches = findPatches();
        final DownloadContext downloadContext = findDownloadContext();
        if (patches.length > 0 && downloadContext == null) {
            throw new IllegalArgumentException("patches.list file found without a corresponding original-url file");
        }

        final Path baseFile;
        if (downloadContext != null) {
            try {
                downloadContext.download(repoDir);
            } catch (final IOException e) {
                throw Util.fail("Failed to download original jar", e);
            }
            baseFile = downloadContext.getOutputFile(repoDir);
        } else {
            baseFile = null;
        }

        final Map<String, Map<String, URL>> urls = extractAndApplyPatches(baseFile, patches, repoDir);
        if (isPatchOnly()) {
            System.exit(0);
        }

        final Collection<URL> versionsUrls = urls.get("versions").values();
        final Collection<URL> librariesUrls = urls.get("libraries").values();

        final URL[] emptyArray = new URL[0];
        final URL[] resultUrls = new URL[versionsUrls.size() + librariesUrls.size()];
        System.arraycopy(versionsUrls.toArray(emptyArray), 0, resultUrls, 0, versionsUrls.size());
        System.arraycopy(librariesUrls.toArray(emptyArray), 0, resultUrls, versionsUrls.size(), librariesUrls.size());
        return resultUrls;
    }

    private static PatchEntry[] findPatches() {
        final InputStream stream = AutoUpdate.getResourceAsStreamFromTargetJar("/META-INF/patches.list");
        if (stream == null) {
            return new PatchEntry[0];
        }
        try (stream) {
            return PatchEntry.parse(new BufferedReader(new InputStreamReader(stream)));
        } catch (final IOException e) {
            throw Util.fail("Failed to read patches.list file", e);
        }
    }

    private static DownloadContext findDownloadContext() {
        final String line;
        try {
            line = Util.readResourceText("/META-INF/download-context");
        } catch (final IOException e) {
            throw Util.fail("Failed to read download-context file", e);
        }
        return DownloadContext.parseLine(line);
    }

    private static FileEntry[] findVersionEntries() {
        return findFileEntries("versions.list");
    }

    private static FileEntry[] findLibraryEntries() {
        return findFileEntries("libraries.list");
    }

    private static FileEntry[] findFileEntries(final String fileName) {
        final InputStream stream = AutoUpdate.getResourceAsStreamFromTargetJar("/META-INF/" + fileName);
        if (stream == null) {
            return null;
        }
        try (stream) {
            return FileEntry.parse(new BufferedReader(new InputStreamReader(stream)));
        } catch (final IOException e) {
            throw Util.fail("Failed to read " + fileName + " file", e);
        }
    }

    private static String findMainClass() {
        final String mainClassName = System.getProperty("bundlerMainClass");
        if (mainClassName != null) {
            return mainClassName;
        }
        try {
            return Util.readResourceText("/META-INF/main-class");
        } catch (final IOException e) {
            throw Util.fail("Failed to read main-class file", e);
        }
    }

    private static Map<String, Map<String, URL>> extractAndApplyPatches(
        final Path originalJar,
        final PatchEntry[] patches,
        final Path repoDir
    ) {
        if (originalJar == null && patches.length > 0) {
            throw new IllegalArgumentException("Patch data found without patch target");
        }
        final Map<String, Map<String, URL>> urls = extractFiles(patches, originalJar, repoDir);
        applyPatches(urls, patches, originalJar, repoDir);
        return urls;
    }

    private static Map<String, Map<String, URL>> extractFiles(
        final PatchEntry[] patches,
        final Path originalJar,
        final Path repoDir
    ) {
        final Map<String, Map<String, URL>> urls = new HashMap<>();
        try {
            final FileSystem originalJarFs = originalJar == null ? null : FileSystems.newFileSystem(originalJar);
            try {
                final Path rootDir = originalJarFs == null ? null : originalJarFs.getPath("/");

                final Map<String, URL> versionsMap = new HashMap<>();
                urls.putIfAbsent("versions", versionsMap);
                final FileEntry[] versionEntries = findVersionEntries();
                extractEntries(versionsMap, patches, rootDir, repoDir, versionEntries, "versions");

                final FileEntry[] libraryEntries = findLibraryEntries();
                final Map<String, URL> librariesMap = new HashMap<>();
                urls.putIfAbsent("libraries", librariesMap);
                extractEntries(librariesMap, patches, rootDir, repoDir, libraryEntries, "libraries");
            } finally {
                if (originalJarFs != null) {
                    originalJarFs.close();
                }
            }
        } catch (final IOException e) {
            throw Util.fail("Failed to extract jar files", e);
        }
        return urls;
    }

    private static void extractEntries(
        final Map<String, URL> urls,
        final PatchEntry[] patches,
        final Path originalRootDir,
        final Path repoDir,
        final FileEntry[] entries,
        final String targetName
    ) throws IOException {
        if (entries == null) {
            return;
        }
        final String targetPath = "/META-INF/" + targetName;
        final Path targetDir = repoDir.resolve(targetName);
        for (final FileEntry entry : entries) {
            entry.extractFile(urls, patches, targetName, originalRootDir, targetPath, targetDir);
        }
    }

    private static void applyPatches(
        final Map<String, Map<String, URL>> urls,
        final PatchEntry[] patches,
        final Path originalJar,
        final Path repoDir
    ) {
        if (patches.length == 0) {
            return;
        }
        if (originalJar == null) {
            throw new IllegalStateException("Patches provided without patch target");
        }
        try (final FileSystem originalJarFs = FileSystems.newFileSystem(originalJar)) {
            final Path rootDir = originalJarFs.getPath("/");
            for (final PatchEntry patch : patches) {
                patch.applyPatch(urls, rootDir, repoDir);
            }
        } catch (final IOException e) {
            throw Util.fail("Failed to apply patches", e);
        }
    }
}
