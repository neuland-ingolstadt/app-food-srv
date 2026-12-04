package app.neuland.adapters.outbound.persistence;

import app.neuland.model.food.MealDay;
import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** JSON (de)serialization of cached menus. */
final class MealDayJson {

    private static final TypeReference<List<MealDay>> TYPE = new TypeReference<>() {
    };

    private final ObjectMapper mapper;

    MealDayJson(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    String write(List<MealDay> days) {
        try {
            return mapper.writeValueAsString(days);
        } catch (JacksonException e) {
            throw new IllegalStateException("Could not serialize meal days", e);
        }
    }

    List<MealDay> read(String json) {
        return mapper.readValue(json, TYPE);
    }
}
