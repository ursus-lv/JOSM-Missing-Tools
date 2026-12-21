package org.openstreetmap.josm.plugins.missingtools.utils;

import java.util.ArrayList;
import java.util.Collection;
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
 * Finds the shortest route between two nodes over existing ways.
 * <p>
 * The search is an A* over JOSM's own node/way topology. No graph is built up
 * front: neighbours are taken from {@link Node#getParentWays()} on demand, so
 * only the area around the route is explored. This keeps the UI responsive
 * on large data sets.
 */
public class RoutingGraph {

    /** Safety limit so a hopeless search can never freeze the UI for long. */
    private static final int MAX_SETTLED_NODES = 2_000_000;

    private record QueueEntry(Node node, double f) {
    }

    private final Node routeStart;
    private final Node routeEnd;
    private final Set<Way> excludedWays;

    private final EastNorth startEn;
    private final EastNorth endEn;
    private final double mainLineLength;

    /**
     * @param start        route start
     * @param end          route end
     * @param excludedWays ways the route must not use
     */
    public RoutingGraph(Node start, Node end, Collection<Way> excludedWays) {
        this.routeStart = start;
        this.routeEnd = end;
        this.excludedWays = new HashSet<>(excludedWays);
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
        Map<Node, Double> dist = new HashMap<>();
        Map<Node, Node> prev = new HashMap<>();
        Set<Node> settled = new HashSet<>();
        PriorityQueue<QueueEntry> queue = new PriorityQueue<>((x, y) -> Double.compare(x.f(), y.f()));

        dist.put(routeStart, 0.0);
        queue.add(new QueueEntry(routeStart, heuristic(routeStart)));

        while (!queue.isEmpty()) {
            Node current = queue.poll().node();
            if (!settled.add(current)) {
                continue; // stale queue entry
            }
            if (current == routeEnd) {
                Logging.info("Cut path routing: settled {0} nodes, length {1}", settled.size(),
                        dist.get(current));
                return buildPath(prev, current);
            }
            if (settled.size() > MAX_SETTLED_NODES) {
                Logging.warn("Cut path routing: search aborted after {0} nodes", settled.size());
                return Collections.emptyList();
            }

            double currentDist = dist.get(current);
            for (Way way : current.getParentWays()) {
                if (way.isDeleted() || way.isIncomplete() || excludedWays.contains(way)) {
                    continue;
                }
                int count = way.getNodesCount();
                for (int i = 0; i < count; i++) {
                    if (way.getNode(i) != current) {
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

    private void relax(Node from, double fromDist, Node to, Map<Node, Double> dist, Map<Node, Node> prev,
            Set<Node> settled, PriorityQueue<QueueEntry> queue) {
        if (to == from || to.isDeleted() || !to.isLatLonKnown() || settled.contains(to)) {
            return;
        }
        double d = fromDist + getWeight(from, to);
        Double old = dist.get(to);
        if (old == null || d < old) {
            dist.put(to, d);
            prev.put(to, from);
            queue.add(new QueueEntry(to, d + heuristic(to)));
        }
    }

    private static List<Node> buildPath(Map<Node, Node> prev, Node last) {
        List<Node> nodes = new ArrayList<>();
        for (Node n = last; n != null; n = prev.get(n)) {
            nodes.add(n);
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
