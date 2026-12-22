package org.openstreetmap.josm.plugins.missingtools.actions;

import static org.openstreetmap.josm.tools.I18n.marktr;
import static org.openstreetmap.josm.tools.I18n.tr;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.Arrays;

import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

import org.openstreetmap.josm.actions.mapmode.MapMode;
import org.openstreetmap.josm.actions.mapmode.ParallelWays;
import org.openstreetmap.josm.command.AddCommand;
import org.openstreetmap.josm.command.ChangeCommand;
import org.openstreetmap.josm.command.ChangeMembersCommand;
import org.openstreetmap.josm.command.ChangePropertyCommand;
import org.openstreetmap.josm.command.Command;
import org.openstreetmap.josm.command.DeleteCommand;
import org.openstreetmap.josm.command.SequenceCommand;
import org.openstreetmap.josm.command.SplitWayCommand;
import org.openstreetmap.josm.data.Bounds;
import org.openstreetmap.josm.data.SystemOfMeasurement;
import org.openstreetmap.josm.data.UndoRedoHandler;
import org.openstreetmap.josm.data.coor.EastNorth;
import org.openstreetmap.josm.data.coor.ILatLon;
import org.openstreetmap.josm.data.osm.BBox;
import org.openstreetmap.josm.data.osm.DataSet;
import org.openstreetmap.josm.data.osm.DefaultNameFormatter;
import org.openstreetmap.josm.data.osm.MultipolygonBuilder;
import org.openstreetmap.josm.data.osm.MultipolygonBuilder.JoinedPolygon;
import org.openstreetmap.josm.data.osm.Node;
import org.openstreetmap.josm.data.osm.OsmPrimitive;
import org.openstreetmap.josm.data.osm.Relation;
import org.openstreetmap.josm.data.osm.RelationMember;
import org.openstreetmap.josm.data.osm.Way;
import org.openstreetmap.josm.data.osm.WaySegment;
import org.openstreetmap.josm.data.preferences.AbstractToStringProperty;
import org.openstreetmap.josm.data.preferences.BooleanProperty;
import org.openstreetmap.josm.data.preferences.CachingProperty;
import org.openstreetmap.josm.data.preferences.DoubleProperty;
import org.openstreetmap.josm.data.preferences.IntegerProperty;
import org.openstreetmap.josm.data.preferences.NamedColorProperty;
import org.openstreetmap.josm.data.preferences.StrokeProperty;
import org.openstreetmap.josm.gui.MainApplication;
import org.openstreetmap.josm.gui.MapFrame;
import org.openstreetmap.josm.gui.MapView;
import org.openstreetmap.josm.gui.Notification;
import org.openstreetmap.josm.gui.draw.MapViewPath;
import org.openstreetmap.josm.gui.layer.AbstractMapViewPaintable;
import org.openstreetmap.josm.gui.layer.Layer;
import org.openstreetmap.josm.gui.util.ModifierExListener;
import org.openstreetmap.josm.plugins.missingtools.utils.NodeWayUtils;
import org.openstreetmap.josm.plugins.missingtools.utils.PolygonCrossing;
import org.openstreetmap.josm.plugins.missingtools.utils.RoutingGraph;
import org.openstreetmap.josm.plugins.missingtools.utils.WayType;

import org.openstreetmap.josm.plugins.utilsplugin2.actions.SplitObjectAction;
import org.openstreetmap.josm.tools.CheckParameterUtil;
import org.openstreetmap.josm.tools.Geometry;
import org.openstreetmap.josm.tools.ImageProvider;
import org.openstreetmap.josm.tools.Logging;
import org.openstreetmap.josm.tools.Pair;
import org.openstreetmap.josm.tools.Shortcut;

/**
 * MapMode for making parallel ways.
 * <p>
 * All calculations are done in projected coordinates.
 * <p>
 * TODO:
 * <p>
 * == Functionality ==
 * <ol>
 * <li>Use selected nodes as split points for the selected ways.
 * <p>
 * The ways containing the selected nodes will be split and only the "inner"
 * parts will be copied</li>
 * <li>Enter exact offset</li>
 * <li>Improve snapping</li>
 * <li>Visual cues could be better</li>
 * <li>(long term) Parallelize and adjust offsets of existing ways</li>
 * </ol>
 * == Code quality ==
 * <ol type="a">
 * <li>The mode, flags, and modifiers might be updated more than necessary.
 * <p>
 * Not a performance problem, but better if they where more centralized</li>
 * <li>Extract generic MapMode services into a super class and/or utility
 * class</li>
 * <li>Maybe better to simply draw our own source way highlighting?</li>
 * </ol>
 * Current code doesn't not take into account that ways might been highlighted
 * by other than us. Don't think that situation should ever happen though.
 *
 * @author Ole Jørgen Brønner (olejorgenb)
 */
public class CutPolygonAction extends MapMode implements ModifierExListener {

    private static final CachingProperty<BasicStroke> HELPER_LINE_STROKE = new StrokeProperty(
            prefKey("stroke.hepler-line"), "1").cached();
    private static final CachingProperty<BasicStroke> REF_LINE_STROKE = new StrokeProperty(prefKey("stroke.ref-line"),
            "2 2 3").cached();

    private static final BasicStroke PREVIEW_STROKE = new BasicStroke(2);

    // @formatter:off
    // CHECKSTYLE.OFF: SingleSpaceSeparator
    private static final CachingProperty<Double> SNAP_THRESHOLD         = new DoubleProperty(prefKey("snap-threshold-percent"), 0.70).cached();
    private static final CachingProperty<Boolean> SNAP_DEFAULT          = new BooleanProperty(prefKey("snap-default"),      true).cached();
    private static final CachingProperty<Boolean> COPY_TAGS_DEFAULT     = new BooleanProperty(prefKey("copy-tags-default"), false).cached();
    private static final CachingProperty<Integer> INITIAL_MOVE_DELAY    = new IntegerProperty(prefKey("initial-move-delay"), 200).cached();
    private static final CachingProperty<Double> SNAP_DISTANCE_METRIC   = new DoubleProperty(prefKey("snap-distance-metric"), 0.5).cached();
    private static final CachingProperty<Double> SNAP_DISTANCE_IMPERIAL = new DoubleProperty(prefKey("snap-distance-imperial"), 1).cached();
    private static final CachingProperty<Double> SNAP_DISTANCE_CHINESE  = new DoubleProperty(prefKey("snap-distance-chinese"), 1).cached();
    private static final CachingProperty<Double> SNAP_DISTANCE_NAUTICAL = new DoubleProperty(prefKey("snap-distance-nautical"), 0.1).cached();
    private static final CachingProperty<Color> MAIN_COLOR = new NamedColorProperty(marktr("make parallel helper line"), Color.RED).cached();

    private static final CachingProperty<Map<Modifier, Boolean>> SNAP_MODIFIER_COMBO
            = new KeyboardModifiersProperty(prefKey("snap-modifier-combo"),             "?Sc").cached();
    private static final CachingProperty<Map<Modifier, Boolean>> COPY_TAGS_MODIFIER_COMBO
            = new KeyboardModifiersProperty(prefKey("copy-tags-modifier-combo"),        "As?").cached();
    private static final CachingProperty<Map<Modifier, Boolean>> ADD_TO_SELECTION_MODIFIER_COMBO
            = new KeyboardModifiersProperty(prefKey("add-to-selection-modifier-combo"), "aSc").cached();
    private static final CachingProperty<Map<Modifier, Boolean>> TOGGLE_SELECTED_MODIFIER_COMBO
            = new KeyboardModifiersProperty(prefKey("toggle-selection-modifier-combo"), "asC").cached();
    private static final CachingProperty<Map<Modifier, Boolean>> SET_SELECTED_MODIFIER_COMBO
            = new KeyboardModifiersProperty(prefKey("set-selection-modifier-combo"),    "asc").cached();
    // CHECKSTYLE.ON: SingleSpaceSeparator
    // @formatter:on

    enum Mode {
        DRAGGING, NORMAL
    }

    //// Preferences and flags
    // See updateModeLocalPreferences for defaults
    private Mode mode;
    private boolean copyTags;

    private boolean snap;

    private final MapView mv;

    // Mouse tracking state
    private Point mousePressedPos;
    private boolean mouseIsDown;
    private long mousePressedTime;
    private boolean mouseHasBeenDragged;

    transient WaySegment referenceSegment;
    transient ParallelWays pWays;
    transient ParallelWays pWaysMirrored;
    /** Offset of the previewed ways in projected units */
    double currentOffset;
    /** Why the last cut could not start, read by tests */
    String lastWarning;
    transient Set<Way> sourceWays;
    private EastNorth helperLineStart;
    private EastNorth helperLineEnd;

    private final ParallelWayLayer temporaryLayer = new ParallelWayLayer();

    // Custom
    private DataSet ds;
    // private List<Way> ringOneCrossingWays;
    private List<Way> ringTwoCrossingWays;
    private List<Node> intersectionNodes;
    private List<Way> createdWays;
    Set<Relation> newRelations;
    long cutPathId;
    int sequenceNumber;

    /** Keys that describe the line and stay on the ways, as in JOSM's "Create multipolygon" */
    private static final Set<String> LINEAR_KEYS = Set.of("barrier", "fence_type", "source");

    private static final List<String> IRRELEVANT_KEYS = Arrays.asList("source", "created_by", "note");

    /**
     * Constructs a new {@code CutPolygonAction}.
     * 
     * @param mapFrame Map frame
     */
    public CutPolygonAction(MapFrame mapFrame) {
        this(mapFrame.mapView);
    }

