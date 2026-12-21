# MissingTools — JOSM Plugin

**MissingTools** is a JOSM plugin that adds several helpful editing tools that are not available in JOSM by default.  
It provides improved geometry manipulation for polygons and multipolygons — making advanced editing workflows faster and more intuitive.

---

## ✨ Features

### 🔹 Cut Polygon (CutPolygonAction) — **Shortcut: Shift + X**
[![Demo video](https://img.youtube.com/vi/y0wLNSX7yOI/hqdefault.jpg)](https://youtu.be/y0wLNSX7yOI)

Cuts a strip out of a multipolygon along existing ways, for example where a road, river or power line crosses a forest.
You select two nodes, and the plugin finds the cutting line between them.

> The video shows version 1.0.0, where Shift + X had to be held during the whole cut. Now you press it only once, as described below.

#### How to use:

1. Select **two nodes** on either side of the part you want to cut (for example on highways, waterways or power lines).
   Each node must be **outside** the multipolygon, **inside a hole** (inner ring), or **on the border of a hole**.
   If several multipolygons are near, also select the **multipolygon relation** you want to cut.
2. Press **Shift + X** once. The plugin checks that everything is ready:
   - exactly 2 nodes are selected, each outside the multipolygon or in/on one of its holes,
   - the multipolygon is complete (all members downloaded) and has a single outer ring,
   - a route between the nodes exists that **passes through** the multipolygon.

   If something is missing, a message explains what to fix. Otherwise the found route becomes the **cut path**.
3. **Press the left mouse button on the cut path and drag** away from it. No keys need to be held.
   Two parallel cutting lines follow the mouse (hold **Shift** to toggle snapping).
4. **Release the mouse button**. The strip between the two lines is removed:
   - A cut **right through** the polygon leaves **two separate multipolygons**.
   - A cut **into a hole** joins the hole with the outside, and the polygon stays **one multipolygon**.
5. If the cut fails, all intermediate changes are undone and the cut path stays, so you can drag again.
   Leaving the mode removes an unused cut path.

#### What happens to neighbouring objects

- If the border of the opened hole is an area of its own (for example a closed way with `landuse=meadow`), it becomes a **separate multipolygon** and keeps its shape and tags. `barrier`, `fence_type` and `source` stay on the ways.
- When a hole is opened, border ways that are shared with other relations or have their own tags are not deleted.

#### Limitations

- Only relations with `type=multipolygon` can be cut, not simple closed ways.
- Each cutting line may cross the outer ring and one hole, or two holes. Other combinations are refused with a message.
- When cutting right through a polygon, an outer way that has area tags of its own is not converted to a separate multipolygon. Check the result by hand.

#### Technical details

- The route is the shortest one over existing ways that passes through the polygon, with a preference for staying near the straight line between the two nodes. Ways that belong to the multipolygon are not used, and `oneway` is ignored.
- The multipolygon building and cleanup logic is partly adapted from the **reltoolbox** plugin:
  https://github.com/JOSM/josm-plugins/tree/master/reltoolbox

### 🔹 Unlink Polygon from Ways (UnlinkPolygonAction) — **Shortcut: Shift + G**
[![Demo video](https://img.youtube.com/vi/B7AbILvJ7Lk/hqdefault.jpg)](https://youtu.be/B7AbILvJ7Lk)

Unlinks a polygon from adjacent ways by ungluing the nodes they share.

#### How to use:

1. Select **one closed way**.
2. Press **Shift + G**, or use **Polygon Unlink** in the **More tools** menu.
3. Shared nodes are duplicated, and the polygon's copies are moved slightly towards its centre. The new nodes are selected.

Ways that are closed or belong to a multipolygon stay connected.

Useful when:

- cleaning up overly-connected geometry
- separating boundaries from road networks
- preparing areas for geometry correction tools

---

## 📦 Installation

Requires **JOSM 19017** or newer and **Java 21** or newer. The plugin also needs the JOSM plugins **utilsplugin2** and **reltoolbox**.

1. Download the `.jar` file from the [releases page](https://github.com/ursus-lv/JOSM-Missing-Tools/releases), or [build it yourself](#-building-from-source).
2. Copy it to the JOSM plugins folder:
   - Windows: `%APPDATA%\JOSM\plugins`
   - Linux: `~/.local/share/JOSM/plugins`
   - macOS: `~/Library/JOSM/plugins`
3. Restart JOSM and enable the plugin in **Preferences → Plugins**.

The plugin is not in the JOSM plugin list yet.

---

## 🔧 Building from source

Requires JDK 21.

| Command | What it does |
|---|---|
| `./gradlew build` | Runs the tests and builds the plugin |
| `./gradlew runJosm` | Starts a separate, clean JOSM with the plugin |
| `./gradlew test` | Runs only the tests |

The finished plugin is `build/dist/JOSM Missing Tools.jar`.

### Tests

The tests run the real cut code on small generated maps, without opening a JOSM window. They cover Cut Polygon only, not Unlink Polygon or mouse handling:

- [`CutPolygonActionTest`](src/test/java/org/openstreetmap/josm/plugins/missingtools/actions/CutPolygonActionTest.java): complete cuts, undo and the checks on Shift + X
- [`RoutingGraphTest`](src/test/java/org/openstreetmap/josm/plugins/missingtools/utils/RoutingGraphTest.java): finding the cut path

To test against another JOSM version, use for example `./gradlew test -PjosmVersion=19545`.

### Publishing a release

GitHub tests every push to `main` and every pull request. To publish a release, push a tag that starts with `v`. The tag message becomes the release notes:

```
git tag -a v1.2.0 -m "What changed"
git push origin v1.2.0
```

If the tests pass, [the workflow](.github/workflows/release.yml) builds the plugin and publishes it on the releases page.
