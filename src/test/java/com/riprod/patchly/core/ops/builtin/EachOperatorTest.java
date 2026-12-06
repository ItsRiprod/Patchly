package com.riprod.patchly.core.ops.builtin;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.riprod.patchly.core.JsonDeepMerge;
import com.riprod.patchly.core.MergeTable;
import com.riprod.patchly.core.compile.CompileResult.UnresolvedExpression;
import com.riprod.patchly.core.directive.PatchContext;
import com.riprod.patchly.core.vars.ComputeOperator;
import com.riprod.patchly.core.vars.VarValue;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EachOperatorTest {
    private static JsonObject parse(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static JsonObject merge(String base, String patch) {
        return JsonDeepMerge.merge(parse(base), parse(patch));
    }

    private static void assertJson(String expected, JsonObject actual) {
        assertEquals(parse(expected), actual);
    }

    @Test
    void bareStarReachesEveryObjectKey() {
        JsonObject out = merge(
                "{ \"Definitions\": { \"A\": { \"x\": 1 }, \"B\": { \"x\": 2 }, \"Default\": \"Idle\" } }",
                "{ \"Definitions\": { \"*\": { \"y\": 5 } } }");
        assertJson("{ \"Definitions\": { \"A\": { \"x\": 1, \"y\": 5 }, \"B\": { \"x\": 2, \"y\": 5 },"
                + " \"Default\": \"Idle\" } }", out);
    }

    @Test
    void keyShorthandMatchesBareForm() {
        String base = "{ \"Definitions\": { \"A\": { \"x\": 1 }, \"B\": { \"x\": 2 } } }";
        assertEquals(merge(base, "{ \"Definitions\": { \"*\": { \"y\": 5 } } }"),
                merge(base, "{ \"Definitions*\": { \"y\": 5 } }"));
    }

    @Test
    void arrayShorthandReachesEveryObjectElement() {
        JsonObject out = merge(
                "{ \"Drops\": [ { \"ItemId\": \"Gold\" }, { \"ItemId\": \"Bone\" }, \"Raw\" ] }",
                "{ \"Drops*\": { \"Quantity\": 25 } }");
        assertJson("{ \"Drops\": [ { \"ItemId\": \"Gold\", \"Quantity\": 25 },"
                + " { \"ItemId\": \"Bone\", \"Quantity\": 25 }, \"Raw\" ] }", out);
    }

    @Test
    void plainValueOnlyReachesPlainChildren() {
        JsonObject out = merge(
                "{ \"Stats\": { \"Health\": 100, \"Mana\": 50, \"Resist\": { \"Fire\": 2 } } }",
                "{ \"Stats*\": 0 }");
        assertJson("{ \"Stats\": { \"Health\": 0, \"Mana\": 0, \"Resist\": { \"Fire\": 2 } } }", out);
    }

    @Test
    void arrayValueOnlyReachesArrayChildren() {
        JsonObject out = merge(
                "{ \"Lists\": { \"A\": [1], \"B\": [2], \"C\": 3 } }",
                "{ \"Lists*\": [9] }");
        assertJson("{ \"Lists\": { \"A\": [9], \"B\": [9], \"C\": 3 } }", out);
    }

    @Test
    void namedKeyInTheSamePatchWins() {
        String base = "{ \"Definitions\": { \"Heart\": { \"Z\": 9 }, \"Star\": { \"Z\": 9 } } }";
        String expected = "{ \"Definitions\": { \"Heart\": { \"Z\": 1 }, \"Star\": { \"Z\": 0 } } }";
        assertJson(expected, merge(base, "{ \"Definitions\": { \"Heart\": { \"Z\": 1 }, \"*\": { \"Z\": 0 } } }"));
        assertJson(expected, merge(base, "{ \"Definitions\": { \"Heart\": { \"Z\": 1 } }, \"Definitions*\": { \"Z\": 0 } }"));
    }

    @Test
    void childrenCreatedByTheSamePatchGetTheDefaultsUnderneath() {
        JsonObject out = merge("{}",
                "{ \"Definitions\": { \"*\": { \"Z\": 0, \"Kind\": \"State\" }, \"New\": { \"Name\": \"n\" },"
                        + " \"Own\": { \"Z\": 4 } } }");
        assertJson("{ \"Definitions\": { \"New\": { \"Z\": 0, \"Kind\": \"State\", \"Name\": \"n\" },"
                + " \"Own\": { \"Z\": 4, \"Kind\": \"State\" } } }", out);
    }

    @Test
    void elementsAddedByTheSamePatchGetTheDefaultsUnderneath() {
        JsonObject out = merge("{ \"Drops\": [ { \"ItemId\": \"Bone\" } ] }",
                "{ \"Drops*\": { \"Quantity\": 25 },"
                        + " \"Drops+\": [ { \"ItemId\": \"Gold\" }, { \"ItemId\": \"Iron\", \"Quantity\": 3 } ] }");
        assertJson("{ \"Drops\": [ { \"ItemId\": \"Bone\", \"Quantity\": 25 },"
                + " { \"ItemId\": \"Gold\", \"Quantity\": 25 }, { \"ItemId\": \"Iron\", \"Quantity\": 3 } ] }", out);
    }

    @Test
    void defaultsDoNotLeakIntoTheContainerOrGrandchildren() {
        JsonObject out = merge("{}",
                "{ \"Definitions*\": { \"Z\": 0 }, \"Definitions\": { \"A\": { \"Sub\": { \"k\": 1 } } },"
                        + " \"Drops*\": { \"Q\": 1 }, \"Drops+\": [ { \"Sub\": { \"k\": 1 } } ] }");
        assertJson("{ \"Definitions\": { \"A\": { \"Z\": 0, \"Sub\": { \"k\": 1 } } },"
                + " \"Drops\": [ { \"Q\": 1, \"Sub\": { \"k\": 1 } } ] }", out);
    }

    @Test
    void nestedStarAlsoReachesEntriesTheSamePatchAdds() {
        JsonObject out = merge(
                "{ \"Definitions\": { \"Old\": { \"Particles\": [ { \"Id\": \"o1\" } ] } } }",
                "{ \"Definitions\": { \"*\": { \"Particles*\": { \"Z\": 1 } },"
                        + " \"Old\": { \"Particles+\": [ { \"Id\": \"o2\" } ] },"
                        + " \"New\": { \"Particles+\": [ { \"Id\": \"n\" } ] } } }");
        assertJson("{ \"Definitions\": {"
                + " \"Old\": { \"Particles\": [ { \"Id\": \"o1\", \"Z\": 1 }, { \"Id\": \"o2\", \"Z\": 1 } ] },"
                + " \"New\": { \"Particles\": [ { \"Z\": 1, \"Id\": \"n\" } ] } } }", out);
    }

    @Test
    void missingOrEmptyTargetDoesNothing() {
        assertJson("{ \"Empty\": {} }", merge("{ \"Empty\": {} }", "{ \"Missing*\": { \"a\": 1 }, \"Empty*\": { \"a\": 1 } }"));
    }

    @Test
    void nestedStarsReachEveryLevel() {
        JsonObject out = merge(
                "{ \"Definitions\": { \"W1\": { \"Particles\": [ { \"Id\": \"a\" } ] },"
                        + " \"W2\": { \"Particles\": [ { \"Id\": \"b\" }, { \"Id\": \"c\" } ] } } }",
                "{ \"Definitions*\": { \"Particles*\": { \"Z\": 0.1 } } }");
        assertJson("{ \"Definitions\": { \"W1\": { \"Particles\": [ { \"Id\": \"a\", \"Z\": 0.1 } ] },"
                + " \"W2\": { \"Particles\": [ { \"Id\": \"b\", \"Z\": 0.1 }, { \"Id\": \"c\", \"Z\": 0.1 } ] } } }", out);
    }

    @Test
    void operatorsInsideTheValueApplyPerChild() {
        JsonObject out = merge(
                "{ \"Definitions\": { \"W1\": { \"Particles\": [ { \"SystemId\": \"a\" } ] },"
                        + " \"W2\": { \"Particles\": [ { \"SystemId\": \"b\" } ] } } }",
                "{ \"Definitions*\": { \"Particles~\": [ { \"TargetNodeName\": \"Sign\" } ], \"Tags+\": [\"x\"] } }");
        assertJson("{ \"Definitions\": {"
                + " \"W1\": { \"Particles\": [ { \"SystemId\": \"a\", \"TargetNodeName\": \"Sign\" } ], \"Tags\": [\"x\"] },"
                + " \"W2\": { \"Particles\": [ { \"SystemId\": \"b\", \"TargetNodeName\": \"Sign\" } ], \"Tags\": [\"x\"] } } }",
                out);
    }

    @Test
    void expressionKeysUseTheTargetVariables() {
        List<UnresolvedExpression> errors = new ArrayList<>();
        MergeTable table = JsonDeepMerge.activeTable().with(new ComputeOperator(errors));
        PatchContext ctx = PatchContext.withVars(PatchContext.ALWAYS,
                ref -> ref.equals("Node") ? VarValue.of("Sign") : VarValue.of(0.08));
        JsonObject out = JsonDeepMerge.merge(
                parse("{ \"Definitions\": { \"A\": {}, \"B\": {} } }"),
                parse("{ \"Definitions*\": { \"Z#\": \"$OffsetZ\", \"Node#\": \"$Node\" } }"), table, ctx);
        assertTrue(errors.isEmpty());
        assertJson("{ \"Definitions\": { \"A\": { \"Z\": 0.08, \"Node\": \"Sign\" },"
                + " \"B\": { \"Z\": 0.08, \"Node\": \"Sign\" } } }", out);
    }

    @Test
    void requiresOnTheValueGatesTheWholeStar() {
        PatchContext noPacks = new PatchContext() {
            @Override
            public boolean packPresent(@Nonnull String packName) {
                return false;
            }

            @Override
            public boolean versionSatisfies(@Nonnull String packName, @Nonnull String range) {
                return false;
            }
        };
        String base = "{ \"Definitions\": { \"A\": {} } }";
        String patch = "{ \"Definitions*\": { \"$Requires\": \"Some:Pack\", \"Z\": 1 } }";
        assertJson(base, JsonDeepMerge.merge(parse(base), parse(patch), JsonDeepMerge.activeTable(), noPacks));
        assertJson("{ \"Definitions\": { \"A\": { \"Z\": 1 } } }", merge(base, patch));
    }
}