    /** Also used by tests, which run the cut without a map view. */
    CutPolygonAction(MapView mapView) {
        super(tr("Cut Polygon"),
                "CutPolygon",
                tr("Cut Polygon by parallel copies of ways"),
                Shortcut.registerShortcut("mapmode:cutmultipolygon",
                        tr("Mode: {0}", tr("Polygon Cut")),
                        KeyEvent.VK_X, Shortcut.SHIFT),
                ImageProvider.getCursor("normal", "parallel"));
        // setHelpId(ht("/Action/Parallel"));
        mv = mapView;
    }

    @Override
    public void enterMode() {
        // super.enterMode() updates the status line and cursor so we need our state to
        // be set correctly
        setMode(Mode.NORMAL);
        pWays = null;
        pWaysMirrored = null;
        super.enterMode();

        // #19887: overwrite default: we want to show the distance to the original way
        MainApplication.getMap().statusLine.setAutoLength(false);

        mv.addMouseListener(this);
        mv.addMouseMotionListener(this);
        mv.addTemporaryLayer(temporaryLayer);

        // Needed to update the mouse cursor if modifiers are changed when the mouse is
        // motionless
        MainApplication.getMap().keyDetector.addModifierExListener(this);
        sourceWays = new LinkedHashSet<>();

        // Shift+X: validate everything and build the cut path right away, so the user
        // only has to drag (no keys held). On failure go back to Select mode.
        if (!prepareCut()) {
            SwingUtilities.invokeLater(() -> {
                MapFrame map = MainApplication.getMap();
                if (map != null && map.mapMode == this) {
                    map.selectMapMode(map.mapModeSelect);
                }
            });
        }
    }

    @Override
    public void exitMode() {
        super.exitMode();
        mv.removeMouseListener(this);
        mv.removeMouseMotionListener(this);
        mv.removeTemporaryLayer(temporaryLayer);
        MapFrame map = MainApplication.getMap();
        map.statusLine.setDist(-1);
        map.keyDetector.removeModifierExListener(this);
        removeWayHighlighting(sourceWays);
        // Leaving the mode without a completed cut: remove offset ways (mid-drag)
        // and the unused cut path
        if (pWays != null) {
            rollbackToCutPath();
        }
        discardUnusedCutPath();
        pWays = null;
        pWaysMirrored = null;
        sourceWays = null;
        referenceSegment = null;
    }

    @Override
    public String getModeHelpText() {
        // TODO: add more detailed feedback based on modifier state.
        // TODO: dynamic messages based on preferences. (Could be problematic
        // translation wise)
        switch (mode) {
            case NORMAL:
                return tr("Drag the cut path to set the cut width, release the mouse button to cut");
            case DRAGGING:
                return tr("Release to cut. Hold Shift to toggle snapping");
        }
        return ""; // impossible ..
    }

    @Override
    public boolean layerIsSupported(Layer l) {
        return isEditableDataLayer(l);
    }

    @Override
    public void modifiersExChanged(int modifiers) {
        if (MainApplication.getMap() == null || mv == null || !mv.isActiveLayerDrawable())
            return;

        // Should only get InputEvents due to the mask in enterMode
        if (updateModifiersState(modifiers)) {
            updateStatusLine();
            updateCursor();
        }
    }

    private boolean updateModifiersState(int modifiers) {
        boolean oldAlt = alt, oldShift = shift, oldCtrl = ctrl;
        updateKeyModifiersEx(modifiers);
        return oldAlt != alt || oldShift != shift || oldCtrl != ctrl;
    }

