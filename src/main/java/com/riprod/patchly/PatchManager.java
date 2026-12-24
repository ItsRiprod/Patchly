package com.riprod.patchly;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.hypixel.hytale.assetstore.AssetPack;
import com.hypixel.hytale.assetstore.event.LoadedAssetsEvent;
import com.hypixel.hytale.common.plugin.PluginIdentifier;
import com.hypixel.hytale.common.semver.Semver;
import com.hypixel.hytale.common.semver.SemverRange;
import com.hypixel.hytale.event.EventPriority;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.asset.AssetModule;
import com.hypixel.hytale.server.core.asset.AssetPackRegisterEvent;
import com.hypixel.hytale.server.core.asset.AssetPackUnregisterEvent;
import com.hypixel.hytale.server.core.asset.LoadAssetEvent;
import com.hypixel.hytale.server.core.event.events.ShutdownEvent;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.PluginBase;
import com.hypixel.hytale.server.core.plugin.PluginManager;
import com.riprod.patchly.api.PatchlyVarBridge;
import com.riprod.patchly.command.PatchlyCommand;
import com.riprod.patchly.core.JsonDeepMerge;
import com.riprod.patchly.core.compile.BaseResolver;
import com.riprod.patchly.core.compile.CompileResult;
import com.riprod.patchly.core.compile.PatchCompiler;
import com.riprod.patchly.core.compile.PatchSource;
import com.riprod.patchly.core.directive.PatchContext;
import com.riprod.patchly.core.vars.VarValue;
import com.riprod.patchly.election.OwnershipElection;
import com.riprod.patchly.reload.MonitorInstaller;
import com.riprod.patchly.source.BasePolicy;
import com.riprod.patchly.source.SourceKind;
import com.riprod.patchly.source.SourceKindRegistry;
import com.riprod.patchly.source.SourceKindTable;
import com.riprod.patchly.store.OverridePackRegistrar;
import com.riprod.patchly.store.OverrideStore;
import com.riprod.patchly.util.PathUtil;
import com.riprod.patchly.watch.PatchChangeListener;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

public final class PatchManager implements PatchChangeListener {
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    public static final String PATCHER_VERSION = BuildInfo.VERSION;

    private final JavaPlugin plugin;
    private final OwnershipElection election;
    private final OverrideStore store;
    private final OverridePackRegistrar registrar;
    private final MonitorInstaller monitorInstaller;

    private final Gson gson = new GsonBuilder().setPrettyPrinting().serializeNulls().create();
    private final Map<Path, String> patchToTarget = new ConcurrentHashMap<>();
    private final Map<String, List<PatchSource>> packSourceCache = new ConcurrentHashMap<>();
    private final AtomicBoolean watchEnabled = new AtomicBoolean(true);
    private volatile boolean monitorInstalled = false;
    private volatile CompileResult lastResult;
    private Set<String> reportedDiagnostics = Set.of();
    private volatile AssetTypeIndex assetLocator;
    private volatile Set<String> dependencies = Set.of();
    private volatile Set<String> misses = Set.of();
    private volatile boolean composing = false;
    private final Set<String> indexedDuringCompose = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean indexedRebuildQueued = new AtomicBoolean(false);

    private static final int LOOP_BREAKER_THRESHOLD = 10;
    private final Map<String, Integer> consecutiveWrites = new HashMap<>();
    private final Set<String> trippedTargets = ConcurrentHashMap.newKeySet();

    public PatchManager(@Nonnull JavaPlugin plugin) {
        this.plugin = plugin;
        PluginIdentifier owner = new PluginIdentifier(plugin.getManifest());
        String packName = owner.toString() + OverridePackRegistrar.OVERRIDE_PACK_SUFFIX;
        Path overrideDir = PluginManager.MODS_PATH.resolve(
                owner.getGroup() + "_" + owner.getName() + OverridePackRegistrar.OVERRIDE_PACK_SUFFIX);

        this.election = new OwnershipElection(owner.toString(), PATCHER_VERSION);
        this.store = new OverrideStore(overrideDir);
        this.registrar = new OverridePackRegistrar(owner, packName, overrideDir, store,
                plugin.getManifest().getServerVersion());
        this.monitorInstaller = new MonitorInstaller(this);
    }

