package org.openstreetmap.josm.plugins.missingtools.utils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;

import org.openstreetmap.josm.data.osm.Node;
import org.openstreetmap.josm.data.osm.Way;

/**
 * Decides which ways belong together for a cut path. The type of a way is its main
 * key, e.g. {@code highway}, whatever the value is.
 */
public final class WayType {

    /** Type of a path that only uses untagged ways */
    public static final String UNTAGGED = "";

    /** Keys of linear objects a polygon can be cut along */
    private static final List<String> KEYS = List.of("highway", "railway", "waterway", "power", "man_made",
            "aerialway", "aeroway", "barrier", "natural");

    /** Closed ways with these keys can still be lines, e.g. a roundabout or a fence */
    private static final List<String> CLOSED_LINE_KEYS = List.of("highway", "railway", "barrier");

    private WayType() {
        // Hide default constructor for utilities classes
    }

    /** True if a path of the given type may use the way: it has the same type or no tags. */
    public static boolean matches(Way way, String type) {
        return !way.isTagged() || !isArea(way) && KEYS.contains(type) && way.hasKey(type);
    }

    /**
     * Finds the types that fit all nodes.
     *
     * @param nodes   nodes of the path
     * @param ignored ways that do not count, e.g. the border of the polygon to cut
     * @return the types, or an empty list if the nodes do not fit together
     */
    public static List<String> findCommonTypes(Collection<Node> nodes, Collection<Way> ignored) {
        List<String> candidates = new ArrayList<>(KEYS);
        // A type must be there on at least one node, otherwise all ways are untagged
        candidates.removeIf(type -> nodes.stream().noneMatch(node -> node.getParentWays().stream()
                .anyMatch(way -> !ignored.contains(way) && way.isTagged() && matches(way, type))));
        if (candidates.isEmpty()) {
            candidates.add(UNTAGGED);
        }
        candidates.removeIf(type -> !nodes.stream().allMatch(node -> node.getParentWays().stream()
                .anyMatch(way -> !ignored.contains(way) && matches(way, type))));
        return candidates;
    }

    /** Describes the ways at a node for messages, e.g. {@code "highway, waterway"}. */
    public static String describe(Node node, Collection<Way> ignored) {
        TreeSet<String> types = new TreeSet<>();
        for (Way way : node.getParentWays()) {
            if (!ignored.contains(way)) {
                KEYS.stream().filter(key -> way.isTagged() && matches(way, key)).forEach(types::add);
            }
        }
        return types.isEmpty() ? "-" : String.join(", ", types);
    }

    /** Closed ways such as power=substation or man_made=works are areas, not lines. */
    private static boolean isArea(Way way) {
        return way.isClosed() && (way.hasAreaTags() || CLOSED_LINE_KEYS.stream().noneMatch(way::hasKey));
    }
}
