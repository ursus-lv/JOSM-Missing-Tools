package org.openstreetmap.josm.plugins.missingtools.utils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

import org.openstreetmap.josm.data.coor.EastNorth;
import org.openstreetmap.josm.data.osm.Node;
import org.openstreetmap.josm.data.osm.Way;
import org.openstreetmap.josm.tools.Logging;

/**
 * Routes a cut path between two nodes over existing ways.
 * <p>
 * The search is an A* over JOSM's own node/way topology. No graph is built up
 * front: neighbours are taken from {@link Node#getParentWays()} on demand, so
 * only the area around the route is explored. This keeps the UI responsive
 * on large data sets.
 * <p>
 * When a multipolygon to cut is given, every node exists in two layers: layer 0
 * ("not yet passed through the polygon") and layer 1 ("already passed
 * through"). A segment whose interior crosses the polygon leads from layer 0 to
 * layer 1. Routing from {@code (start, 0)} to {@code (end, 1)} therefore yields
 * the shortest path that is <b>guaranteed</b> to go through the polygon, even
 * when a shorter path around it exists.
 */
public class RoutingGraph {

    /** Safety limit so a hopeless search can never freeze the UI for long. */
    private static final int MAX_SETTLED_STATES = 2_000_000;

    private record State(Node node, boolean crossed) {
    }

    private record QueueEntry(State state, double f) {
    }

    private final Node routeStart;
    private final Node routeEnd;
    private final PolygonCrossing mustCross;
    private final Set<Way> excludedWays;

    private final EastNorth startEn;
    private final EastNorth endEn;
    private final double mainLineLength;

    /**
     * @param start     route start
     * @param end       route end
     * @param mustCross polygon the route has to pass through, or {@code null} for
     *                  plain shortest route
     */
    public RoutingGraph(Node start, Node end, PolygonCrossing mustCross) {
        this.routeStart = start;
        this.routeEnd = end;
        this.mustCross = mustCross;
        this.excludedWays = mustCross == null ? Collections.emptySet()
                : new HashSet<>(mustCross.getRelation().getMemberPrimitives(Way.class));
        this.startEn = start.getEastNorth();
        this.endEn = end.getEastNorth();
        this.mainLineLength = startEn != null && endEn != null ? Math.max(startEn.distance(endEn), 1e-6) : 0;
    }

    /**
     * Computes the route.
     *
     * @return ordered list of route nodes (start ... end), or an empty list if no
     *         route exists
     */
    public List<Node> findRoute() {
        if (!routeStart.isLatLonKnown() || !routeEnd.isLatLonKnown()) {
            return Collections.emptyList();
        }
        boolean startCrossed = mustCross == null || mustCross.contains(startEn);
        State source = new State(routeStart, startCrossed);

        Map<State, Double> dist = new HashMap<>();
        Map<State, State> prev = new HashMap<>();
        Set<State> settled = new HashSet<>();
        PriorityQueue<QueueEntry> queue = new PriorityQueue<>((x, y) -> Double.compare(x.f(), y.f()));

        dist.put(source, 0.0);
        queue.add(new QueueEntry(source, heuristic(routeStart)));

        while (!queue.isEmpty()) {
            State current = queue.poll().state();
            if (!settled.add(current)) {
                continue; // stale queue entry
            }
            if (current.node() == routeEnd && current.crossed()) {
                Logging.info("Cut path routing: settled {0} states, length {1}", settled.size(),
                        dist.get(current));
                return buildPath(prev, current);
            }
            if (settled.size() > MAX_SETTLED_STATES) {
                Logging.warn("Cut path routing: search aborted after {0} states", settled.size());
                return Collections.emptyList();
            }

            double currentDist = dist.get(current);
            Node n = current.node();
            for (Way way : n.getParentWays()) {
                if (way.isDeleted() || way.isIncomplete() || excludedWays.contains(way)) {
                    continue;
                }
                int count = way.getNodesCount();
                for (int i = 0; i < count; i++) {
                    if (way.getNode(i) != n) {
                        continue;
                    }
                    if (i > 0) {
                        relax(current, currentDist, way.getNode(i - 1), dist, prev, settled, queue);
                    }
                    if (i < count - 1) {
                        relax(current, currentDist, way.getNode(i + 1), dist, prev, settled, queue);
                    }
                }
            }
        }
        return Collections.emptyList();
    }

    private void relax(State from, double fromDist, Node to, Map<State, Double> dist, Map<State, State> prev,
            Set<State> settled, PriorityQueue<QueueEntry> queue) {
        Node fromNode = from.node();
        if (to == fromNode || to.isDeleted() || !to.isLatLonKnown()) {
            return;
        }
        boolean crossed = from.crossed()
                || mustCross != null && mustCross.passesThrough(fromNode.getEastNorth(), to.getEastNorth());
        State next = new State(to, crossed);
        if (settled.contains(next)) {
            return;
        }
        double d = fromDist + getWeight(fromNode, to);
        Double old = dist.get(next);
        if (old == null || d < old) {
            dist.put(next, d);
            prev.put(next, from);
            queue.add(new QueueEntry(next, d + heuristic(to)));
        }
    }

    private static List<Node> buildPath(Map<State, State> prev, State last) {
        List<Node> nodes = new ArrayList<>();
        for (State s = last; s != null; s = prev.get(s)) {
            nodes.add(s.node());
        }
        Collections.reverse(nodes);
        return nodes;
    }

    /**
     * A* heuristic: straight-line distance to the end. It is admissible because
     * every edge weight is at least its great-circle length.
     */
    private double heuristic(Node n) {
        return n.greatCircleDistance(routeEnd);
    }

    /**
     * Segment length, penalized by how far the segment strays from the straight
     * line connecting the selected nodes.
     */
    private double getWeight(Node from, Node to) {
        double baseWeight = from.greatCircleDistance(to);
        if (mainLineLength == 0) {
            return baseWeight;
        }
        EastNorth fromEn = from.getEastNorth();
        EastNorth toEn = to.getEastNorth();
        EastNorth midPoint = new EastNorth((fromEn.east() + toEn.east()) / 2.0, (fromEn.north() + toEn.north()) / 2.0);
        double distanceFromMainLine = distancePointToSegment(midPoint, startEn, endEn);

        // Penalize detours away from the line connecting selected nodes.
        return baseWeight * (1.0 + distanceFromMainLine / mainLineLength);
    }

    private static double distancePointToSegment(EastNorth point, EastNorth segmentStart, EastNorth segmentEnd) {
        double dx = segmentEnd.east() - segmentStart.east();
        double dy = segmentEnd.north() - segmentStart.north();
        double lengthSquared = dx * dx + dy * dy;

        if (lengthSquared == 0) {
            return point.distance(segmentStart);
        }

        double t = ((point.east() - segmentStart.east()) * dx + (point.north() - segmentStart.north()) * dy)
                / lengthSquared;
        t = Math.max(0.0, Math.min(1.0, t));

        EastNorth projection = new EastNorth(segmentStart.east() + t * dx, segmentStart.north() + t * dy);
        return point.distance(projection);
    }
}
