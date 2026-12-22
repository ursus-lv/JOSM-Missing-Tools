package org.openstreetmap.josm.plugins.missingtools.actions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;
import org.openstreetmap.josm.actions.mapmode.ParallelWays;
import org.openstreetmap.josm.data.UndoRedoHandler;
import org.openstreetmap.josm.data.osm.MultipolygonBuilder;
import org.openstreetmap.josm.data.osm.Node;
import org.openstreetmap.josm.data.osm.OsmPrimitive;
import org.openstreetmap.josm.data.osm.Relation;
import org.openstreetmap.josm.data.osm.Way;
import org.openstreetmap.josm.data.osm.WaySegment;
import org.openstreetmap.josm.gui.MapView;
import org.openstreetmap.josm.plugins.missingtools.TestMap;
import org.openstreetmap.josm.plugins.missingtools.utils.WayType;

/**
 * Runs complete cuts on a forest from (0,0) to (1000,1000). The hole, if any, is
 * from (400,300) to (700,700) and has an extra node on its western border.
 */
class CutPolygonActionTest {

    private static final double HALF_WIDTH = 20;

    @TempDir(cleanup = CleanupMode.NEVER)
    static File josmHome;

    private TestMap map;
    private CutPolygonAction action;
    private Node west;
    private Node holeBorder;
    private List<Node> cutPathNodes;

    @BeforeAll
    static void initJosm() {
        TestMap.initJosm(josmHome);
    }

    @BeforeEach
    void createMap() {
        // Including tracks, which are off by default
        WayType.getOptions().forEach(option -> WayType.setEnabled(option, true));
        map = new TestMap();
        west = map.node(-100, 500);
        action = new CutPolygonAction((MapView) null);
        action.sourceWays = new LinkedHashSet<>();
    }

    // ---- cuts ----

    @Test
    void cutThroughPolygonGivesTwoMultipolygons() {
        forest();
        Node east = map.node(1100, 500);
        road(east);

        cut(west, east);

        assertTwoForests();
    }

    @Test
    void cutToNodeInsideHoleOpensTheHole() {
        Relation forest = forestWithHole("");
        Node inHole = map.node(550, 500);
        road(inHole);

        cut(west, inHole);

        assertValid(forest, 0);
        assertNoLeftovers();
    }

    @Test
    void cutToNodeOnBorderOfHoleOpensTheHole() {
        Relation forest = forestWithHole("");
        road(holeBorder);

        cut(west, holeBorder);

        assertValid(forest, 0);
        assertNoLeftovers();
    }

    @Test
    void holeThatIsAMeadowBecomesItsOwnMultipolygon() {
        Relation forest = forestWithHole("landuse=meadow name=M");
        Set<Node> meadowBorder = Set.copyOf(holeBorder.getParentWays().get(0).getNodes());
        road(holeBorder);

        cut(west, holeBorder);

        assertValid(forest, 0);
        Relation meadow = single("landuse", "meadow");
        assertEquals(Map.of("type", "multipolygon", "landuse", "meadow", "name", "M"), meadow.getKeys());
        assertValid(meadow, 0);
        assertTrue(meadow.getMemberPrimitives(Way.class).stream().flatMap(w -> w.getNodes().stream())
                .collect(Collectors.toSet()).containsAll(meadowBorder), "meadow keeps its shape");
        assertTrue(ways("landuse", "meadow").isEmpty(), "tags are moved from the ways");
    }

    @Test
    void fenceStaysOnTheWaysOfTheMeadow() {
        forestWithHole("landuse=meadow barrier=fence");
        road(holeBorder);

        cut(west, holeBorder);

        assertNull(single("landuse", "meadow").get("barrier"));
        assertEquals(2, ways("barrier", "fence").size());
    }

    @Test
    void fenceAloneIsNotAnArea() {
        Relation forest = forestWithHole("barrier=fence");
        road(holeBorder);

        cut(west, holeBorder);

        assertEquals(List.of(forest), relations("type", "multipolygon"));
        assertEquals(2, ways("barrier", "fence").size());
    }

    @Test
    void outerWayThatIsItsOwnAreaBecomesItsOwnMultipolygon() {
        Relation forest = map.multipolygon("landuse=forest", map.rectangle("leisure=park", 0, 0, 1000, 1000),
                hole(""));
        road(holeBorder);

        cut(west, holeBorder);

        assertValid(forest, 0);
        assertValid(single("leisure", "park"), 0);
        assertTrue(ways("leisure", "park").isEmpty());
    }

