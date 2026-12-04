package app.neuland.adapters.outbound.persistence;

import app.neuland.ports.outbound.TranslationDictionaryPort;
import io.quarkus.arc.lookup.LookupIfProperty;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Process-local translation dictionary for tests and local development. Active unless {@code
 * food.cache.in-memory=false}.
 */
@ApplicationScoped
@LookupIfProperty(name = "food.cache.in-memory", stringValue = "true", lookupIfMissing = true)
public class InMemoryTranslationDictionary implements TranslationDictionaryPort {

    private final Map<String, String> entries = new ConcurrentHashMap<>();

    @Override
    public Map<String, String> findAll(Collection<String> germanNames) {
        if (germanNames.isEmpty()) {
            return Map.of();
        }
        Map<String, String> found = new HashMap<>();
        for (String name : germanNames) {
            String english = entries.get(name);
            if (english != null && !english.isBlank()) {
                found.put(name, english);
            }
        }
        return found;
    }

    @Override
    public void putAll(Map<String, String> translations) {
        translations.forEach((german, english) -> {
            if (english != null && !english.isBlank()) {
                entries.put(german, english);
            }
        });
    }
}
