package com.riprod.patchly.core.vars;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

public final class ExpressionException extends Exception {
    private final String missingScope;
    private final boolean syntax;

    public ExpressionException(@Nonnull String message) {
        this(message, null, false);
    }

    public ExpressionException(@Nonnull String message, @Nullable String missingScope) {
        this(message, missingScope, false);
    }

    private ExpressionException(@Nonnull String message, @Nullable String missingScope, boolean syntax) {
        super(message);
        this.missingScope = missingScope;
        this.syntax = syntax;
    }

    @Nonnull
    public static ExpressionException syntax(@Nonnull String message) {
        return new ExpressionException(message, null, true);
    }

    @Nullable
    public String missingScope() {
        return missingScope;
    }

    public boolean isSyntax() {
        return syntax;
    }
}
