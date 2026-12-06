package com.riprod.patchly.core.vars;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

import javax.annotation.Nonnull;
import java.math.BigDecimal;

public sealed interface VarValue permits VarValue.Num, VarValue.Text {
    double MAX_SAFE_INTEGER = 9007199254740992.0;

    @Nonnull
    static VarValue of(double value) {
        return new Num(value);
    }

    @Nonnull
    static VarValue of(@Nonnull String value) {
        return new Text(value);
    }

    double number() throws ExpressionException;

    @Nonnull
    String text();

    @Nonnull
    JsonElement toJson();

    @Nonnull
    String display();

    record Num(double value) implements VarValue {
        @Override
        public double number() {
            return value;
        }

        @Nonnull
        @Override
        public String text() {
            if (isWhole()) return Long.toString((long) value);
            return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
        }

        @Nonnull
        @Override
        public JsonElement toJson() {
            return isWhole() ? new JsonPrimitive((long) value) : new JsonPrimitive(value);
        }

        @Nonnull
        @Override
        public String display() {
            return text();
        }

        private boolean isWhole() {
            return value == Math.rint(value) && Math.abs(value) < MAX_SAFE_INTEGER;
        }
    }

    record Text(@Nonnull String value) implements VarValue {
        @Override
        public double number() throws ExpressionException {
            throw new ExpressionException("text '" + value + "' used where a number is needed");
        }

        @Nonnull
        @Override
        public String text() {
            return value;
        }

        @Nonnull
        @Override
        public JsonElement toJson() {
            return new JsonPrimitive(value);
        }

        @Nonnull
        @Override
        public String display() {
            return "\"" + value + "\"";
        }
    }
}
