// Derived from LeavesMC/Leavesclip (https://github.com/LeavesMC/Leavesclip), licensed under the MIT License.
// Copyright (c) LeavesMC and contributors.
// Modified by Sapling: dynamically align getMaxCompatibilityLevel() with ASM.getMaxSupportedClassVersionMajor().
package org.leavesmc.leavesclip.mixin;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.URL;
import java.util.Collection;
import java.util.Collections;
import org.jetbrains.annotations.NotNull;
import org.leavesmc.leavesclip.Leavesclip;
import org.leavesmc.leavesclip.logger.SimpleLogger;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.launch.platform.container.ContainerHandleURI;
import org.spongepowered.asm.launch.platform.container.IContainerHandle;
import org.spongepowered.asm.logging.ILogger;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.mixin.transformer.IMixinTransformerFactory;
import org.spongepowered.asm.service.IClassBytecodeProvider;
import org.spongepowered.asm.service.IClassProvider;
import org.spongepowered.asm.service.IClassTracker;
import org.spongepowered.asm.service.IMixinAuditTrail;
import org.spongepowered.asm.service.IMixinInternal;
import org.spongepowered.asm.service.IMixinService;
import org.spongepowered.asm.service.ITransformer;
import org.spongepowered.asm.service.ITransformerProvider;
import org.spongepowered.asm.util.ReEntranceLock;
import org.spongepowered.asm.util.asm.ASM;

public class MixinServiceKnot implements IMixinService, IClassProvider, IClassBytecodeProvider, ITransformerProvider, IClassTracker {
    public static ClassLoader classLoader;
    public static IMixinTransformer transformer;
    private final ReEntranceLock lock = new ReEntranceLock(1);

    public byte[] getClassBytes(@NotNull final String name, final boolean ignored) throws ClassNotFoundException, IOException {
        final String resource = name.replace('.', '/') + ".class";
        try (final InputStream is = classLoader.getResourceAsStream(resource)) {
            if (is == null) {
                throw new ClassNotFoundException(name);
            }
            return is.readAllBytes();
        }
    }

    @Override
    public ClassNode getClassNode(final String name) throws ClassNotFoundException, IOException {
        return this.getClassNode(name, true);
    }

    @Override
    public ClassNode getClassNode(final String name, final boolean runTransformers) throws ClassNotFoundException, IOException {
        return this.getClassNode(name, runTransformers, 0);
    }

    @Override
    public ClassNode getClassNode(final String name, final boolean runTransformers, final int readerFlags) throws ClassNotFoundException, IOException {
        final ClassReader reader = new ClassReader(this.getClassBytes(name, runTransformers));
        final ClassNode node = new ClassNode();
        reader.accept(node, readerFlags);
        return node;
    }

    @Override
    public URL[] getClassPath() {
        return new URL[0];
    }

    @Override
    public Class<?> findClass(final String name) throws ClassNotFoundException {
        return classLoader.loadClass(name);
    }

    @Override
    public Class<?> findClass(final String name, final boolean initialize) throws ClassNotFoundException {
        return Class.forName(name, initialize, classLoader);
    }

    @Override
    public Class<?> findAgentClass(final String name, final boolean initialize) throws ClassNotFoundException {
        return Class.forName(name, initialize, Leavesclip.class.getClassLoader());
    }

    @Override
    public String getName() {
        return "Leavesclip";
    }

    @Override
    public boolean isValid() {
        return true;
    }

    @Override
    public void prepare() {
    }

    @Override
    public MixinEnvironment.Phase getInitialPhase() {
        return MixinEnvironment.Phase.PREINIT;
    }

    @Override
    public void offer(final IMixinInternal internal) {
        if (internal instanceof IMixinTransformerFactory) {
            transformer = ((IMixinTransformerFactory) internal).createTransformer();
        }
    }

    @Override
    public void init() {
    }

    @Override
    public void beginPhase() {
    }

    @Override
    public void checkEnv(final Object bootSource) {
    }

    @Override
    public ReEntranceLock getReEntranceLock() {
        return this.lock;
    }

    @Override
    public IClassProvider getClassProvider() {
        return this;
    }

    @Override
    public IClassBytecodeProvider getBytecodeProvider() {
        return this;
    }

    @Override
    public ITransformerProvider getTransformerProvider() {
        return this;
    }

    @Override
    public IClassTracker getClassTracker() {
        return this;
    }

    @Override
    public IMixinAuditTrail getAuditTrail() {
        return null;
    }

    @Override
    public Collection<String> getPlatformAgents() {
        return Collections.singletonList("org.spongepowered.asm.launch.platform.MixinPlatformAgentDefault");
    }

    @Override
    public IContainerHandle getPrimaryContainer() {
        if (UrlUtil.LOADER_CODE_SOURCE != null) {
            return new ContainerHandleURI(UrlUtil.LOADER_CODE_SOURCE.toUri());
        }
        throw new IllegalStateException("CodeSource is null");
    }

    @Override
    public Collection<IContainerHandle> getMixinContainers() {
        return Collections.emptyList();
    }

    @Override
    public InputStream getResourceAsStream(final String name) {
        return classLoader.getResourceAsStream(name);
    }

    @Override
    public void registerInvalidClass(final String className) {
    }

    @Override
    public boolean isClassLoaded(final String className) {
        if (classLoader instanceof ClassLoader) {
            try {
                final Method findLoadedClass = ClassLoader.class.getDeclaredMethod("findLoadedClass", String.class);
                findLoadedClass.setAccessible(true);
                final Object result = findLoadedClass.invoke(classLoader, className);
                return result != null;
            } catch (final Exception e) {
                return false;
            }
        }
        return false;
    }

    @Override
    public String getClassRestrictions(final String className) {
        return "";
    }

    @Override
    public Collection<ITransformer> getTransformers() {
        return Collections.emptyList();
    }

    @Override
    public Collection<ITransformer> getDelegatedTransformers() {
        return Collections.emptyList();
    }

    @Override
    public void addTransformerExclusion(final String name) {
    }

    @Override
    public String getSideName() {
        return "SERVER";
    }

    @Override
    public MixinEnvironment.CompatibilityLevel getMinCompatibilityLevel() {
        return MixinEnvironment.CompatibilityLevel.JAVA_8;
    }

    @Override
    public MixinEnvironment.CompatibilityLevel getMaxCompatibilityLevel() {
        final MixinEnvironment.CompatibilityLevel detected =
            MixinEnvironment.CompatibilityLevel.forClassVersion(ASM.getMaxSupportedClassVersionMajor());
        return detected != null ? detected : MixinEnvironment.CompatibilityLevel.JAVA_25;
    }

    @Override
    public ILogger getLogger(final String name) {
        return new SimpleLogger("Mixin");
    }
}
