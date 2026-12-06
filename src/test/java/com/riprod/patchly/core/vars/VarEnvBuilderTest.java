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
        Map<String, VarValue> globals = VarEnvBuilder.buildGlobals(globalSources, errors);
        return new VarEnv(globals, VarEnvBuilder.buildScopes(globals, scopedSources, errors));
    }

    private static double lookup(VarEnv env, String ref) throws ExpressionException {
        return env.lookup(VarEnv.GLOBAL_SCOPE).lookup(ref).number();
    }

    private static VarValue value(VarEnv env, String ref) throws ExpressionException {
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
                vars("Adamantite.vars", "{ \"Head#\": \"$Globals.Head * 2\" }")), errors);
        assertTrue(errors.isEmpty());
        assertEquals(30.0, lookup(env, "Adamantite.Head"));
    }

    @Test
    void namedScopeCannotReferenceOtherScope() {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(
                vars("Globals.vars", "{ \"X\": 1 }"),
                vars("Other.vars", "{ \"Y\": 2 }"),
                vars("Adamantite.vars", "{ \"Bad#\": \"$Other.Y\" }")), errors);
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
                vars("Scope.vars", "{ \"Flag\": true, \"Derived#\": \"$On * 5\" }")), errors);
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
                vars("Scope.vars", "{ \"Twice#\": \"$Globals.Mana * 2\" }")), errors);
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
        assertEquals(VarValue.of(1.0), map.get("Globals").get("On"));
        assertEquals(VarValue.of(3.0), map.get("Adamantite").get("Head"));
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
        assertEquals(VarValue.of(15.0), env.lookup("Weapon").lookup("Damage"));
        assertEquals(VarValue.of(3.0), env.lookup("Weapon").lookup("Mult"));
        assertEquals(VarValue.of(1.0), env.lookup("Other").lookup("Damage"));
        assertEquals(1.0, lookup(env, "Damage"));
    }

    @Test
    void inlineVarsFeedTheHostScope() throws ExpressionException {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(
                vars("Globals.vars", "{ \"Base\": 10 }"),
                host("Weapon.patch", "{ \"$Vars\": { \"Damage#\": \"$Base + 5\" }, \"Ignored\": 99 }")), errors);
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
        build(List.of(vars("Adamantite.vars", "{ \"Bad#\": \"$Missing\" }")), errors);
        assertEquals(1, errors.size());
        assertEquals("$Adamantite.Bad", errors.get(0).where());
    }

    @Test
    void nonPrimitiveVariableRecordsError() {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(vars("Globals.vars", "{ \"Bad\": [1, 2] }")), errors);
        assertEquals(1, errors.size());
        assertThrows(ExpressionException.class, () -> lookup(env, "Bad"));
    }

    @Test
    void plainStringIsTextEvenWhenItLooksLikeAFormula() throws ExpressionException {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(
                vars("Globals.vars", "{ \"Node\": \"Sign\" }"),
                vars("Iron.vars", "{ \"Mana\": 10, \"Raw\": \"$Mana * 2\" }")), errors);
        assertTrue(errors.isEmpty());
        assertEquals(VarValue.of("Sign"), value(env, "Node"));
        assertEquals(VarValue.of("$Mana * 2"), value(env, "Iron.Raw"));
    }

    @Test
    void formulaUsesItsOwnFileAndGlobals() throws ExpressionException {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(
                vars("Globals.vars", "{ \"Mult\": 2 }"),
                vars("Iron.vars", "{ \"Text#\": \"Mana Amount: $Mana\", \"Double#\": \"$Mana * $Mult\", "
                        + "\"Qualified#\": \"$Iron.Mana + $Globals.Mult\", \"Mana\": 10 }")), errors);
        assertTrue(errors.isEmpty());
        assertEquals(VarValue.of("Mana Amount: 10"), value(env, "Iron.Text"));
        assertEquals(VarValue.of(20.0), value(env, "Iron.Double"));
        assertEquals(VarValue.of(12.0), value(env, "Iron.Qualified"));
    }

    @Test
    void globalsFormulasUseOtherGlobals() throws ExpressionException {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(vars("Globals.vars",
                "{ \"Total#\": \"$Base * $Mult\", \"Base\": 5, \"Mult\": 3 }")), errors);
        assertTrue(errors.isEmpty());
        assertEquals(15.0, lookup(env, "Total"));
    }

    @Test
    void circularReferencesAreReported() {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(vars("Iron.vars",
                "{ \"A#\": \"$B + 1\", \"B#\": \"$A + 1\", \"Self#\": \"$Self\", \"Fine\": 1 }")), errors);
        assertEquals(3, errors.size());
        assertTrue(errors.get(0).reason().contains("circular reference"));
        assertTrue(errors.get(0).reason().contains("$Iron.A -> $Iron.B -> $Iron.A"));
        assertThrows(ExpressionException.class, () -> lookup(env, "Iron.A"));
        assertDoesNotThrow(() -> lookup(env, "Iron.Fine"));
    }

    @Test
    void laterHashKeyOverridesEarlierPlainKey() throws ExpressionException {
        List<UnresolvedExpression> errors = new ArrayList<>();
        VarEnv env = build(List.of(
                vars("Globals.vars", "{ \"X\": 1 }"),
                vars("Globals.vars", "{ \"X#\": \"2 + 2\" }")), errors);
        assertEquals(4.0, lookup(env, "X"));
    }
}
