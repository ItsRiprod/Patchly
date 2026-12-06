package com.riprod.patchly.core.vars;

import com.riprod.patchly.core.vars.ExpressionEvaluator.VarLookup;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FormulaTest {
    private static final Map<String, VarValue> VARS = Map.of(
            "Mana", VarValue.of(20),
            "Iron.Mana", VarValue.of(40),
            "Node", VarValue.of("Sign"),
            "Offset", VarValue.of(0.08),
            "Tiny", VarValue.of(0.0001));

    private static final VarLookup LOOKUP = ref -> {
        VarValue v = VARS.get(ref);
        if (v == null) throw new ExpressionException("unknown variable '$" + ref + "'");
        return v;
    };

    private static VarValue eval(String src) throws ExpressionException {
        return Formula.evaluate(src, LOOKUP);
    }

    @Test
    void wholeStringMathKeepsItsType() throws ExpressionException {
        assertEquals(VarValue.of(22), eval("$Mana + 2"));
        assertEquals(VarValue.of(0.08), eval("$Offset"));
        assertEquals(VarValue.of(80), eval("round($Iron.Mana * 2)"));
        assertEquals(VarValue.of("Sign_20"), eval("$Node + '_' + $Mana"));
    }

    @Test
    void failedMathFallsBackToTemplate() throws ExpressionException {
        assertEquals(VarValue.of("Mana Amount: 20 + 2"), eval("Mana Amount: $Mana + 2"));
        assertEquals(VarValue.of("Mana Amount: 20"), eval("Mana Amount: $Mana"));
        assertEquals(VarValue.of("Sign"), eval("Sign"));
        assertEquals(VarValue.of("5 apples"), eval("5 apples"));
        assertEquals(VarValue.of(""), eval(""));
    }

    @Test
    void bracesForceMath() throws ExpressionException {
        assertEquals(VarValue.of("Mana Amount: 22"), eval("Mana Amount: {$Mana + 2}"));
        assertEquals(VarValue.of(20), eval("{$Mana}"));
        assertEquals(VarValue.of("x{}y"), eval("x{'{' + '}'}y"));
        assertEquals(VarValue.of("Label: Sign!"), eval("Label: {$Node + '!'}"));
    }

    @Test
    void quotesForceText() throws ExpressionException {
        assertEquals(VarValue.of("Mana Amount: {$Mana + 2}"), eval("Mana Amount: '{$Mana + 2}'"));
        assertEquals(VarValue.of("Mana Amount: {20 + 2}"), eval("Mana Amount: '{'$Mana' + 2}'"));
        assertEquals(VarValue.of("x: it's $Mana"), eval("x: 'it''s $Mana'"));
    }

    @Test
    void escapes() throws ExpressionException {
        assertEquals(VarValue.of("i want to say 'something'"), eval("i want to say \\'something\\'"));
        assertEquals(VarValue.of("Cost: $Mana"), eval("Cost: \\$Mana"));
        assertEquals(VarValue.of("a {b} c"), eval("a \\{b} c"));
        assertEquals(VarValue.of("back\\slash"), eval("back\\\\slash"));
    }

    @Test
    void dollarAndDotRules() throws ExpressionException {
        assertEquals(VarValue.of("Cost: $5"), eval("Cost: $5"));
        assertEquals(VarValue.of("Total: 20."), eval("Total: $Mana."));
        assertEquals(VarValue.of("Iron has 40"), eval("Iron has $Iron.Mana"));
    }

    @Test
    void numbersInTextDropTrailingZeroAndAvoidExponents() throws ExpressionException {
        assertEquals(VarValue.of("Z = 0.08"), eval("Z = $Offset"));
        assertEquals(VarValue.of("t = 0.0001"), eval("t = $Tiny"));
        assertEquals(VarValue.of("n = 3"), eval("n = {1.5 * 2}"));
    }

    @Test
    void templateErrorsAreErrorsNotText() {
        assertFalse(assertThrows(ExpressionException.class, () -> eval("Mana: $Mnaa")).isSyntax());
        assertThrows(ExpressionException.class, () -> eval("Mana: {$Mana +}"));
        assertThrows(ExpressionException.class, () -> eval("Mana: {$Mana"));
        assertThrows(ExpressionException.class, () -> eval("Mana: 'open"));
        assertThrows(ExpressionException.class, () -> eval("$Mnaa * 2"));
    }
}
