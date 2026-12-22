package org.openstreetmap.josm.plugins.missingtools;

import java.io.File;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collection;

import javax.swing.JPanel;

import org.openstreetmap.josm.command.DeleteCommand;
import org.openstreetmap.josm.data.Preferences;
import org.openstreetmap.josm.data.UndoRedoHandler;
import org.openstreetmap.josm.data.coor.EastNorth;
import org.openstreetmap.josm.data.osm.DataSet;
import org.openstreetmap.josm.data.osm.Node;
import org.openstreetmap.josm.data.osm.OsmPrimitive;
import org.openstreetmap.josm.data.osm.Relation;
import org.openstreetmap.josm.data.osm.RelationMember;
import org.openstreetmap.josm.data.osm.RelationToChildReference;
import org.openstreetmap.josm.data.osm.Way;
import org.openstreetmap.josm.data.preferences.JosmUrls;
import org.openstreetmap.josm.data.projection.ProjectionRegistry;
import org.openstreetmap.josm.data.projection.Projections;
import org.openstreetmap.josm.gui.MainApplication;
import org.openstreetmap.josm.gui.layer.OsmDataLayer;
import org.openstreetmap.josm.spi.preferences.Config;
import org.openstreetmap.josm.spi.preferences.IBaseDirectories;

/** Builds small maps for tests. Coordinates are projected metres (EPSG:3857). */
public final class TestMap {

    public final DataSet ds = new DataSet();

    /** Creates an empty map and makes it the active edit layer. */
    public TestMap() {
        OsmDataLayer layer = new OsmDataLayer(ds, "test", null);
        MainApplication.getLayerManager().addLayer(layer);
        MainApplication.getLayerManager().setActiveLayer(layer);
        UndoRedoHandler.getInstance().clean();
    }

    /** Minimal JOSM setup without a window. All files go to {@code directory}. */
    public static void initJosm(File directory) {
        IBaseDirectories directories = new IBaseDirectories() {
            @Override
            public File getPreferencesDirectory(boolean createIfMissing) {
                return directory;
            }

            @Override
            public File getUserDataDirectory(boolean createIfMissing) {
                return directory;
            }

            @Override
            public File getCacheDirectory(boolean createIfMissing) {
                return directory;
            }
        };
        Config.setPreferencesInstance(new Preferences(directories));
        Config.setBaseDirectoriesProvider(directories);
        Config.setUrlsProvider(JosmUrls.getInstance());
        try {
            // Actions register their shortcut on JOSM's main panel
            Field contentPane = MainApplication.class.getDeclaredField("contentPanePrivate");
            contentPane.setAccessible(true);
            contentPane.set(null, new JPanel());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        ProjectionRegistry.setProjection(Projections.getProjectionByCode("EPSG:3857"));
        DeleteCommand.setDeletionCallback(new DeleteCommand.DeletionCallback() {
            @Override
            public boolean checkAndConfirmOutlyingDelete(Collection<? extends OsmPrimitive> primitives,
                    Collection<? extends OsmPrimitive> ignore) {
                return true;
            }

            @Override
            public boolean confirmRelationDeletion(Collection<Relation> relations) {
                return true;
            }

            @Override
            public boolean confirmDeletionFromRelation(
                    Collection<RelationToChildReference> references) {
                return true;
            }
        });
    }

    public Node node(double east, double north) {
        Node node = new Node(new EastNorth(east, north));
        ds.addPrimitive(node);
        return node;
    }

    /** @param tags tags as {@code key=value} */
    public Way way(String tags, Node... nodes) {
        Way way = new Way();
        way.setNodes(Arrays.asList(nodes));
        setTags(way, tags);
        ds.addPrimitive(way);
        return way;
    }

    public Way closedWay(String tags, Node... nodes) {
        Way way = way(tags, nodes);
        way.addNode(way.firstNode());
        return way;
    }

    public Way rectangle(String tags, double minEast, double minNorth, double maxEast, double maxNorth) {
        return closedWay(tags, node(minEast, minNorth), node(maxEast, minNorth), node(maxEast, maxNorth),
                node(minEast, maxNorth));
    }

    public Relation multipolygon(String tags, Way outer, Way... inners) {
        Relation relation = new Relation();
        relation.put("type", "multipolygon");
        setTags(relation, tags);
        relation.addMember(new RelationMember("outer", outer));
        for (Way inner : inners) {
            relation.addMember(new RelationMember("inner", inner));
        }
        ds.addPrimitive(relation);
        return relation;
    }

    private static void setTags(OsmPrimitive primitive, String tags) {
        for (String tag : tags.split(" ")) {
            if (!tag.isEmpty()) {
                String[] keyValue = tag.split("=");
                primitive.put(keyValue[0], keyValue[1]);
            }
        }
    }
}
