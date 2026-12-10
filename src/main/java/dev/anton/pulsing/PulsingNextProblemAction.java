package dev.anton.pulsing;

import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.ScrollType;
import org.jetbrains.annotations.NotNull;

/**
 * Jumps to the next problem of one severity in the current editor and restarts
 * the flash on it. Subclasses only fix the severity. The actual key combinations
 * come from the plugin settings and are bound per editor; the actions are also
 * visible in <b>Settings | Keymap</b>, but have no default shortcuts there.
 */
public abstract class PulsingNextProblemAction extends AnAction {

    private final HighlightSeverity severity;

    protected PulsingNextProblemAction(@NotNull String text, @NotNull HighlightSeverity severity) {
        super(text);
        this.severity = severity;
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.EDT;
    }

    @Override
    public void update(@NotNull AnActionEvent event) {
        Editor editor = event.getData(CommonDataKeys.EDITOR);
        EditorPulse pulse = editor == null ? null : PulsingService.getInstance().getPulse(editor);
        boolean hasTarget = pulse != null
                && pulse.getNextProblemOffset(severity, editor.getCaretModel().getOffset()) >= 0;
        event.getPresentation().setEnabled(hasTarget);
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent event) {
        Editor editor = event.getData(CommonDataKeys.EDITOR);
        if (editor == null) {
            return;
        }

        EditorPulse pulse = PulsingService.getInstance().getPulse(editor);
        if (pulse == null) {
            return;
        }

        int offset = pulse.getNextProblemOffset(severity, editor.getCaretModel().getOffset());
        if (offset < 0) {
            return;
        }
        offset = Math.max(0, Math.min(offset, editor.getDocument().getTextLength()));

        editor.getCaretModel().removeSecondaryCarets();
        editor.getCaretModel().moveToOffset(offset);
        editor.getSelectionModel().removeSelection();
        editor.getScrollingModel().scrollToCaret(ScrollType.CENTER);
        editor.getContentComponent().requestFocusInWindow();

        pulse.flashProblemAt(offset, severity);
    }
}
