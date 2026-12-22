package org.openstreetmap.josm.plugins.missingtools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;
import org.openstreetmap.josm.plugins.missingtools.utils.WayType;
import org.openstreetmap.josm.spi.preferences.Config;
import org.openstreetmap.josm.spi.preferences.MemoryPreferences;
import org.openstreetmap.josm.tools.ImageProvider.ImageSizes;

class MissingToolsPreferenceSettingTest {

    @TempDir(cleanup = CleanupMode.NEVER)
    static File josmHome;

    @BeforeEach
    void initJosm() {
        TestMap.initJosm(josmHome);
        // Back to the defaults
        WayType.getOptions().forEach(option -> WayType.setEnabled(option, !WayType.HIGHWAY_TRACK.equals(option)));
    }

    @Test
    void onlyTracksAreOffByDefault() {
        Config.setPreferencesInstance(new MemoryPreferences());

        assertEquals("highway=track", WayType.describeDisabled());
    }

    @Test
    void uncheckedTypesAreTurnedOffAndRemembered() {
        MissingToolsPreferenceSetting setting = new MissingToolsPreferenceSetting();
        setting.createPanel();
        WayType.getOptions().forEach(option -> assertEquals(!WayType.HIGHWAY_TRACK.equals(option),
                setting.getCheckBox(option).isSelected(), option));

        setting.getCheckBox(WayType.HIGHWAY_TRACK).setSelected(true);
        setting.getCheckBox("power").setSelected(false);
        setting.getCheckBox(WayType.UNTAGGED).setSelected(false);
        assertTrue(WayType.isEnabled("power"), "nothing changes before OK");
        assertFalse(setting.ok(), "no restart needed");

        assertFalse(WayType.isEnabled("power"));
        assertFalse(WayType.isEnabled(WayType.UNTAGGED));
        assertTrue(WayType.isEnabled(WayType.HIGHWAY_TRACK));
        assertEquals("power, untagged ways", WayType.describeDisabled());

        MissingToolsPreferenceSetting reopened = new MissingToolsPreferenceSetting();
        reopened.createPanel();
        assertFalse(reopened.getCheckBox("power").isSelected());
        assertTrue(reopened.getCheckBox(WayType.HIGHWAY_TRACK).isSelected());
    }

    @Test
    void tabHasAnIcon() {
        assertNotNull(new MissingToolsPreferenceSetting().getIcon(ImageSizes.SETTINGS_TAB));
    }
}
