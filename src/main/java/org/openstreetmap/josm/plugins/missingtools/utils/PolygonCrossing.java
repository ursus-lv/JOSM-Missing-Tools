package org.openstreetmap.josm.plugins.missingtools.utils;

import java.awt.geom.Area;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.openstreetmap.josm.data.coor.EastNorth;
import org.openstreetmap.josm.data.osm.MultipolygonBuilder;
import org.openstreetmap.josm.data.osm.MultipolygonBuilder.JoinedPolygon;
import org.openstreetmap.josm.data.osm.Node;
import org.openstreetmap.josm.data.osm.Relation;
import org.openstreetmap.josm.data.osm.Way;
import org.openstreetmap.josm.data.projection.ProjectionRegistry;
import org.openstreetmap.josm.tools.Geometry;

/**
 * Geometry helper that answers "how much of a straight segment lies inside the
 * outer ring(s) of a multipolygon". All calculations are in projected
 * (EastNorth) coordinates.
 */
public final class PolygonCrossing {

    private static final double EPS = 1e-9;
    /** Lines closer to the border than this run along it, not through the polygon */
    private static final double BORDER_TOLERANCE_METERS = 0.02;

    private final Relation relation;
    private final List<Area> outerAreas = new ArrayList<>();
    private final List<List<EastNorth>> outerRings = new ArrayList<>();
    private final List<JoinedPolygon> innerRings;
    private final Rectangle2D bounds;

    private PolygonCrossing(Relation relation, List<JoinedPolygon> outers, List<JoinedPolygon> inners) {
        this.relation = relation;
        this.innerRings = new ArrayList<>(inners);
        Rectangle2D b = null;
        for (JoinedPolygon outer : outers) {
            outerAreas.add(outer.area);
            List<EastNorth> ring = new ArrayList<>();
            for (Node n : outer.nodes) {
                EastNorth en = n.getEastNorth();
                if (en != null) {
                    ring.add(en);
                }
            }
            outerRings.add(ring);
            Rectangle2D rb = outer.area.getBounds2D();
            b = b == null ? rb : b.createUnion(rb);
        }
        this.bounds = b;
    }

    /**
     * Builds the helper for a multipolygon relation.
     *
     * @return the helper, or {@code null} if the relation is incomplete or its
     *         geometry cannot be built
     */
    public static PolygonCrossing of(Relation relation) {
        if (relation == null || relation.isDeleted() || relation.hasIncompleteMembers()) {
            return null;
        }
        Collection<Way> ways = new ArrayList<>(relation.getMemberPrimitives(Way.class));
        if (ways.isEmpty()) {
            return null;
        }
        MultipolygonBuilder builder = new MultipolygonBuilder();
        if (builder.makeFromWays(ways) != null || builder.outerWays.isEmpty()) {
            return null;
        }
        return new PolygonCrossing(relation, builder.outerWays, builder.innerWays);
    }

    public Relation getRelation() {
        return relation;
    }

