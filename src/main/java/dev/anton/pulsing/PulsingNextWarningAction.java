package dev.anton.pulsing;

import com.intellij.lang.annotation.HighlightSeverity;

/** Jump to the next warning in the current file. Default shortcut: Shift+Alt+W. */
public final class PulsingNextWarningAction extends PulsingNextProblemAction {

    public static final String ID = "dev.anton.pulsing.nextWarning";

    public PulsingNextWarningAction() {
        super("Pulsing: Next Warning", HighlightSeverity.WARNING);
    }
}