    public void install() {
        if (!election.claim()) {
            if (election.isLegacyDeferred()) PatchlyVarBridge.completeEmptyIfLegacy();
            return;
        }
        store.wipe();
        plugin.getCommandRegistry().registerCommand(new PatchlyCommand(this));
        plugin.getEventRegistry().register(EventPriority.LAST, LoadAssetEvent.class,
                e -> rebuildAndApply("boot:LoadAssetEvent"));
        plugin.getEventRegistry().register(AssetPackRegisterEvent.class, e -> {
            String name = e.getAssetPack().getName();
            if (isSyntheticOverridePack(name)) return;
            rebuildAndApply("packRegister:" + name);
        });
        plugin.getEventRegistry().register(AssetPackUnregisterEvent.class, e -> {
            String name = e.getAssetPack().getName();
            if (isSyntheticOverridePack(name)) return;
            packSourceCache.remove(name);
            rebuildAndApply("packUnregister:" + name);
        });
        plugin.getEventRegistry().registerGlobal(LoadedAssetsEvent.class, this::onAssetsLoaded);
        plugin.getEventRegistry().register(ShutdownEvent.class, e -> shutdown());
    }

    public boolean isActive() {
        return election.isActive();
    }

    public String getOverridePackName() {
        return registrar.packName();
    }

    @Nonnull
    public String getOwnerId() {
        return election.getOwnerId();
    }

    public boolean isWatchEnabled() {
        return watchEnabled.get();
    }

    public boolean setWatchEnabled(boolean enabled) {
        return watchEnabled.compareAndSet(!enabled, enabled);
    }

    @Nullable
    public CompileResult getLastResult() {
        return lastResult;
    }

    @Nonnull
    public Map<String, Map<String, VarValue>> getVars() {
        CompileResult result = lastResult;
        return result == null ? Map.of() : result.vars();
    }

    @Nonnull
    public Set<String> getTrippedTargets() {
        return Collections.unmodifiableSet(trippedTargets);
    }

    @Nullable
    public Path getBasePath(@Nonnull String relativeTarget) {
        AssetTypeIndex locator = this.assetLocator;
        return locator == null ? null : locator.upstreamBasePath(relativeTarget);
    }

    public synchronized Set<String> forceReapply(@Nonnull String reason) {
        if (!election.isActive()) return Set.of();
        if (registrar.needsRegister()) registrar.register();
        return rebuildAndApply(reason);
    }

    public static boolean isSyntheticOverridePack(@Nonnull String name) {
        return OverridePackRegistrar.isSynthetic(name);
    }

    public synchronized Set<String> rebuildAndApply(@Nonnull String reason) {
        if (!election.isActive()) return Set.of();

        Map<String, JsonObject> desired = compose().outputs();
        if (desired.isEmpty()) {
            LOGGER.at(Level.INFO).log("[patcher] no patches resolved (%s)", reason);
            return Set.of();
        }

        boolean reactive = isReactiveReason(reason);
        List<Path> changed = new ArrayList<>();
        for (Map.Entry<String, JsonObject> entry : desired.entrySet()) {
            String target = entry.getKey();
            if (trippedTargets.contains(target)) continue;
            if (reactive && consecutiveWrites.getOrDefault(target, 0) >= LOOP_BREAKER_THRESHOLD) {
                trippedTargets.add(target);
                LOGGER.at(Level.WARNING).log(
                        "[patcher] loop breaker tripped for %s after %d consecutive rebuilds (%s); "
                                + "freezing output - another tool is likely fighting Patchly over this asset",
                        target, LOOP_BREAKER_THRESHOLD, reason);
                continue;
            }
            Path written = store.writeIfChanged(target, entry.getValue());
            if (written != null) {
                if (reactive) consecutiveWrites.merge(target, 1, Integer::sum);
                changed.add(written);
            } else {
                consecutiveWrites.remove(target);
            }
        }

        if (changed.isEmpty()) {
            LOGGER.atFine().log(
                    "[patcher] noop %s - all %d output(s) byte-identical to disk", reason, desired.size());
            return desired.keySet();
        }

        boolean firstRegister = registrar.needsRegister();
        if (firstRegister) {
            registrar.register();
        }

        if (!monitorInstalled) {
            monitorInstalled = monitorInstaller.install();
        }
        LOGGER.at(Level.INFO).log(
                "[patcher] %d patch output(s); %d file(s) changed and %s (%s)",
                desired.size(), changed.size(), firstRegister ? "registered" : "written", reason);
        return desired.keySet();
    }

