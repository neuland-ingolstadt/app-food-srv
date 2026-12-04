package app.neuland.adapters.outbound.scraping;

import app.neuland.application.RawMealTranslations;
import app.neuland.model.food.raw.RawMealDay;
import app.neuland.ports.outbound.TranslationDictionaryPort;
import app.neuland.ports.outbound.TranslationPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Translates German meal names to English via an OpenAI-compatible chat API. Hits go to {@link
 * TranslationDictionaryPort} so each unique string is translated at most once. Without API key (or
 * when disabled) or if the model fails, the German name is used as English name.
 */
@ApplicationScoped
public class LlmTranslationAdapter implements TranslationPort {

    private static final Logger LOG = Logger.getLogger(LlmTranslationAdapter.class.getName());
    private static final int MAX_TEXTS_PER_REQUEST = 40;
    private static final int MAX_ATTEMPTS = 4;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String SYSTEM_PROMPT = """
            You translate German campus cafeteria dish names to British English.
            Keep brand names unchanged. Do not invent allergens or ingredients.
            Reply with JSON only: {"translations":["..."]} — one English string per input, same order.
            """;

    private final HttpFetcher http;
    private final TranslationDictionaryPort dictionary;
    private final boolean enabled;
    private final String apiKey;
    private final String baseUrl;
    private final String model;

    @Inject
    public LlmTranslationAdapter(
            HttpFetcher http,
            Instance<TranslationDictionaryPort> dictionary,
            @ConfigProperty(name = "food.llm.translation.enabled", defaultValue = "true") boolean enabled,
            @ConfigProperty(name = "food.llm.translation.api-key") Optional<String> apiKey,
            @ConfigProperty(name = "food.llm.translation.base-url", defaultValue = "https://api.openai.com/v1")
                    String baseUrl,
            @ConfigProperty(name = "food.llm.translation.model", defaultValue = "gpt-6-luna") String model) {
        this.http = http;
        // LookupIfProperty selects in-memory vs Valkey at runtime (same pattern as FoodCacheRepository).
        this.dictionary = dictionary.get();
        this.enabled = enabled;
        this.apiKey = apiKey.map(String::strip).orElse("");
        this.baseUrl = trimTrailingSlash(baseUrl);
        this.model = model;
    }

    /** Test / non-CDI constructor. */
    LlmTranslationAdapter(
            HttpFetcher http,
            TranslationDictionaryPort dictionary,
            boolean enabled,
            Optional<String> apiKey,
            String baseUrl,
            String model) {
        this.http = http;
        this.dictionary = dictionary;
        this.enabled = enabled;
        this.apiKey = apiKey.map(String::strip).orElse("");
        this.baseUrl = trimTrailingSlash(baseUrl);
        this.model = model;
    }

    @Override
    public List<RawMealDay> translate(List<RawMealDay> days) {
        List<String> names = List.copyOf(RawMealTranslations.collectNames(days));
        Map<String, String> translations = new HashMap<>(dictionary.findAll(names));

        if (enabled && !apiKey.isEmpty()) {
            List<String> missing = names.stream().filter(name -> !translations.containsKey(name)).toList();
            try {
                for (int from = 0; from < missing.size(); from += MAX_TEXTS_PER_REQUEST) {
                    List<String> chunk = missing.subList(from, Math.min(missing.size(), from + MAX_TEXTS_PER_REQUEST));
                    Map<String, String> fresh = translateChunk(chunk);
                    translations.putAll(fresh);
                    dictionary.putAll(fresh);
                }
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "LLM translation failed, falling back to cached/untranslated meals", e);
            }
        }

        return RawMealTranslations.apply(days, translations);
    }

    private Map<String, String> translateChunk(List<String> texts) {
        ObjectNode userPayload = MAPPER.createObjectNode();
        ArrayNode textsNode = userPayload.putArray("texts");
        texts.forEach(textsNode::add);

        ObjectNode request = MAPPER.createObjectNode();
        request.put("model", model);
        request.put("temperature", 0);
        // Luna is a reasoning model; none keeps dish-name batches cheap and fast.
        request.put("reasoning_effort", "none");
        request.set("response_format", MAPPER.createObjectNode().put("type", "json_object"));
        ArrayNode messages = request.putArray("messages");
        messages.addObject().put("role", "system").put("content", SYSTEM_PROMPT);
        try {
            messages.addObject().put("role", "user").put("content", MAPPER.writeValueAsString(userPayload));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }

        String requestJson;
        try {
            requestJson = MAPPER.writeValueAsString(request);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }

        HttpFetcher.Response response = postWithRetry(requestJson);
        List<String> translated = parseTranslations(response.body(), texts.size());
        Map<String, String> result = new HashMap<>(texts.size());
        for (int i = 0; i < texts.size(); i++) {
            String english = translated.get(i);
            if (english != null && !english.isBlank()) {
                result.put(texts.get(i), english.strip());
            }
        }
        return result;
    }

    private HttpFetcher.Response postWithRetry(String requestJson) {
        IllegalStateException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            HttpFetcher.Response response = http.postJson(
                    baseUrl + "/chat/completions",
                    requestJson,
                    Map.of("Authorization", "Bearer " + apiKey));
            if (response.ok()) {
                return response;
            }
            String detail = response.text();
            if (detail.length() > 300) {
                detail = detail.substring(0, 300) + "…";
            }
            last = new IllegalStateException(
                    "LLM translation API failed with status " + response.status() + ": " + detail);
            if (response.status() != 429 || attempt == MAX_ATTEMPTS) {
                throw last;
            }
            try {
                Thread.sleep(1000L * attempt);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw last;
            }
            LOG.log(Level.INFO, "LLM translation rate-limited; retry {0}/{1}", new Object[] {attempt + 1, MAX_ATTEMPTS});
        }
        throw last;
    }

    private static List<String> parseTranslations(byte[] body, int expected) {
        JsonNode root;
        try {
            root = MAPPER.readTree(body);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("LLM returned invalid JSON envelope", e);
        }
        String content = root.path("choices").path(0).path("message").path("content").asText(null);
        if (content == null || content.isBlank()) {
            throw new IllegalStateException("LLM returned an empty translation payload");
        }
        JsonNode payload;
        try {
            payload = MAPPER.readTree(stripCodeFence(content));
        } catch (java.io.IOException e) {
            throw new IllegalStateException("LLM returned invalid translation JSON", e);
        }
        JsonNode items = payload.path("translations");
        if (!items.isArray() || items.size() != expected) {
            throw new IllegalStateException("LLM returned an unexpected number of translations");
        }
        List<String> translated = new ArrayList<>(expected);
        items.forEach(item -> translated.add(item.asText("")));
        return translated;
    }

    private static String stripCodeFence(String content) {
        String trimmed = content.strip();
        if (!trimmed.startsWith("```")) {
            return trimmed;
        }
        int start = trimmed.indexOf('\n');
        int end = trimmed.lastIndexOf("```");
        if (start < 0 || end <= start) {
            return trimmed;
        }
        return trimmed.substring(start + 1, end).strip();
    }

    private static String trimTrailingSlash(String url) {
        if (url.endsWith("/")) {
            return url.substring(0, url.length() - 1);
        }
        return url;
    }
}
