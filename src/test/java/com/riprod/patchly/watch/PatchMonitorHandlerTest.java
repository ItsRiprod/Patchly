package com.riprod.patchly.watch;

import com.hypixel.hytale.assetstore.AssetPack;
import com.hypixel.hytale.server.core.asset.monitor.EventKind;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PatchMonitorHandlerTest {
    private static final Path ROOT = Path.of("/packs/Test").toAbsolutePath();
    private static final AssetPack PACK =
            new AssetPack(ROOT, "Test:Pack", ROOT, null, false, null, AssetPack.PackSource.MODS);

    private static final class RecordingListener implements PatchChangeListener {
        final Set<Path> dependencies;
        final List<List<Path>> sourceBatches = new ArrayList<>();
        final List<Boolean> baseFlags = new ArrayList<>();

        RecordingListener(Set<Path> dependencies) {
            this.dependencies = dependencies;
        }

        @Override
        public boolean isSourceFile(@Nonnull Path path) {
            return path.getFileName().toString().endsWith(".patch");
        }

        @Override
        public boolean isDependency(@Nonnull AssetPack pack, @Nonnull Path path) {
            return dependencies.contains(path);
        }

        @Override
        public void onChanges(@Nonnull AssetPack pack, @Nonnull List<Path> sourceFiles, boolean baseChanged) {
            sourceBatches.add(List.copyOf(sourceFiles));
            baseFlags.add(baseChanged);
        }
    }

    @Test
    void unrelatedFilesAreNeverQueued() {
        var base = ROOT.resolve("Server/Item/Items/Sword.json");
        var listener = new RecordingListener(Set.of(base));
        var handler = new PatchMonitorHandler(listener, PACK);

        assertTrue(handler.test(base, EventKind.ENTRY_MODIFY));
        assertTrue(handler.test(ROOT.resolve("Server/Item/Items/Sword.patch"), EventKind.ENTRY_MODIFY));
        assertFalse(handler.test(ROOT.resolve("Server/NPC/Roles/Generated.json"), EventKind.ENTRY_CREATE));
    }

    @Test
    void mixedBatchIsOneCall() {
        var baseA = ROOT.resolve("Server/Item/Items/A.json");
        var baseB = ROOT.resolve("Server/Item/Items/B.json");
        var patchA = ROOT.resolve("Server/Item/Items/A.patch");
        var patchB = ROOT.resolve("Server/Item/Items/B.patch");
        var listener = new RecordingListener(Set.of(baseA, baseB));
        var handler = new PatchMonitorHandler(listener, PACK);

        var events = new LinkedHashMap<Path, EventKind>();
        events.put(baseA, EventKind.ENTRY_MODIFY);
        events.put(patchA, EventKind.ENTRY_MODIFY);
        events.put(baseB, EventKind.ENTRY_MODIFY);
        events.put(patchB, EventKind.ENTRY_DELETE);
        handler.accept(events);

        assertEquals(1, listener.sourceBatches.size());
        assertEquals(Set.of(patchA, patchB), Set.copyOf(listener.sourceBatches.get(0)));
        assertTrue(listener.baseFlags.get(0));
    }

    @Test
    void baseOnlyBatchCarriesNoSources() {
        var base = ROOT.resolve("Server/Item/Items/A.json");
        var listener = new RecordingListener(Set.of(base));
        var handler = new PatchMonitorHandler(listener, PACK);

        var events = new LinkedHashMap<Path, EventKind>();
        events.put(base, EventKind.ENTRY_MODIFY);
        handler.accept(events);

        assertEquals(List.of(List.of()), listener.sourceBatches);
        assertEquals(List.of(true), listener.baseFlags);
    }
}
