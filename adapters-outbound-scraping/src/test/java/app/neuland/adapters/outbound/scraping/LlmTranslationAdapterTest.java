package app.neuland.adapters.outbound.scraping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import app.neuland.model.food.Restaurant;
import app.neuland.model.food.raw.RawMeal;
import app.neuland.model.food.raw.RawMealDay;
import app.neuland.model.shared.Language;
import app.neuland.ports.outbound.TranslationDictionaryPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;

class LlmTranslationAdapterTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final LocalDate DAY = LocalDate.of(2026, 11, 23);

    private static RawMeal meal(String name, RawMeal... variants) {
        return new RawMeal("id-" + name, name, null, "Essen", null, null, null, null, null, null,
                Restaurant.CANISIUS, null, List.of(variants));
    }

    private static List<RawMealDay> plan(int meals) {
        List<RawMeal> list = new ArrayList<>();
        for (int i = 0; i < meals; i++) {
            list.add(meal("Gericht " + i));
        }
        return List.of(new RawMealDay(DAY, list));
    }

    private static TranslationDictionaryPort memoryDict() {
        return new TranslationDictionaryPort() {
            private final Map<String, String> entries = new ConcurrentHashMap<>();

            @Override
            public Map<String, String> findAll(Collection<String> germanNames) {
                Map<String, String> found = new HashMap<>();
                for (String name : germanNames) {
                    String english = entries.get(name);
                    if (english != null) {
                        found.put(name, english);
                    }
                }
                return found;
            }

            @Override
            public void putAll(Map<String, String> translations) {
                entries.putAll(translations);
            }
        };
    }

    private static void echoTranslations(TestHttpServer.Request request, TestHttpServer.Reply reply)
            throws Exception {
        JsonNode body = MAPPER.readTree(request.body());
        JsonNode texts = MAPPER.readTree(body.path("messages").path(1).path("content").asText()).path("texts");
        ObjectNode payload = MAPPER.createObjectNode();
        ArrayNode translations = payload.putArray("translations");
        texts.forEach(text -> translations.add("EN " + text.asText()));

        ObjectNode response = MAPPER.createObjectNode();
        response.putArray("choices")
                .addObject()
                .putObject("message")
                .put("content", MAPPER.writeValueAsString(payload));
        reply.body(MAPPER.writeValueAsString(response));
    }

    private static LlmTranslationAdapter adapter(
            TestHttpServer server, TranslationDictionaryPort dict, boolean enabled, Optional<String> key) {
        return new LlmTranslationAdapter(
                new HttpFetcher(), dict, enabled, key, server.url("/v1"), "test-model");
    }

    @Test
    void withoutApiKeyUsesGermanNameAsEnglish() {
        try (TestHttpServer server = new TestHttpServer(LlmTranslationAdapterTest::echoTranslations)) {
            LlmTranslationAdapter translation = adapter(server, memoryDict(), true, Optional.empty());

            List<RawMealDay> result = translation.translate(plan(1));

            assertEquals("Gericht 0", result.get(0).meals().get(0).names().get(Language.EN));
            assertEquals("Gericht 0", result.get(0).meals().get(0).names().get(Language.DE));
            assertTrue(server.requests.isEmpty());
        }
    }

    @Test
    void disabledNeverCallsLlm() {
        try (TestHttpServer server = new TestHttpServer(LlmTranslationAdapterTest::echoTranslations)) {
            adapter(server, memoryDict(), false, Optional.of("key")).translate(plan(1));
            assertTrue(server.requests.isEmpty());
        }
    }

    @Test
    void translatesMealsAndVariantsInBatchesAndPersists() throws Exception {
        TranslationDictionaryPort dict = memoryDict();
        try (TestHttpServer server = new TestHttpServer(LlmTranslationAdapterTest::echoTranslations)) {
            LlmTranslationAdapter translation = adapter(server, dict, true, Optional.of("secret"));
            List<RawMealDay> days = new ArrayList<>(plan(79));
            days.add(new RawMealDay(DAY.plusDays(1), List.of(meal("Suppe", meal("Brot")))));

            List<RawMealDay> result = translation.translate(days);

            // 79 + Suppe + Brot = 81 distinct texts => 3 requests of max 40
            assertEquals(3, server.requests.size());
            TestHttpServer.Request first = server.requests.get(0);
            assertEquals("POST", first.method());
            assertEquals("/v1/chat/completions", first.path());
            assertEquals("Bearer secret", first.headers().getFirst("Authorization"));
            JsonNode body = MAPPER.readTree(first.body());
            assertEquals("test-model", body.get("model").asText());
            assertEquals("json_object", body.path("response_format").path("type").asText());
            assertEquals(40, MAPPER.readTree(body.path("messages").path(1).path("content").asText())
                    .path("texts")
                    .size());

            assertEquals("EN Gericht 7", result.get(0).meals().get(7).names().get(Language.EN));
            RawMeal soup = result.get(1).meals().get(0);
            assertEquals("EN Suppe", soup.names().get(Language.EN));
            assertEquals("Suppe", soup.names().get(Language.DE));
            assertEquals("EN Brot", soup.variants().get(0).names().get(Language.EN));

            // dictionary remembers translations — second run does not call the LLM
            translation.translate(days);
            assertEquals(3, server.requests.size());
        }
    }

    @Test
    void usesDictionaryHitsWithoutCallingLlm() {
        TranslationDictionaryPort dict = memoryDict();
        dict.putAll(Map.of("Gericht 0", "Dish 0"));
        try (TestHttpServer server = new TestHttpServer(LlmTranslationAdapterTest::echoTranslations)) {
            List<RawMealDay> result = adapter(server, dict, true, Optional.of("secret")).translate(plan(1));
            assertEquals("Dish 0", result.get(0).meals().get(0).names().get(Language.EN));
            assertTrue(server.requests.isEmpty());
        }
    }

    @Test
    void failingLlmFallsBackToGermanNames() {
        try (TestHttpServer server = new TestHttpServer((request, reply) -> reply.status(500).body("x".repeat(400)))) {
            List<RawMealDay> result =
                    adapter(server, memoryDict(), true, Optional.of("secret")).translate(plan(2));
            assertEquals("Gericht 1", result.get(0).meals().get(1).names().get(Language.EN));
            assertEquals(1, server.requests.size());
        }
    }

    @Test
    void acceptsMarkdownFencedJsonAndTrimsBaseUrlSlash() throws Exception {
        try (TestHttpServer server = new TestHttpServer((request, reply) -> {
            ObjectNode payload = MAPPER.createObjectNode();
            payload.putArray("translations").add("Soup");
            String fenced = "```json\n" + MAPPER.writeValueAsString(payload) + "\n```";
            ObjectNode response = MAPPER.createObjectNode();
            response.putArray("choices").addObject().putObject("message").put("content", fenced);
            reply.body(MAPPER.writeValueAsString(response));
        })) {
            LlmTranslationAdapter translation = new LlmTranslationAdapter(
                    new HttpFetcher(), memoryDict(), true, Optional.of("secret"), server.url("/v1/"), "test-model");
            List<RawMealDay> result = translation.translate(List.of(new RawMealDay(DAY, List.of(meal("Suppe")))));
            assertEquals("Soup", result.get(0).meals().get(0).names().get(Language.EN));
            assertEquals("/v1/chat/completions", server.requests.get(0).path());
        }
    }

    @Test
    void blankOrMismatchedPayloadFallsBackToGerman() {
        try (TestHttpServer server = new TestHttpServer((request, reply) -> {
            ObjectNode response = MAPPER.createObjectNode();
            response.putArray("choices").addObject().putObject("message").put("content", "");
            reply.body(MAPPER.writeValueAsString(response));
        })) {
            List<RawMealDay> result =
                    adapter(server, memoryDict(), true, Optional.of("secret")).translate(plan(1));
            assertEquals("Gericht 0", result.get(0).meals().get(0).names().get(Language.EN));
        }
    }

    @Test
    void retriesRateLimitThenSucceeds() {
        int[] calls = {0};
        try (TestHttpServer server = new TestHttpServer((request, reply) -> {
            calls[0]++;
            if (calls[0] == 1) {
                reply.status(429).body("busy");
                return;
            }
            echoTranslations(request, reply);
        })) {
            List<RawMealDay> result =
                    adapter(server, memoryDict(), true, Optional.of("secret")).translate(plan(1));
            assertEquals("EN Gericht 0", result.get(0).meals().get(0).names().get(Language.EN));
            assertEquals(2, server.requests.size());
        }
    }
}
