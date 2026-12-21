package org.openstreetmap.josm.plugins.missingtools.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;
import org.openstreetmap.josm.data.coor.EastNorth;
import org.openstreetmap.josm.data.osm.Node;
import org.openstreetmap.josm.data.osm.Relation;
import org.openstreetmap.josm.plugins.missingtools.TestMap;

/** Forest from (0,0) to (1000,1000), routes run from west to east. */
class RoutingGraphTest {

    @TempDir(cleanup = CleanupMode.NEVER)
    static File josmHome;

    private TestMap map;
    private Relation forest;
    private Node west;
    private Node east;

    @BeforeAll
    static void initJosm() {
        TestMap.initJosm(josmHome);
    }

    @BeforeEach
    void createMap() {
        map = new TestMap();
        forest = map.multipolygon("landuse=forest", map.rectangle("", 0, 0, 1000, 1000));
        west = map.node(-100, -50);
        east = map.node(1100, -50);
    }

    @Test
    void routeGoesThroughPolygonEvenIfTheWayAroundIsShorter() {
        Node inForest = map.node(500, 600);
        map.way("highway=track", west, inForest, east);
        map.way("highway=track", west, east);

        assertEquals(List.of(west, east), new RoutingGraph(west, east, null).findRoute());
        assertEquals(List.of(west, inForest, east),
                new RoutingGraph(west, east, PolygonCrossing.of(forest)).findRoute());
    }

    @Test
    void noRouteIfNoWayPassesThroughPolygon() {
        map.way("highway=track", west, east);

        assertTrue(new RoutingGraph(west, east, PolygonCrossing.of(forest)).findRoute().isEmpty());
    }

    @Test
    void polygonBorderIsNotUsedAsRoute() {
        Node corner1 = forest.getMember(0).getWay().getNode(0);
        Node corner2 = forest.getMember(0).getWay().getNode(1);
        map.way("highway=track", west, corner1);
        map.way("highway=track", corner2, east);

        assertTrue(new RoutingGraph(west, east, PolygonCrossing.of(forest)).findRoute().isEmpty());
    }

    @Test
    void roadGluedToTheBorderDoesNotPassThroughPolygon() {
        // Slanted borders, where rounding puts points on either side of the line
        Node[] corners = { map.node(3, 2000), map.node(1017, 2031), map.node(989, 3013), map.node(-29, 2977) };
        Relation slanted = map.multipolygon("landuse=forest", map.closedWay("", corners));
        map.way("highway=track", west, corners[0], corners[1], corners[2], corners[3], corners[0]);
        map.way("highway=track", corners[2], east);

        assertTrue(new RoutingGraph(west, east, PolygonCrossing.of(slanted)).findRoute().isEmpty());
    }

    @Test
    void insideLengthCountsOnlyThePartInsideTheOuterRing() {
        PolygonCrossing crossing = PolygonCrossing.of(forest);

        assertEquals(1000, crossing.insideLength(new EastNorth(-100, 500), new EastNorth(1100, 500)), 0.01);
        assertEquals(0, crossing.insideLength(new EastNorth(-100, -50), new EastNorth(1100, -50)), 0.01);
        assertFalse(crossing.passesThrough(new EastNorth(-100, 0), new EastNorth(1100, 0)), "along the border");
    }

    @Test
    void lineIsExtendedToTheMiddleOfTheHole() {
        Node ringNode = map.node(400, 500);
        Relation withHole = map.multipolygon("landuse=forest", map.rectangle("", 0, 0, 1000, 1000),
                map.closedWay("", ringNode, map.node(400, 300), map.node(700, 300), map.node(700, 700),
                        map.node(400, 700)));
        PolygonCrossing crossing = PolygonCrossing.of(withHole);

        assertTrue(crossing.isOnInnerRing(ringNode));
        EastNorth point = crossing.extendIntoHole(new EastNorth(200, 500), ringNode);
        assertEquals(550, point.east(), 0.01);
        assertEquals(500, point.north(), 0.01);
        assertNull(crossing.extendIntoHole(new EastNorth(600, 500), ringNode), "line leads away from the hole");
    }
}
