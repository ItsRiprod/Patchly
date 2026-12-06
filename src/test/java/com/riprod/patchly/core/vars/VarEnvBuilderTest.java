package com.riprod.patchly.core.vars;

import com.google.gson.JsonParser;
import com.riprod.patchly.core.compile.CompileResult.UnresolvedExpression;
import com.riprod.patchly.core.compile.PatchSource;
import com.riprod.patchly.source.kinds.PatchKind;
import com.riprod.patchly.source.kinds.VarsKind;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VarEnvBuilderTest {
    private static final VarsKind VARS = new VarsKind();
    private static final PatchKind PATCH = new PatchKind();

    private static PatchSource vars(String fileName, String json) {
        return new PatchSource(Path.of(fileName), 0, fileName, VARS, JsonParser.parseString(json).getAsJsonObject());
    }

    private static PatchSource host(String fileName, String json) {
        return new PatchSource(Path.of(fileName), 0, fileName, PATCH, JsonParser.parseString(json).getAsJsonObject());
    }

    private static VarEnv build(List<PatchSource> sources, List<UnresolvedExpression> errors) {
        List<PatchSource> globalSources = new ArrayList<>();
        List<PatchSource> scopedSources = new ArrayList<>();
        for (PatchSource source : sources) {
            if (VarEnv.scopeOf(source.id().toString()).equals(VarEnv.GLOBAL_SCOPE)) globalSources.add(source);
            else scopedSources.add(source);
        }
        Map<String, Double> globals = VarEnvBuilder.buildGlobals(globalSources, errors);
        var globalsOnly = new VarEnv(globals, Map.of()).lookup(VarEnv.GLOBAL_SCOPE);
        return new VarEnv(globals, VarEnvBuilder.buildScopes(globalsOnly, scopedSources, errors));
    }

    private static double lookup(VarEnv env, String ref) throws ExpressionException {
        return env.lookup(VarEnv.GLOBAL_SCOPE).lookup(ref);
    }

    @Test
    void globalsResolveBare() throws ExpressionException {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(vars("Globals.vars", "{ \"Mana\": 100 }")), errors);
        assertTrue(errors.isEmpty());
        assertEquals(100.0, lookup(env, "Mana"));
    }

    @Test
    void namedScopeDerivesFromGlobals() throws ExpressionException {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(
                vars("Globals.vars", "{ \"Head\": 15 }"),
                vars("Adamantite.vars", "{ \"Head\": \"$Head * 2\" }")), errors);
        assertTrue(errors.isEmpty());
        assertEquals(30.0, lookup(env, "Adamantite.Head"));
    }

    @Test
    void namedScopeCannotReferenceOtherScope() {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(
                vars("Globals.vars", "{ \"X\": 1 }"),
                vars("Other.vars", "{ \"Y\": 2 }"),
                vars("Adamantite.vars", "{ \"Bad\": \"$Other.Y\" }")), errors);
        assertEquals(1, errors.size());
        assertThrows(ExpressionException.class, () -> lookup(env, "Adamantite.Bad"));
    }

    @Test
    void sameStemMergesByOrderLastWins() throws ExpressionException {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(
                vars("Globals.vars", "{ \"Mult\": 1 }"),
                vars("Globals.vars", "{ \"Mult\": 2 }")), errors);
        assertEquals(2.0, lookup(env, "Mult"));
    }

    @Test
    void globalsAreCaseExact() {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(vars("globals.vars", "{ \"X\": 5 }")), errors);
        assertThrows(ExpressionException.class, () -> lookup(env, "X"));
        assertDoesNotThrow(() -> lookup(env, "globals.X"));
    }

    @Test
    void booleansBecomeOneAndZero() throws ExpressionException {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(
                vars("Globals.vars", "{ \"On\": true, \"Off\": false }"),
                vars("Scope.vars", "{ \"Flag\": true, \"Derived\": \"$On * 5\" }")), errors);
        assertTrue(errors.isEmpty());
        assertEquals(1.0, lookup(env, "On"));
        assertEquals(0.0, lookup(env, "Off"));
        assertEquals(1.0, lookup(env, "Scope.Flag"));
        assertEquals(5.0, lookup(env, "Scope.Derived"));
    }

    @Test
    void qualifiedGlobalsResolveSameAsBare() throws ExpressionException {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(
                vars("Globals.vars", "{ \"Mana\": 7 }"),
                vars("Scope.vars", "{ \"Twice\": \"$Globals.Mana * 2\" }")), errors);
        assertTrue(errors.isEmpty());
        assertEquals(7.0, lookup(env, "Globals.Mana"));
        assertEquals(14.0, lookup(env, "Scope.Twice"));
    }

    @Test
    void asMapNestsGlobalsUnderReservedKey() {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(
                vars("Globals.vars", "{ \"On\": true }"),
                vars("Adamantite.vars", "{ \"Head\": 3 }")), errors);
        var map = env.asMap();
        assertEquals(1.0, map.get("Globals").get("On"));
        assertEquals(3.0, map.get("Adamantite").get("Head"));
        assertThrows(UnsupportedOperationException.class, () -> map.put("X", null));
    }

    @Test
    void missingScopeIsCarriedOnTheException() {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(vars("Globals.vars", "{ \"X\": 1 }")), errors);
        ExpressionException e = assertThrows(ExpressionException.class, () -> lookup(env, "Gone.X"));
        assertEquals("Gone", e.missingScope());
    }

    @Test
    void scopeIsFileNameUpToFirstDot() {
        assertEquals("Weapon_Sword_Iron", VarEnv.scopeOf("Server/Item/Weapon_Sword_Iron.json.patch"));
        assertEquals("Weapon_Sword_Iron", VarEnv.scopeOf("Weapon_Sword_Iron.patch"));
        assertEquals("Foo", VarEnv.scopeOf("Dir\\Foo.bar.vars"));
        assertEquals("Globals", VarEnv.scopeOf("Globals"));
    }

    @Test
    void ownScopeShadowsGlobalsForBareNames() throws ExpressionException {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(
                vars("Globals.vars", "{ \"Damage\": 1, \"Mult\": 3 }"),
                vars("Weapon.vars", "{ \"Damage\": 15 }")), errors);
        assertEquals(15.0, env.lookup("Weapon").lookup("Damage"));
        assertEquals(3.0, env.lookup("Weapon").lookup("Mult"));
        assertEquals(1.0, env.lookup("Other").lookup("Damage"));
        assertEquals(1.0, lookup(env, "Damage"));
    }

    @Test
    void inlineVarsFeedTheHostScope() throws ExpressionException {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(
                vars("Globals.vars", "{ \"Base\": 10 }"),
                host("Weapon.patch", "{ \"$Vars\": { \"Damage\": \"$Base + 5\" }, \"Ignored\": 99 }")), errors);
        assertTrue(errors.isEmpty());
        assertEquals(15.0, lookup(env, "Weapon.Damage"));
        assertThrows(ExpressionException.class, () -> lookup(env, "Weapon.Ignored"));
    }

    @Test
    void inlineVarsInGlobalsHostFeedGlobals() throws ExpressionException {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(host("Globals.patch", "{ \"$Vars\": { \"Mult\": 2 } }")), errors);
        assertTrue(errors.isEmpty());
        assertEquals(2.0, lookup(env, "Mult"));
    }

    @Test
    void nonObjectVarsRecordsError() {
        List<UnresolvedExpression> errors = new ArrayList<>();
        build(List.of(host("Weapon.patch", "{ \"$Vars\": 5 }")), errors);
        assertEquals(1, errors.size());
        assertEquals("Weapon.patch:$Vars", errors.get(0).where());
    }

    @Test
    void diagnosticsNameTheVariable() {
        List<UnresolvedExpression> errors = new ArrayList<>();
        build(List.of(vars("Adamantite.vars", "{ \"Bad\": \"$Missing\" }")), errors);
        assertEquals(1, errors.size());
        assertEquals("$Adamantite.Bad", errors.get(0).where());
    }

    @Test
    void nonNumericGlobalRecordsError() {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(vars("Globals.vars", "{ \"Bad\": \"text\" }")), errors);
        assertEquals(1, errors.size());
        assertThrows(ExpressionException.class, () -> lookup(env, "Bad"));
    }
}
