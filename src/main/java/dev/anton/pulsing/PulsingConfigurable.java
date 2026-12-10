package dev.anton.pulsing;

import com.intellij.openapi.options.SearchableConfigurable;
import com.intellij.ui.ColorPanel;
import com.intellij.util.ui.FormBuilder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.JTextArea;
import javax.swing.SpinnerNumberModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.util.Objects;

/**
 * Settings | Editor | Error Pulse.
 */
public final class PulsingConfigurable implements SearchableConfigurable {

    private JCheckBox enabledCheckBox;
    private JCheckBox warningsCheckBox;
    private JCheckBox weakWarningsCheckBox;
    private JCheckBox wholeLineCheckBox;
    private JCheckBox flashCheckBox;
    private JCheckBox borderCheckBox;
    private JSpinner borderWidthSpinner;

    private ColorPanel errorColorPanel;
    private ColorPanel warningColorPanel;
    private ColorPanel weakWarningColorPanel;

    private JSlider alphaSlider;
    private JSpinner periodSpinner;
    private ShortcutField nextErrorShortcutField;
    private ShortcutField nextWarningShortcutField;
    private JTextArea ignoredProblemsArea;
    private JButton clearIgnoredButton;
    private boolean clearIgnored;
    private JPanel panel;

    @Override
    public @NotNull String getId() {
        return "dev.anton.pulsing.settings";
    }

    @Override
    public String getDisplayName() {
        return "Pulsing Highlights";
    }

    @Override
    public @Nullable JComponent createComponent() {
        enabledCheckBox = new JCheckBox("Enable animated error pulse");
        warningsCheckBox = new JCheckBox("Pulse warnings (yellow)");
        weakWarningsCheckBox = new JCheckBox("Pulse weak warnings");
        wholeLineCheckBox = new JCheckBox("Pulse the whole line (more visible)");
        flashCheckBox = new JCheckBox("Flash brightly for ~1.5 s when a problem appears");
        borderCheckBox = new JCheckBox("Draw a colored frame around the editor (worst problem in the file)");
        borderWidthSpinner = new JSpinner(new SpinnerNumberModel(2, 1, 8, 1));

        errorColorPanel = new ColorPanel();
        warningColorPanel = new ColorPanel();
        weakWarningColorPanel = new ColorPanel();

        alphaSlider = new JSlider(8, 220, 96);
        alphaSlider.setMajorTickSpacing(53);
        alphaSlider.setPaintTicks(true);
        periodSpinner = new JSpinner(new SpinnerNumberModel(1400, 300, 6000, 100));
        nextErrorShortcutField = new ShortcutField();
        nextWarningShortcutField = new ShortcutField();

        ignoredProblemsArea = new JTextArea(4, 40);
        ignoredProblemsArea.setEditable(false);
        ignoredProblemsArea.setLineWrap(true);
        ignoredProblemsArea.setWrapStyleWord(true);
        JScrollPane ignoredProblemsScroll = new JScrollPane(ignoredProblemsArea);

        clearIgnoredButton = new JButton("Clear ignored problems");
        clearIgnoredButton.addActionListener(event -> {
            ignoredProblemsArea.setText("(none)");
            clearIgnored = true;
            clearIgnoredButton.setEnabled(false);
        });

        JLabel alphaHint = new JLabel("(0 = invisible, 255 = opaque)");

        panel = FormBuilder.createFormBuilder()
                .addComponent(enabledCheckBox)
                .addComponent(warningsCheckBox)
                .addComponent(weakWarningsCheckBox)
                .addComponent(wholeLineCheckBox)
                .addComponent(flashCheckBox)
                .addComponent(borderCheckBox)
                .addLabeledComponent("Frame width, px:", borderWidthSpinner)
                .addLabeledComponent("Error color:", errorColorPanel)
                .addLabeledComponent("Warning color:", warningColorPanel)
                .addLabeledComponent("Weak warning color:", weakWarningColorPanel)
                .addLabeledComponent("Maximum opacity:", alphaSlider)
                .addComponent(alphaHint)
                .addLabeledComponent("Pulse period, ms:", periodSpinner)
                .addSeparator()
                .addLabeledComponent("Next error:", nextErrorShortcutField)
                .addLabeledComponent("Next warning:", nextWarningShortcutField)
                .addComponent(new JLabel("Click a field and press a key combination; Esc clears it."))
                .addSeparator()
                .addComponent(new JLabel("Ignored problems (Alt+Enter on a problem to add it):"))
                .addComponent(ignoredProblemsScroll)
                .addComponent(clearIgnoredButton)
                .addComponentFillVertically(new JPanel(new BorderLayout()), 0)
                .getPanel();

        reset();
        return panel;
    }

    @Override
    public boolean isModified() {
        PulsingSettings.State state = PulsingSettings.getInstance().getState();

        if (enabledCheckBox.isSelected() != state.enabled) {
            return true;
        }
        if (warningsCheckBox.isSelected() != state.includeWarnings) {
            return true;
        }
        if (weakWarningsCheckBox.isSelected() != state.includeWeakWarnings) {
            return true;
        }
        if (wholeLineCheckBox.isSelected() != state.wholeLine) {
            return true;
        }
        if (flashCheckBox.isSelected() != state.flashOnNewError) {
            return true;
        }
        if (borderCheckBox.isSelected() != state.borderEnabled) {
            return true;
        }
        if (((Number) borderWidthSpinner.getValue()).intValue() != state.borderWidth) {
            return true;
        }
        if (colorChanged(errorColorPanel, state.colorRgb)
                || colorChanged(warningColorPanel, state.warningColorRgb)
                || colorChanged(weakWarningColorPanel, state.weakWarningColorRgb)) {
            return true;
        }
        if (alphaSlider.getValue() != state.maxAlpha) {
            return true;
        }
        if (shortcutChanged(nextErrorShortcutField, state.nextErrorShortcut)
                || shortcutChanged(nextWarningShortcutField, state.nextWarningShortcut)) {
            return true;
        }
        if (clearIgnored && state.ignoredProblems != null && state.ignoredProblems.length > 0) {
            return true;
        }

        return ((Number) periodSpinner.getValue()).intValue() != state.periodMs;
    }