    public void shutdown() {
        if (!election.isActive()) return;
        store.clear(true);
        election.release();
    }

    @Nonnull
    private CompileResult compose() {
        SourceKindTable kinds = SourceKindRegistry.table();
        composing = true;
        indexedDuringCompose.clear();
        CompileResult result;
        try {
            var sources = discoverSources(kinds);
            var locator = new AssetTypeIndex(sources);
            this.assetLocator = locator;
            result = new PatchCompiler().compile(
                    sources, this::resolveBaseJson, buildPatchContext(), JsonDeepMerge.activeTable(), locator);
            dependencies = locator.dependencies();
            misses = locator.misses();
        } finally {
            composing = false;
        }
        if (indexedDuringCompose.stream().anyMatch(misses::contains)) queueIndexedRebuild();

        Set<String> diagnostics = new LinkedHashSet<>();
        for (CompileResult.MissingBase mb : result.missingBases()) {
            diagnostics.add(String.format(
                    "[patcher] no base asset for patch %s (looking for %s)", mb.source(), mb.target()));
        }
        for (CompileResult.UnresolvedImport ui : result.unresolvedImports()) {
            diagnostics.add(String.format(
                    "[patcher] unresolved $Import '%s' from %s", ui.ref(), ui.fromTarget()));
        }
        for (CompileResult.UnresolvedExpression ue : result.unresolvedExpressions()) {
            String where = ue.target() == null || ue.target().equals(ue.where())
                    ? ue.where() : ue.target() + " " + ue.where();
            diagnostics.add(String.format(
                    "[patcher] unresolved expression at %s (\"%s\"): %s", where, ue.expression(), ue.reason()));
        }
        for (String line : diagnostics) {
            if (!reportedDiagnostics.contains(line)) LOGGER.at(Level.WARNING).log("%s", line);
        }
        reportedDiagnostics = diagnostics;
        for (CompileResult.GatedSource gs : result.gatedSources()) {
            if (gs.batch() == null) {
                LOGGER.atFine().log(
                        "[patcher] skipped %s (target %s): %s %s not satisfied",
                        gs.source(), gs.target(), gs.directive(), gs.condition());
            } else {
                LOGGER.atFine().log(
                        "[patcher] skipped %s: scoped by %s whose %s %s is not satisfied",
                        gs.source(), gs.batch(), gs.directive(), gs.condition());
            }
        }

        patchToTarget.clear();
        patchToTarget.putAll(result.sourceToTarget());
        lastResult = result;
        publishVars(result.vars());
        return result;
    }

