package app.neuland.adapters.outbound.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class InMemoryTranslationDictionaryTest {

    @Test
    void storesAndFindsTranslations() {
        InMemoryTranslationDictionary dict = new InMemoryTranslationDictionary();
        dict.putAll(Map.of("Schnitzel", "Schnitzel", "Suppe", "Soup", "Leer", "  "));

        assertEquals(Map.of("Schnitzel", "Schnitzel", "Suppe", "Soup"),
                dict.findAll(List.of("Schnitzel", "Suppe", "Unbekannt", "Leer")));
        assertTrue(dict.findAll(List.of()).isEmpty());
    }
}
