package at.haha007.edenpipes.filter;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FilterParserTest {

    private static final Map<String, Integer> IDS = Map.of(
            "stone", 0, "stone_bricks", 1, "stone_brick_stairs", 2, "stone_brick_slab", 3, "dirt", 4);
    private static final FilterParser.Resolver RESOLVER = path -> IDS.getOrDefault(path, -1);

    private static FilterParser parser(Map<String, String> vars) {
        return new FilterParser(RESOLVER, vars);
    }

    @Test
    void plainAndNamespacedNamesResolve() {
        var parsed = parser(Map.of()).parse("stone, minecraft:stone_bricks", "");
        assertTrue(parsed.include().get(0));
        assertTrue(parsed.include().get(1));
        assertTrue(parsed.warnings().isEmpty(), parsed.warnings().toString());
    }

    @Test
    void foreignNamespaceDiscarded() {
        var parsed = parser(Map.of()).parse("craftbook:stone", "");
        assertTrue(parsed.include().get(0), "namespace must be discarded, remainder looked up as minecraft:stone");
        assertTrue(parsed.warnings().isEmpty());
    }

    @Test
    void suffixBearingEntryInvalid() {
        var parsed = parser(Map.of()).parse("stone;enchant:sharpness", "");
        assertTrue(parsed.include().isEmpty());
        assertEquals(1, parsed.warnings().size());
    }

    @Test
    void unknownNameIgnoredWithWarning() {
        var parsed = parser(Map.of()).parse("not_an_item_xyz", "");
        assertTrue(parsed.include().isEmpty());
        assertEquals(1, parsed.warnings().size());
    }

    @Test
    void variableExpandsToList() {
        var parsed = parser(Map.of("stonefamily", "stone_bricks,stone_brick_stairs,stone_brick_slab"))
                .parse("%stonefamily%", "");
        assertTrue(parsed.include().get(1) && parsed.include().get(2) && parsed.include().get(3));
        assertTrue(parsed.warnings().isEmpty(), parsed.warnings().toString());
    }

    @Test
    void nestedVariableAndUnknownVariable() {
        var parsed = parser(Map.of("a", "%b%", "b", "stone")).parse("%a%,%missing%", "");
        assertTrue(parsed.include().get(0));
        assertTrue(parsed.warnings().stream().anyMatch(w -> w.contains("unknown variable")), parsed.warnings().toString());
    }

    @Test
    void variableCycleStopsWithWarning() {
        var parsed = parser(Map.of("a", "%b%", "b", "%a%")).parse("%a%", "");
        assertTrue(parsed.include().isEmpty());
        assertTrue(parsed.warnings().stream().anyMatch(w -> w.contains("cycle")), parsed.warnings().toString());
    }

    @Test
    void includeExcludeSemantics() {
        var parsed = parser(Map.of()).parse("stone,dirt", "stone");
        var filter = new PipeFilter(parsed.include(), parsed.exclude(), null);
        assertFalse(filter.passesIndex(0), "excluded");
        assertTrue(filter.passesIndex(4), "included dirt");
        assertFalse(filter.passesIndex(1), "not included");
    }

    @Test
    void emptyIncludePassesAllExceptExcludes() {
        var parsed = parser(Map.of()).parse("", "stone");
        var filter = new PipeFilter(parsed.include(), parsed.exclude(), null);
        assertFalse(filter.passesIndex(0));
        assertTrue(filter.passesIndex(1));
        assertTrue(new PipeFilter(parsed.include(), parsed.exclude(), null).passesIndex(999));
    }
}