    @Test
    void otherRelationsAreNotDamaged() {
        Relation forest = forestWithHole("");
        Relation lake = map.multipolygon("natural=water", holeBorder.getParentWays().get(0));
        Relation region = map.multipolygon("place=region", map.rectangle("", -5000, -5000, 5000, 5000));
        Relation grass = map.multipolygon("landuse=grass", map.rectangle("", -60, 400, -30, 600));
        road(holeBorder);

        cut(west, holeBorder);

        for (Relation relation : List.of(forest, lake, region, grass)) {
            assertValid(relation, 0);
        }
        assertEquals(1, region.getMembersCount());
        assertEquals(1, grass.getMembersCount());
    }

    // ---- undo ----

    @Test
    void failedCutIsRolledBackCompletely() {
        forestWithHole("landuse=meadow");
        road(holeBorder);
        Set<String> before = snapshot();

        cut(west, holeBorder);
        action.rollbackToCutPath();
        assertEquals(1, undoCount(), "only the cut path is left");

        action.discardUnusedCutPath();
        assertEquals(0, undoCount());
        assertEquals(before, snapshot());
        assertEquals(Set.of(west, holeBorder), Set.copyOf(map.ds.getSelectedNodes()), "nodes are selected again");
    }

    @Test
    void draggingDoesNotChangeTheMap() {
        forest();
        Node east = map.node(1100, 500);
        road(east);
        map.ds.setSelected(west, east);
        assertTrue(action.prepareCut());
        Set<String> before = snapshot();

        drag(HALF_WIDTH);

        assertEquals(before, snapshot());
        assertEquals(1, undoCount());
        assertTrue(CutPolygonAction.getPreviewPoints(action.pWays).size() >= 2);
        assertTrue(CutPolygonAction.getPreviewPoints(action.pWaysMirrored).size() >= 2);
    }

    @Test
    void zeroWidthIsRejected() {
        forest();
        Node east = map.node(1100, 500);
        road(east);
        map.ds.setSelected(west, east);
        assertTrue(action.prepareCut());

        drag(0);

        assertFalse(action.commitOffsetWays());
        assertEquals(1, undoCount());
    }

    // ---- route through a third node ----

    @Test
    void pathOutsideThePolygonAsksForAThirdNode() {
        forest();
        Node east = map.node(1100, 500);
        Node inForest = map.node(500, 900);
        map.way("highway=track", west, map.node(-100, -20), map.node(1100, -20), east);
        map.way("highway=track", west, map.node(-100, 2000), inForest, map.node(1100, 2000), east);

        assertCannotCut("outside multipolygon", west, east);
        assertEquals(Set.of(west, east), Set.copyOf(map.ds.getSelectedNodes()), "nodes stay selected");

        cut(west, east, inForest);

        assertTwoForests();
    }

    @Test
    void selectionOrderOfThreeNodesDoesNotMatter() {
        Node east = map.node(1100, 500);
        Node inForest = map.node(500, 500);
        forest();
        map.way("highway=track", west, inForest, east);

        for (List<Node> order : List.of(List.of(west, inForest, east), List.of(inForest, west, east),
                List.of(east, west, inForest))) {
            map.ds.setSelected(order);
            assertTrue(action.prepareCut());
            assertEquals(3, cutPath().getNodesCount());
            assertEquals(inForest, cutPath().getNode(1));
            action.discardUnusedCutPath();
            assertEquals(Set.copyOf(order), Set.copyOf(map.ds.getSelectedNodes()), "all 3 are selected again");
        }
    }

    @Test
    void thirdNodeChoosesBetweenTwoRoutesThroughThePolygon() {
        forest();
        Node east = map.node(1100, 500);
        Node north = map.node(500, 900);
        map.way("highway=track", west, map.node(500, 500), east);
        map.way("highway=track", west, north, east);

        cut(west, north, east);

        assertTrue(cutPathNodes.contains(north));
        assertTwoForests();
    }

    @Test
    void thirdNodeChoosesThePolygon() {
        Relation forest = forest();
        Relation other = map.multipolygon("landuse=meadow", map.rectangle("", 0, 1100, 1000, 1500));
        Node east = map.node(1100, 500);
        Node inMeadow = map.node(500, 1300);
        road(east);
        map.way("highway=track", west, map.node(-100, 1300), inMeadow, map.node(1100, 1300), east);

        cut(west, east, inMeadow);

        assertEquals(List.of(forest), relations("landuse", "forest"));
        assertEquals(2, relations("landuse", "meadow").size());
        assertEquals(1, forest.getMembersCount());
        assertNoLeftovers();
    }

