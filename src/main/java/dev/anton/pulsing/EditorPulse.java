package dev.anton.pulsing;

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.codeInsight.daemon.impl.DaemonCodeAnalyzerEx;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.CustomShortcutSet;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.editor.ex.MarkupModelEx;
import com.intellij.openapi.editor.ex.RangeHighlighterEx;
import com.intellij.openapi.editor.impl.event.MarkupModelListener;
import com.intellij.openapi.editor.markup.HighlighterLayer;
import com.intellij.openapi.editor.markup.HighlighterTargetArea;
import com.intellij.openapi.editor.markup.RangeHighlighter;
import com.intellij.openapi.editor.markup.TextAttributes;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.TextEditor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.util.messages.MessageBusConnection;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.Timer;
import javax.swing.border.Border;
import java.awt.Color;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.FocusListener;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Animates error highlighting for a single editor.
 *
 * <p>Every {@link #TICK_MS} ms a Swing timer (EDT) updates the translucent
 * background of our highlighter according to an eased sine wave. The timer runs
 * only while the editor has focus: background tabs, unfocused splits and the IDE
 * window itself when another application is active are not scanned at all. The
 * last known problems stay painted as a calm static tint until the editor is
 * activated again.</p>
 *
 * <p>Rescans are event-driven: additions to the document markup model, daemon
 * completion and debounced document edits all just set a flag; the actual scan
 * happens on the next timer tick. While the editor is inactive its timer is
 * stopped entirely, so nothing is scanned until the user activates it again.</p>
 *
 * <p>Document edits also shift the cached ranges: our highlighters are range
 * markers, so the platform moves them automatically. We mirror their new
 * offsets right away, otherwise the next rescan would treat every problem
 * below an edit as a brand new one and flash it again.</p>
 *
 * <p>Important: identifier-usages highlighting ("element under caret") uses a
 * synthetic severity {@code ERROR + 1}, which is greater than {@link HighlightSeverity#ERROR}.
 * A naive {@code severity >= ERROR} check would therefore pulse every occurrence
 * of the symbol under the caret. That is why only exact severities are accepted.</p>
 */
public final class EditorPulse implements Disposable {

    private static final int TICK_MS = 16;
    /** Quiet period after the last edit or markup change before a rescan is run. */
    private static final long SETTLE_MS = 300;
    private static final long FLASH_MS = 1500;
    /** Short ease-in so a new problem does not pop at full opacity immediately. */
    private static final long FLASH_ATTACK_MS = 140;
    /** One gentle flash pulse; long enough to stay smooth at 60 fps. */
    private static final double FLASH_PULSE_MS = 500.0;
    /** Smoothly blends from the calm inactive tint back into the animation after focus gain. */
    private static final long RESUME_BLEND_MS = 200;
    /** Problems fade out instead of disappearing abruptly when they are fixed. */
    private static final long FADE_OUT_MS = 240;
    private static final int MAX_RANGES = 3000;
    // Draw above everything the daemon/other plugins produce, so the pulse is always visible.
    private static final int LAYER = HighlighterLayer.LAST - 1;

    private static final int ERROR_VALUE = HighlightSeverity.ERROR.myVal;
    private static final int WARNING_VALUE = HighlightSeverity.WARNING.myVal;
    private static final int WEAK_WARNING_VALUE = HighlightSeverity.WEAK_WARNING.myVal;

    private static final Logger LOG = Logger.getInstance(EditorPulse.class);

    private final Editor editor;
    private final Document document;
    private final Timer timer;
    private final DocumentListener documentListener;
    private final FocusListener focusListener;
    private final Disposable subscriptionsDisposable = Disposer.newDisposable("Pulsing Highlights document subscriptions");
    @Nullable
    private final MessageBusConnection daemonConnection;
    private final Map<Long, PulseItem> active = new HashMap<>();
    /** Problems that disappeared and are currently fading out. */
    private final Map<Long, PulseItem> fading = new HashMap<>();

    /** Set when the daemon has applied a new set of highlights (or on startup/settings change). */
    private volatile boolean rescanNeeded = true;
    /** When non-zero, a rescan is scheduled {@link #SETTLE_MS} after this timestamp. */
    private volatile long settleAt = 0L;
    /** EDT-only: when the editor regained focus, used to blend from the calm tint into the pulse. */
    private long resumedAt = 0L;

    /** Sorted start offsets of problems, split by severity: errors, warnings, weak warnings. */
    private volatile int[][] problemStartsBySeverity = new int[3][0];
    @Nullable
    private Disposable shortcutBindingsDisposable;

    @Nullable
    private Border originalBorder;
    private boolean borderInstalled;
    private boolean borderFailed;
    private int installedBorderWidth = -1;
    private int installedBorderRgb = Integer.MIN_VALUE;

    private static final class PulseItem {
        int start;
        int end;
        long birth;
        final int severityValue;
        @Nullable
        RangeHighlighterEx highlighter;

        int alpha;
        /** Timestamp when the problem disappeared, or 0 while it is still present. */
        long fadingSince;
        int fadeFromAlpha;

        PulseItem(int start, int end, long birth, int severityValue) {
            this.start = start;
            this.end = end;
            this.birth = birth;
            this.severityValue = severityValue;
        }
    }

    public EditorPulse(Editor editor) {
        this.editor = editor;
        this.document = editor.getDocument();
        this.documentListener = new DocumentListener() {
            @Override
            public void documentChanged(@NotNull DocumentEvent event) {
                onDocumentChanged();
            }
        };
        this.document.addDocumentListener(documentListener, subscriptionsDisposable);
        this.focusListener = new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent event) {
                resume();
            }

            @Override
            public void focusLost(FocusEvent event) {
                suspend();
            }
        };
        editor.getContentComponent().addFocusListener(focusListener);
        subscribeToDocumentMarkup();
        this.daemonConnection = subscribeToDaemon();
        this.timer = new Timer(TICK_MS, e -> tick());
        this.timer.setRepeats(true);
        registerShortcuts();
        if (editor.getContentComponent().hasFocus()) {
            resume();
        }
    }

    /**
     * Binds the shortcuts from the plugin settings to this editor's component.
     * Component-scoped bindings work only while the editor has focus, so they do
     * not need a keymap scheme and can be changed on the plugin settings page.
     */
    private void registerShortcuts() {
        if (shortcutBindingsDisposable != null) {
            Disposer.dispose(shortcutBindingsDisposable);
        }
        shortcutBindingsDisposable = Disposer.newDisposable("Pulsing Highlights shortcut bindings");

        PulsingSettings.State settings = PulsingSettings.getInstance().getState();
        registerShortcut(PulsingNextErrorAction.ID, settings.nextErrorShortcut);
        registerShortcut(PulsingNextWarningAction.ID, settings.nextWarningShortcut);
    }

    private void registerShortcut(String actionId, @Nullable String shortcut) {
        KeyStroke keyStroke = PulsingSettings.parseShortcut(shortcut);
        if (keyStroke == null || editor.isDisposed() || shortcutBindingsDisposable == null) {
            return;
        }

        AnAction action = ActionManager.getInstance().getAction(actionId);
        if (action == null) {
            return;
        }
        action.registerCustomShortcutSet(
                new CustomShortcutSet(keyStroke), editor.getContentComponent(), shortcutBindingsDisposable);
    }

    /**
     * Starts animation and scanning when the editor becomes active. The document
     * could have changed while the editor was inactive, so the first tick rescans.
     */
    private void resume() {
        if (editor.isDisposed() || timer.isRunning()) {
            return;
        }
        if (!PulsingSettings.getInstance().getState().enabled) {
            return;
        }
        rescanNeeded = true;
        resumedAt = System.currentTimeMillis();
        timer.start();
    }

    /**
     * Stops all work while the editor is not active: the timer does not tick, no
     * daemon events are processed and no rescans are run. The last known problems
     * stay visible as a calm static tint instead of freezing mid-pulse.
     */
    private void suspend() {
        timer.stop();
        resumedAt = 0L;
        if (editor.isDisposed()) {
            return;
        }

        // The frame belongs to the active editor only; the tint below stays.
        JScrollPane scrollPane = editor instanceof EditorEx ex ? ex.getScrollPane() : null;
        if (scrollPane != null) {
            restoreBorder(scrollPane);
        }

        if (active.isEmpty()) {
            clearFading();
            return;
        }

        PulsingSettings.State settings = PulsingSettings.getInstance().getState();
        int calm = calmAlpha(settings);
        for (PulseItem item : active.values()) {
            item.alpha = calm;
            RangeHighlighterEx highlighter = item.highlighter;
            if (highlighter != null && highlighter.isValid()) {
                highlighter.setTextAttributes(attributes(colorFor(settings, item.severityValue), calm));
            }
        }
        clearFading();
    }

    /**
     * Subscribes to the document markup model, where the daemon stores its highlighters.
     *
     * <p>This is the earliest and most reliable rescan trigger: highlights are added
     * there directly, so the analysis results are noticed even when the daemon's
     * completion event was missed (typical for the very first project load).</p>
     */
    private void subscribeToDocumentMarkup() {
        if (!(editor instanceof EditorEx ex)) {
            return;
        }

        MarkupModelEx markupModel = ex.getFilteredDocumentMarkupModel();
        markupModel.addMarkupModelListener(subscriptionsDisposable, new MarkupModelListener() {
            @Override
            public void afterAdded(@NotNull RangeHighlighterEx highlighter) {
                // Ignore our own markers in case a platform version keeps them in the same model.
                // Removals are deliberately not tracked: the daemon removes old highlighters at the
                // start of every analysis run and notification about that would cause a partial rescan.
                // A real removal (fixed problem) always ends with daemonFinished.
                if (highlighter.getLayer() != LAYER) {
                    settleAt = System.currentTimeMillis();
                }
            }
        });
    }

    /**
     * Subscribes to the project daemon events. {@link DaemonCodeAnalyzer.DaemonListener#daemonFinished(Collection)}
     * may be called on a background thread, so the callback only flips a flag;
     * the actual rescan happens on EDT in {@link #tick()}.
     */
    @Nullable
    private MessageBusConnection subscribeToDaemon() {
        Project project = editor.getProject();
        if (project == null || project.isDisposed()) {
            return null;
        }

        MessageBusConnection connection = project.getMessageBus().connect();
        connection.subscribe(DaemonCodeAnalyzer.DAEMON_EVENT_TOPIC, new DaemonCodeAnalyzer.DaemonListener() {
            @Override
            public void daemonFinished(@NotNull Collection<? extends FileEditor> fileEditors) {
                // An empty list means "unknown files", so rescan to stay on the safe side.
                if (fileEditors.isEmpty() || affectsThisDocument(fileEditors)) {
                    rescanNeeded = true;
                }
            }
        });
        return connection;
    }

    private boolean affectsThisDocument(Collection<? extends FileEditor> fileEditors) {
        for (FileEditor fileEditor : fileEditors) {
            if (fileEditor instanceof TextEditor textEditor
                    && textEditor.getEditor().getDocument() == document) {
                return true;
            }
        }
        return false;
    }

    /**
     * A document edit does not rescan immediately: the daemon will report when the
     * new highlights are ready. But range markers already moved with the text, and
     * our bookkeeping has to follow them, otherwise the upcoming rescan would see
     * "different" ranges and flash all shifted problems again.
     */
    private void onDocumentChanged() {
        settleAt = System.currentTimeMillis();

        Application application = ApplicationManager.getApplication();
        if (application.isDispatchThread()) {
            syncActiveRanges();
        }
        else if (!application.isDisposed()) {
            application.invokeLater(() -> {
                if (!editor.isDisposed()) {
                    syncActiveRanges();
                }
            });
        }
    }

    /** Re-keys the active items using the offsets the platform applied to their highlighters. */
    private void syncActiveRanges() {
        if (active.isEmpty() && fading.isEmpty()) {
            return;
        }

        List<PulseItem> items = new ArrayList<>(active.values());
        active.clear();
        for (PulseItem item : items) {
            RangeHighlighterEx highlighter = item.highlighter;
            if (highlighter != null && highlighter.isValid()) {
                item.start = highlighter.getStartOffset();
                item.end = highlighter.getEndOffset();
            }

            if (item.start < 0 || item.end <= item.start) {
                removeHighlighter(item);
                continue;
            }

            PulseItem replaced = active.put(key(item.start, item.end), item);
            if (replaced != null && replaced != item) {
                // An edit made two problems collapse onto one range: keep one of them.
                removeHighlighter(replaced);
            }
        }

        for (PulseItem item : fading.values()) {
            RangeHighlighterEx highlighter = item.highlighter;
            if (highlighter != null && highlighter.isValid()) {
                item.start = highlighter.getStartOffset();
                item.end = highlighter.getEndOffset();
            }
        }
    }

    private void tick() {
        if (editor.isDisposed()) {
            dispose();
            return;
        }

        JComponent component = editor.getContentComponent();
        if (!component.isShowing()) {
            return;
        }

        PulsingSettings.State settings = PulsingSettings.getInstance().getState();
        if (!settings.enabled) {
            if (!active.isEmpty() || !fading.isEmpty()) {
                removeAll();
            }
            updateBorder(settings);
            return;
        }

        long now = System.currentTimeMillis();
        if (rescanNeeded || (settleAt != 0L && now - settleAt >= SETTLE_MS)) {
            // Clear the flags before scanning: an event arriving during the scan
            // must schedule one more pass, not be swallowed.
            rescanNeeded = false;
            settleAt = 0L;
            rescan(settings, now);
        }

        if (active.isEmpty() && fading.isEmpty()) {
            updateBorder(settings);
            return;
        }

        for (PulseItem item : active.values()) {
            RangeHighlighterEx highlighter = item.highlighter;
            if (highlighter == null || !highlighter.isValid()) {
                continue;
            }

            int alpha = alphaFor(settings, item, now);
            if (resumedAt != 0L) {
                long elapsed = now - resumedAt;
                if (elapsed >= RESUME_BLEND_MS) {
                    resumedAt = 0L;
                }
                else {
                    double progress = elapsed / (double) RESUME_BLEND_MS;
                    double ease = 0.5 - 0.5 * Math.cos(Math.PI * progress);
                    int calm = calmAlpha(settings);
                    alpha = (int) Math.round(calm + (alpha - calm) * ease);
                }
            }
            if (alpha != item.alpha) {
                item.alpha = alpha;
                highlighter.setTextAttributes(attributes(colorFor(settings, item.severityValue), alpha));
            }
        }
        tickFading(settings, now);

        updateBorder(settings);
    }

    /** Animates the problems that were fixed recently and removes them when they are gone. */
    private void tickFading(PulsingSettings.State settings, long now) {
        if (fading.isEmpty()) {
            return;
        }

        Iterator<Map.Entry<Long, PulseItem>> iterator = fading.entrySet().iterator();
        while (iterator.hasNext()) {
            PulseItem item = iterator.next().getValue();
            long age = now - item.fadingSince;
            if (age >= FADE_OUT_MS) {
                removeHighlighter(item);
                iterator.remove();
                continue;
            }

            double remaining = 0.5 + 0.5 * Math.cos(Math.PI * age / FADE_OUT_MS);
            int alpha = (int) Math.round(item.fadeFromAlpha * remaining);
            if (alpha != item.alpha) {
                item.alpha = alpha;
                RangeHighlighterEx highlighter = item.highlighter;
                if (highlighter != null && highlighter.isValid()) {
                    highlighter.setTextAttributes(attributes(colorFor(settings, item.severityValue), alpha));
                }
            }
        }
    }

    /**
     * Collects all errors of the document and reconciles our highlighters with them.
     *
     * <p>Since 2025.x daemon highlighters (annotations, inspections) live in the
     * <b>document</b> markup model, not in {@code editor.getMarkupModel()}. That is why
     * the editor model only contains a handful of editor-local highlighters. The supported
     * way to read document highlights is {@link DaemonCodeAnalyzerEx#processHighlights}.</p>
     */
    private void rescan(PulsingSettings.State settings, long now) {
        Project project = editor.getProject();
        if (project == null || project.isDisposed()) {
            return;
        }

        int docLength = document.getTextLength();
        Map<Long, PulseItem> found = new HashMap<>();
        Set<Integer> rejectedSeverities = new HashSet<>();
        List<List<Integer>> startsBySeverity = emptySeverityStarts();
        Set<Long> counted = new HashSet<>();
        int[] total = {0};

        ApplicationManager.getApplication().runReadAction(() -> {
            DaemonCodeAnalyzerEx.processHighlights(
                    document, project, null, 0, docLength, info -> {
                        total[0]++;
                        if (settings.isIgnored(problemKey(info))) {
                            return true;
                        }
                        collectProblemStart(counted, startsBySeverity, info, docLength);
                        if (!matches(settings, info.getSeverity())) {
                            if (rejectedSeverities.size() < 20) {
                                rejectedSeverities.add(info.getSeverity().myVal);
                            }
                            return true;
                        }
                        addRange(found, info, now, docLength);
                        return found.size() < MAX_RANGES;
                    });

            // Belt and braces: editor-local highlighters that are not stored in the document model.
            for (RangeHighlighter highlighter : editor.getMarkupModel().getAllHighlighters()) {
                if (!highlighter.isValid()) {
                    continue;
                }
                total[0]++;
                HighlightInfo info = HighlightInfo.fromRangeHighlighter(highlighter);
                if (info != null && !settings.isIgnored(problemKey(info))) {
                    collectProblemStart(counted, startsBySeverity, info, docLength);
                    if (matches(settings, info.getSeverity())) {
                        addRange(found, info, now, docLength);
                    }
                }
            }
        });

        if (LOG.isDebugEnabled()) {
            LOG.debug("Pulsing Highlights [" + document + "]: highlighters=" + total[0]
                    + ", pulsing=" + found.size() + ", rejected severities=" + rejectedSeverities);
        }

        publishProblemStarts(startsBySeverity);

        // A problem that came back while it was fading out must not be drawn twice.
        for (Long key : found.keySet()) {
            PulseItem faded = fading.remove(key);
            if (faded != null) {
                removeHighlighter(faded);
            }
        }

        List<Long> stale = new ArrayList<>();
        for (Long key : active.keySet()) {
            if (!found.containsKey(key)) {
                stale.add(key);
            }
        }
        for (Long key : stale) {
            PulseItem item = active.remove(key);
            if (item != null) {
                item.fadingSince = now;
                item.fadeFromAlpha = item.alpha;
                fading.put(key, item);
            }
        }

        for (PulseItem item : found.values()) {
            if (item.highlighter == null || !item.highlighter.isValid()) {
                item.highlighter = createHighlighter(item, settings);
            }
        }

        active.clear();
        active.putAll(found);
    }

    private void addRange(Map<Long, PulseItem> found, HighlightInfo info, long now, int docLength) {
        int start = info.getActualStartOffset();
        int end = info.getActualEndOffset();
        if (start < 0 || end <= start || found.size() >= MAX_RANGES) {
            return;
        }
        // File-level annotations use a fake highlighter spanning the whole document.
        if (start == 0 && end >= docLength) {
            return;
        }

        long key = key(start, end);
        PulseItem existing = active.get(key);
        found.put(key, existing != null ? existing : new PulseItem(start, end, now, info.getSeverity().myVal));
    }

    /**
     * Collects problem starts by severity for the navigation actions, independently
     * of which severities are pulsing. The {@code counted} set guards against the
     * same highlighter being reported by both the document and editor markup models.
     */
    private static void collectProblemStart(Set<Long> counted, List<List<Integer>> startsBySeverity,
                                            HighlightInfo info, int docLength) {
        int severity = info.getSeverity().myVal;
        int index = severityIndex(severity);
        if (index < 0) {
            return;
        }

        int start = info.getActualStartOffset();
        int end = info.getActualEndOffset();
        if (start < 0 || end <= start) {
            return;
        }
        if (start == 0 && end >= docLength) {
            return;
        }
        if (!counted.add(key(start, end) ^ ((long) severity << 1))) {
            return;
        }

        startsBySeverity.get(index).add(start);
    }

    private static List<List<Integer>> emptySeverityStarts() {
        return List.of(new ArrayList<Integer>(), new ArrayList<Integer>(), new ArrayList<Integer>());
    }

    private static int severityIndex(int severityValue) {
        if (severityValue == ERROR_VALUE) {
            return 0;
        }
        if (severityValue == WARNING_VALUE) {
            return 1;
        }
        if (severityValue == WEAK_WARNING_VALUE) {
            return 2;
        }
        return -1;
    }

    private void publishProblemStarts(List<List<Integer>> startsBySeverity) {
        int[][] perSeverity = new int[3][];
        for (int i = 0; i < 3; i++) {
            perSeverity[i] = toSortedUnique(startsBySeverity.get(i));
        }
        problemStartsBySeverity = perSeverity;
    }

    private static int[] toSortedUnique(List<Integer> values) {
        int[] sorted = new int[values.size()];
        for (int i = 0; i < sorted.length; i++) {
            sorted[i] = values.get(i);
        }
        Arrays.sort(sorted);

        int unique = 0;
        for (int i = 0; i < sorted.length; i++) {
            if (unique == 0 || sorted[unique - 1] != sorted[i]) {
                sorted[unique++] = sorted[i];
            }
        }
        return unique == 0 ? new int[0] : Arrays.copyOf(sorted, unique);
    }

    @Nullable
    private RangeHighlighterEx createHighlighter(PulseItem item, PulsingSettings.State settings) {
        HighlighterTargetArea targetArea = settings.wholeLine
                ? HighlighterTargetArea.LINES_IN_RANGE
                : HighlighterTargetArea.EXACT_RANGE;

        // A plain translucent background across the whole line/range, as before.
        TextAttributes attributes = attributes(colorFor(settings, item.severityValue), calmAlpha(settings));
        RangeHighlighter created = editor.getMarkupModel().addRangeHighlighter(
                item.start, item.end, LAYER, attributes, targetArea);

        if (created instanceof RangeHighlighterEx ex) {
            if (item.alpha <= 0) {
                item.alpha = calmAlpha(settings);
            }
            return ex;
        }

        // Should not happen with the standard MarkupModel implementation.
        editor.getMarkupModel().removeHighlighter(created);
        return null;
    }

    /**
     * Accepts real errors, warnings and weak warnings (the last two only if enabled)
     * and rejects everything else.
     *
     * <p>Exact values are used because the platform also creates highlighters with
     * severities higher than ERROR (e.g. {@code ELEMENT_UNDER_CARET} = ERROR + 1 for
     * identifier usages, brace matching, etc.). Those must never pulse.</p>
     */
    private static boolean matches(PulsingSettings.State settings, HighlightSeverity severity) {
        int value = severity.myVal;
        if (value == ERROR_VALUE) {
            return true;
        }
        if (value == WARNING_VALUE) {
            return settings.includeWarnings;
        }
        if (value == WEAK_WARNING_VALUE) {
            return settings.includeWeakWarnings;
        }
        return false;
    }

    private static int colorFor(PulsingSettings.State settings, int severityValue) {
        if (severityValue == WARNING_VALUE) {
            return settings.warningColorRgb;
        }
        if (severityValue == WEAK_WARNING_VALUE) {
            return settings.weakWarningColorRgb;
        }
        return settings.colorRgb;
    }

    /** Static opacity for inactive editors and for freshly created highlighters. */
    private static int calmAlpha(PulsingSettings.State settings) {
        return Math.max(8, (int) Math.round(settings.maxAlpha * 0.30));
    }

    /** Paints a frame around the editor in the color of the worst problem in the file. */
    private void updateBorder(PulsingSettings.State settings) {
        if (borderFailed) {
            return;
        }

        JScrollPane scrollPane = editor instanceof EditorEx ex ? ex.getScrollPane() : null;
        if (scrollPane == null) {
            return;
        }

        if (!settings.enabled || !settings.borderEnabled) {
            restoreBorder(scrollPane);
            return;
        }

        int width = Math.max(1, Math.min(8, settings.borderWidth));
        int worst = worstSeverityValue();
        int rgb = worst < 0 ? -1 : colorFor(settings, worst);

        if (borderInstalled && installedBorderWidth == width && installedBorderRgb == rgb) {
            return;
        }

        if (!borderInstalled) {
            originalBorder = scrollPane.getBorder();
            borderInstalled = true;
        }

        Color color = rgb < 0 ? new Color(0, 0, 0, 0) : new Color(rgb);
        try {
            // NOTE: JViewport.setBorder() is deliberately unsupported by Swing,
            // so the frame is installed on the scroll pane itself.
            scrollPane.setBorder(BorderFactory.createLineBorder(color, width));
        } catch (RuntimeException e) {
            borderFailed = true;
            LOG.debug("Error Pulse: cannot install editor frame", e);
            restoreBorder(scrollPane);
            return;
        }
        installedBorderWidth = width;
        installedBorderRgb = rgb;
    }

    private int worstSeverityValue() {
        int worst = -1;
        for (PulseItem item : active.values()) {
            if (item.severityValue > worst) {
                worst = item.severityValue;
            }
        }
        for (PulseItem item : fading.values()) {
            if (item.severityValue > worst) {
                worst = item.severityValue;
            }
        }
        return worst;
    }

    private void restoreBorder(JScrollPane scrollPane) {
        if (!borderInstalled) {
            return;
        }
        try {
            scrollPane.setBorder(originalBorder);
        } catch (RuntimeException ignored) {
            // Editor is being disposed, nothing to restore.
        }
        originalBorder = null;
        borderInstalled = false;
        installedBorderWidth = -1;
        installedBorderRgb = Integer.MIN_VALUE;
    }

    /**
     * Animation shape for a single problem.
     *
     * <p>The flash and the breathing pulse are two <b>sequential</b> phases, never mixed:
     * during {@link #FLASH_MS} only the decaying flash is shown, afterwards the breathing
     * starts from its dimmest point. Mixing two sine waves with different frequencies
     * produced the irregular flicker right after a problem appeared.</p>
     */
    private static int alphaFor(PulsingSettings.State settings, PulseItem item, long now) {
        long age = now - item.birth;
        double intensity;

        if (settings.flashOnNewError && age >= 0 && age < FLASH_MS) {
            // Ease in so a new problem does not jump to full opacity on the first frame.
            double attack = Math.min(1.0, age / (double) FLASH_ATTACK_MS);
            double decay = 1.0 - age / (double) FLASH_MS;
            double pulse = 0.5 + 0.5 * Math.cos(2 * Math.PI * age / FLASH_PULSE_MS);
            intensity = attack * decay * (0.30 + 0.70 * pulse);
        }
        else {
            long period = Math.max(300, settings.periodMs);
            long breatheStart = settings.flashOnNewError ? item.birth + FLASH_MS : item.birth;
            long time = Math.max(0, now - breatheStart);
            double phase = (time % period) / (double) period;
            intensity = 0.5 - 0.5 * Math.cos(2 * Math.PI * phase);
        }

        intensity = Math.max(0.0, Math.min(1.0, intensity));
        int alpha = (int) Math.round(settings.maxAlpha * (0.30 + 0.70 * intensity));
        return Math.max(4, Math.min(255, alpha));
    }

    private static TextAttributes attributes(int rgb, int alpha) {
        TextAttributes attributes = new TextAttributes();
        attributes.setBackgroundColor(new Color(
                (rgb >> 16) & 0xFF,
                (rgb >> 8) & 0xFF,
                rgb & 0xFF,
                Math.max(0, Math.min(255, alpha))));
        return attributes;
    }

    private static long key(int start, int end) {
        return ((long) start << 32) | (end & 0xFFFFFFFFL);
    }

    private void removeHighlighter(PulseItem item) {
        RangeHighlighterEx highlighter = item.highlighter;
        item.highlighter = null;
        if (highlighter != null && highlighter.isValid()) {
            editor.getMarkupModel().removeHighlighter(highlighter);
        }
    }

    private void removeAll() {
        for (PulseItem item : new ArrayList<>(active.values())) {
            removeHighlighter(item);
        }
        active.clear();
        clearFading();
        problemStartsBySeverity = new int[3][0];
    }

    private void clearFading() {
        if (fading.isEmpty()) {
            return;
        }
        for (PulseItem item : new ArrayList<>(fading.values())) {
            removeHighlighter(item);
        }
        fading.clear();
    }

    /**
     * Start offset of the first problem with the given severity after
     * {@code afterOffset}, wrapping around to the first one at the end.
     * Returns {@code -1} when there are no problems of that severity.
     */
    public int getNextProblemOffset(@NotNull HighlightSeverity severity, int afterOffset) {
        int index = severityIndex(severity.myVal);
        if (index < 0) {
            return -1;
        }
        return nextOffset(problemStartsBySeverity[index], afterOffset);
    }

    /** Restarts the flash for the problem at {@code offset}, e.g. after navigating to it. */
    public void flashProblemAt(int offset, @NotNull HighlightSeverity severity) {
        long now = System.currentTimeMillis();
        int severityValue = severity.myVal;
        for (PulseItem item : active.values()) {
            if (item.start == offset && item.severityValue == severityValue) {
                item.birth = now;
                return;
            }
        }
    }

    /** Whether the plugin would pulse a problem with this severity under the current settings. */
    public static boolean isPulsingSeverity(@NotNull PulsingSettings.State settings,
                                            @NotNull HighlightSeverity severity) {
        return matches(settings, severity);
    }

    /** Stable signature used by the ignore list. */
    public static @NotNull String problemKey(@NotNull HighlightInfo info) {
        return PulsingSettings.problemKey(info.getSeverity(), info.getInspectionToolId(), info.getDescription());
    }

    /** Re-reads the problems without resetting the animation of the existing ones. */
    public void refreshProblems() {
        rescanNeeded = true;
        settleAt = 0L;
    }

    private static int nextOffset(int[] starts, int afterOffset) {
        for (int start : starts) {
            if (start > afterOffset) {
                return start;
            }
        }
        return starts.length == 0 ? -1 : starts[0];
    }

    /** Re-creates highlighters on the next tick, e.g. after the settings changed. */
    public void reloadStyle() {
        removeAll();
        rescanNeeded = true;
        registerShortcuts();

        PulsingSettings.State settings = PulsingSettings.getInstance().getState();
        if (!settings.enabled) {
            timer.stop();
        }
        else if (!editor.isDisposed() && editor.getContentComponent().hasFocus()) {
            timer.start();
        }
    }

    @Override
    public void dispose() {
        timer.stop();
        if (!editor.isDisposed()) {
            editor.getContentComponent().removeFocusListener(focusListener);
        }
        if (shortcutBindingsDisposable != null) {
            Disposer.dispose(shortcutBindingsDisposable);
            shortcutBindingsDisposable = null;
        }
        Disposer.dispose(subscriptionsDisposable);
        if (daemonConnection != null) {
            daemonConnection.disconnect();
        }
        if (!editor.isDisposed()) {
            JScrollPane scrollPane = editor instanceof EditorEx ex ? ex.getScrollPane() : null;
            if (scrollPane != null) {
                restoreBorder(scrollPane);
            }
            removeAll();
        } else {
            active.clear();
            fading.clear();
            borderInstalled = false;
            originalBorder = null;
        }
    }
}
