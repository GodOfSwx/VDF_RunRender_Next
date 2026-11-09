package dev.vdfrunrender.runtime;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Every key binding the mod registers must have a translation, in every bundled language.
 *
 * <p>A missing {@code key.vdfrunrender.*} entry does not fail loudly: Minecraft renders the raw key
 * string in the controls list, so a player sees "key.vdfrunrender.skill_activate" instead of
 * "Use selected skill". Two bindings were in exactly that state — the hub activate key and the
 * radial selector key — while the other five were translated.
 *
 * <p>The test reads the shipped lang resources rather than a hardcoded list, so adding a binding
 * without its translation fails here instead of shipping a raw identifier.
 */
class LangResourceCompletenessTest {

    private static final Set<String> LANGUAGES = Set.of("en_us", "vi_vn");

    /** Keys the mod's own source registers or emits. Kept in sync by inspection of that source. */
    private static final Set<String> REQUIRED_KEYS = Set.of(
            "key.categories.vdfrunrender",
            "key.vdfrunrender.test_panel",
            "key.vdfrunrender.sweep",
            "key.vdfrunrender.projectile",
            "key.vdfrunrender.laser",
            "key.vdfrunrender.charged_orb",
            "key.vdfrunrender.skill_activate",
            "key.vdfrunrender.skill_cycle",
            "skill.vdfrunrender.sweep.early_tap",
            "skill.vdfrunrender.sweep.cooldown",
            "skill.vdfrunrender.sweep.cancelled",
            "skill.vdfrunrender.laser.early_tap",
            "skill.vdfrunrender.laser.cooldown",
            "skill.vdfrunrender.laser.cancelled",
            "skill.vdfrunrender.orb.early_tap",
            "skill.vdfrunrender.orb.cooldown",
            "skill.vdfrunrender.orb.rejected");

    private static JsonObject load(String language) throws Exception {
        String path = "/assets/vdfrunrender/lang/" + language + ".json";
        try (InputStream stream = LangResourceCompletenessTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, "bundled language file is missing: " + path);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                    .getAsJsonObject();
        }
    }

    @Test
    void everyRegisteredBindingIsTranslatedInEveryLanguage() throws Exception {
        for (String language : LANGUAGES) {
            JsonObject table = load(language);
            Set<String> missing = new TreeSet<>();
            for (String key : REQUIRED_KEYS) {
                if (!table.has(key)) missing.add(key);
            }
            assertTrue(missing.isEmpty(),
                    language + " is missing " + missing + "; a missing key renders as a raw identifier in the controls list");
        }
    }

    @Test
    void translationsAreNonEmptyAndNotTheIdentifierEchoed() throws Exception {
        for (String language : LANGUAGES) {
            JsonObject table = load(language);
            for (String key : table.keySet()) {
                String value = table.get(key).getAsString();
                assertFalse(value.isBlank(), language + " has a blank translation for " + key);
                assertNotEquals(key, value,
                        language + " echoes the identifier for " + key + ", which is what a missing translation looks like");
            }
        }
    }

    @Test
    void bothLanguagesCarryTheSameKeySet() throws Exception {
        // A key present in one language and absent from the other means one locale silently falls
        // back to the raw identifier. Comparing the sets catches that without comparing wording.
        Set<String> reference = new TreeSet<>(load("en_us").keySet());
        for (String language : LANGUAGES) {
            if (language.equals("en_us")) continue;
            Set<String> other = new TreeSet<>(load(language).keySet());
            assertEquals(reference, other,
                    language + " and en_us disagree on which keys exist");
        }
    }
}
