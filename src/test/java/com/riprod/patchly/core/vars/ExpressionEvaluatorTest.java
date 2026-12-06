package com.riprod.patchly.core.vars;

import com.riprod.patchly.core.vars.ExpressionEvaluator.VarLookup;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExpressionEvaluatorTest {
    private static VarLookup vars(Map<String, VarValue> values) {
        return ref -> {
            VarValue v = values.get(ref);
            if (v == null) throw new ExpressionException("unknown '" + ref + "'");
            return v;
        };
    }

    private static double eval(String expr) throws ExpressionException {
        return ExpressionEvaluator.evaluate(expr, vars(Map.of())).number();
    }

    private static double eval(String expr, Map<String, Double> values) throws ExpressionException {
        Map<String, VarValue> wrapped = new HashMap<>();
        values.forEach((k, v) -> wrapped.put(k, VarValue.of(v)));
        return ExpressionEvaluator.evaluate(expr, vars(wrapped)).number();
    }

    private static VarValue value(String expr, Map<String, VarValue> values) throws ExpressionException {
        return ExpressionEvaluator.evaluate(expr, vars(values));
    }

    private static boolean isSyntax(String expr) {
        try {
            ExpressionEvaluator.parse(expr);
            return false;
        } catch (ExpressionException e) {
            return e.isSyntax();
        }
    }

    @Test
    void precedence() throws ExpressionException {
        assertEquals(14.0, eval("2 + 3 * 4"));
    }

    @Test
    void parentheses() throws ExpressionException {
        assertEquals(20.0, eval("(2 + 3) * 4"));
    }

    @Test
    void unaryMinus() throws ExpressionException {
        assertEquals(-6.0, eval("-2 * 3"));
    }

    @Test
    void division() throws ExpressionException {
        assertEquals(2.5, eval("5 / 2"));
    }

    @Test
    void variablesAndArithmetic() throws ExpressionException {
        assertEquals(31.0, eval("$Mana * $Head + 1", Map.of("Mana", 100.0, "Head", 0.3)));
    }

    @Test
    void qualifiedReference() throws ExpressionException {
        assertEquals(130.0, eval("$Adamantite.Mana * 2", Map.of("Adamantite.Mana", 65.0)));
    }

    @Test
    void functions() throws ExpressionException {
        assertEquals(8.0, eval("round(7.8)"));
        assertEquals(7.0, eval("floor(7.8)"));
        assertEquals(8.0, eval("ceil(7.2)"));
        assertEquals(5.0, eval("abs(-5)"));
        assertEquals(7.0, eval("int(7.9)"));
        assertEquals(2.0, eval("min(9, 2, 5)"));
        assertEquals(9.0, eval("max(9, 2, 5)"));
        assertEquals(5.0, eval("clamp(10, 1, 5)"));
    }

    @Test
    void divideByZeroThrows() {
        assertThrows(ExpressionException.class, () -> eval("5 / 0"));
    }

    @Test
    void unknownVariableThrows() {
        assertThrows(ExpressionException.class, () -> eval("$Nope + 1"));
    }

    @Test
    void unknownFunctionThrows() {
        assertThrows(ExpressionException.class, () -> eval("bogus(1)"));
    }

    @Test
    void barewordWithoutDollarThrows() {
        assertThrows(ExpressionException.class, () -> eval("Mana * 2"));
    }

    @Test
    void trailingInputThrows() {
        assertThrows(ExpressionException.class, () -> eval("1 2"));
    }

    @Test
    void wrongArityThrows() {
        assertThrows(ExpressionException.class, () -> eval("round(1, 2)"));
    }

    @Test
    void textLiteralsAndJoining() throws ExpressionException {
        Map<String, VarValue> vars = Map.of("Index", VarValue.of(3), "Prefix", VarValue.of("Oak"));
        assertEquals(VarValue.of("Sign_3"), value("'Sign_' + $Index", vars));
        assertEquals(VarValue.of("Oak_Sign"), value("$Prefix + '_Sign'", vars));
        assertEquals(VarValue.of("0.5x"), value("$Index / 6 + 'x'", vars));
        assertEquals(VarValue.of(5.0), value("$Index + 2", vars));
    }

    @Test
    void quoteEscapes() throws ExpressionException {
        assertEquals(VarValue.of("it's"), value("'it''s'", Map.of()));
        assertEquals(VarValue.of("say 'hi'"), value("'say \\'hi\\''", Map.of()));
        assertEquals(VarValue.of(""), value("''", Map.of()));
    }

    @Test
    void equality() throws ExpressionException {
        Map<String, VarValue> vars = Map.of("Biome", VarValue.of("Desert"), "N", VarValue.of(2));
        assertEquals(VarValue.of(1.0), value("$Biome == 'Desert'", vars));
        assertEquals(VarValue.of(0.0), value("$Biome != 'Desert'", vars));
        assertEquals(VarValue.of(1.0), value("$N == 1 + 1", vars));
        assertThrows(ExpressionException.class, () -> value("$Biome == 2", vars));
    }

    @Test
    void textInArithmeticThrows() {
        Map<String, VarValue> vars = Map.of("Name", VarValue.of("Oak"));
        assertThrows(ExpressionException.class, () -> value("$Name * 2", vars));
        assertThrows(ExpressionException.class, () -> value("-$Name", vars));
        assertThrows(ExpressionException.class, () -> value("round($Name)", vars));
    }

    @Test
    void syntaxErrorsAreFlaggedAndOtherErrorsAreNot() {
        assertTrue(isSyntax("Mana Amount: $Mana"));
        assertTrue(isSyntax("1 2"));
        assertTrue(isSyntax("bogus(1)"));
        assertTrue(isSyntax("'unclosed"));
        assertTrue(isSyntax(""));
        assertFalse(isSyntax("round(1, 2)"));
        assertFalse(isSyntax("$Unknown + 1"));
    }
}
