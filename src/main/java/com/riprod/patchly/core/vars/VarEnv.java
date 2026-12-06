package com.riprod.patchly.core.vars;

import com.riprod.patchly.core.vars.ExpressionEvaluator.VarLookup;

import javax.annotation.Nonnull;
import java.util.LinkedHashMap;
import java.util.Map;

public final class VarEnv {
    public static final String GLOBAL_SCOPE = "Globals";

    private final Map<String, VarValue> globals;
    private final Map<String, Map<String, VarValue>> scopes;

    public VarEnv(@Nonnull Map<String, VarValue> globals, @Nonnull Map<String, Map<String, VarValue>> scopes) {
        this.globals = Map.copyOf(globals);
        this.scopes = Map.copyOf(scopes);
    }

    @Nonnull
    public static String scopeOf(@Nonnull String path) {
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        int dot = path.indexOf('.', slash + 1);
        return dot < 0 ? path.substring(slash + 1) : path.substring(slash + 1, dot);
    }

    @Nonnull
    public VarLookup lookup(@Nonnull String ownScope) {
        Map<String, VarValue> own = scopes.getOrDefault(ownScope, Map.of());
        return ref -> {
            VarValue local = own.get(ref);
            return local != null ? local : resolve(ref);
        };
    }

    @Nonnull
    public Map<String, Map<String, VarValue>> asMap() {
        Map<String, Map<String, VarValue>> out = new LinkedHashMap<>();
        out.put(GLOBAL_SCOPE, globals);
        for (Map.Entry<String, Map<String, VarValue>> scope : scopes.entrySet()) {
            out.put(scope.getKey(), scope.getValue());
        }
        return Map.copyOf(out);
    }

    private VarValue resolve(@Nonnull String ref) throws ExpressionException {
        int dot = ref.indexOf('.');
        if (dot < 0) return global(ref, ref);
        String scope = ref.substring(0, dot);
        String name = ref.substring(dot + 1);
        if (scope.equals(GLOBAL_SCOPE)) return global(name, ref);
        Map<String, VarValue> members = scopes.get(scope);
        if (members == null) {
            throw new ExpressionException("unknown scope '" + scope + "' (in '$" + ref + "')", scope);
        }
        VarValue value = members.get(name);
        if (value == null) throw new ExpressionException("unknown variable '$" + ref + "'");
        return value;
    }

    private VarValue global(@Nonnull String name, @Nonnull String ref) throws ExpressionException {
        VarValue value = globals.get(name);
        if (value == null) throw new ExpressionException("unknown global variable '$" + ref + "'");
        return value;
    }
}