    private void updateCursor() {
        Cursor newCursor = null;
        switch (mode) {
            case NORMAL:
                if (matchesCurrentModifiers(SET_SELECTED_MODIFIER_COMBO)) {
                    newCursor = ImageProvider.getCursor("normal", "parallel");
                } else if (matchesCurrentModifiers(ADD_TO_SELECTION_MODIFIER_COMBO)) {
                    newCursor = ImageProvider.getCursor("normal", "parallel_add");
                } else if (matchesCurrentModifiers(TOGGLE_SELECTED_MODIFIER_COMBO)) {
                    newCursor = ImageProvider.getCursor("normal", "parallel_remove");
                }
                break;
            case DRAGGING:
                newCursor = Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR);
                break;
            default:
                throw new AssertionError();
        }
        if (newCursor != null) {
            mv.setNewCursor(newCursor, this);
        }
    }

    private void setMode(Mode mode) {
        this.mode = mode;
        updateCursor();
        updateStatusLine();
    }

    private boolean sanityCheck() {
        // @formatter:off
        boolean areWeSane =
            mv.isActiveLayerVisible() &&
            mv.isActiveLayerDrawable() &&
            ((Boolean) this.getValue("active"));
        // @formatter:on
        assert areWeSane; // mad == bad
        return areWeSane;
    }

    @Override
    public void mousePressed(MouseEvent e) {
        requestFocusInMapView();
        updateModifiersState(e.getModifiersEx());
        // Other buttons are off limit, but we still get events.
        if (e.getButton() != MouseEvent.BUTTON1)
            return;

        if (!sanityCheck())
            return;

        updateFlagsOnlyChangeableOnPress();
        updateFlagsChangeableAlways();

        // Since the created way is left selected, we need to unselect again here
        if (pWays != null && pWays.getWays() != null) {
            getLayerManager().getEditDataSet().clearSelection(pWays.getWays());
            pWays = null;
        }

        if (pWaysMirrored != null && pWaysMirrored.getWays() != null) {
            getLayerManager().getEditDataSet().clearSelection(pWaysMirrored.getWays());
            pWaysMirrored = null;
        }

        mouseIsDown = true;
        mousePressedPos = e.getPoint();
        mousePressedTime = System.currentTimeMillis();

    }

    /**
     * Runs on Shift+X: checks that a cut can be done and creates the cut path.
     *
     * @return {@code true} if the cut path was created and the user can drag
     */
    boolean prepareCut() {
        ds = getLayerManager().getEditDataSet();
        if (ds == null) {
            return false;
        }

        // 1. two ends, and optionally a node inside the polygon to route through
        List<Node> selectedNodes = new ArrayList<>(ds.getSelectedNodes());
        if (selectedNodes.size() != 2 && selectedNodes.size() != 3) {
            return cannotCut(tr("Select 2 nodes, each outside the multipolygon or in one of its holes (selected: {0}).\n"
                    + "Optionally add a third node inside the multipolygon that the path should go through.",
                    selectedNodes.size()));
        }
        if (!selectedNodes.stream().allMatch(Node::isLatLonKnown)) {
            return cannotCut(tr("Selected nodes are incomplete."));
        }

        // 2. a complete multipolygon to cut
        PolygonCrossing target = findPolygonToCut(selectedNodes);
        if (target == null) {
            return cannotCut(tr("No complete multipolygon found between the selected nodes.\n"
                    + "Download all relation members, or also select the multipolygon relation to cut."));
        }
        Relation relation = target.getRelation();
        String relationName = relation.getDisplayName(DefaultNameFormatter.getInstance());

        // 3. relation geometry is supported (shows its own message)
        if (!validateRelation(relation)) {
            return false;
        }

        // 4. ends outside the polygon, in a hole or on the border of a hole
        List<Node> waypoints = orderWaypoints(target, selectedNodes);
        if (waypoints.isEmpty()) {
            return cannotCut(selectedNodes.size() == 2
                    ? tr("Both selected nodes must be outside multipolygon {0} or in one of its holes.", relationName)
                    : tr("With 3 nodes, exactly one must be inside multipolygon {0}. "
                            + "The other two must be outside it or in one of its holes.", relationName));
        }

        // 5. all nodes on ways of the same type, e.g. highway, or on untagged ways
        Set<Way> border = new HashSet<>(relation.getMemberPrimitives(Way.class));
        List<String> types = WayType.findCommonTypes(waypoints, border);
        if (types.isEmpty()) {
            return cannotCut(tr("All selected nodes must be on ways of the same type (for example highway or waterway) "
                    + "or on untagged ways.\nFound: {0}", waypoints.stream()
                            .map(node -> WayType.describe(node, border)).collect(Collectors.joining(" / ")))
                    + disabledTypesHint());
        }

        // 6. the route can be used for cutting
        List<Node> routeNodes = findRoute(waypoints, target, types, border);
        if (routeNodes.isEmpty()) {
            return cannotCut((types.contains(WayType.UNTAGGED)
                    ? tr("The selected nodes are not connected by untagged ways.")
                    : tr("The selected nodes are not connected by ways of the same type ({0}) or untagged ways.",
                            String.join(", ", types))) + disabledTypesHint());
        }
        if (!target.passesThrough(routeNodes)) {
            // The nodes stay selected, so only the third one has to be added
            return cannotCut(tr("The cutting path is outside multipolygon {0}.\n"
                    + "Also select a node inside the multipolygon that the path should go through, "
                    + "then start Polygon Cut again. If the way has no node there, add one first.", relationName)
                    + disabledTypesHint());
        }
        if (new HashSet<>(routeNodes).size() != routeNodes.size()) {
            // Offset ways would be degenerate
            return cannotCut(tr("The cutting path doubles back on itself.\n"
                    + "Select another node inside the multipolygon, on a way that leads through it."));
        }

        // A node on the border of a hole: continue the path into the hole, the offset
        // ways have to cross the inner ring
        List<Node> addedNodes = new ArrayList<>();
        if (!extendIntoHole(target, routeNodes, addedNodes)) {
            return cannotCut(tr("The route does not continue into the hole at the selected inner ring node.\n"
                    + "Select a node inside the hole instead."));
        }

        // Only the target relation and relations created by the cut may be modified
        relationsToKeep = new HashSet<>(ds.getRelations());
        relationsToKeep.remove(relation);

        createCutPath(routeNodes, addedNodes);
        cutNodes = selectedNodes;
        new Notification(tr("Cut path ready. Drag it to set the cut width, release the mouse button to cut."))
                .setIcon(JOptionPane.INFORMATION_MESSAGE).show();
        return true;
    }

    /**
     * Sorts the selected nodes for routing, independent of the selection order: with
     * 3 nodes, the one inside the polygon comes between the two ends.
     *
     * @return the sorted nodes, or an empty list if the nodes do not fit the polygon
     */
    private List<Node> orderWaypoints(PolygonCrossing polygon, List<Node> nodes) {
        List<Node> result = new ArrayList<>(nodes);
        result.removeIf(node -> !isValidCutEnd(polygon, node));
        if (result.size() != 2) {
            return Collections.emptyList();
        }
        nodes.stream().filter(node -> !result.contains(node)).findFirst().ifPresent(node -> result.add(1, node));
        return result;
    }

    /**
     * Shortest route through all waypoints, using ways of one type and untagged ways.
     * If several types are possible, the first one that leads through the polygon is
     * used. The border of the polygon is not used.
     *
     * @return the route, or an empty list if the waypoints are not connected
     */
    private static List<Node> findRoute(List<Node> waypoints, PolygonCrossing polygon, List<String> types,
            Set<Way> border) {
        List<Node> outside = Collections.emptyList();
        for (String type : types) {
            List<Node> route = findRoute(waypoints, way -> !border.contains(way) && WayType.matches(way, type));
            if (polygon.passesThrough(route)) {
                return route;
            }
            if (outside.isEmpty()) {
                outside = route;
            }
        }
        return outside;
    }

    private static List<Node> findRoute(List<Node> waypoints, Predicate<Way> usableWays) {
        List<Node> route = new ArrayList<>();
        route.add(waypoints.get(0));
        for (int i = 1; i < waypoints.size(); i++) {
            List<Node> part = new RoutingGraph(waypoints.get(i - 1), waypoints.get(i), usableWays).findRoute();
            if (part.size() < 2) {
                return Collections.emptyList();
            }
            route.addAll(part.subList(1, part.size()));
        }
        return route;
    }

    /** A cut may start/end outside the polygon, in a hole or on the border of a hole. */
    private boolean isValidCutEnd(PolygonCrossing polygon, Node node) {
        return polygon.isOnInnerRing(node)
                || checkIfNodesOutsideMultipolygon(polygon.getRelation(), Collections.singletonList(node));
    }

    /**
     * Extends route ends which lie on an inner ring into the hole.
     *
     * @param route      route nodes, modified
     * @param addedNodes receives the new nodes
     * @return {@code false} if an end could not be extended
     */
    private static boolean extendIntoHole(PolygonCrossing polygon, List<Node> route, List<Node> addedNodes) {
        for (int end = 0; end < 2; end++) {
            Node last = route.get(route.size() - 1);
            if (polygon.isOnInnerRing(last)) {
                EastNorth point = polygon.extendIntoHole(route.get(route.size() - 2).getEastNorth(), last);
                if (point == null) {
                    return false;
                }
                Node node = new Node(point);
                route.add(node);
                addedNodes.add(node);
            }
            // second pass handles the other end, and restores the order
            Collections.reverse(route);
        }
        return true;
    }

    /** Extra line for messages if the user turned way types off, otherwise empty. */
    private static String disabledTypesHint() {
        String disabled = WayType.describeDisabled();
        return disabled.isEmpty() ? "" : "\n" + tr("Turned off in the Missing Tools preferences: {0}", disabled);
    }

    private boolean cannotCut(String reason) {
        lastWarning = reason;
        new Notification(tr("Cannot start Polygon Cut:") + "\n" + reason)
                .setIcon(JOptionPane.WARNING_MESSAGE).setDuration(Notification.TIME_LONG).show();
        return false;
    }

    private void createCutPath(List<Node> routeNodes, List<Node> addedNodes) {
        {
            Way cutPathWay = new Way();
            cutPathWay.setNodes(routeNodes);

            List<Command> commands = new ArrayList<>();
            for (Node node : addedNodes) {
                commands.add(new AddCommand(ds, node));
            }
            commands.add(new AddCommand(ds, cutPathWay));

            List<OsmPrimitive> newSelection = new ArrayList<>();
            newSelection.add(cutPathWay);

            // A new route replaces a previous cut path that was never used
            discardUnusedCutPath();

            sequenceNumber = 1;

            markerBeforeCutPath = lastUndoCommand();
            UndoRedoHandler.getInstance().add(new SequenceCommand(
                    tr("Polygon Cut: {0}. Create (route) Cut Path", sequenceNumber++), commands));
            cutPathCommand = lastUndoCommand();
            ds.setSelected(newSelection);

            cutPathId = cutPathWay.getUniqueId();
            sourceWays.clear();
            addSourceWay(cutPathWay);

        }
    }

    /**
     * Picks the multipolygon to cut.
     * <ol>
     * <li>A selected multipolygon relation, if any.</li>
     * <li>Otherwise the complete multipolygon that the nodes fit to, and that the
     * straight line through them passes through the most.</li>
     * </ol>
     *
     * @return polygon helper, or {@code null} if none found
     */
    private PolygonCrossing findPolygonToCut(List<Node> nodes) {
        for (Relation r : ds.getSelectedRelations()) {
            if (r.isMultipolygon()) {
                PolygonCrossing pc = PolygonCrossing.of(r);
                if (pc != null) {
                    return pc;
                }
            }
        }

        // Only relations whose bbox touches the straight line's bbox can be crossed by
        // it; avoids building geometry for every multipolygon in the data set
        BBox lineBox = new BBox(nodes.get(0));
        nodes.forEach(lineBox::add);

        PolygonCrossing best = null;
        double bestLength = 0;
        // Crossed, but the nodes do not fit to it. Only returned to explain the problem.
        PolygonCrossing unusable = null;
        for (Relation r : ds.searchRelations(lineBox)) {
            if (r.isDeleted() || !"multipolygon".equals(r.get("type")) || r.hasIncompleteMembers()) {
                continue;
            }
            PolygonCrossing pc = PolygonCrossing.of(r);
            if (pc == null) {
                continue;
            }
            List<Node> waypoints = orderWaypoints(pc, nodes);
            List<Node> line = waypoints.isEmpty() ? nodes : waypoints;
            double inside = 0;
            for (int i = 1; i < line.size(); i++) {
                inside += pc.insideLength(line.get(i - 1).getEastNorth(), line.get(i).getEastNorth());
            }
            if (waypoints.isEmpty()) {
                if (inside > 0) {
                    unusable = pc;
                }
                continue;
            }
            if (inside > bestLength) {
                bestLength = inside;
                best = pc;
            }
        }
        if (best != null) {
            Logging.info("Relation to cut: " + best.getRelation().getUniqueId());
        }
        return best != null ? best : unusable;
    }

    /**
     * Cuts the polygon with the two committed offset ways.
     * <p>
     * This method does not clean up on failure: the caller rolls the undo stack
     * back to the state before the offset ways were created.
     *
     * @return {@code true} if the cut was completed
     */
    boolean performCut() {
        Logging.info("Cut started");

        List<Way> offsetWays = Arrays.asList(pWays.getWays().get(0), pWaysMirrored.getWays().get(0));

        // 1. find relation/polygon
        Relation relation = getCrossingRelation(offsetWays);
        if (relation == null) {
            Logging.info("Error: No crossing completed Relation can be found");
            JOptionPane.showMessageDialog(MainApplication.getMainFrame(),
                    "You are probably trying to cut incomplete polygon. Please check if all related relation members are downloaded.\nAlso check that intersecting way does not cross polygon shape more than 2 times.");
            return false;
        }
        if (!validateRelation(relation)) {
            return false;
        }

        Logging.info("Valid Relation found: " + relation.getUniqueId());

        ringTwoCrossingWays = new ArrayList<>();
        intersectionNodes = new ArrayList<>();
        createdWays = new ArrayList<>();

        Logging.info("Cut with first Offset line");
        if (!tryToCutRelationWithWayV2(relation, offsetWays.get(0))) {
            return false;
        }

        if (ringTwoCrossingWays.isEmpty()) {
            relation = getCrossingRelation(Collections.singletonList(offsetWays.get(1)));
            if (relation == null) {
                JOptionPane.showMessageDialog(MainApplication.getMainFrame(),
                        tr("Second offset way does not fully cross any complete multipolygon."));
                return false;
            }
            Logging.info("Processing new relation: " + relation.getUniqueId());
        } else {
            Logging.info("Continue processing relation: " + relation.getUniqueId());
        }
        if (!tryToCutRelationWithWayV2(relation, offsetWays.get(1))) {
            return false;
        }

        if (!ringTwoCrossingWays.isEmpty()) {
            Logging.info("Rebuilding Relation, getting Ring ways (holes) for deletion");

            List<Way> waysForDeletion = splitRingsAndGetWaysForDeletionV2(relation);
            if (waysForDeletion == null || !reconstructRelation(relation, waysForDeletion)) {
                return false;
            }

            // Delete initial route path
            Command cmd = DeleteCommand.delete(Collections.singletonList(referenceSegment.getWay()), true,
                    false);
            UndoRedoHandler.getInstance().add(new SequenceCommand(
                    tr("{0}. Delete (route) Cut Path", sequenceNumber++), cmd));

        } else {
            // delete relation (after Simple cut)
            if (sourceWays == null) {
                Logging.info("Error: No source ways found");
                return false;
            }

            relation = getCrossingRelation(new ArrayList<>(sourceWays));
            if (relation == null) {
                Logging.info("Error: No relation found");
                return false;
            }
            Logging.info("Delete unneeded relation: " + relation.getUniqueId());

            Collection<OsmPrimitive> relationWithMembersToDelete = new ArrayList<>();
            relationWithMembersToDelete.add(relation);

            for (Way way : relation.getMemberPrimitives(Way.class)) {
                Set<Relation> parentRelations = OsmPrimitive.getParentRelations(Collections.singleton(way));
                if (parentRelations.size() == 1) {
                    relationWithMembersToDelete.add(way);
                }
            }

            // Delete referenceSegment
            relationWithMembersToDelete.add(referenceSegment.getWay());

            Command cmd = DeleteCommand.delete(relationWithMembersToDelete, true, false);
            if (cmd != null) {
                UndoRedoHandler.getInstance().add(cmd);
            }
        }
        return true;
    }

    // ---------------------------------------------------------------------
    // Undo-stack transaction handling
    //
    // A cut consists of many separate commands (cut path, offset ways,
    // intersection nodes, splits, relation changes). If the cut is not
    // completed, everything we added must disappear again. We remember the last
    // undo command before each stage and undo back to it.
    // ---------------------------------------------------------------------

    /** Upper bound for rollback, a cut never adds this many commands. */
    private static final int MAX_ROLLBACK_STEPS = 200;

    /** Last undo command before the cut path was created ({@code null} = empty stack). */
    private Command markerBeforeCutPath;
    /** The command that created the cut path; also the marker before the offset ways. */
    private Command cutPathCommand;

    /** The nodes the user selected for the current cut path. */
    private List<Node> cutNodes;
    /** Relations that existed before the cut, without the one being cut. Never modified. */
    private Set<Relation> relationsToKeep = Collections.emptySet();

    private static Command lastUndoCommand() {
        UndoRedoHandler h = UndoRedoHandler.getInstance();
        return h.hasUndoCommands() ? h.getLastCommand() : null;
    }

    /**
     * Undoes commands until {@code marker} is the last command on the undo stack.
     * Does nothing if the marker is no longer on the stack (e.g. the user already
     * undid it), so we never undo the user's own edits.
     */
    private static void rollbackTo(Command marker) {
        UndoRedoHandler h = UndoRedoHandler.getInstance();
        if (marker != null && !h.getUndoCommands().contains(marker)) {
            Logging.warn("Cut Polygon: rollback marker not on undo stack, nothing reverted");
            return;
        }
        int steps = 0;
        while (h.hasUndoCommands() && h.getLastCommand() != marker && steps < MAX_ROLLBACK_STEPS) {
            h.undo();
            steps++;
        }
        Logging.info("Cut Polygon: rolled back {0} command(s)", steps);
    }

    /** Removes offset ways and everything a failed cut created, keeps the cut path. */
    void rollbackToCutPath() {
        pWays = null;
        pWaysMirrored = null;
        if (cutPathCommand == null) {
            return;
        }
        rollbackTo(cutPathCommand);
        // Re-select the cut path so the user can retry the drag
        if (ds != null) {
            ds.setSelected(cutPathCommand.getParticipatingPrimitives().stream()
                    .filter(p -> p instanceof Way && !p.isDeleted()).toList());
        }
    }

    /**
     * Removes a cut path that was never used for a completed cut, but only when it
     * is still the last command (we don't undo unrelated user edits).
     */
    void discardUnusedCutPath() {
        if (cutPathCommand != null && lastUndoCommand() == cutPathCommand) {
            rollbackTo(markerBeforeCutPath);
            // Select the nodes again, so Shift+X can simply be repeated
            if (ds != null && cutNodes != null) {
                ds.setSelected(cutNodes.stream().filter(n -> n.getDataSet() == ds && !n.isDeleted()).toList());
            }
        }
        clearCutState();
    }

    private void clearCutState() {
        markerBeforeCutPath = null;
        cutPathCommand = null;
        cutPathId = 0;
        cutNodes = null;
    }

    private boolean validateRelation(Relation relation) {

        Collection<Way> relationMemberWays = new ArrayList<>(relation.getMemberPrimitives(Way.class));
        MultipolygonBuilder multipolygon = new MultipolygonBuilder();

        String error = multipolygon.makeFromWays(relationMemberWays);

        if (error != null) {
            JOptionPane.showMessageDialog(MainApplication.getMainFrame(), error);
            return false;
        }

        if (multipolygon.outerWays.size() > 1) {
            JOptionPane.showMessageDialog(MainApplication.getMainFrame(),
                    "Multiple outer rings found, please reconstruct multipolygon first using Reltoolbox 'Reconstruct polygon' feature");
            return false;

        }

        return true;

    }

    boolean reconstructRelation(Relation relation, List<Way> waysForDeletion) {

        Collection<OsmPrimitive> waysToDelete = new ArrayList<>();
        for (Way way : waysForDeletion) {
            // Ways shared with other relations (e.g. a lake filling the hole) or with tags
            // of their own are only removed from this relation, not deleted
            if (!way.isTagged() && OsmPrimitive.getParentRelations(Collections.singleton(way)).size() <= 1) {
                waysToDelete.add(way);
            }
        }

        // delete ways
        if (!waysToDelete.isEmpty()) {
            Command cmd = DeleteCommand.delete(waysToDelete, true, false);
            // 8.
            UndoRedoHandler.getInstance().add(new SequenceCommand(
                    tr("" + (sequenceNumber++) + ". Delete chunks to make 'holes' for Merging"), cmd));
        }

        Collection<Way> relationMemberWays = new ArrayList<>(relation.getMemberPrimitives(Way.class));

        relationMemberWays.removeAll(waysForDeletion);
        relationMemberWays.addAll(createdWays);

        return createRelation(relation, relationMemberWays);
    }

    boolean createRelation(Relation r, Collection<Way> relationMemberWays) {
        // reltoolbox ReconstructPolygonAction
        MultipolygonBuilder mpc = new MultipolygonBuilder();
        String error = mpc.makeFromWays(relationMemberWays);

        if (error != null) {
            JOptionPane.showMessageDialog(MainApplication.getMainFrame(), error);
            return false;
        }

        List<Command> commands = new ArrayList<>();
        Command relationDeleteCommand = DeleteCommand.delete(Collections.singleton(r), true, true);
        if (relationDeleteCommand == null)
            return false;

        for (JoinedPolygon outerRing : mpc.outerWays) {

            ArrayList<JoinedPolygon> innerRingsOfOuter = new ArrayList<>();
            for (JoinedPolygon innerRing : mpc.innerWays) {
                // if the first point of any inner ring is contained in this
                // outer ring, then this inner ring belongs to us. This
                // assumption only works if multipolygons have valid geometries
                EastNorth en = innerRing.ways.get(0).firstNode().getEastNorth();
                if (outerRing.area.contains(en.east(), en.north())) {
                    innerRingsOfOuter.add(innerRing);
                }
            }

            List<RelationMember> members = new ArrayList<>();

            for (Way outerRingWay : outerRing.ways) {
                members.add(new RelationMember("outer", outerRingWay));
            }

            if (!innerRingsOfOuter.isEmpty()) {
                for (JoinedPolygon innerRing : innerRingsOfOuter) {
                    for (Way innerRingWay : innerRing.ways) {
                        members.add(new RelationMember("inner", innerRingWay));
                    }
                }
            }

            commands.add(new ChangeMembersCommand(r, members));

        }

        // 9.
        UndoRedoHandler.getInstance()
                .add(new SequenceCommand(tr("" + (sequenceNumber++) + ". Reconstruct relation {0}",
                        r.getDisplayName(DefaultNameFormatter.getInstance())), commands));
        Collection<? extends OsmPrimitive> newSelection = UndoRedoHandler.getInstance().getLastCommand()
                .getParticipatingPrimitives();
        newSelection.removeIf(p -> p.isDeleted());
        ds.setSelected(newSelection);
        return true;
    }

    List<JoinedPolygon> getParentRingsForWays(Relation relation, List<Way> ways) {

        List<JoinedPolygon> intersectingRings = new ArrayList<>();
        List<JoinedPolygon> checkRings = buildMultipolygonAndGetRings(relation);

        for (JoinedPolygon checkRing : checkRings) {
            for (Way way : ways) {
                if (checkRing.ways.contains(way)) {
                    if (!intersectingRings.contains(checkRing)) {
                        intersectingRings.add(checkRing);
                    }
                }
            }
        }

        return intersectingRings;
    }

    Way getMemberOfRing(JoinedPolygon ring, Way crossingWay) {
        for (Way way : ring.ways) {
            if (way == crossingWay) {
                return way;
            }
        }

        return null;

    }

    boolean performSimpleCut(Relation relation, Way offsetWay) {

        // Find Ways of Relation intersecting with Offset Line
        Set<Way> intersectedWaysWithOffsetLine = new HashSet<>();
        NodeWayUtils.addWaysIntersectingWays(relation.getMemberPrimitives(Way.class),
                Collections.singletonList(offsetWay), intersectedWaysWithOffsetLine);

        List<Way> intersectingWayList = new ArrayList<>();
        intersectingWayList.addAll(intersectedWaysWithOffsetLine);
        intersectingWayList.add(offsetWay);

        for (Way way : intersectingWayList) {
            Logging.info("Intersected way id: " + way.getUniqueId());
            ds.addSelected(way);
        }

        Logging.info("Selected ways for intersections" + intersectingWayList.size());

        // Create Nodes at Ways Intersections
        Set<Node> intersectionNodes = createIntersection(intersectingWayList);

        List<List<Node>> wayChunks = SplitWayCommand.buildSplitChunks(offsetWay,
                new ArrayList<>(intersectionNodes));
        Logging.info("Waychunks count: " + wayChunks.size());

        if (wayChunks.size() != 3) {
            // Way crosses polygon at multiple points
            JOptionPane.showMessageDialog(MainApplication.getMainFrame(), "Way crosses polygon at multiple points");
            return false;
        }

        SplitWayCommand result = SplitWayCommand.splitWay(offsetWay,
                wayChunks, Collections.emptyList());

        List<Command> splitCommands = new LinkedList<>();
        splitCommands.add(result);

        // Now we have splitted ways
        // Try to Split multipolygon
        if (!splitCommands.isEmpty()) {
            UndoRedoHandler.getInstance()
                    .add(new SequenceCommand(tr("" + (sequenceNumber++) + ". Split Offset Way into chunks"),
                            splitCommands));
            getLayerManager().getEditDataSet().setSelected(result.getNewSelection());
        }

        Collection<OsmPrimitive> waysToDelete = new ArrayList<>();

        Collection<OsmPrimitive> resultsAfterSplit = getLayerManager().getEditDataSet().getSelected();

        for (OsmPrimitive primitive : resultsAfterSplit) {
            if (primitive instanceof Way) {

                Way wayForSplit = (Way) primitive;
                Logging.info("Relation to split: " + relation.getUniqueId());
                Logging.info("Way for split: " + wayForSplit.getUniqueId());

                try {
                    Logging.info("Relation incomplete members: " + relation.getIncompleteMembers().size());
                    Pair<List<Relation>, List<Command>> splitResult = SplitObjectAction.splitMultipolygonAtWay(relation,
                            wayForSplit, true);
                    Logging.info("Split successful");
                    // List<Relation> mpRelations = splitResult.a;
                    List<Command> polygonSplitCommands = splitResult.b;
                    if (!polygonSplitCommands.isEmpty()) {
                        // UndoRedoHandler.getInstance().add(new SequenceCommand(tr("6. Split Polygon by
                        // Offset way"),
                        // polygonSplitCommands));
                        // 6.
                        UndoRedoHandler.getInstance().add(
                                new SplitObjectCommand(tr("" + (sequenceNumber++) + ". Split Polygon by Offset way"),
                                        polygonSplitCommands),
                                false);

                    }

                } catch (IllegalArgumentException err) {
                    Logging.info("Caught IllegalArgumentException: " + err.getMessage());
                    waysToDelete.add(wayForSplit);
                }

            }

        }

        // delete unused ways
        if (!waysToDelete.isEmpty()) {
            Command cmd = DeleteCommand.delete(waysToDelete, true, false);
            UndoRedoHandler.getInstance().add(cmd);
        }

        return true;
    }

    private static class SplitObjectCommand extends SequenceCommand {
        SplitObjectCommand(String name, Collection<Command> commandSequence) {
            super(tr(name), commandSequence, true);
            setSequenceComplete(true);
        }
    }

    boolean tryToCutRelationWithWayV2(Relation relation, Way offsetWay) {

        Logging.info("Cutting relation: " + relation.getUniqueId() + " with offsetWay: " + offsetWay.getUniqueId());

        // 1 check if selected way crosses inner polygon
        Set<Way> intersectedWaysWithOffsetLine = new HashSet<>();
        Way ringOneCrossingWay = null;
        Way ringTwoCrossingWay = null;

        // Check ways that intersects with selected Way
        NodeWayUtils.addWaysIntersectingWays(waysNear(Collections.singletonList(offsetWay)),
                Collections.singletonList(offsetWay), intersectedWaysWithOffsetLine);

        List<Way> outerCrossingWays = getRelationIntersectedMemberWayWithRole(relation, intersectedWaysWithOffsetLine,
                "outer");
        List<Way> innerCrossingWays = getRelationIntersectedMemberWayWithRole(relation, intersectedWaysWithOffsetLine,
                "inner");

        List<JoinedPolygon> outerRings = getParentRingsForWays(relation, outerCrossingWays);
        List<JoinedPolygon> innerRings = getParentRingsForWays(relation, innerCrossingWays);

        if (outerRings.size() == 1 && innerRings.size() == 0) {
            // Simple Split
            Logging.info("Performing simple cut");
            boolean cutCompleted = performSimpleCut(relation, offsetWay);
            if (!cutCompleted)
                return cutCompleted;

        } else if (outerRings.size() == 1 && innerRings.size() == 1) {
            // Join Outer with Inner
            Logging.info("Join Outer Ring with Inner Ring");
            ringOneCrossingWay = getMemberOfRing(outerRings.get(0), outerCrossingWays.get(0));
            ringTwoCrossingWay = getMemberOfRing(innerRings.get(0), innerCrossingWays.get(0));

        } else if (outerRings.size() == 0 && innerRings.size() == 2) {
            // Join 2 Inner
            Logging.info("Join 2 Inner Rings");
            ringOneCrossingWay = getMemberOfRing(innerRings.get(0), innerCrossingWays.get(0));
            ringTwoCrossingWay = getMemberOfRing(innerRings.get(1), innerCrossingWays.get(1));
        } else {
            Logging.info("Error finding proper Rings: outer " + outerRings.size() + ", inner " + innerRings.size());
            JOptionPane.showMessageDialog(MainApplication.getMainFrame(),
                    tr("Offset way crosses an unsupported combination of rings (outer: {0}, inner: {1}).",
                            outerRings.size(), innerRings.size()));
            return false;
        }

        /// 2 check start/end point outside outer polygon
        // NOTE Nodes in Inner rings also considered outside
        // boolean firstOutside = checkNodeOutsideArea(offsetWay.firstNode(),
        /// outerRings.get(0).area);

        // ringOneCrossingWays.add(ringOneCrossingWay);
        if (ringTwoCrossingWay != null) {
            ringTwoCrossingWays.add(ringTwoCrossingWay);
        }

        // 3 if not, check if line crosses polygon fully, proceed with standard to find
        // next way for offset if not fully crossed
        // if crosses, needs offset line?, get nodes of way, check until first will be
        // inside inner
        if (ringTwoCrossingWay != null) {

            // Create temporary multipolygon with actual Data
            Collection<Way> allRelationWays = new ArrayList<>(relation.getMemberPrimitives(Way.class));
            MultipolygonBuilder multipolygon = new MultipolygonBuilder();
            String error = multipolygon.makeFromWays(allRelationWays);

            if (error != null) {
                JOptionPane.showMessageDialog(MainApplication.getMainFrame(), error);
                return false;
            }

            // Create Intersection Nodes for later split
            List<Way> waysForIntersections = new ArrayList<>();
            waysForIntersections.add(ringOneCrossingWay);
            waysForIntersections.add(ringTwoCrossingWay);
            waysForIntersections.add(offsetWay);

            Set<Node> intersectionNodesSet = createIntersection(waysForIntersections);
            intersectionNodes.addAll(intersectionNodesSet);

            // Split way using Intersection nodes
            Logging.info("Split way using Intersection nodes");

            List<List<Node>> wayChunks = SplitWayCommand.buildSplitChunks(offsetWay,
                    intersectionNodes);
            Logging.info("Waychunks count: " + wayChunks.size());

            if (wayChunks.size() != 3) {
                // Way crosses polygon at multiple points
                JOptionPane.showMessageDialog(MainApplication.getMainFrame(),
                        "One of Split ways crosses polygon at multiple points");
                return false;
            }

            SplitWayCommand splitWayCommand = SplitWayCommand.splitWay(offsetWay,
                    wayChunks, Collections.emptyList());
            List<Command> splitWayCommands = new LinkedList<>();
            splitWayCommands.add(splitWayCommand);

            if (!splitWayCommands.isEmpty()) {
                UndoRedoHandler.getInstance()
                        .add(new SequenceCommand(tr("" + (sequenceNumber++) + ". Split way at Intersection Nodes"),
                                splitWayCommands));

                getLayerManager().getEditDataSet().setSelected(splitWayCommand.getNewSelection());

            }

            // delete unneeded ways
            Collection<OsmPrimitive> results = getLayerManager().getEditDataSet().getSelected();
            Collection<OsmPrimitive> waysToDelete = new ArrayList<>();

            for (OsmPrimitive element : results) {
                if (element instanceof Way) {
                    Way wayElement = (Way) element;
                    if (intersectionNodes.contains(wayElement.firstNode())
                            && intersectionNodes.contains(wayElement.lastNode())) {
                        createdWays.add(wayElement);
                    } else {
                        waysToDelete.add(wayElement);
                    }
                }
            }

            if (!waysToDelete.isEmpty()) {
                Command cmd = DeleteCommand.delete(waysToDelete, true, false);
                UndoRedoHandler.getInstance()
                        .add(new SequenceCommand(
                                tr("" + (sequenceNumber++) + ". Delete unneeded Offset Waychunks after split"),
                                cmd));
            }
            Logging.info("Deleted unneeded Waychunks after split");

        }
        return true;
    }

    private boolean checkIfNodesOutsideMultipolygon(Relation relation, List<Node> endNodes) {
        // Check if created Offset ways start and end points a within relation
        // multipolygon
        // Test only the end nodes instead of collecting every node inside the polygon
        BBox relationBox = relation.getBBox();
        List<EastNorth> polygonPoints = null;
        for (Node endNode : endNodes) {
            if (!relationBox.bounds(endNode.getBBox())) {
                continue; // cannot be inside
            }
            if (polygonPoints == null) {
                polygonPoints = NodeWayUtils.buildPointList(relation.getMemberPrimitives(Way.class));
            }
            if (NodeWayUtils.isPointInsidePolygon(endNode.getEastNorth(), polygonPoints)) {
                Logging.info("Node is inside polygon: " + endNode.getUniqueId());
                return false;
            }
        }
        return true;
    }

    List<JoinedPolygon> buildMultipolygonAndGetRings(Relation relation) {

        List<JoinedPolygon> checkRings = new ArrayList<>();
        Collection<Way> relationMemberWays = new ArrayList<>(relation.getMemberPrimitives(Way.class));
        MultipolygonBuilder multipolygon = new MultipolygonBuilder();
        String error = multipolygon.makeFromWays(relationMemberWays);

        if (error != null) {
            JOptionPane.showMessageDialog(MainApplication.getMainFrame(), error);
            return checkRings;
        }

        checkRings.addAll(multipolygon.outerWays);
        checkRings.addAll(multipolygon.innerWays);

        return checkRings;
    }

    List<Way> splitRingsAndGetWaysForDeletionV2(Relation relation) {

        List<Way> ringDeletionWays = new ArrayList<>();

        // reconstruct multipolygon to fetch added Split nodes positions
        List<JoinedPolygon> checkRings = buildMultipolygonAndGetRings(relation);

        List<Node> ring1IntersectionNodes = null;
        List<Node> ring2IntersectionNodes = null;

        // Find Rings containing intersection Nodes and split them
        Logging.info("Find Rings containing intersection Nodes and split them");
        for (JoinedPolygon ring : checkRings) {

            // LinkedHashSet: the first/last node of a closed way must not count twice
            Set<Node> ringNodeSet = new LinkedHashSet<>();
            for (Way ringWay : ring.ways) {
                for (Node ringNode : ringWay.getNodes()) {
                    if (intersectionNodes.contains(ringNode)) {
                        ringNodeSet.add(ringNode);
                    }
                }
            }
            List<Node> ringIntersectionNodes = new ArrayList<>(ringNodeSet);

            if (ringIntersectionNodes.isEmpty()) {
                continue;
            }
            if (ringIntersectionNodes.size() != 2) {
                Logging.info("Error: Offset lines intersect ring in " + ringIntersectionNodes.size() + " points");
                getLayerManager().getEditDataSet().setSelected(ringIntersectionNodes);
                JOptionPane.showMessageDialog(MainApplication.getMainFrame(),
                        "One of the Offset Lines intersects Ring in multiple points.");
                return null;
            }

            // Split every ring member at the intersection nodes it contains. The two
            // nodes may lie on the same member or on two different members.
            Logging.info("Split Ring to get 'hole'");
            List<Command> splitRingCommands = new LinkedList<>();
            List<OsmPrimitive> splitSelection = new ArrayList<>();
            // Pieces of closed ways that are areas of their own, with the tags of the area
            Map<List<Way>, Map<String, String>> splitAreas = new LinkedHashMap<>();
            for (Way ringWay : ring.ways) {
                List<Node> nodesOnWay = new ArrayList<>();
                for (Node n : ringIntersectionNodes) {
                    if (ringWay.containsNode(n)) {
                        nodesOnWay.add(n);
                    }
                }
                if (nodesOnWay.isEmpty()) {
                    continue;
                }
                List<List<Node>> wayChunks = SplitWayCommand.buildSplitChunks(ringWay, nodesOnWay);
                if (wayChunks == null || wayChunks.size() < 2) {
                    continue; // node is already an end node of this member, no split needed
                }
                Map<String, String> areaTags = getOwnAreaTags(relation, ringWay);
                SplitWayCommand result = SplitWayCommand.splitWay(ringWay, wayChunks, Collections.emptyList());
                splitRingCommands.add(result);
                if (!areaTags.isEmpty()) {
                    List<Way> pieces = new ArrayList<>(result.getNewWays());
                    pieces.add(result.getOriginalWay());
                    splitAreas.put(pieces, areaTags);
                }
                for (Object p : result.getNewSelection()) {
                    if (p instanceof OsmPrimitive osm) {
                        splitSelection.add(osm);
                    }
                }
            }

            if (!splitRingCommands.isEmpty()) {
                UndoRedoHandler.getInstance()
                        .add(new SequenceCommand(
                                tr("{0}. Split Ring to make ''hole'' for merging with 2nd Ring", sequenceNumber++),
                                splitRingCommands));
                getLayerManager().getEditDataSet().setSelected(splitSelection);
            }
            splitAreas.forEach(this::convertToMultipolygon);

            if (ring1IntersectionNodes == null) {
                ring1IntersectionNodes = ringIntersectionNodes;
            } else {
                ring2IntersectionNodes = ringIntersectionNodes;
            }
        }

        Logging.info("Rebuild Polygon to fetch actual Ways after splitting");
        // reconstruct multipolygon to find Ways for deletion after Split
        checkRings = buildMultipolygonAndGetRings(relation);

        // Both rings must get a 'hole', otherwise the rebuilt relation is invalid
        List<List<Node>> ringsNodes = Arrays.asList(ring1IntersectionNodes, ring2IntersectionNodes);
        for (int i = 0; i < ringsNodes.size(); i++) {
            Logging.info("Getting hole for Ring " + (i + 1));
            List<Way> hole = ringsNodes.get(i) == null ? Collections.emptyList()
                    : getRingWaysForDeletion(checkRings, ringsNodes.get(i));
            if (hole.isEmpty()) {
                Logging.info("Error: Problems with Split Nodes for Ring " + (i + 1));
                JOptionPane.showMessageDialog(MainApplication.getMainFrame(),
                        tr("Could not find the part of ring {0} to remove for merging.", i + 1));
                return null;
            }
            ringDeletionWays.addAll(hole);
        }
        return ringDeletionWays;
    }

    /**
     * Returns the tags that make a closed ring way an area of its own, e.g. a
     * landuse=meadow filling the hole of a forest.
     *
     * @return the tags to move to a multipolygon, empty if the way is not an area
     *         or only repeats the tags of the relation it is an outer way of
     */
    private static Map<String, String> getOwnAreaTags(Relation relation, Way way) {
        if (!way.isClosed() || !way.hasAreaTags()) {
            return Collections.emptyMap();
        }
        Map<String, String> tags = new LinkedHashMap<>(way.getKeys());
        tags.keySet().removeAll(LINEAR_KEYS);

        boolean isInner = relation.getMembers().stream()
                .anyMatch(m -> m.getMember() == way && "inner".equals(m.getRole()));
        if (!isInner && relation.getKeys().entrySet().containsAll(tags.entrySet())) {
            return Collections.emptyMap();
        }
        return tags;
    }

    /**
     * A closed way with area tags is no longer an area once it is split. Creates a
     * multipolygon from its pieces and moves the area tags there.
     */
    private void convertToMultipolygon(List<Way> pieces, Map<String, String> areaTags) {
        Relation area = new Relation();
        area.setKeys(areaTags);
        area.put("type", "multipolygon");
        for (Way piece : pieces) {
            area.addMember(new RelationMember("outer", piece));
        }

        Map<String, String> removedTags = new HashMap<>();
        areaTags.keySet().forEach(key -> removedTags.put(key, null));

        UndoRedoHandler.getInstance().add(new SequenceCommand(
                tr("{0}. Convert split area to multipolygon", sequenceNumber++),
                new ChangePropertyCommand(ds, pieces, removedTags),
                new AddCommand(ds, area)));
    }

    List<Way> getRingWaysForDeletion(List<JoinedPolygon> checkRings, List<Node> ringIntersectionNodes) {
        List<Way> ringDeletionWays = new ArrayList<>();
        JoinedPolygon foundRing = null;

        for (JoinedPolygon checkRing : checkRings) {

            if (checkRing.nodes.contains(ringIntersectionNodes.get(0))) {
                foundRing = checkRing;
                break;
            }
        }

        if (foundRing == null)
            return ringDeletionWays;

        Pair<double[], Way[][]> checkedDistances = calculateDistancesBetweenWaysInClosedWay(foundRing,
                ringIntersectionNodes.get(0), ringIntersectionNodes.get(1));
        if (checkedDistances == null) {
            Logging.warn("Could not split ring between intersection nodes");
            return ringDeletionWays;
        }

        if (checkedDistances.a[0] < checkedDistances.a[1]) {
            ringDeletionWays = Arrays.asList(checkedDistances.b[0]);
        } else {
            ringDeletionWays = Arrays.asList(checkedDistances.b[1]);
        }

        return ringDeletionWays;

    }

    /**
     * Splits a ring (already split at node1 and node2) into the two sides
     * between those nodes and measures each side.
     * <p>
     * Ring members may be traversed against their own direction, so the
     * {@link JoinedPolygon#reversed} flags are used to get the real start/end of
     * each member in ring order.
     *
     * @return lengths and ways of side node1&rarr;node2 (index 0) and side
     *         node2&rarr;node1 (index 1), or {@code null} if the ring is not split
     *         at both nodes
     */
    public Pair<double[], Way[][]> calculateDistancesBetweenWaysInClosedWay(JoinedPolygon ring, Node node1,
            Node node2) {
        List<Way> ways = ring.ways;
        int size = ways.size();

        int index1 = -1;
        int index2 = -1;
        for (int i = 0; i < size; i++) {
            Node first = ring.reversed.get(i) ? ways.get(i).lastNode() : ways.get(i).firstNode();
            if (first == node1) {
                index1 = i;
            }
            if (first == node2) {
                index2 = i;
            }
        }
        if (index1 < 0 || index2 < 0 || index1 == index2) {
            return null;
        }

        Way[][] waysArray = new Way[2][];
        double[] distances = new double[2];
        int[][] ranges = { { index1, index2 }, { index2, index1 } };
        for (int side = 0; side < 2; side++) {
            List<Way> traversed = new ArrayList<>();
            double total = 0;
            // walk ring order from side start up to (excluding) the way starting at the
            // other node; bounded by ring size so it can never loop forever
            for (int i = ranges[side][0], steps = 0; i != ranges[side][1] && steps < size; i = (i + 1) % size, steps++) {
                traversed.add(ways.get(i));
                total += ways.get(i).getLength();
            }
            distances[side] = total;
            waysArray[side] = traversed.toArray(new Way[0]);
        }
        return new Pair<>(distances, waysArray);
    }

    private Set<Node> createIntersection(List<Way> ways) {

        LinkedList<Command> createIntersectionNodesCommands = new LinkedList<>();
        Set<Node> Nodes = Geometry.addIntersections(ways, false, createIntersectionNodesCommands);
        Logging.info("Created nodes count " + Nodes.size());

        if (!createIntersectionNodesCommands.isEmpty()) {

            sequenceNumber = 3;

            UndoRedoHandler.getInstance()
                    .add(new SequenceCommand(
                            tr("" + (sequenceNumber++) + ". Add nodes at Multipolygon x Offset Paths Intersections"),
                            createIntersectionNodesCommands));
            Set<Node> nodes = new HashSet<>(10);
            // find and select newly added nodes
            for (Command command : createIntersectionNodesCommands)
                if (command instanceof AddCommand) {
                    Collection<? extends OsmPrimitive> pp = command.getParticipatingPrimitives();
                    for (OsmPrimitive p : pp) { // find all affected nodes
                        if (p instanceof Node && p.isNew())
                            nodes.add((Node) p);
                    }

                    if (!nodes.isEmpty()) {
                        getLayerManager().getEditDataSet().setSelected(nodes);
                    }
                }
        }
        return Nodes;
    }

    private List<Way> getRelationIntersectedMemberWayWithRole(Relation relation, Set<Way> intersectedWays,
            String role) {

        List<Way> foundMembers = new ArrayList<>();

        List<OsmPrimitive> allMembersWithRole = new ArrayList<>(relation.findRelationMembers(role));

        for (OsmPrimitive primitive : allMembersWithRole) {
            if (primitive instanceof Way) {
                Way wayElement = (Way) primitive;

                if (intersectedWays.contains(wayElement)) {
                    foundMembers.add(wayElement);
                }
            }
        }

        return foundMembers;
    }

    /**
     * Ways whose bounding box touches the bounding box of the given ways. Only
     * those can intersect them, so this avoids testing every way in the data set.
     */
    private Collection<Way> waysNear(Collection<Way> ways) {
        BBox box = null;
        for (Way w : ways) {
            if (box == null) {
                box = new BBox(w);
            } else {
                box.add(w.getBBox());
            }
        }
        if (box == null || !box.isValid()) {
            return Collections.emptyList();
        }
        return getLayerManager().getActiveDataSet().searchWays(box);
    }

    public Relation getCrossingRelation(List<Way> offsetWays) {

        Set<Way> waysIntersectingWithOffsetWays = new HashSet<>();
        // Check ways that intersects with selected Way
        NodeWayUtils.addWaysIntersectingWays(waysNear(offsetWays), offsetWays,
                waysIntersectingWithOffsetWays);

        // Collect Nodes at ends for check
        List<Node> endNodes = new ArrayList<>();
        for (Way way : offsetWays) {
            endNodes.add(way.firstNode());
            endNodes.add(way.lastNode());
        }

        // Check if intersected Way is part of Relation
        Set<Relation> parentRelations = OsmPrimitive.getParentRelations(waysIntersectingWithOffsetWays);

        for (Relation relation : parentRelations) {
            if (relationsToKeep.contains(relation)) {
                continue;
            }
            // check if complete and check if Relation is fully crossed
            if (relation.getIncompleteMembers().size() == 0 && "multipolygon".equals(relation.get("type"))
                    && checkIfNodesOutsideMultipolygon(relation, endNodes)) {
                return relation;
            }
        }
        return null;
    }

    @Override
    public void mouseReleased(MouseEvent e) {
        updateModifiersState(e.getModifiersEx());
        // Other buttons are off limit, but we still get events.
        if (e.getButton() != MouseEvent.BUTTON1)
            return;

        if (!mouseHasBeenDragged) {
            // use point from press or click event? (or are these always the same)
            Way nearestWay = mv.getNearestWay(e.getPoint(), OsmPrimitive::isSelectable);
            if (nearestWay == null) {
                if (matchesCurrentModifiers(SET_SELECTED_MODIFIER_COMBO)) {
                    clearSourceWays();
                }
                resetMouseTrackingState();
                return;
            }
            boolean isSelected = nearestWay.isSelected();
            if (matchesCurrentModifiers(ADD_TO_SELECTION_MODIFIER_COMBO)) {
                if (!isSelected) {
                    addSourceWay(nearestWay);
                }
            } else if (matchesCurrentModifiers(TOGGLE_SELECTED_MODIFIER_COMBO)) {
                if (isSelected) {
                    removeSourceWay(nearestWay);
                } else {
                    addSourceWay(nearestWay);
                }
            } else if (matchesCurrentModifiers(SET_SELECTED_MODIFIER_COMBO)) {
                clearSourceWays();
                addSourceWay(nearestWay);
            } // else -> invalid modifier combination
        }

        setMode(Mode.NORMAL);
        resetMouseTrackingState();
        temporaryLayer.invalidate();

        if (pWays != null) {
            // Either the cut completes or everything since the cut path is rolled back.
            finishCut();
        }
    }

    /**
     * Adds the two previewed offset ways to the data set.
     *
     * @return {@code true} if there is exactly one way on each side of the cut path
     */
    boolean commitOffsetWays() {
        if (currentOffset == 0) {
            new Notification(tr("Cut width is zero. Drag further away from the cut path."))
                    .setIcon(JOptionPane.INFORMATION_MESSAGE).show();
            return false;
        }
        pWays.commit();
        pWaysMirrored.commit();
        if (pWays.getWays().size() != 1 || pWaysMirrored.getWays().size() != 1) {
            new Notification(tr("Could not create parallel ways for this cut width. Try a smaller width."))
                    .setIcon(JOptionPane.WARNING_MESSAGE).show();
            return false;
        }
        List<Way> offsetWays = new ArrayList<>(pWays.getWays());
        offsetWays.addAll(pWaysMirrored.getWays());
        ds.setSelected(offsetWays);
        return true;
    }

    private void finishCut() {
        boolean completed = false;
        try {
            completed = commitOffsetWays() && performCut();
        } catch (RuntimeException ex) {
            Logging.error(ex);
            JOptionPane.showMessageDialog(MainApplication.getMainFrame(),
                    tr("Polygon cut failed: {0}", ex.getMessage()));
        }

        if (!completed) {
            rollbackToCutPath();
            return;
        }

        pWays = null;
        pWaysMirrored = null;
        clearCutState(); // the cut path is consumed, nothing to discard on exit
        MapFrame map = MainApplication.getMap();
        map.selectMapMode(map.mapModeSelect);
    }

    private static void removeWayHighlighting(Collection<Way> ways) {
        if (ways == null)
            return;
        for (Way w : ways) {
            w.setHighlighted(false);
        }
    }

    @Override
    public void mouseDragged(MouseEvent e) {
        // WTF... the event passed here doesn't have button info?
        // Since we get this event from other buttons too, we must check that
        // _BUTTON1_ is down.
        if (!mouseIsDown)
            return;

        boolean modifiersChanged = updateModifiersState(e.getModifiersEx());
        updateFlagsChangeableAlways();

        if (modifiersChanged) {
            // Since this could be remotely slow, do it conditionally
            updateStatusLine();
            updateCursor();
        }

        if ((System.currentTimeMillis() - mousePressedTime) < INITIAL_MOVE_DELAY.get())
            return;
        // Assuming this event only is emitted when the mouse has moved
        // Setting this after the check above means we tolerate clicks with some
        // movement
        mouseHasBeenDragged = true;

        if (mode == Mode.NORMAL) {
            // Should we ensure that the copyTags modifiers are still valid?

            // Important to use mouse position from the press, since the drag
            // event can come quite late
            if (!isModifiersValidForDragMode())
                return;
            if (!initParallelWays(mousePressedPos, copyTags))
                return;
            setMode(Mode.DRAGGING);
        }

        // Calculate distance to the reference line
        Point p = e.getPoint();
        EastNorth enp = mv.getEastNorth((int) p.getX(), (int) p.getY());
        EastNorth nearestPointOnRefLine = Geometry.closestPointToLine(referenceSegment.getFirstNode().getEastNorth(),
                referenceSegment.getSecondNode().getEastNorth(), enp);

        // Note: d is the distance in _projected units_
        double d = enp.distance(nearestPointOnRefLine);
        double realD = mv.getProjection().eastNorth2latlon(enp).greatCircleDistance(
                (ILatLon) mv.getProjection().eastNorth2latlon(nearestPointOnRefLine));
        double snappedRealD = realD;

        boolean toTheRight = Geometry.angleIsClockwise(
                referenceSegment.getFirstNode(), referenceSegment.getSecondNode(), new Node(enp));

        if (snap) {
            // TODO: Very simple snapping
            // - Snap steps relative to the distance?
            double snapDistance;
            SystemOfMeasurement som = SystemOfMeasurement.getSystemOfMeasurement();
            if (som.equals(SystemOfMeasurement.CHINESE)) {
                snapDistance = SNAP_DISTANCE_CHINESE.get() * SystemOfMeasurement.CHINESE.aValue;
            } else if (som.equals(SystemOfMeasurement.IMPERIAL)) {
                snapDistance = SNAP_DISTANCE_IMPERIAL.get() * SystemOfMeasurement.IMPERIAL.aValue;
            } else if (som.equals(SystemOfMeasurement.NAUTICAL_MILE)) {
                snapDistance = SNAP_DISTANCE_NAUTICAL.get() * SystemOfMeasurement.NAUTICAL_MILE.aValue;
            } else {
                snapDistance = SNAP_DISTANCE_METRIC.get(); // Metric system by default
            }
            double closestWholeUnit;
            double modulo = realD % snapDistance;
            if (modulo < snapDistance / 2.0) {
                closestWholeUnit = realD - modulo;
            } else {
                closestWholeUnit = realD + (snapDistance - modulo);
            }
            if (Math.abs(closestWholeUnit - realD) < (SNAP_THRESHOLD.get() * snapDistance)) {
                snappedRealD = closestWholeUnit;
            } else {
                snappedRealD = closestWholeUnit + Math.signum(realD - closestWholeUnit) * snapDistance;
            }
        }
        // convert back to projected distance. (probably ok on small scales)
        d = realD == 0 ? 0 : snappedRealD * (d / realD);
        helperLineStart = nearestPointOnRefLine;
        helperLineEnd = enp;
        if (toTheRight) {
            d = -d;
        }

        currentOffset = d;
        pWays.changeOffset(d);
        pWaysMirrored.changeOffset(-d);

        MapFrame map = MainApplication.getMap();
        map.statusLine.setDist(Math.abs(snappedRealD));
        map.statusLine.repaint();
        temporaryLayer.invalidate();
    }

    private boolean matchesCurrentModifiers(CachingProperty<Map<Modifier, Boolean>> spec) {
        return matchesCurrentModifiers(spec.get());
    }

    private boolean matchesCurrentModifiers(Map<Modifier, Boolean> spec) {
        EnumSet<Modifier> modifiers = EnumSet.noneOf(Modifier.class);
        if (ctrl) {
            modifiers.add(Modifier.CTRL);
        }
        if (alt) {
            modifiers.add(Modifier.ALT);
        }
        if (shift) {
            modifiers.add(Modifier.SHIFT);
        }
        return spec.entrySet().stream().allMatch(entry -> modifiers.contains(entry.getKey()) == entry.getValue());
    }

    private boolean isModifiersValidForDragMode() {
        return (!alt && !shift && !ctrl) || matchesCurrentModifiers(SNAP_MODIFIER_COMBO)
                || matchesCurrentModifiers(COPY_TAGS_MODIFIER_COMBO);
    }

    private void updateFlagsOnlyChangeableOnPress() {
        copyTags = COPY_TAGS_DEFAULT.get() != matchesCurrentModifiers(COPY_TAGS_MODIFIER_COMBO);
    }

    private void updateFlagsChangeableAlways() {
        snap = SNAP_DEFAULT.get() != matchesCurrentModifiers(SNAP_MODIFIER_COMBO);
    }

    // We keep the source ways and the selection in sync so the user can see the
    // source way's tags
    private void addSourceWay(Way w) {
        assert sourceWays != null;
        getLayerManager().getEditDataSet().addSelected(w);
        w.setHighlighted(true);
        sourceWays.add(w);
    }

    private void removeSourceWay(Way w) {
        assert sourceWays != null;
        getLayerManager().getEditDataSet().clearSelection(w);
        w.setHighlighted(false);
        sourceWays.remove(w);
    }

    private void clearSourceWays() {
        assert sourceWays != null;
        getLayerManager().getEditDataSet().clearSelection(sourceWays);
        for (Way w : sourceWays) {
            w.setHighlighted(false);
        }
        sourceWays.clear();
    }

    private void resetMouseTrackingState() {
        mouseIsDown = false;
        mousePressedPos = null;
        mouseHasBeenDragged = false;
    }

    // TODO: rename
    private boolean initParallelWays(Point p, boolean copyTags) {

        if (cutPathId == 0) {
            return false;
        }
        Predicate<OsmPrimitive> idPredicate = primitive -> primitive.getUniqueId() == cutPathId;

        referenceSegment = mv.getNearestWaySegment(p, idPredicate, true);
        if (referenceSegment == null)
            return false;

        sourceWays.removeIf(w -> w.isIncomplete() || w.isEmpty());

        if (!sourceWays.contains(referenceSegment.getWay())) {
            clearSourceWays();
            addSourceWay(referenceSegment.getWay());
        }

        try {
            int referenceWayIndex = -1;
            int i = 0;
            for (Way w : sourceWays) {
                if (w == referenceSegment.getWay()) {
                    referenceWayIndex = i;
                    break;
                }
                i++;
            }
            // Not committed yet: since JOSM r19624 ParallelWays only creates the ways in
            // commit(), using the last offset. The drag is shown as a preview and the ways
            // are committed on mouse release, which works with older versions too.
            pWays = new ParallelWays(sourceWays, copyTags, referenceWayIndex);
            pWaysMirrored = new ParallelWays(sourceWays, copyTags, referenceWayIndex);
            currentOffset = 0;
            return true;
        } catch (IllegalArgumentException e) {
            Logging.debug(e);
            new Notification(tr("CutPolygonAction\n" +
                    "The ways selected must form a simple branchless path"))
                    .setIcon(JOptionPane.INFORMATION_MESSAGE)
                    .show();
            // The error dialog prevents us from getting the mouseReleased event
            resetMouseTrackingState();
            pWays = null;
            pWaysMirrored = null;
            return false;
        }
    }

    private static String prefKey(String subKey) {
        return "edit.make-parallel-way-action." + subKey;
    }

    /**
     * A property that holds the keyboard modifiers.
     * 
     * @author Michael Zangl
     * @since 10869
     */
    private static class KeyboardModifiersProperty extends AbstractToStringProperty<Map<Modifier, Boolean>> {

        KeyboardModifiersProperty(String key, String defaultValue) {
            this(key, createFromString(defaultValue));
        }

        KeyboardModifiersProperty(String key, Map<Modifier, Boolean> defaultValue) {
            super(key, defaultValue);
        }

        @Override
        protected String toString(Map<Modifier, Boolean> t) {
            StringBuilder sb = new StringBuilder();
            for (Modifier mod : Modifier.values()) {
                Boolean val = t.get(mod);
                if (val == null) {
                    sb.append('?');
                } else if (val) {
                    sb.append(Character.toUpperCase(mod.shortChar));
                } else {
                    sb.append(mod.shortChar);
                }
            }
            return sb.toString();
        }

        @Override
        protected Map<Modifier, Boolean> fromString(String string) {
            return createFromString(string);
        }

        private static Map<Modifier, Boolean> createFromString(String string) {
            Map<Modifier, Boolean> ret = new EnumMap<>(Modifier.class);
            for (int i = 0; i < string.length(); i++) {
                char c = string.charAt(i);
                if (c == '?') {
                    continue;
                }
                Optional<Modifier> mod = Modifier.findWithShortCode(c);
                if (mod.isPresent()) {
                    ret.put(mod.get(), Character.isUpperCase(c));
                } else {
                    Logging.debug("Ignoring unknown modifier {0}", c);
                }
            }
            return Collections.unmodifiableMap(ret);
        }
    }

    enum Modifier {
        CTRL('c'),
        ALT('a'),
        SHIFT('s');

        private final char shortChar;

        Modifier(char shortChar) {
            this.shortChar = Character.toLowerCase(shortChar);
        }

        /**
         * Find the modifier with the given short code
         * 
         * @param charCode The short code
         * @return The modifier
         */
        public static Optional<Modifier> findWithShortCode(int charCode) {
            return Stream.of(values()).filter(m -> m.shortChar == Character.toLowerCase(charCode)).findAny();
        }
    }

    /** {@code ParallelWays.getOffsetPoints()}, {@code null} before JOSM r19624 */
    private static final Method GET_OFFSET_POINTS = findOffsetPointsMethod();

    private static Method findOffsetPointsMethod() {
        try {
            return ParallelWays.class.getMethod("getOffsetPoints");
        } catch (NoSuchMethodException e) {
            Logging.trace(e);
            return null;
        }
    }

    /** Points of the not yet committed offset way, for the preview. */
    static List<EastNorth> getPreviewPoints(ParallelWays parallelWays) {
        List<EastNorth> points = new ArrayList<>();
        if (GET_OFFSET_POINTS != null) {
            try {
                for (Object point : (List<?>) GET_OFFSET_POINTS.invoke(parallelWays)) {
                    points.add((EastNorth) point);
                }
            } catch (ReflectiveOperationException e) {
                Logging.error(e);
            }
        } else {
            for (Way way : parallelWays.getWays()) {
                for (Node node : way.getNodes()) {
                    points.add(node.getEastNorth());
                }
            }
        }
        return points;
    }

    private static void drawPreview(Graphics2D g, MapView mv, ParallelWays parallelWays) {
        List<EastNorth> points = getPreviewPoints(parallelWays);
        if (points.size() < 2) {
            return;
        }
        MapViewPath path = new MapViewPath(mv);
        path.moveTo(points.get(0));
        for (EastNorth point : points.subList(1, points.size())) {
            path.lineTo(point);
        }
        g.draw(path.computeClippedLine(g.getStroke()));
    }

    private class ParallelWayLayer extends AbstractMapViewPaintable {
        @Override
        public void paint(Graphics2D g, MapView mv, Bounds bbox) {
            if (mode == Mode.DRAGGING) {
                CheckParameterUtil.ensureParameterNotNull(mv, "mv");

                Color mainColor = MAIN_COLOR.get();
                g.setStroke(REF_LINE_STROKE.get());
                g.setColor(mainColor);
                MapViewPath line = new MapViewPath(mv);
                line.moveTo(referenceSegment.getFirstNode());
                line.lineTo(referenceSegment.getSecondNode());
                g.draw(line.computeClippedLine(g.getStroke()));

                g.setStroke(HELPER_LINE_STROKE.get());
                g.setColor(mainColor);
                line = new MapViewPath(mv);
                line.moveTo(helperLineStart);
                line.lineTo(helperLineEnd);
                g.draw(line.computeClippedLine(g.getStroke()));

                if (pWays != null && pWaysMirrored != null) {
                    g.setStroke(PREVIEW_STROKE);
                    drawPreview(g, mv, pWays);
                    drawPreview(g, mv, pWaysMirrored);
                }
            }
        }
    }
}
