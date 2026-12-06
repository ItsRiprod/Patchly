package com.riprod.patchly.core.vars;

import com.google.gson.JsonElement;
import com.riprod.patchly.core.MetaKeys;
import com.riprod.patchly.core.compile.CompileResult.UnresolvedExpression;
import com.riprod.patchly.core.compile.PatchSource;
import com.riprod.patchly.core.vars.ExpressionEvaluator.VarLookup;
import com.riprod.patchly.source.BasePolicy;

import javax.annotation.Nonnull;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class VarEnvBuilder {
    public static final String VARS_KEY = "$Vars";

    private VarEnvBuilder() {}

    @Nonnull
    public static Map<String, Double> buildGlobals(@Nonnull List<PatchSource> globalSources,
            @Nonnull List<UnresolvedExpression> errors) {
        Map<String, Double> globals = new HashMap<>();
        LinkedHashMap<String, JsonElement> globalRaw = accumulate(globalSources, errors).get(VarEnv.GLOBAL_SCOPE);
        if (globalRaw == null) return globals;
        for (Map.Entry<String, JsonElement> entry : globalRaw.entrySet()) {
            Double number = asNumber(entry.getValue());
            if (number == null) {
                String where = label(VarEnv.GLOBAL_SCOPE, entry.getKey());
                errors.add(new UnresolvedExpression(where, entry.getValue().toString(),
                        "global variable must be a plain number or boolean", where, null));
                continue;
            }
            globals.put(entry.getKey(), number);
        }
        return globals;
    }

    @Nonnull
    public static Map<String, Map<String, Double>> buildScopes(@Nonnull VarLookup globalsOnly,
            @Nonnull List<PatchSource> scopedSources,
            @Nonnull List<UnresolvedExpression> errors) {
        Map<String, Map<String, Double>> scopes = new HashMap<>();
        for (Map.Entry<String, LinkedHashMap<String, JsonElement>> scope : accumulate(scopedSources, errors).entrySet()) {
            String name = scope.getKey();
            if (name.equals(VarEnv.GLOBAL_SCOPE)) continue;
            Map<String, Double> resolved = new HashMap<>();
            for (Map.Entry<String, JsonElement> entry : scope.getValue().entrySet()) {
                Double value = resolveScoped(entry.getValue(), globalsOnly, label(name, entry.getKey()), errors);
                if (value != null) resolved.put(entry.getKey(), value);
            }
            scopes.put(name, resolved);
        }
        return scopes;
    }

    @Nonnull
    private static Map<String, LinkedHashMap<String, JsonElement>> accumulate(@Nonnull List<PatchSource> envSources,
            @Nonnull List<UnresolvedExpression> errors) {
        Map<String, LinkedHashMap<String, JsonElement>> raw = new LinkedHashMap<>();
        for (PatchSource source : envSources) {
            JsonElement declared = source.kind().basePolicy() == BasePolicy.ENVIRONMENT
                    ? source.patchJson() : source.patchJson().get(VARS_KEY);
            if (declared == null) continue;
            if (!declared.isJsonObject()) {
                String where = source.id() + ":" + VARS_KEY;
                errors.add(new UnresolvedExpression(where, declared.toString(),
                        VARS_KEY + " must be an object of variables", where, null));
                continue;
            }
            LinkedHashMap<String, JsonElement> scope =
                    raw.computeIfAbsent(VarEnv.scopeOf(source.id().toString()), k -> new LinkedHashMap<>());
            for (Map.Entry<String, JsonElement> entry : declared.getAsJsonObject().entrySet()) {
                if (entry.getKey().startsWith(MetaKeys.PREFIX)) continue;
                scope.put(entry.getKey(), entry.getValue());
            }
        }
        return raw;
    }

    private static Double resolveScoped(@Nonnull JsonElement value, @Nonnull VarLookup globalsOnly,
            @Nonnull String where, @Nonnull List<UnresolvedExpression> errors) {
        Double number = asNumber(value);
        if (number != null) return number;
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            String expression = value.getAsString();
            try {
                return ExpressionEvaluator.eval(expression, globalsOnly);
            } catch (ExpressionException e) {
                errors.add(new UnresolvedExpression(where, expression, e.getMessage(), where, e.missingScope()));
                return null;
            }
        }
        errors.add(new UnresolvedExpression(where, value.toString(),
                "variable must be a number, a boolean, or an expression string", where, null));
        return null;
    }

    private static Double asNumber(@Nonnull JsonElement value) {
        if (!value.isJsonPrimitive()) return null;
        var primitive = value.getAsJsonPrimitive();
        if (primitive.isNumber()) return primitive.getAsDouble();
        if (primitive.isBoolean()) return primitive.getAsBoolean() ? 1.0 : 0.0;
        return null;
    }

    @Nonnull
    private static String label(@Nonnull String scope, @Nonnull String name) {
        return "$" + scope + "." + name;
    }
}
