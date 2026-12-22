package org.openstreetmap.josm.plugins.missingtools;

import static org.openstreetmap.josm.tools.I18n.tr;

import java.awt.GridBagLayout;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;

import org.openstreetmap.josm.gui.preferences.DefaultTabPreferenceSetting;
import org.openstreetmap.josm.gui.preferences.PreferenceTabbedPane;
import org.openstreetmap.josm.plugins.missingtools.utils.WayType;
import org.openstreetmap.josm.tools.GBC;

/** Preferences tab of the plugin: the way types that a cut path may use. */
public class MissingToolsPreferenceSetting extends DefaultTabPreferenceSetting {

    private final Map<String, JCheckBox> wayTypes = new LinkedHashMap<>();

    /** Creates the tab. JOSM loads the icon from {@code images/preferences}. */
    public MissingToolsPreferenceSetting() {
        super("MissingTools", tr("Missing Tools"), tr("Settings of the Missing Tools plugin."));
    }

    @Override
    public void addGui(PreferenceTabbedPane gui) {
        createPreferenceTabWithScrollPane(gui, createPanel());
    }

    JPanel createPanel() {
        JPanel wayTypePanel = new JPanel(new GridBagLayout());
        wayTypePanel.setBorder(BorderFactory.createTitledBorder(tr("Polygon Cut")));
        wayTypePanel.add(new JLabel(tr("Ways that the cut path may use:")), GBC.eol().insets(5, 5, 5, 5));
        wayTypes.clear();
        for (String option : WayType.getOptions()) {
            JCheckBox checkBox = new JCheckBox(WayType.getLabel(option), WayType.isEnabled(option));
            wayTypes.put(option, checkBox);
            wayTypePanel.add(checkBox, GBC.eol().insets(15, 0, 5, 0));
        }

        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));
        panel.add(wayTypePanel, GBC.eol().fill(GBC.HORIZONTAL));
        panel.add(GBC.glue(0, 0), GBC.eol().fill(GBC.BOTH));
        return panel;
    }

    JCheckBox getCheckBox(String option) {
        return wayTypes.get(option);
    }

    @Override
    public boolean ok() {
        wayTypes.forEach((option, checkBox) -> WayType.setEnabled(option, checkBox.isSelected()));
        return false; // no restart needed
    }
}
