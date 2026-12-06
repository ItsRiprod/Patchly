package com.riprod.patchly.watch;

import com.hypixel.hytale.assetstore.AssetPack;

import javax.annotation.Nonnull;
import java.nio.file.Path;
import java.util.List;

public interface PatchChangeListener {
    boolean isSourceFile(@Nonnull Path path);

    boolean isDependency(@Nonnull AssetPack pack, @Nonnull Path path);

    void onChanges(@Nonnull AssetPack pack, @Nonnull List<Path> sourceFiles, boolean baseChanged);
}
