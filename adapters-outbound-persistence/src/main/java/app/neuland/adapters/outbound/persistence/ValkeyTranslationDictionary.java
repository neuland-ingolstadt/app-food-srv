package app.neuland.adapters.outbound.persistence;

import app.neuland.ports.outbound.TranslationDictionaryPort;
import io.quarkus.arc.lookup.LookupIfProperty;
import io.quarkus.redis.datasource.RedisDataSource;
import io.quarkus.redis.datasource.hash.HashCommands;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Valkey/Redis-backed DE→EN dictionary. Hash key {@code food:tr:deen}, field = German name, value
 * = English name. No TTL — entries outlive menu cache refreshes. Active if {@code
 * food.cache.in-memory=false}.
 */
@ApplicationScoped
@LookupIfProperty(name = "food.cache.in-memory", stringValue = "false")
public class ValkeyTranslationDictionary implements TranslationDictionaryPort {

    private static final Logger LOG = Logger.getLogger(ValkeyTranslationDictionary.class.getName());
    static final String KEY = "food:tr:deen";

    private final HashCommands<String, String, String> hashes;

    @Inject
    public ValkeyTranslationDictionary(RedisDataSource dataSource) {
        this(dataSource.hash(String.class));
    }

    ValkeyTranslationDictionary(HashCommands<String, String, String> hashes) {
        this.hashes = hashes;
    }

    @Override
    public Map<String, String> findAll(Collection<String> germanNames) {
        if (germanNames.isEmpty()) {
            return Map.of();
        }
        String[] fields = germanNames.toArray(String[]::new);
        try {
            Map<String, String> values = hashes.hmget(KEY, fields);
            Map<String, String> found = new HashMap<>();
            values.forEach((german, english) -> {
                if (english != null && !english.isBlank()) {
                    found.put(german, english);
                }
            });
            return found;
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Translation dictionary read failed; treating as cache miss", e);
            return Map.of();
        }
    }

    @Override
    public void putAll(Map<String, String> translations) {
        Map<String, String> clean = new HashMap<>();
        translations.forEach((german, english) -> {
            if (english != null && !english.isBlank()) {
                clean.put(german, english);
            }
        });
        if (clean.isEmpty()) {
            return;
        }
        try {
            hashes.hset(KEY, clean);
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Translation dictionary write failed; translations will be retried", e);
        }
    }
}
