package com.riprod.patchly.core.ops.builtin;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.riprod.patchly.core.MergeContext;
import com.riprod.patchly.core.MergeOperator;

import javax.annotation.Nonnull;
import java.util.List;

public final class EachOperator implements MergeOperator {
    private final ReplaceOperator replace = new ReplaceOperator();

    @Nonnull
    @Override
    public String suffix() {
        return "*";
    }

    @Override
    public int phase() {
        return -100;
    }

    @Override
    public boolean allowsEmptyBaseKey() {
        return true;
    }

    @Override
    public void apply(@Nonnull JsonObject target, @Nonnull String baseKey,
                      @Nonnull JsonElement patchValue, @Nonnull MergeContext ctx) {
        if (patchValue.isJsonNull()) return;
        if (patchValue.isJsonObject() && ctx.isGatedOut(patchValue.getAsJsonObject())) return;
        String key = baseKey.isEmpty() ? null : baseKey;
        JsonElement container = key == null ? target : target.get(key);
        if (container != null) {
            if (key == null) applyToChildren(container, patchValue, ctx);
            else ctx.withKey(key, () -> applyToChildren(container, patchValue, ctx));
        }
        if (patchValue.isJsonObject()) ctx.addChildDefault(target, key, patchValue.getAsJsonObject());
    }

    private void applyToChildren(@Nonnull JsonElement container, @Nonnull JsonElement value,
                                 @Nonnull MergeContext ctx) {
        if (container.isJsonObject()) {
            JsonObject obj = container.getAsJsonObject();
            for (String child : List.copyOf(obj.keySet())) {
                JsonElement existing = obj.get(child);
                if (!sameKind(existing, value)) continue;
                if (value.isJsonObject()) ctx.mergeDefault(existing.getAsJsonObject(), value.getAsJsonObject(), child);
                else replace.apply(obj, child, value, ctx);
            }
        } else if (container.isJsonArray()) {
            JsonArray arr = container.getAsJsonArray();
            for (int i = 0; i < arr.size(); i++) {
                JsonElement existing = arr.get(i);
                if (!sameKind(existing, value)) continue;
                if (value.isJsonObject()) ctx.mergeDefault(existing.getAsJsonObject(), value.getAsJsonObject(), null);
                else ctx.mergeAtIndex(arr, i, value);
            }
        }
    }

    private static boolean sameKind(@Nonnull JsonElement child, @Nonnull JsonElement value) {
        return (child.isJsonObject() && value.isJsonObject())
                || (child.isJsonArray() && value.isJsonArray())
                || (child.isJsonPrimitive() && value.isJsonPrimitive());
    }

    @Override
    public void onLocatorMiss(@Nonnull JsonArray base, int index,
                              @Nonnull JsonObject cleanPayload, @Nonnull MergeContext ctx) {
    }

    @Override
    public void onPlainElement(@Nonnull JsonArray base, int index,
                               @Nonnull JsonElement element, @Nonnull MergeContext ctx) {
    }
}
