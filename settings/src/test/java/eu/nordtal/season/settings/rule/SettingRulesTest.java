package eu.nordtal.season.settings.rule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.database.setting.SettingRule;
import eu.nordtal.season.settings.SettingRefused;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/** Runs the shared cases of the declared rules, which Steward's form runs too, so both evaluators agree. */
class SettingRulesTest {

    @TestFactory
    Stream<DynamicTest> everySharedCaseFindsItsBreaches() throws IOException {
        final List<DynamicTest> tests = new ArrayList<>();
        for (final JsonElement element : cases()) {
            final JsonObject one = element.getAsJsonObject();
            tests.add(DynamicTest.dynamicTest(
                    one.get("case").getAsString(),
                    () -> assertEquals(
                            expected(one.getAsJsonArray("breaches")),
                            SettingRules.breaches(
                                    one.getAsJsonObject("schema"), one.getAsJsonObject("values"), skipped(one)))));
        }
        return tests.stream();
    }

    @TestFactory
    Stream<DynamicTest> aBreachIsShownWithTheIndexOfEachEntry() throws IOException {
        final List<DynamicTest> tests = new ArrayList<>();
        for (final JsonElement element : cases()) {
            final JsonObject one = element.getAsJsonObject();
            final JsonArray breaches = one.getAsJsonArray("breaches");
            final List<SettingRules.Breach> expected = expected(breaches);
            for (int index = 0; index < breaches.size(); index++) {
                final JsonObject breach = breaches.get(index).getAsJsonObject();
                if (breach.has("shown")) {
                    final SettingRules.Breach found = expected.get(index);
                    tests.add(DynamicTest.dynamicTest(
                            breach.get("shown").getAsString(),
                            () -> assertEquals(
                                    breach.get("shown").getAsString(),
                                    SettingRules.shown(one.getAsJsonObject("schema"), found))));
                }
            }
        }
        return tests.stream();
    }

    @Test
    void theFirstBreachRefusesWithTheEntryInTheSentence() {
        final JsonObject schema = JsonParser.parseString(
                        "{\"kind\":\"MAP\",\"children\":{\"tiers\":{\"kind\":\"LIST\",\"children\":"
                                + "{\"days\":{\"kind\":\"SCALAR\",\"rules\":[{\"rule\":\"POSITIVE\"}]}}}}}")
                .getAsJsonObject();
        final JsonObject values = JsonParser.parseString("{\"tiers\":[{\"days\":3},{\"days\":0},{\"days\":-1}]}")
                .getAsJsonObject();

        final SettingRefused refused = assertThrows(SettingRefused.class, () -> SettingRules.check(schema, values));

        assertEquals(
                List.of("tiers.days", SettingRule.POSITIVE, "tiers[1].days must be greater than zero, was 0"),
                List.of(refused.setting(), refused.rule(), String.valueOf(refused.getMessage())));
    }

    @Test
    void nonFiniteNumbersAreRefusedByEveryNumericRule() {
        final JsonObject schema = JsonParser.parseString("{\"kind\":\"MAP\",\"children\":{"
                        + "\"pos\":{\"kind\":\"SCALAR\",\"rules\":[{\"rule\":\"POSITIVE\"}]},"
                        + "\"nonneg\":{\"kind\":\"SCALAR\",\"rules\":[{\"rule\":\"NOT_NEGATIVE\"}]},"
                        + "\"min\":{\"kind\":\"SCALAR\",\"rules\":[{\"rule\":\"AT_LEAST\",\"limit\":1}]},"
                        + "\"max\":{\"kind\":\"SCALAR\",\"rules\":[{\"rule\":\"AT_MOST\",\"limit\":10}]},"
                        + "\"high\":{\"kind\":\"SCALAR\",\"rules\":[{\"rule\":\"ABOVE\",\"field\":\"low\"}]},"
                        + "\"low\":{\"kind\":\"SCALAR\"},"
                        + "\"steps\":{\"kind\":\"LIST\",\"rules\":[{\"rule\":\"ASCENDING\"}]}"
                        + "}}")
                .getAsJsonObject();

        for (final String bad : List.of("NaN", "Infinity", "-Infinity")) {
            final JsonObject values = new JsonObject();
            values.addProperty("pos", bad);
            values.addProperty("nonneg", bad);
            values.addProperty("min", bad);
            values.addProperty("max", bad);
            values.addProperty("low", 1.0);
            values.addProperty("high", bad);
            final JsonArray steps = new JsonArray();
            steps.add(1.0);
            steps.add(bad);
            values.add("steps", steps);

            final List<String> breached = SettingRules.breaches(schema, values, Set.of()).stream()
                    .map(SettingRules.Breach::setting)
                    .toList();
            assertEquals(List.of("pos", "nonneg", "min", "max", "high", "steps"), breached, bad);
        }

        final JsonObject badSibling = new JsonObject();
        badSibling.addProperty("low", "NaN");
        badSibling.addProperty("high", 5.0);
        assertEquals(
                List.of("high"),
                SettingRules.breaches(schema, badSibling, Set.of()).stream()
                        .map(SettingRules.Breach::setting)
                        .toList());
    }

    private static JsonArray cases() throws IOException {
        try (InputStream stream = Objects.requireNonNull(
                        SettingRulesTest.class.getResourceAsStream("rule-cases.json"), "rule-cases.json");
                Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonArray();
        }
    }

    private static Set<String> skipped(final JsonObject one) {
        final Set<String> skipped = new HashSet<>();
        if (one.get("skipped") instanceof final JsonArray paths) {
            paths.forEach(path -> skipped.add(path.getAsString()));
        }
        return skipped;
    }

    private static List<SettingRules.Breach> expected(final JsonArray breaches) {
        final List<SettingRules.Breach> expected = new ArrayList<>();
        for (final JsonElement element : breaches) {
            final JsonObject breach = element.getAsJsonObject();
            final List<Integer> entries = new ArrayList<>();
            breach.getAsJsonArray("entries").forEach(index -> entries.add(index.getAsInt()));
            expected.add(new SettingRules.Breach(
                    breach.get("setting").getAsString(),
                    entries,
                    SettingRule.valueOf(breach.get("rule").getAsString()),
                    breach.get("value").isJsonNull()
                            ? null
                            : breach.get("value").getAsString()));
        }
        return expected;
    }
}
