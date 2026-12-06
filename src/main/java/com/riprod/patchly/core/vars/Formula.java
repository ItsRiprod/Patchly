package com.riprod.patchly.core.vars;

import com.riprod.patchly.core.vars.ExpressionEvaluator.VarLookup;

import javax.annotation.Nonnull;

public final class Formula {
    private Formula() {}

    @Nonnull
    public static VarValue evaluate(@Nonnull String src, @Nonnull VarLookup lookup) throws ExpressionException {
        ExpressionEvaluator.Expression math;
        try {
            math = ExpressionEvaluator.parse(src);
        } catch (ExpressionException e) {
            if (!e.isSyntax()) throw e;
            return render(src, lookup);
        }
        return math.eval(lookup);
    }

    @Nonnull
    static VarValue render(@Nonnull String src, @Nonnull VarLookup lookup) throws ExpressionException {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < src.length()) {
            char c = src.charAt(i);
            if (c == '\\') {
                out.append(i + 1 < src.length() ? src.charAt(i + 1) : '\\');
                i += 2;
            } else if (c == '\'') {
                int end = quoteEnd(src, i);
                if (end < 0) throw new ExpressionException("unclosed quote in \"" + src + "\"");
                out.append(unquote(src, i, end));
                i = end;
            } else if (c == '{') {
                int close = braceEnd(src, i);
                if (close < 0) throw new ExpressionException("unclosed '{' in \"" + src + "\"");
                VarValue value = ExpressionEvaluator.evaluate(src.substring(i + 1, close), lookup);
                if (i == 0 && close == src.length() - 1) return value;
                out.append(value.text());
                i = close + 1;
            } else if (c == '$' && i + 1 < src.length() && ExpressionEvaluator.isIdentStart(src.charAt(i + 1))) {
                int end = identEnd(src, i + 1);
                if (end + 1 < src.length() && src.charAt(end) == '.'
                        && ExpressionEvaluator.isIdentStart(src.charAt(end + 1))) {
                    end = identEnd(src, end + 1);
                }
                out.append(lookup.lookup(src.substring(i + 1, end)).text());
                i = end;
            } else {
                out.append(c);
                i++;
            }
        }
        return VarValue.of(out.toString());
    }

    public static int quoteEnd(@Nonnull String src, int open) {
        int i = open + 1;
        while (i < src.length()) {
            char c = src.charAt(i);
            if (c == '\\') {
                i += 2;
            } else if (c == '\'') {
                if (i + 1 < src.length() && src.charAt(i + 1) == '\'') {
                    i += 2;
                } else {
                    return i + 1;
                }
            } else {
                i++;
            }
        }
        return -1;
    }

    @Nonnull
    static String unquote(@Nonnull String src, int open, int end) {
        StringBuilder out = new StringBuilder();
        int i = open + 1;
        int close = end - 1;
        while (i < close) {
            char c = src.charAt(i);
            if (c == '\\' || (c == '\'' && i + 1 < close)) {
                out.append(src.charAt(i + 1));
                i += 2;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static int braceEnd(@Nonnull String src, int open) {
        int i = open + 1;
        while (i < src.length()) {
            char c = src.charAt(i);
            if (c == '}') return i;
            if (c == '\'') {
                int end = quoteEnd(src, i);
                if (end < 0) return -1;
                i = end;
            } else {
                i++;
            }
        }
        return -1;
    }

    private static int identEnd(@Nonnull String src, int start) {
        int i = start;
        while (i < src.length() && ExpressionEvaluator.isIdentPart(src.charAt(i))) i++;
        return i;
    }
}