    public boolean contains(EastNorth p) {
        if (p == null) {
            return false;
        }
        for (Area area : outerAreas) {
            if (area.contains(p.east(), p.north())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns the length (projected units) of the part of segment a-b which lies
     * strictly inside the outer ring(s). A segment that only touches the
     * boundary returns 0.
     */
    public double insideLength(EastNorth a, EastNorth b) {
        if (a == null || b == null || bounds == null) {
            return 0;
        }
        if (!bounds.intersectsLine(a.east(), a.north(), b.east(), b.north())
                && !bounds.contains(a.east(), a.north())) {
            return 0;
        }

        double dx = b.east() - a.east();
        double dy = b.north() - a.north();
        double len2 = dx * dx + dy * dy;
        if (len2 < EPS) {
            return 0;
        }

        // Parameters (0..1) along a-b where it crosses any outer ring edge
        List<Double> ts = new ArrayList<>();
        ts.add(0.0);
        ts.add(1.0);
        for (List<EastNorth> ring : outerRings) {
            int n = ring.size();
            for (int i = 0; i < n; i++) {
                EastNorth p = ring.get(i);
                EastNorth q = ring.get((i + 1) % n);
                if (p.equals(q)) {
                    continue;
                }
                EastNorth x = Geometry.getSegmentSegmentIntersection(a, b, p, q);
                if (x != null) {
                    double t = ((x.east() - a.east()) * dx + (x.north() - a.north()) * dy) / len2;
                    ts.add(Math.max(0.0, Math.min(1.0, t)));
                }
            }
        }
        ts.sort(Double::compare);

        // Test the midpoint of every sub-segment between crossings
        double inside = 0;
        double len = Math.sqrt(len2);
        for (int i = 1; i < ts.size(); i++) {
            double t0 = ts.get(i - 1);
            double t1 = ts.get(i);
            if (t1 - t0 < EPS) {
                continue;
            }
            double tm = (t0 + t1) / 2.0;
            EastNorth mid = new EastNorth(a.east() + tm * dx, a.north() + tm * dy);
            if (contains(mid) && !isOnOuterBorder(mid)) {
                inside += (t1 - t0) * len;
            }
        }
        return inside;
    }

    /**
     * Roads are often glued to the polygon border. Because of rounding, such points
     * may be reported as inside.
     */
    private boolean isOnOuterBorder(EastNorth point) {
        double tolerance = BORDER_TOLERANCE_METERS / ProjectionRegistry.getProjection().getMetersPerUnit();
        for (List<EastNorth> ring : outerRings) {
            int n = ring.size();
            for (int i = 0; i < n; i++) {
                EastNorth p = ring.get(i);
                EastNorth q = ring.get((i + 1) % n);
                if (Line2D.ptSegDist(p.east(), p.north(), q.east(), q.north(), point.east(),
                        point.north()) < tolerance) {
                    return true;
                }
            }
        }
        return false;
    }

    /** True if the node is a member of an inner ring (the border of a hole). */
    public boolean isOnInnerRing(Node node) {
        return innerRings.stream().anyMatch(ring -> ring.nodes.contains(node));
    }

    /**
     * Continues the line {@code from -> ringNode} into the hole that
     * {@code ringNode} is on the border of.
     *
     * @return the point halfway to the opposite side of the hole, or {@code null}
     *         if the line does not continue into the hole
     */
    public EastNorth extendIntoHole(EastNorth from, Node ringNode) {
        EastNorth start = ringNode.getEastNorth();
        double length = from.distance(start);
        if (length < EPS) {
            return null;
        }
        double ux = (start.east() - from.east()) / length;
        double uy = (start.north() - from.north()) / length;

        for (JoinedPolygon ring : innerRings) {
            if (!ring.nodes.contains(ringNode)) {
                continue;
            }
            Rectangle2D box = ring.area.getBounds2D();
            double reach = box.getWidth() + box.getHeight();
            EastNorth rayEnd = new EastNorth(start.east() + ux * reach, start.north() + uy * reach);
            double nearest = Double.MAX_VALUE;
            int n = ring.nodes.size();
            for (int i = 0; i < n; i++) {
                Node p = ring.nodes.get(i);
                Node q = ring.nodes.get((i + 1) % n);
                if (p == q || p == ringNode || q == ringNode) {
                    continue;
                }
                EastNorth hit = Geometry.getSegmentSegmentIntersection(start, rayEnd, p.getEastNorth(),
                        q.getEastNorth());
                if (hit != null) {
                    nearest = Math.min(nearest, start.distance(hit));
                }
            }
            if (nearest == Double.MAX_VALUE) {
                continue;
            }
            EastNorth middle = new EastNorth(start.east() + ux * nearest / 2, start.north() + uy * nearest / 2);
            if (ring.area.contains(middle.east(), middle.north())) {
                return middle;
            }
        }
        return null;
    }

    /** True if segment a-b passes through the interior of the outer ring(s). */
    public boolean passesThrough(EastNorth a, EastNorth b) {
        return insideLength(a, b) > EPS;
    }

    /** True if any part of the route passes through the interior of the outer ring(s). */
    public boolean passesThrough(List<Node> route) {
        for (int i = 1; i < route.size(); i++) {
            if (passesThrough(route.get(i - 1).getEastNorth(), route.get(i).getEastNorth())) {
                return true;
            }
        }
        return false;
    }
}
