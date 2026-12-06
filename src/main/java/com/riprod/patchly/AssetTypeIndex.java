package com.riprod.patchly;

import com.hypixel.hytale.assetstore.AssetMap;
import com.hypixel.hytale.assetstore.AssetPack;
import com.hypixel.hytale.assetstore.AssetRegistry;
import com.hypixel.hytale.assetstore.AssetStore;
import com.hypixel.hytale.server.core.asset.AssetModule;
import com.riprod.patchly.core.compile.AssetIndex;
import com.riprod.patchly.core.compile.PatchSource;
import com.riprod.patchly.source.BasePolicy;
import com.riprod.patchly.util.PathUtil;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

final class AssetTypeIndex implements AssetIndex {
    private final List<PatchSource> sources;
    private final Set<String> dependencies = ConcurrentHashMap.newKeySet();
    private final Map<AssetMap<?, ?>, Map<String, Map<?, Path>>> pathMaps = new ConcurrentHashMap<>();

    AssetTypeIndex(@Nonnull List<PatchSource> sources) {
        this.sources = sources;
    }

    @Nullable
    @Override
    public String resolveRef(@Nonnull String fromTarget, @Nonnull String ref) {
        if (ref.contains("/")) return PathUtil.recoverTargetExtension(ref);
        AssetStore<?, ?, ?> store = storeFor(fromTarget);
        if (store == null) return null;
        dependencies.add(dependencyKey(store.getPath() + "|" + ref + store.getExtension()));
        String existing = existingTarget(store, ref);
        return existing != null ? existing : pendingPutTarget(store, ref);
    }

    @Nonnull
    static String identityOf(@Nonnull String target) {
        AssetStore<?, ?, ?> store = storeFor(target);
        if (store == null) return target;
        String ext = store.getExtension();
        return store.getPath() + "|" + idOf(target, ext) + ext;
    }

    @Nonnull
    Set<String> dependencies() {
        return Set.copyOf(dependencies);
    }

    @Nonnull
    static String dependencyKey(@Nonnull String identity) {
        return identity.toLowerCase(Locale.ROOT);
    }

    @Nullable
    Path upstreamBasePath(@Nonnull String target) {
        dependencies.add(dependencyKey(identityOf(target)));
        AssetStore<?, ?, ?> store = storeFor(target);
        Path identity = store == null ? null : upstreamPath(store, idOf(target, store.getExtension()));
        return identity != null ? identity : mirrorBasePath(target);
    }

    @Nullable
    private static Path mirrorBasePath(@Nonnull String target) {
        Path best = null;
        for (AssetPack p : AssetModule.get().getAssetPacks()) {
            if (PatchManager.isSyntheticOverridePack(p.getName())) continue;
            Path candidate = p.getRoot().resolve(target);
            if (Files.isRegularFile(candidate)) best = candidate;
        }
        return best;
    }

    @Nullable
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static String existingTarget(@Nonnull AssetStore store, @Nonnull String id) {
        Object key = store.decodeStringKey(id);
        if (key == null) return null;
        Path p = store.getAssetMap().getPath(key);
        return p == null ? null : serverRelative(p);
    }

    @Nullable
    @SuppressWarnings({"rawtypes", "unchecked"})
    private Path upstreamPath(@Nonnull AssetStore store, @Nonnull String id) {
        var key = store.decodeStringKey(id);
        if (key == null) return null;
        AssetMap map = store.getAssetMap();
        var top = map.getAssetPack(key);
        if (top == null) return null;
        if (!PatchManager.isSyntheticOverridePack(top)) {
            var path = map.getPath(key);
            if (path != null && Files.isRegularFile(path)) return path;
        }
        var asset = map.getAsset(key);
        var canonical = asset == null ? key : asset.getId();
        Path best = null;
        for (var pack : candidatePacks(map, canonical)) {
            var path = pathMap(map, pack).get(canonical);
            if (path != null && Files.isRegularFile(path)) best = path;
        }
        return best;
    }

    @Nonnull
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static List<String> candidatePacks(@Nonnull AssetMap map, @Nonnull Object key) {
        var candidates = new ArrayList<String>();
        var lock = AssetRegistry.ASSET_LOCK.readLock();
        var locked = lock.tryLock();
        try {
            for (var pack : AssetModule.get().getAssetPacks()) {
                var name = pack.getName();
                if (PatchManager.isSyntheticOverridePack(name)) continue;
                if (locked) {
                    Set keys = map.getKeysForPack(name);
                    if (keys == null || !keys.contains(key)) continue;
                }
                candidates.add(name);
            }
        } finally {
            if (locked) lock.unlock();
        }
        return candidates;
    }

    @Nonnull
    @SuppressWarnings({"rawtypes", "unchecked"})
    private Map<?, Path> pathMap(@Nonnull AssetMap map, @Nonnull String pack) {
        return pathMaps.computeIfAbsent(map, m -> new ConcurrentHashMap<>())
                .computeIfAbsent(pack, map::getPathMap);
    }

    @Nullable
    private String pendingPutTarget(@Nonnull AssetStore<?, ?, ?> store, @Nonnull String id) {
        String prefix = "Server/" + store.getPath();
        String ext = store.getExtension();
        for (PatchSource s : sources) {
            if (s.kind().basePolicy() != BasePolicy.OPTIONAL) continue;
            String t = s.targetRelative();
            if (t.startsWith(prefix + "/") && t.endsWith(ext) && idOf(t, ext).equals(id)) return t;
        }
        return null;
    }

    @Nullable
    private static AssetStore<?, ?, ?> storeFor(@Nonnull String target) {
        AssetStore<?, ?, ?> best = null;
        int bestLen = -1;
        for (AssetStore<?, ?, ?> s : AssetRegistry.getStoreMap().values()) {
            String path = s.getPath();
            if (path == null) continue;
            String prefix = "Server/" + path;
            if (prefix.length() > bestLen && target.startsWith(prefix + "/") && target.endsWith(s.getExtension())) {
                best = s;
                bestLen = prefix.length();
            }
        }
        return best;
    }

    @Nonnull
    private static String idOf(@Nonnull String target, @Nonnull String extension) {
        int slash = target.lastIndexOf('/');
        String fileName = slash < 0 ? target : target.substring(slash + 1);
        return fileName.endsWith(extension) ? fileName.substring(0, fileName.length() - extension.length()) : fileName;
    }

    @Nullable
    static String serverRelative(@Nonnull Path p) {
        for (int i = p.getNameCount() - 1; i >= 0; i--) {
            if (p.getName(i).toString().equals("Server")) {
                return p.subpath(i, p.getNameCount()).toString().replace('\\', '/');
            }
        }
        return null;
    }
}