    @Test
    void thirdNodeWorksWhenCuttingIntoAHole() {
        Relation forest = forestWithHole("");
        Node inForest = map.node(200, 600);
        Node inHole = map.node(550, 500);
        road(inHole);
        map.way("highway=track", west, inForest, inHole);

        cut(inHole, inForest, west);

        assertTrue(cutPathNodes.contains(inForest));
        assertValid(forest, 0);
        assertNoLeftovers();
    }

    // ---- way types ----

    @Test
    void sameTypeWithDifferentValuesCanBeCut() {
        forest();
        Node east = map.node(1100, 500);
        Node inForest = map.node(500, 500);
        map.way("waterway=river", west, inForest);
        map.way("waterway=stream", inForest, east);

        cut(west, east);

        assertTwoForests();
    }

    @Test
    void powerLinesCanBeCut() {
        forest();
        Node east = map.node(1100, 500);
        Node tower = map.node(500, 500);
        tower.put("power", "tower");
        map.way("power=line voltage=110000", west, tower);
        map.way("power=minor_line", tower, east);

        cut(west, east);

        assertTwoForests();
        assertFalse(tower.isDeleted());
        assertEquals(1, ways("power", "line").size());
        assertEquals(1, ways("power", "minor_line").size());
    }

    @Test
    void borderOfASubstationIsNotAPowerLine() {
        forest();
        Node east = map.node(1100, 500);
        map.closedWay("power=substation", west, east, map.node(500, 1500));

        assertCannotCut("same type", west, east);
    }

    @Test
    void untaggedWaysCanBeCut() {
        forest();
        Node east = map.node(1100, 500);
        Way line = map.way("", west, map.node(500, 500), east);

        cut(west, east);

        assertFalse(line.isDeleted(), "the way of the user is kept");
        relations("landuse", "forest").forEach(f -> assertValid(f, 0));
        assertEquals(2, relations("landuse", "forest").size());
    }

    @Test
    void untaggedWayCanContinueATaggedWay() {
        forest();
        Node east = map.node(1100, 500);
        Node inForest = map.node(500, 500);
        map.way("man_made=pipeline", west, inForest);
        map.way("", inForest, east);

        cut(west, east);

        assertEquals(2, relations("landuse", "forest").size());
    }

    @Test
    void nodesOnDifferentTypesAreRejected() {
        forest();
        Node east = map.node(1100, 500);
        Node inForest = map.node(500, 500);
        map.way("highway=track", west, inForest);
        map.way("waterway=stream", inForest, east);

        assertCannotCut("Found: highway / waterway", west, east);
    }

    @Test
    void thirdNodeMustHaveTheSameType() {
        forest();
        Node east = map.node(1100, 500);
        Node onRiver = map.node(500, 700);
        road(east);
        map.way("waterway=river", west, onRiver, east);

        // The ends are on both types, so the third node decides
        cut(west, east, onRiver);
        assertTrue(cutPathNodes.contains(onRiver));
        assertTwoForests();
    }

    @Test
    void thirdNodeOnAnotherTypeIsRejected() {
        forest();
        Node east = map.node(1100, 500);
        Node onRiver = map.node(500, 700);
        road(east);
        map.way("waterway=river", map.node(500, 1100), onRiver);

        assertCannotCut("Found: highway / waterway / highway", west, onRiver, east);
    }

    @Test
    void pathDoesNotSwitchToAnotherType() {
        forest();
        Node east = map.node(1100, 500);
        Node a = map.node(-50, 500);
        Node b = map.node(1050, 500);
        map.way("highway=track", west, a, map.node(-50, -50), map.node(1050, -50), b, east);
        map.way("waterway=river", a, map.node(500, 500), b);

        assertCannotCut("outside multipolygon", west, east);
    }

    @Test
    void borderOfAnotherAreaIsNotAWayToCutAlong() {
        forest();
        Node east = map.node(1100, 500);
        map.closedWay("landuse=meadow", west, east, map.node(500, 1500));

        assertCannotCut("same type", west, east);
    }

    @Test
    void typeThatIsTurnedOffIsNotUsed() {
        forest();
        Node east = map.node(1100, 500);
        road(east);
        WayType.setEnabled(WayType.HIGHWAY_TRACK, false);

        assertCannotCut("Found: highway=track / highway=track\n"
                + "Turned off in the Missing Tools preferences: highway=track", west, east);
    }

