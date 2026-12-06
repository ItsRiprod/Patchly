package com.riprod.patchly.core.vars;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.riprod.patchly.core.MetaKeys;
import com.riprod.patchly.core.compile.CompileResult.UnresolvedExpression;
import com.riprod.patchly.core.compile.PatchSource;
import com.riprod.patchly.core.vars.ExpressionEvaluator.VarLookup;
import com.riprod.patchly.source.BasePolicy;

import javax.annotation.Nonnull;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

public final class VarEnvBuilder {
    public static final String VARS_KEY = "$Vars";

    private VarEnvBuilder() {}

    @Nonnull
    public static Map<String, VarValue> buildGlobals(@Nonnull List<PatchSource> globalSources,
            @Nonnull List<UnresolvedExpression> errors) {
        LinkedHashMap<String, Declared> raw = accumulate(globalSources, errors).get(VarEnv.GLOBAL_SCOPE);
        if (raw == null) return new HashMap<>();
        return new ScopeResolver(VarEnv.GLOBAL_SCOPE, raw, Map.of(), errors).resolveAll();
    }

    @Nonnull
    public static Map<String, Map<String, VarValue>> buildScopes(@Nonnull Map<String, VarValue> globals,
            @Nonnull List<PatchSource> scopedSources,
            @Nonnull List<UnresolvedExpression> errors) {
        Map<String, Map<String, VarValue>> scopes = new HashMap<>();
        for (Map.Entry<String, LinkedHashMap<String, Declared>> scope : accumulate(scopedSources, errors).entrySet()) {
            String name = scope.getKey();
            if (name.equals(VarEnv.GLOBAL_SCOPE)) continue;
            scopes.put(name, new ScopeResolver(name, scope.getValue(), globals, errors).resolveAll());
        }
        return scopes;
    }

    @Nonnull
    private static Map<String, LinkedHashMap<String, Declared>> accumulate(@Nonnull List<PatchSource> envSources,
            @Nonnull List<UnresolvedExpression> errors) {
        Map<String, LinkedHashMap<String, Declared>> raw = new LinkedHashMap<>();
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
            LinkedHashMap<String, Declared> scope =
                    raw.computeIfAbsent(VarEnv.scopeOf(source.id().toString()), k -> new LinkedHashMap<>());
            for (Map.Entry<String, JsonElement> entry : declared.getAsJsonObject().entrySet()) {
                String key = entry.getKey();
                if (key.startsWith(MetaKeys.PREFIX)) continue;
                boolean formula = key.length() > 1 && key.endsWith(ComputeOperator.SUFFIX);
                String name = formula ? key.substring(0, key.length() - 1) : key;
                scope.put(name, new Declared(entry.getValue(), formula));
            }
        }
        return raw;
    }

    @Nonnull
    private static String label(@Nonnull String scope, @Nonnull String name) {
        return "$" + scope + "." + name;
    }

    private record Declared(@Nonnull JsonElement value, boolean formula) {
        @Nonnull
        String source() {
            return value.isJsonPrimitive() ? value.getAsString() : value.toString();
        }
    }

    private static final class ScopeResolver {
        private final String scope;
        private final Map<String, Declared> raw;
        private final Map<String, VarValue> globals;
        private final List<UnresolvedExpression> errors;
        private final Map<String, VarValue> done = new HashMap<>();
        private final Map<String, ExpressionException> failed = new HashMap<>();
        private final LinkedHashSet<String> resolving = new LinkedHashSet<>();
        private final VarLookup lookup = this::lookup;

        private ScopeResolver(@Nonnull String scope, @Nonnull Map<String, Declared> raw,
                @Nonnull Map<String, VarValue> globals, @Nonnull List<UnresolvedExpression> errors) {
            this.scope = scope;
            this.raw = raw;
            this.globals = globals;
            this.errors = errors;
        }

        @Nonnull
        private Map<String, VarValue> resolveAll() {
            for (String name : raw.keySet()) {
                try {
                    get(name);
                } catch (ExpressionException ignored) {
                }
            }
            return done;
        }

        @Nonnull
        private VarValue get(@Nonnull String name) throws ExpressionException {
            VarValue known = done.get(name);
            if (known != null) return known;
            ExpressionException earlier = failed.get(name);
            if (earlier != null) throw earlier;
            if (resolving.contains(name)) throw new ExpressionException("circular reference: " + cycle(name));
            Declared declared = raw.get(name);
            resolving.add(name);
            try {
                VarValue value = declared.formula() ? formula(declared.value()) : plain(declared.value());
                done.put(name, value);
                return value;
            } catch (ExpressionException e) {
                failed.put(name, e);
                String where = label(scope, name);
                errors.add(new UnresolvedExpression(where, declared.source(), e.getMessage(), where, e.missingScope()));
                throw e;
            } finally {
                resolving.remove(name);
            }
        }

        @Nonnull
        private VarValue lookup(@Nonnull String ref) throws ExpressionException {
            int dot = ref.indexOf('.');
            String qualifier = dot < 0 ? null : ref.substring(0, dot);
            String name = dot < 0 ? ref : ref.substring(dot + 1);
            if (qualifier == null || qualifier.equals(scope)) {
                if (raw.containsKey(name)) return get(name);
                if (qualifier != null) throw new ExpressionException("unknown variable '$" + ref + "'");
            } else if (!qualifier.equals(VarEnv.GLOBAL_SCOPE)) {
                throw new ExpressionException("a variable can only use its own file's variables and Globals (in '$"
                        + ref + "')");
            }
            if (scope.equals(VarEnv.GLOBAL_SCOPE)) {
                if (raw.containsKey(name)) return get(name);
                throw new ExpressionException("unknown global variable '$" + ref + "'");
            }
            VarValue global = globals.get(name);
            if (global == null) throw new ExpressionException("unknown variable '$" + ref + "'");
            return global;
        }

        @Nonnull
        private VarValue formula(@Nonnull JsonElement value) throws ExpressionException {
            if (value.isJsonPrimitive()) {
                JsonPrimitive primitive = value.getAsJsonPrimitive();
                if (primitive.isNumber()) return VarValue.of(primitive.getAsDouble());
                if (primitive.isString()) return Formula.evaluate(primitive.getAsString(), lookup);
            }
            throw new ExpressionException("a # variable must hold a formula string or a number");
        }

        @Nonnull
        private static VarValue plain(@Nonnull JsonElement value) throws ExpressionException {
            if (value.isJsonPrimitive()) {
                JsonPrimitive primitive = value.getAsJsonPrimitive();
                if (primitive.isNumber()) return VarValue.of(primitive.getAsDouble());
                if (primitive.isBoolean()) return VarValue.of(primitive.getAsBoolean() ? 1.0 : 0.0);
                return VarValue.of(primitive.getAsString());
            }
            throw new ExpressionException("a variable must be a number, a boolean or text");
        }

        @Nonnull
        private String cycle(@Nonnull String repeated) {
            StringBuilder out = new StringBuilder();
            boolean inCycle = false;
            for (String name : resolving) {
                if (name.equals(repeated)) inCycle = true;
                if (inCycle) out.append(label(scope, name)).append(" -> ");
            }
            return out.append(label(scope, repeated)).toString();
        }
    }
}
