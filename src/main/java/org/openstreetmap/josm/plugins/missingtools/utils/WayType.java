package org.openstreetmap.josm.plugins.missingtools.utils;

import static org.openstreetmap.josm.tools.I18n.tr;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.openstreetmap.josm.data.osm.Node;
import org.openstreetmap.josm.data.osm.Way;
import org.openstreetmap.josm.spi.preferences.Config;

/**
 * Decides which ways belong together for a cut path. The type of a way is its main
 * key, e.g. {@code highway}, whatever the value is.
 * <p>
 * The preferences have an option for each type to turn it off. Highways have several
 * options, but are still one type: a path may go from a road to a service way.
 */
public final class WayType {

    /** Type of a path that only uses untagged ways */
    public static final String UNTAGGED = "";

    /** Keys of linear objects a polygon can be cut along */
    private static final List<String> KEYS = List.of("highway", "railway", "waterway", "power", "man_made",
            "aerialway", "aeroway", "barrier", "natural");

    /** Closed ways with these keys can still be lines, e.g. a roundabout or a fence */
    private static final List<String> CLOSED_LINE_KEYS = List.of("highway", "railway", "barrier");

    private static final String HIGHWAY = "highway";

    /** Options for {@code highway}, by value. Values not listed here are roads. */
    public static final String HIGHWAY_ROAD = "highway.road";
    public static final String HIGHWAY_SERVICE = "highway.service";
    public static final String HIGHWAY_TRACK = "highway.track";
    public static final String HIGHWAY_PATH = "highway.path";

    private static final List<String> PATH_VALUES = List.of("path", "footway", "cycleway", "bridleway", "steps");

    private static final String PREFERENCE_PREFIX = "missingtools.cutpolygon.waytype.";

    private WayType() {
        // Hide default constructor for utilities classes
    }

    /** All options that can be turned on and off, {@link #UNTAGGED} is the last one. */
    public static List<String> getOptions() {
        List<String> options = new ArrayList<>(
                List.of(HIGHWAY_ROAD, HIGHWAY_SERVICE, HIGHWAY_TRACK, HIGHWAY_PATH));
        KEYS.stream().filter(key -> !HIGHWAY.equals(key)).forEach(options::add);
        options.add(UNTAGGED);
        return options;
    }

    /** The option that decides if a path of the given type may use the way. */
    private static String getOption(Way way, String type) {
        if (!HIGHWAY.equals(type)) {
            return type;
        }
        String value = way.get(HIGHWAY);
        if ("service".equals(value)) {
            return HIGHWAY_SERVICE;
        }
        if ("track".equals(value)) {
            return HIGHWAY_TRACK;
        }
        return PATH_VALUES.contains(value) ? HIGHWAY_PATH : HIGHWAY_ROAD;
    }

    /** True if cut paths may use such ways. By default, everything except tracks is on. */
    public static boolean isEnabled(String option) {
        return Config.getPref().getBoolean(preferenceKey(option), !HIGHWAY_TRACK.equals(option));
    }

    /** Turns an option on or off for cut paths. */
    public static void setEnabled(String option, boolean enabled) {
        Config.getPref().putBoolean(preferenceKey(option), enabled);
    }

    private static String preferenceKey(String option) {
        return PREFERENCE_PREFIX + (UNTAGGED.equals(option) ? "untagged" : option);
    }

    /** Name of the option for the user. */
    public static String getLabel(String option) {
        switch (option) {
        case UNTAGGED:
            return tr("untagged ways");
        case HIGHWAY_ROAD:
            return tr("highway: roads");
        case HIGHWAY_SERVICE:
            return "highway=service";
        case HIGHWAY_TRACK:
            return "highway=track";
        case HIGHWAY_PATH:
            return tr("highway: paths");
        default:
            return option;
        }
    }

    /** Names of the options that are turned off, or an empty string if all are on. */
    public static String describeDisabled() {
        return getOptions().stream().filter(option -> !isEnabled(option)).map(WayType::getLabel)
                .collect(Collectors.joining(", "));
    }

    /**
     * True if a path of the given type may use the way: it has the same type or no
     * tags, and such ways are not turned off.
     */
    public static boolean matches(Way way, String type) {
        return way.isTagged() ? hasType(way, type) && isEnabled(getOption(way, type)) : isEnabled(UNTAGGED);
    }

    private static boolean hasType(Way way, String type) {
        return !isArea(way) && KEYS.contains(type) && way.hasKey(type);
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

    /**
     * Describes the ways at a node for messages, e.g. {@code "highway, waterway"}.
     * Ways that are turned off are included with the name of their option.
     */
    public static String describe(Node node, Collection<Way> ignored) {
        TreeSet<String> types = new TreeSet<>();
        for (Way way : node.getParentWays()) {
            if (!ignored.contains(way)) {
                KEYS.stream().filter(key -> hasType(way, key))
                        .map(key -> matches(way, key) ? key : getLabel(getOption(way, key))).forEach(types::add);
            }
        }
        return types.isEmpty() ? "-" : String.join(", ", types);
    }

    /** Closed ways such as power=substation or man_made=works are areas, not lines. */
    private static boolean isArea(Way way) {
        return way.isClosed() && (way.hasAreaTags() || CLOSED_LINE_KEYS.stream().noneMatch(way::hasKey));
    }
}
