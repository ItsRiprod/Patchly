package com.riprod.patchly.watch;

import com.hypixel.hytale.assetstore.AssetPack;
import com.hypixel.hytale.server.core.asset.monitor.AssetMonitorHandler;
import com.hypixel.hytale.server.core.asset.monitor.EventKind;

import javax.annotation.Nonnull;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;

public final class PatchMonitorHandler implements AssetMonitorHandler {
    private final PatchChangeListener listener;
    private final AssetPack pack;
    private final String key;

    public PatchMonitorHandler(@Nonnull PatchChangeListener listener, @Nonnull AssetPack pack) {
        this.listener = listener;
        this.pack = pack;
        this.key = "PatchMonitor:" + pack.getName();
    }

    @Override
    public Object getKey() {
        return key;
    }

    @Override
    public boolean test(Path path, EventKind eventKind) {
        return listener.isSourceFile(path) || listener.isDependency(pack, path);
    }

    @Override
    public void accept(Map<Path, EventKind> events) {
        var sourceFiles = new ArrayList<Path>();
        var baseChanged = false;
        for (var path : events.keySet()) {
            if (listener.isSourceFile(path)) {
                sourceFiles.add(path);
            } else {
                baseChanged = true;
            }
        }
        listener.onChanges(pack, sourceFiles, baseChanged);
    }
}
