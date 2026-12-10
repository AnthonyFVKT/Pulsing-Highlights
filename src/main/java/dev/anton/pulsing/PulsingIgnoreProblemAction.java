package dev.anton.pulsing;

import com.intellij.codeInsight.daemon.impl.DaemonCodeAnalyzerEx;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Alt+Enter action on a pulsing problem: adds its signature to the ignore list,
 * so the plugin stops pulsing it (and stops navigating to it).
 */
public final class PulsingIgnoreProblemAction implements IntentionAction {

    @Override
    public @NotNull String getText() {
        return "Pulsing Highlights: Ignore this problem";
    }

    @Override
    public @NotNull String getFamilyName() {
        return "Pulsing Highlights";
    }

    @Override
    public boolean isAvailable(@NotNull Project project, @Nullable Editor editor, @Nullable PsiFile file) {
        return !project.isDisposed() && findProblem(project, editor) != null;
    }

    @Override
    public void invoke(@NotNull Project project, @Nullable Editor editor, @Nullable PsiFile file) {
        HighlightInfo info = findProblem(project, editor);
        if (info == null) {
            return;
        }

        PulsingSettings.getInstance().getState().ignore(EditorPulse.problemKey(info));
        PulsingService.getInstance().refreshProblems();
    }

    @Override
    public boolean startInWriteAction() {
        return false;
    }

    @Nullable
    private static HighlightInfo findProblem(@NotNull Project project, @Nullable Editor editor) {
        if (editor == null || editor.isDisposed()) {
            return null;
        }

        Document document = editor.getDocument();
        int documentLength = document.getTextLength();
        int caretOffset = editor.getCaretModel().getOffset();
        PulsingSettings.State settings = PulsingSettings.getInstance().getState();

        HighlightInfo[] best = {null};
        int[] bestLength = {Integer.MAX_VALUE};

        ApplicationManager.getApplication().runReadAction(() -> {
            DaemonCodeAnalyzerEx.processHighlights(
                    document, project, null, 0, documentLength, info -> {
                        if (!EditorPulse.isPulsingSeverity(settings, info.getSeverity())) {
                            return true;
                        }

                        int start = info.getActualStartOffset();
                        int end = info.getActualEndOffset();
                        if (start < 0 || end <= start) {
                            return true;
                        }
                        // File-level annotations are not pulsed and cannot be ignored meaningfully.
                        if (start == 0 && end >= documentLength) {
                            return true;
                        }
                        if (caretOffset < start || caretOffset > end) {
                            return true;
                        }
                        if (settings.isIgnored(EditorPulse.problemKey(info))) {
                            return true;
                        }

                        int length = end - start;
                        if (length < bestLength[0]) {
                            best[0] = info;
                            bestLength[0] = length;
                        }
                        return true;
                    });
        });

        return best[0];
    }
}