    private static String formatIgnored(String[] ignored) {
        if (ignored == null || ignored.length == 0) {
            return "(none)";
        }

        StringBuilder text = new StringBuilder();
        for (String entry : ignored) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            if (text.length() > 0) {
                text.append('\n');
            }
            text.append(formatIgnoredEntry(entry));
        }
        return text.length() == 0 ? "(none)" : text.toString();
    }

    private static String formatIgnoredEntry(String entry) {
        String[] parts = entry.split("\\|", 3);
        if (parts.length < 3) {
            return entry;
        }

        String severity = switch (parts[0]) {
            case "ERROR" -> "Error";
            case "WARNING" -> "Warning";
            case "WEAK_WARNING" -> "Weak warning";
            default -> parts[0];
        };
        String tool = parts[1].isBlank() ? "" : " [" + parts[1] + "]";
        return severity + tool + ": " + parts[2];
    }

    private static boolean shortcutChanged(ShortcutField field, String stored) {
        return !Objects.equals(field.getKeyStroke(), PulsingSettings.parseShortcut(stored));
    }

    private static boolean colorChanged(ColorPanel panel, int stateRgb) {
        Color color = panel.getSelectedColor();
        return color != null && (color.getRGB() & 0xFFFFFF) != stateRgb;
    }

    @Override
    public void apply() {
        PulsingSettings.State state = PulsingSettings.getInstance().getState();

        state.enabled = enabledCheckBox.isSelected();
        state.includeWarnings = warningsCheckBox.isSelected();
        state.includeWeakWarnings = weakWarningsCheckBox.isSelected();
        state.wholeLine = wholeLineCheckBox.isSelected();
        state.flashOnNewError = flashCheckBox.isSelected();
        state.borderEnabled = borderCheckBox.isSelected();
        state.borderWidth = ((Number) borderWidthSpinner.getValue()).intValue();

        state.colorRgb = selectedRgb(errorColorPanel, state.colorRgb);
        state.warningColorRgb = selectedRgb(warningColorPanel, state.warningColorRgb);
        state.weakWarningColorRgb = selectedRgb(weakWarningColorPanel, state.weakWarningColorRgb);

        state.maxAlpha = alphaSlider.getValue();
        state.periodMs = ((Number) periodSpinner.getValue()).intValue();

        state.nextErrorShortcut = PulsingSettings.shortcutToString(nextErrorShortcutField.getKeyStroke());
        state.nextWarningShortcut = PulsingSettings.shortcutToString(nextWarningShortcutField.getKeyStroke());

        if (clearIgnored) {
            state.clearIgnored();
            clearIgnored = false;
        }

        PulsingService.getInstance().refreshAll();
    }

    private static int selectedRgb(ColorPanel panel, int fallback) {
        Color color = panel.getSelectedColor();
        return color != null ? color.getRGB() & 0xFFFFFF : fallback;
    }

    @Override
    public void reset() {
        PulsingSettings.State state = PulsingSettings.getInstance().getState();

        enabledCheckBox.setSelected(state.enabled);
        warningsCheckBox.setSelected(state.includeWarnings);
        weakWarningsCheckBox.setSelected(state.includeWeakWarnings);
        wholeLineCheckBox.setSelected(state.wholeLine);
        flashCheckBox.setSelected(state.flashOnNewError);
        borderCheckBox.setSelected(state.borderEnabled);
        borderWidthSpinner.setValue(state.borderWidth);

        errorColorPanel.setSelectedColor(new Color(state.colorRgb));
        warningColorPanel.setSelectedColor(new Color(state.warningColorRgb));
        weakWarningColorPanel.setSelectedColor(new Color(state.weakWarningColorRgb));

        alphaSlider.setValue(state.maxAlpha);
        periodSpinner.setValue(state.periodMs);

        nextErrorShortcutField.setKeyStroke(PulsingSettings.parseShortcut(state.nextErrorShortcut));
        nextWarningShortcutField.setKeyStroke(PulsingSettings.parseShortcut(state.nextWarningShortcut));

        clearIgnored = false;
        ignoredProblemsArea.setText(formatIgnored(state.ignoredProblems));
        ignoredProblemsArea.setCaretPosition(0);
        clearIgnoredButton.setEnabled(state.ignoredProblems != null && state.ignoredProblems.length > 0);
    }

    @Override
    public void disposeUIResources() {
        enabledCheckBox = null;
        warningsCheckBox = null;
        weakWarningsCheckBox = null;
        wholeLineCheckBox = null;
        flashCheckBox = null;
        borderCheckBox = null;
        borderWidthSpinner = null;
        errorColorPanel = null;
        warningColorPanel = null;
        weakWarningColorPanel = null;
        alphaSlider = null;
        periodSpinner = null;
        nextErrorShortcutField = null;
        nextWarningShortcutField = null;
        ignoredProblemsArea = null;
        clearIgnoredButton = null;
        clearIgnored = false;
        panel = null;
    }
}