    private static void publishVars(@Nonnull Map<String, Map<String, VarValue>> vars) {
        Map<String, Map<String, Double>> numbers = new LinkedHashMap<>();
        Map<String, Map<String, String>> strings = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, VarValue>> scope : vars.entrySet()) {
            Map<String, Double> scopeNumbers = new LinkedHashMap<>();
            Map<String, String> scopeStrings = new LinkedHashMap<>();
            for (Map.Entry<String, VarValue> entry : scope.getValue().entrySet()) {
                if (entry.getValue() instanceof VarValue.Num n) scopeNumbers.put(entry.getKey(), n.value());
                else scopeStrings.put(entry.getKey(), entry.getValue().text());
            }
            numbers.put(scope.getKey(), scopeNumbers);
            if (!scopeStrings.isEmpty()) strings.put(scope.getKey(), scopeStrings);
        }
        PatchlyVarBridge.publish(numbers, strings);
    }

    @Nonnull
    private List<PatchSource> discoverSources(@Nonnull SourceKindTable kinds) {
        List<AssetPack> packs = AssetModule.get().getAssetPacks();
        List<PatchSource> out = new ArrayList<>();
        int walked = 0;
        int cached = 0;
        for (int i = 0; i < packs.size(); i++) {
            AssetPack pack = packs.get(i);
            if (isSyntheticOverridePack(pack.getName())) continue;
            List<PatchSource> perPack = packSourceCache.get(pack.getName());
            if (perPack == null) {
                perPack = walkPack(pack, i, kinds);
                packSourceCache.put(pack.getName(), perPack);
                walked++;
            } else {
                cached++;
            }
            for (PatchSource s : perPack) {
                // loadIndex is a position in getAssetPacks() that shifts on register/unregister;
                // re-stamp against the pack current index, copy the record only when it moved
                out.add(s.loadIndex() == i ? s
                        : new PatchSource(s.id(), i, s.targetRelative(), s.identity(), s.kind(), s.patchJson()));
            }
        }
        LOGGER.atFine().log("[patcher] discovered %d source(s) (%d pack(s) walked, %d cached)",
                out.size(), walked, cached);
        return out;
    }

    @Nonnull
    private List<PatchSource> walkPack(@Nonnull AssetPack pack, int packIndex, @Nonnull SourceKindTable kinds) {
        List<PatchSource> out = new ArrayList<>();
        final Path root = pack.getRoot();
        try {
            Files.walkFileTree(root, EnumSet.of(FileVisitOption.FOLLOW_LINKS),
                    Integer.MAX_VALUE, new SimpleFileVisitor<>() {
                        @Override
                        public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                            Path name = file.getFileName();
                            SourceKind kind = name == null ? null : kinds.kindFor(name.toString());
                            if (kind == null) return FileVisitResult.CONTINUE;
                            JsonObject json = readJson(file);
                            if (json == null) return FileVisitResult.CONTINUE;
                            String relSource = PathUtil.normalizeRelative(root, file);
                            String stem = PathUtil.stripSuffix(relSource, kind.extension());
                            if (stem == null) return FileVisitResult.CONTINUE;
                            boolean scope = kind.basePolicy() == BasePolicy.SCOPE;
                            String target = scope ? "" : PathUtil.recoverTargetExtension(stem);
                            String identity = scope ? "" : AssetTypeIndex.identityOf(target);
                            out.add(new PatchSource(file, packIndex, target, identity, kind, json));
                            return FileVisitResult.CONTINUE;
                        }
                    });
        } catch (IOException e) {
            LOGGER.at(Level.WARNING).withCause(e).log("[patcher] walk failed for pack %s", pack.getName());
        }
        return out;
    }

    @Nullable
    private BaseResolver.ResolvedBase resolveBaseJson(@Nonnull String relativeTarget) {
        AssetTypeIndex locator = this.assetLocator;
        Path base = locator == null ? null : locator.upstreamBasePath(relativeTarget);
        if (base == null) return null;
        JsonObject json = readJson(base);
        if (json == null) return null;
        String path = AssetTypeIndex.serverRelative(base);
        return new BaseResolver.ResolvedBase(path == null ? relativeTarget : path, json);
    }

    @Nonnull
    private PatchContext buildPatchContext() {
        return new PatchContext() {
            private Map<String, Semver> present;

            private Map<String, Semver> present() {
                if (present == null) {
                    Map<String, Semver> versions = new HashMap<>();
                    for (AssetPack p : AssetModule.get().getAssetPacks()) {
                        versions.put(p.getName(), p.getManifest().getVersion());
                    }
                    PluginManager pluginManager = PluginManager.get();
                    if (pluginManager != null) {
                        for (PluginBase plugin : pluginManager.getPlugins()) {
                            versions.putIfAbsent(plugin.getIdentifier().toString(),
                                    plugin.getManifest().getVersion());
                        }
                    }
                    present = versions;
                }
                return present;
            }

            @Override
            public boolean packPresent(@Nonnull String packName) {
                return present().containsKey(packName);
            }

            @Override
            public boolean versionSatisfies(@Nonnull String packName, @Nonnull String range) {
                Semver version = present().get(packName);
                if (version == null) return false;
                try {
                    return version.satisfies(SemverRange.fromString(range));
                } catch (RuntimeException e) {
                    return true;
                }
            }
        };
    }

    @Nullable
    private JsonObject readJson(@Nonnull Path file) {
        try {
            String content = Files.readString(file);
            try (JsonReader reader = new JsonReader(new StringReader(content))) {
                reader.setStrictness(Strictness.LENIENT);
                return gson.fromJson(reader, JsonObject.class);
            }
        } catch (IOException | com.google.gson.JsonSyntaxException e) {
            LOGGER.at(Level.WARNING).withCause(e).log("[patcher] failed to parse JSON: %s", file);
            return null;
        }
    }

    @Override
    public boolean isSourceFile(@Nonnull Path path) {
        Path name = path.getFileName();
        return name != null && SourceKindRegistry.table().claims(name.toString());
    }

    @Override
    public boolean isDependency(@Nonnull AssetPack pack, @Nonnull Path path) {
        var identity = AssetTypeIndex.identityOf(PathUtil.normalizeRelative(pack.getRoot(), path));
        return dependencies.contains(AssetTypeIndex.dependencyKey(identity));
    }

    @Override
    public synchronized void onChanges(@Nonnull AssetPack pack, @Nonnull List<Path> sourceFiles, boolean baseChanged) {
        if (!election.isActive()) return;
        if (!watchEnabled.get()) return;
        if (sourceFiles.isEmpty()) {
            if (baseChanged) rebuildAndApply("baseEdit:" + pack.getName());
            return;
        }
        packSourceCache.remove(pack.getName());
        consecutiveWrites.clear();
        trippedTargets.clear();
        var deletedTargets = new ArrayList<String>();
        for (var file : sourceFiles) {
            if (Files.exists(file)) continue;
            var target = patchToTarget.get(file);
            if (target != null) deletedTargets.add(target);
        }
        var produced = rebuildAndApply("patchEdit:" + pack.getName() + ":" + sourceFiles.size() + " file(s)");
        for (var target : deletedTargets) {
            if (!produced.contains(target)) restoreOrDrop(target);
        }
    }

    @SuppressWarnings("rawtypes")
    private void onAssetsLoaded(@Nonnull LoadedAssetsEvent event) {
        if (!watchEnabled.get()) return;
        var during = composing;
        var wanted = misses;
        var indexed = AssetTypeIndex.upstreamIndexed(event.getAssetClass(), event.getLoadedAssets().keySet(),
                during ? key -> true : wanted::contains);
        if (indexed.isEmpty()) return;
        if (during) indexedDuringCompose.addAll(indexed);
        if (indexed.stream().anyMatch(misses::contains)) queueIndexedRebuild();
    }

    private void queueIndexedRebuild() {
        if (!indexedRebuildQueued.compareAndSet(false, true)) return;
        try {
            plugin.getTaskRegistry().schedule(this::rebuildIndexed, 0, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException | IllegalStateException e) {
            indexedRebuildQueued.set(false);
            LOGGER.at(Level.WARNING).withCause(e).log("[patcher] could not queue a rebuild for newly indexed assets");
        }
    }

    private void rebuildIndexed() {
        indexedRebuildQueued.set(false);
        if (election.isActive() && watchEnabled.get()) rebuildAndApply("assetIndexed");
    }

    private void restoreOrDrop(@Nonnull String target) {
        BaseResolver.ResolvedBase base = resolveBaseJson(target);
        if (base == null) {
            store.deleteOverride(target);
            return;
        }
        store.writeIfChanged(target, base.json());
    }

    private static boolean isReactiveReason(@Nonnull String reason) {
        return reason.startsWith("baseEdit") || reason.startsWith("assetIndexed") || reason.startsWith("packRegister")
                || reason.startsWith("packUnregister");
    }

}
