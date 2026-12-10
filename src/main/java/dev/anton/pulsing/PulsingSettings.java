package dev.anton.pulsing;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.lang.annotation.HighlightSeverity;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.KeyStroke;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Application-wide settings of the plugin.
 *
 * <p>Kept deliberately as a plain bean with public fields so that the
 * IntelliJ XML serializer can persist it without extra annotations.</p>
 */
@State(name = "PulsingHighlightsSettings", storages = @Storage("pulsing-highlights.xml"))
public final class PulsingSettings implements PersistentStateComponent<PulsingSettings.State> {

    public static final class State {
        /** Master switch. */
        public boolean enabled = true;

        /** Pulse warnings too. */
        public boolean includeWarnings = true;

        /** Pulse weak warnings too. */
        public boolean includeWeakWarnings = false;

        /** Pulse the whole line instead of only the erroneous range. */
        public boolean wholeLine = true;

        /** Extra fast flashing for ~1.5 s after a problem appears. */
        public boolean flashOnNewError = true;

        /** Draw a colored frame around the editor based on the worst problem in the file. */
        public boolean borderEnabled = true;

        /** Frame width in pixels. */
        public int borderWidth = 2;

        /** Error color, 0xRRGGBB. Field name kept for backwards compatibility. */
        public int colorRgb = 0xFF3B30;

        /** Warning color, 0xRRGGBB. */
        public int warningColorRgb = 0xFFC107;

        /** Weak warning color, 0xRRGGBB. */
        public int weakWarningColorRgb = 0xB58900;

        /** Maximum background opacity, 0..255. */
        public int maxAlpha = 96;

        /** Breathing period in milliseconds. */
        public int periodMs = 1400;

        /** Keystroke for "next error" in {@link java.awt.event.KeyEvent} notation; empty disables it. */
        public String nextErrorShortcut = "shift alt E";

        /** Keystroke for "next warning" in {@link java.awt.event.KeyEvent} notation; empty disables it. */
        public String nextWarningShortcut = "shift alt W";

        /** Ignored problem signatures in the {@link PulsingSettings#problemKey} format. */
        public String[] ignoredProblems = new String[0];

        private transient String[] ignoredCacheSource;
        private transient Set<String> ignoredCache;

        /** Whether the given problem signature was added to the ignore list. */
        public boolean isIgnored(@NotNull String key) {
            if (ignoredProblems == null || ignoredProblems.length == 0 || key.isEmpty()) {
                return false;
            }
            if (ignoredCache == null || ignoredCacheSource != ignoredProblems) {
                ignoredCacheSource = ignoredProblems;
                ignoredCache = new HashSet<>(Arrays.asList(ignoredProblems));
            }
            return ignoredCache.contains(key);
        }

        /** Adds a problem signature to the ignore list; no-op when it is already there. */
        public void ignore(@NotNull String key) {
            if (key.isEmpty() || isIgnored(key)) {
                return;
            }
            int count = ignoredProblems == null ? 0 : ignoredProblems.length;
            String[] next = new String[count + 1];
            if (count > 0) {
                System.arraycopy(ignoredProblems, 0, next, 0, count);
            }
            next[count] = key;
            ignoredProblems = next;
        }

        /** Removes all ignored problems. */
        public void clearIgnored() {
            ignoredProblems = new String[0];
        }
    }

    private State state = new State();

    public static PulsingSettings getInstance() {
        return ApplicationManager.getApplication().getService(PulsingSettings.class);
    }

    /** Parses a shortcut stored in the settings; {@code null} when it is empty or invalid. */
    public static @Nullable KeyStroke parseShortcut(@Nullable String shortcut) {
        if (shortcut == null || shortcut.isBlank()) {
            return null;
        }
        return KeyStroke.getKeyStroke(shortcut);
    }

    /** Serializes a shortcut for persistence; an empty string means "not set". */
    public static @NotNull String shortcutToString(@Nullable KeyStroke keyStroke) {
        return keyStroke == null ? "" : keyStroke.toString();
    }

    /** Stable signature of a problem, used by the ignore list. */
    public static @NotNull String problemKey(@NotNull HighlightSeverity severity,
                                             @Nullable String toolId,
                                             @Nullable String description) {
        String tool = toolId == null ? "" : toolId.trim();
        String text = description == null ? "" : description.replace('\r', ' ').replace('\n', ' ').trim();
        return severity.getName() + "|" + tool + "|" + text;
    }

    @Override
    public @NotNull State getState() {
        return state;
    }

    @Override
    public void loadState(@NotNull State state) {
        this.state = state;
    }
}
