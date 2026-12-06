package com.riprod.patchly.core.vars;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class ExpressionEvaluator {
    @FunctionalInterface
    public interface VarLookup {
        @Nonnull
        VarValue lookup(@Nonnull String ref) throws ExpressionException;
    }

    @FunctionalInterface
    public interface Expression {
        @Nonnull
        VarValue eval(@Nonnull VarLookup lookup) throws ExpressionException;
    }

    private static final Map<String, Integer> ARITY = Map.of(
            "round", 1, "floor", 1, "ceil", 1, "abs", 1, "int", 1,
            "min", -1, "max", -1, "clamp", 3);

    private final String src;
    private int pos;

    private ExpressionEvaluator(@Nonnull String src) {
        this.src = src;
    }

    @Nonnull
    public static VarValue evaluate(@Nonnull String expr, @Nonnull VarLookup lookup) throws ExpressionException {
        return parse(expr).eval(lookup);
    }

    @Nonnull
    public static Expression parse(@Nonnull String expr) throws ExpressionException {
        ExpressionEvaluator p = new ExpressionEvaluator(expr);
        p.skipWs();
        if (p.pos >= p.src.length()) throw ExpressionException.syntax("empty expression");
        Expression root = p.parseComparison();
        p.skipWs();
        if (p.pos < p.src.length()) {
            throw ExpressionException.syntax("unexpected input '" + p.src.substring(p.pos) + "' in \"" + expr + "\"");
        }
        return lookup -> {
            VarValue value = root.eval(lookup);
            if (value instanceof VarValue.Num n && !Double.isFinite(n.value())) {
                throw new ExpressionException("non-finite result in \"" + expr + "\"");
            }
            return value;
        };
    }

    private Expression parseComparison() throws ExpressionException {
        Expression left = parseSum();
        while (true) {
            skipWs();
            boolean equal = src.startsWith("==", pos);
            if (!equal && !src.startsWith("!=", pos)) return left;
            pos += 2;
            Expression l = left;
            Expression r = parseSum();
            left = lookup -> VarValue.of(sameValue(l.eval(lookup), r.eval(lookup)) == equal ? 1.0 : 0.0);
        }
    }

    private Expression parseSum() throws ExpressionException {
        Expression left = parseTerm();
        while (true) {
            skipWs();
            char c = peek();
            if (c != '+' && c != '-') return left;
            pos++;
            Expression l = left;
            Expression r = parseTerm();
            left = c == '+' ? lookup -> add(l.eval(lookup), r.eval(lookup))
                    : lookup -> VarValue.of(l.eval(lookup).number() - r.eval(lookup).number());
        }
    }

    private Expression parseTerm() throws ExpressionException {
        Expression left = parseFactor();
        while (true) {
            skipWs();
            char c = peek();
            if (c != '*' && c != '/') return left;
            pos++;
            Expression l = left;
            Expression r = parseFactor();
            left = c == '*' ? lookup -> VarValue.of(l.eval(lookup).number() * r.eval(lookup).number())
                    : lookup -> divide(l.eval(lookup).number(), r.eval(lookup).number());
        }
    }

    private Expression parseFactor() throws ExpressionException {
        skipWs();
        char c = peek();
        if (c == '-') {
            pos++;
            Expression inner = parseFactor();
            return lookup -> VarValue.of(-inner.eval(lookup).number());
        }
        if (c == '+') {
            pos++;
            Expression inner = parseFactor();
            return lookup -> VarValue.of(inner.eval(lookup).number());
        }
        if (c == '(') {
            pos++;
            Expression inner = parseComparison();
            expect(')');
            return inner;
        }
        if (c == '$') return parseVarRef();
        if (c == '\'') {
            VarValue text = VarValue.of(readQuoted());
            return lookup -> text;
        }
        if (isDigit(c) || c == '.') {
            VarValue number = VarValue.of(parseNumber());
            return lookup -> number;
        }
        if (isIdentStart(c)) return parseFunctionCall();
        if (c == '\0') throw ExpressionException.syntax("unexpected end of \"" + src + "\"");
        throw ExpressionException.syntax("unexpected character '" + c + "' at position " + pos + " in \"" + src + "\"");
    }

    private Expression parseVarRef() throws ExpressionException {
        pos++;
        StringBuilder ref = new StringBuilder(readIdent("variable name"));
        if (peek() == '.') {
            pos++;
            ref.append('.').append(readIdent("variable name"));
        }
        String name = ref.toString();
        return lookup -> lookup.lookup(name);
    }

    private Expression parseFunctionCall() throws ExpressionException {
        String name = readIdent("function name");
        Integer arity = ARITY.get(name);
        if (arity == null) throw ExpressionException.syntax("unknown function '" + name + "' in \"" + src + "\"");
        skipWs();
        expect('(');
        List<Expression> args = new ArrayList<>();
        skipWs();
        if (peek() != ')') {
            args.add(parseComparison());
            skipWs();
            while (peek() == ',') {
                pos++;
                args.add(parseComparison());
                skipWs();
            }
        }
        expect(')');
        if (arity >= 0 && args.size() != arity) {
            throw new ExpressionException(name + "() expects " + arity + " argument(s), got " + args.size());
        }
        if (args.isEmpty()) throw new ExpressionException(name + "() expects at least 1 argument(s), got 0");
        return lookup -> {
            double[] values = new double[args.size()];
            for (int i = 0; i < values.length; i++) values[i] = args.get(i).eval(lookup).number();
            return VarValue.of(applyFunction(name, values));
        };
    }

    private double parseNumber() throws ExpressionException {
        int start = pos;
        while (isDigit(peek())) pos++;
        if (peek() == '.') {
            pos++;
            while (isDigit(peek())) pos++;
        }
        String text = src.substring(start, pos);
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException e) {
            throw ExpressionException.syntax("malformed number '" + text + "' in \"" + src + "\"");
        }
    }

    @Nonnull
    private String readQuoted() throws ExpressionException {
        int end = Formula.quoteEnd(src, pos);
        if (end < 0) throw ExpressionException.syntax("unclosed quote in \"" + src + "\"");
        String text = Formula.unquote(src, pos, end);
        pos = end;
        return text;
    }

    @Nonnull
    private static VarValue add(@Nonnull VarValue left, @Nonnull VarValue right) throws ExpressionException {
        if (left instanceof VarValue.Text || right instanceof VarValue.Text) {
            return VarValue.of(left.text() + right.text());
        }
        return VarValue.of(left.number() + right.number());
    }

    @Nonnull
    private VarValue divide(double dividend, double divisor) throws ExpressionException {
        if (divisor == 0.0) throw new ExpressionException("division by zero in \"" + src + "\"");
        return VarValue.of(dividend / divisor);
    }

    private static boolean sameValue(@Nonnull VarValue left, @Nonnull VarValue right) throws ExpressionException {
        if (left instanceof VarValue.Num l && right instanceof VarValue.Num r) return l.value() == r.value();
        if (left instanceof VarValue.Text l && right instanceof VarValue.Text r) return l.value().equals(r.value());
        throw new ExpressionException("cannot compare " + left.display() + " with " + right.display());
    }

    private static double applyFunction(@Nonnull String name, @Nonnull double[] args) {
        switch (name) {
            case "round":
                return Math.rint(args[0]);
            case "floor":
                return Math.floor(args[0]);
            case "ceil":
                return Math.ceil(args[0]);
            case "abs":
                return Math.abs(args[0]);
            case "int":
                return (double) (long) args[0];
            case "min": {
                double m = args[0];
                for (double v : args) m = Math.min(m, v);
                return m;
            }
            case "max": {
                double m = args[0];
                for (double v : args) m = Math.max(m, v);
                return m;
            }
            default:
                return Math.min(Math.max(args[0], args[1]), args[2]);
        }
    }

    @Nonnull
    private String readIdent(@Nonnull String what) throws ExpressionException {
        int start = pos;
        while (isIdentPart(peek())) pos++;
        if (pos == start) {
            throw ExpressionException.syntax("expected " + what + " at position " + pos + " in \"" + src + "\"");
        }
        return src.substring(start, pos);
    }

    private void expect(char c) throws ExpressionException {
        skipWs();
        if (peek() != c) throw ExpressionException.syntax("expected '" + c + "' at position " + pos + " in \"" + src + "\"");
        pos++;
    }

    private void skipWs() {
        while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++;
    }

    private char peek() {
        return pos < src.length() ? src.charAt(pos) : '\0';
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    static boolean isIdentStart(char c) {
        return c == '_' || (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    static boolean isIdentPart(char c) {
        return isIdentStart(c) || isDigit(c);
    }
}
