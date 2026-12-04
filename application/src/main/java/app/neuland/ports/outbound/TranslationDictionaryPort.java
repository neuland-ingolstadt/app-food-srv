package app.neuland.ports.outbound;

import java.util.Collection;
import java.util.Map;

/**
 * Durable DE→EN dictionary for meal names. Entries survive menu-cache expiry so each unique
 * German string is translated at most once.
 */
public interface TranslationDictionaryPort {

    /**
     * Returns cached English names for the given German names. Missing entries are omitted from
     * the map (never mapped to {@code null}).
     */
    Map<String, String> findAll(Collection<String> germanNames);

    /** Stores translations. Blank English values are ignored. */
    void putAll(Map<String, String> translations);
}
