package com.riprod.patchly.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.riprod.patchly.core.vars.ExpressionEvaluator.VarLookup;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

public interface MergeContext {
    void mergeObject(@Nonnull JsonObject target, @Nonnull JsonObject patch);

    void mergeObject(@Nonnull JsonObject target, @Nonnull JsonObject patch, @Nonnull String key);

    @Nonnull
    List<String> currentPath();

    void mergeAtIndex(@Nonnull JsonArray base, int index, @Nonnull JsonElement element);

    void runArrayMerge(@Nonnull JsonObject target, @Nonnull String baseKey,
                       @Nonnull JsonArray patchArray, @Nonnull MergeOperator operator);

    @Nullable
    LocatorPlan resolveLocator(@Nonnull JsonElement element, @Nonnull JsonArray base);

    boolean hasLocatorMarker(@Nonnull JsonElement element);

    void stripElementMeta(@Nonnull JsonObject element);

    void withKey(@Nonnull String key, @Nonnull Runnable body);

    @Nonnull
    JsonObject newChild(@Nonnull JsonObject parent, @Nonnull String key);

    @Nonnull
    JsonObject newElement(@Nonnull JsonArray array);

    void addChildDefault(@Nonnull JsonObject owner, @Nullable String key, @Nonnull JsonObject value);

    void mergeDefault(@Nonnull JsonObject target, @Nonnull JsonObject value, @Nullable String key);

    boolean isGatedOut(@Nonnull JsonObject patchObject);

    @Nonnull
    VarLookup vars();

    @Nullable
    JsonObject resolveImport(@Nonnull String ref);

    @Nullable
    JsonObject selectImportedElement(@Nonnull JsonArray candidates);
}
