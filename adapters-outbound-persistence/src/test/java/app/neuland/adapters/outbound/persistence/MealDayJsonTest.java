package app.neuland.adapters.outbound.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import app.neuland.model.food.Meal;
import app.neuland.model.food.MealCategory;
import app.neuland.model.food.MealDay;
import app.neuland.model.food.MealPrice;
import app.neuland.model.food.MealVariation;
import app.neuland.model.food.Nutrition;
import app.neuland.model.food.Restaurant;
import app.neuland.model.shared.Language;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

class MealDayJsonTest {

    private final ObjectMapper mapper = JsonMapper.builder()
            .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    @Test
    void roundTripPreservesMealDays() {
        Map<Language, String> name = new EnumMap<>(Language.class);
        name.put(Language.DE, "Schnitzel");
        name.put(Language.EN, "Schnitzel (en)");
        MealVariation variation = new MealVariation("23abc/23def", name, true, new MealPrice(1.0, null, 3.0),
                List.of("A"), List.of(), null, Language.DE, false, Restaurant.INGOLSTADT_MENSA, "23abc");
        Meal meal = new Meal("23abc", name, MealCategory.MAIN, new MealPrice(3.9, 4.9, 5.9), List.of("A", "G"),
                List.of("veg"), new Nutrition(1, 2, 3, 4, 5, 6, 7, 8, 9), Language.DE, true,
                Restaurant.INGOLSTADT_MENSA, List.of(variation));
        List<MealDay> days = List.of(new MealDay(LocalDate.of(2026, 11, 23), List.of(meal)),
                new MealDay(LocalDate.of(2026, 11, 24), List.of()));

        MealDayJson json = new MealDayJson(mapper);
        String serialized = json.write(days);

        assertTrue(serialized.contains("\"2026-11-23\""));
        assertTrue(serialized.contains("\"A\""));
        assertTrue(serialized.contains("\"G\""));
        List<MealDay> roundTripped = assertDoesNotThrowRead(json, serialized);
        assertEquals(days, roundTripped);
        assertEquals(List.of("A", "G"), roundTripped.get(0).meals().get(0).allergens());
        assertEquals(List.of("A"), roundTripped.get(0).meals().get(0).variations().get(0).allergens());
    }

    @Test
    void roundTripPreservesNullAllergens() {
        Map<Language, String> name = new EnumMap<>(Language.class);
        name.put(Language.DE, "Thai Curry");
        name.put(Language.EN, "Thai Curry");
        Meal meal = new Meal("r1", name, MealCategory.MAIN, new MealPrice(6.9, 7.9, 8.9), null,
                List.of(), null, Language.DE, true, Restaurant.REIMANNS, List.of());
        MealDayJson json = new MealDayJson(mapper);

        List<MealDay> roundTripped = assertDoesNotThrowRead(json,
                json.write(List.of(new MealDay(LocalDate.of(2026, 11, 23), List.of(meal)))));

        assertNull(roundTripped.get(0).meals().get(0).allergens());
    }

    private static List<MealDay> assertDoesNotThrowRead(MealDayJson json, String serialized) {
        try {
            return json.read(serialized);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void keyUsesRestaurantName() {
        assertEquals("food:menu:REIMANNS", ValkeyFoodCacheRepository.key(Restaurant.REIMANNS));
    }
}
