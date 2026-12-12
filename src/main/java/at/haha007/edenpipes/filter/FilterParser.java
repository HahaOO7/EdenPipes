package at.haha007.edenpipes.filter;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Sign filter parsing (§1.4): item type names only, namespace always minecraft,
 * %variables% expanded recursively to depth 3. Pure (no Bukkit registry access):
 * resolution is injected, so this is unit-testable without a server.
 */
public final class FilterParser {

    @FunctionalInterface
    public interface Resolver {
        /** @return registry index for minecraft:&lt;path&gt;, or -1 when unresolved. */
        int indexOf(String path);
    }

    public record Parsed(BitSet include, BitSet exclude, List<String> warnings) {}

    private static final Pattern NAME = Pattern.compile("[a-z0-9_./-]+");
    private static final Pattern VARIABLE = Pattern.compile("%([A-Za-z0-9_.-]+)%");
    private static final int MAX_DEPTH = 3;

    private final Resolver resolver;
    private final Map<String, String> variables; // keys lower-cased

    public FilterParser(Resolver resolver, Map<String, String> variables) {
        this.resolver = resolver;
        this.variables = variables;
    }

    public Parsed parse(String includeLine, String excludeLine) {
        BitSet include = new BitSet();
        BitSet exclude = new BitSet();
        List<String> warnings = new ArrayList<>();
        expandList(includeLine, include, warnings);
        expandList(excludeLine, exclude, warnings);
        return new Parsed(include, exclude, warnings);
    }

    private void expandList(String line, BitSet out, List<String> warnings) {
        if (line == null || line.isBlank()) return;
        for (String raw : line.split(",")) {
            String token = raw.trim();
            if (!token.isEmpty()) expandToken(token, 0, new HashSet<>(), out, warnings);
        }
    }

    private void expandToken(String token, int depth, Set<String> visiting, BitSet out, List<String> warnings) {
        var varMatcher = VARIABLE.matcher(token);
        if (varMatcher.matches()) {
            String name = varMatcher.group(1).toLowerCase(Locale.ROOT);
            if (depth >= MAX_DEPTH) {
                warnings.add("variable expansion too deep at '%" + name + "%'");
                return;
            }
            if (!visiting.add(name)) {
                warnings.add("variable cycle at '%" + name + "%'");
                return;
            }
            String value = variables.get(name);
            if (value == null) {
                warnings.add("unknown variable '%" + name + "%'");
                visiting.remove(name);
                return;
            }
            for (String raw : value.split(",")) {
                String sub = raw.trim();
                if (!sub.isEmpty()) expandToken(sub, depth + 1, visiting, out, warnings);
            }
            visiting.remove(name);
            return;
        }
        if (token.startsWith("%") || token.contains("%")) {
            warnings.add("invalid filter entry '" + token + "'");
            return;
        }
        String lower = token.toLowerCase(Locale.ROOT);
        String path;
        int colon = lower.indexOf(':');
        if (colon >= 0) {
            if (lower.indexOf(':', colon + 1) >= 0) {
                warnings.add("invalid filter entry '" + token + "'");
                return;
            }
            String namespace = lower.substring(0, colon);
            path = lower.substring(colon + 1);
            // Namespace is discarded (§1.4); both parts must still be well-formed names.
            if (!NAME.matcher(namespace).matches() || !NAME.matcher(path).matches()) {
                warnings.add("invalid filter entry '" + token + "'");
                return;
            }
        } else {
            path = lower;
            if (!NAME.matcher(path).matches()) {
                warnings.add("invalid filter entry '" + token + "'");
                return;
            }
        }
        int idx = resolver.indexOf(path);
        if (idx < 0) {
            warnings.add("unresolved filter entry '" + token + "'");
            return;
        }
        out.set(idx);
    }
}