    @Test
    void roadsAreUsedWhenTracksAreTurnedOff() {
        forest();
        Node east = map.node(1100, 500);
        Node onRoad = map.node(500, 700);
        Node onPath = map.node(700, 700);
        road(east);
        map.way("highway=residential", west, onRoad);
        map.way("highway=service", onRoad, onPath);
        map.way("highway=footway", onPath, east);
        WayType.setEnabled(WayType.HIGHWAY_TRACK, false);

        cut(west, east);

        assertTrue(cutPathNodes.containsAll(List.of(onRoad, onPath)));
        assertTwoForests();
    }

    @Test
    void everyHighwayOptionTurnsOffItsOwnValues() {
        Map<String, String> options = Map.of("residential", WayType.HIGHWAY_ROAD, "primary_link",
                WayType.HIGHWAY_ROAD, "service", WayType.HIGHWAY_SERVICE, "track", WayType.HIGHWAY_TRACK,
                "path", WayType.HIGHWAY_PATH, "steps", WayType.HIGHWAY_PATH);
        options.forEach((value, option) -> {
            Way way = map.way("highway=" + value, map.node(0, 0), map.node(1, 1));
            assertTrue(WayType.matches(way, "highway"), value);
            WayType.setEnabled(option, false);
            assertFalse(WayType.matches(way, "highway"), value);
            WayType.setEnabled(option, true);
        });
    }

    @Test
    void pathUsesAnotherTypeIfTheFirstIsTurnedOff() {
        forest();
        Node east = map.node(1100, 500);
        Node onRiver = map.node(500, 700);
        road(east);
        map.way("waterway=river", west, onRiver, east);
        WayType.setEnabled(WayType.HIGHWAY_TRACK, false);

        cut(west, east);

        assertTrue(cutPathNodes.contains(onRiver));
        assertTwoForests();
    }

    @Test
    void untaggedWaysCanBeTurnedOff() {
        forest();
        Node east = map.node(1100, 500);
        Node a = map.node(300, 500);
        Node b = map.node(600, 500);
        map.way("highway=track", west, a);
        map.way("", a, b);
        map.way("highway=track", b, east);
        WayType.setEnabled(WayType.UNTAGGED, false);

        assertCannotCut("not connected", west, east);
    }

    // ---- checks on Shift+X ----

    @Test
    void twoOrThreeNodesAreNeeded() {
        forest();
        Node east = map.node(1100, 500);
        road(east);

        assertCannotCut("selected: 1", west);
        assertCannotCut("selected: 4", west, east, map.node(500, 500), map.node(600, 600));
    }

    @Test
    void endInsideThePolygonIsRejected() {
        forest();
        Node inForest = map.node(800, 500);
        road(inForest);

        assertCannotCut("Both selected nodes must be outside", west, inForest);
    }

    @Test
    void threeNodesNeedExactlyOneInside() {
        forest();
        Node east = map.node(1100, 500);
        Node inForest = map.node(800, 500);
        road(east);

        assertCannotCut("exactly one must be inside", west, east, map.node(500, 1100));
        assertCannotCut("exactly one must be inside", west, inForest, map.node(500, 500));
    }

    @Test
    void polygonMustLieBetweenTheNodes() {
        forest();
        Node north = map.node(-100, 900);
        map.way("highway=track", west, north);

        assertCannotCut("No complete multipolygon", west, north);
    }

    @Test
    void nodesMustBeConnected() {
        forest();
        Node east = map.node(1100, 500);
        road(map.node(800, 500));
        map.way("highway=track", map.node(900, 500), east);

        assertCannotCut("not connected", west, east);
    }

    @Test
    void pathThatDoublesBackIsRejected() {
        forest();
        Node east = map.node(1100, 500);
        Node junction = map.node(-50, -50);
        Node deadEnd = map.node(100, 100);
        map.way("highway=track", west, junction, map.node(1050, -50), east);
        map.way("highway=track", junction, deadEnd);

        assertCannotCut("doubles back", west, east, deadEnd);
    }

    @Test
    void roadGluedToTheBorderIsOutside() {
        Relation forest = forest();
        Way border = forest.getMember(0).getWay();
        Node east = map.node(1100, 500);
        map.way("highway=track", west, border.getNode(0), border.getNode(1), east);

        assertCannotCut("outside multipolygon", west, east);
    }

    // ---- helpers ----

