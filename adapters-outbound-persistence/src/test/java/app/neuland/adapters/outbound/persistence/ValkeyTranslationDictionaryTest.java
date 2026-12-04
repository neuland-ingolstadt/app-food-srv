package app.neuland.adapters.outbound.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.quarkus.redis.datasource.hash.HashCommands;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ValkeyTranslationDictionaryTest {

    @SuppressWarnings("unchecked")
    private final HashCommands<String, String, String> hashes = mock(HashCommands.class);

    private final ValkeyTranslationDictionary dict = new ValkeyTranslationDictionary(hashes);

    @Test
    void findAllReturnsEmptyForNoNames() {
        assertTrue(dict.findAll(List.of()).isEmpty());
        verify(hashes, never()).hmget(any(), any());
    }

    @Test
    void findAllFiltersBlankAndMissing() {
        when(hashes.hmget(eq(ValkeyTranslationDictionary.KEY), eq("Suppe"), eq("Brot"), eq("Leer")))
                .thenReturn(Map.of("Suppe", "Soup", "Leer", "  "));

        assertEquals(Map.of("Suppe", "Soup"), dict.findAll(List.of("Suppe", "Brot", "Leer")));
    }

    @Test
    void findAllTreatsRedisFailureAsMiss() {
        when(hashes.hmget(eq(ValkeyTranslationDictionary.KEY), eq("Suppe")))
                .thenThrow(new RuntimeException("down"));

        assertTrue(dict.findAll(List.of("Suppe")).isEmpty());
    }

    @Test
    void putAllSkipsBlankAndEmptyMaps() {
        dict.putAll(Map.of("Leer", "  "));
        verify(hashes, never()).hset(any(), anyMap());

        dict.putAll(Map.of());
        verify(hashes, never()).hset(any(), anyMap());
    }

    @Test
    void putAllWritesCleanEntries() {
        dict.putAll(Map.of("Suppe", "Soup", "Leer", ""));
        verify(hashes).hset(ValkeyTranslationDictionary.KEY, Map.of("Suppe", "Soup"));
    }

    @Test
    void putAllIgnoresRedisWriteFailures() {
        doThrow(new RuntimeException("down")).when(hashes).hset(eq(ValkeyTranslationDictionary.KEY), anyMap());
        dict.putAll(new HashMap<>(Map.of("Suppe", "Soup")));
        verify(hashes).hset(eq(ValkeyTranslationDictionary.KEY), anyMap());
    }
}
