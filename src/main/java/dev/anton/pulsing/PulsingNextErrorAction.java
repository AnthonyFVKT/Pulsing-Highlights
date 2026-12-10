package dev.anton.pulsing;

import com.intellij.lang.annotation.HighlightSeverity;

/** Jump to the next error in the current file. Default shortcut: Shift+Alt+E. */
public final class PulsingNextErrorAction extends PulsingNextProblemAction {

    public static final String ID = "dev.anton.pulsing.nextError";

    public PulsingNextErrorAction() {
        super("Pulsing: Next Error", HighlightSeverity.ERROR);
    }
}