    private Relation forest() {
        return map.multipolygon("landuse=forest", map.rectangle("", 0, 0, 1000, 1000));
    }

    private Relation forestWithHole(String holeTags) {
        return map.multipolygon("landuse=forest", map.rectangle("", 0, 0, 1000, 1000), hole(holeTags));
    }

    private Way hole(String tags) {
        holeBorder = map.node(400, 500);
        return map.closedWay(tags, holeBorder, map.node(400, 300), map.node(700, 300), map.node(700, 700),
                map.node(400, 700));
    }

    private void road(Node end) {
        map.way("highway=track", west, map.node(200, 510), end);
    }

    private void cut(Node... selected) {
        map.ds.setSelected(selected);
        assertTrue(action.prepareCut(), () -> "cut can start: " + action.lastWarning);
        cutPathNodes = List.copyOf(cutPath().getNodes());
        drag(HALF_WIDTH);
        assertTrue(action.commitOffsetWays(), "parallel ways are created");
        assertTrue(action.performCut(), "cut is completed");
    }

    private Way cutPath() {
        return action.sourceWays.iterator().next();
    }

    private void assertTwoForests() {
        List<Relation> forests = relations("landuse", "forest");
        assertEquals(2, forests.size());
        forests.forEach(f -> assertValid(f, 0));
        assertNoLeftovers();
    }

    /** Does what dragging the mouse does. */
    private void drag(double offset) {
        action.referenceSegment = new WaySegment(action.sourceWays.iterator().next(), 0);
        action.pWays = new ParallelWays(action.sourceWays, false, 0);
        action.pWaysMirrored = new ParallelWays(action.sourceWays, false, 0);
        action.currentOffset = offset;
        action.pWays.changeOffset(offset);
        action.pWaysMirrored.changeOffset(-offset);
    }

    private void assertCannotCut(String warning, Node... selected) {
        map.ds.setSelected(selected);
        Set<String> before = snapshot();
        assertFalse(action.prepareCut());
        assertTrue(action.lastWarning.contains(warning), action.lastWarning);
        assertEquals(before, snapshot());
        assertEquals(0, undoCount());
    }

    private static void assertValid(Relation relation, int holes) {
        assertFalse(relation.isDeleted());
        MultipolygonBuilder builder = new MultipolygonBuilder();
        assertNull(builder.makeFromWays(relation.getMemberPrimitives(Way.class)), () -> "geometry of " + relation);
        assertEquals(1, builder.outerWays.size(), "outer rings");
        assertEquals(holes, builder.innerWays.size(), "inner rings");
    }

    /** No cut path, offset ways or loose nodes may be left. */
    private void assertNoLeftovers() {
        for (Way way : existing(map.ds.getWays())) {
            assertTrue(way.isTagged() || !way.getReferrers().isEmpty(), () -> "left over: " + way);
        }
        for (Node node : existing(map.ds.getNodes())) {
            assertFalse(node.getReferrers().isEmpty(), () -> "left over: " + node);
        }
    }

    private Relation single(String key, String value) {
        List<Relation> found = relations(key, value);
        assertEquals(1, found.size(), () -> key + "=" + value + " relations");
        return found.get(0);
    }

    private List<Relation> relations(String key, String value) {
        return existing(map.ds.getRelations()).stream().filter(r -> value.equals(r.get(key))).toList();
    }

    private List<Way> ways(String key, String value) {
        return existing(map.ds.getWays()).stream().filter(w -> value.equals(w.get(key))).toList();
    }

    private static <T extends OsmPrimitive> List<T> existing(Collection<T> primitives) {
        return primitives.stream().filter(p -> !p.isDeleted()).toList();
    }

    private static int undoCount() {
        return UndoRedoHandler.getInstance().getUndoCommands().size();
    }

    /** Text form of everything on the map, to compare before and after. */
    private Set<String> snapshot() {
        Set<String> result = new TreeSet<>();
        for (Node n : existing(map.ds.getNodes())) {
            result.add("n" + n.getUniqueId() + n.getEastNorth() + n.getKeys());
        }
        for (Way w : existing(map.ds.getWays())) {
            result.add("w" + w.getUniqueId() + w.getNodeIds() + w.getKeys());
        }
        for (Relation r : existing(map.ds.getRelations())) {
            result.add("r" + r.getUniqueId() + r.getMembers().stream()
                    .map(m -> m.getRole() + m.getUniqueId()).toList() + r.getKeys());
        }
        return result;
    }
}
