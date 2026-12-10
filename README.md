# Pulsing Highlights

Animated problem highlighting for GoLand, IntelliJ IDEA and other IntelliJ-based IDEs.
Errors, warnings and weak warnings are marked with a breathing translucent
background across the whole line (or just the problem range, if you prefer). A
newly appeared problem fades and flashes in smoothly, and fixed problems fade out
instead of disappearing abruptly.

Colors depend on severity:

- **Error** — red
- **Warning** — yellow
- **Weak warning** — dark yellow

The plugin can also draw a colored frame around the editor area, based on the worst
problem in the current file.

```
   plain GoLand:        x := 1        ← thin static underline
   with the plugin:     ▓▓▓▓▓▓▓▓▓▓    ← whole line tint pulses, new problem flashes
```

## Demo

### Error (red)

![Error pulse](docs/error.gif)

### Warning (yellow)

![Warning pulse](docs/warning.gif)

Author: **Anton Shubin** — https://github.com/AnthonyFVKT

## Features

- Pulse the **problem range** or the **whole line**.
- Smooth 60 fps animation: eased flash attack on a new problem and a soft
  fade-out when it is fixed.
- Separate colors for errors, warnings and weak warnings.
- Optional colored frame around the editor area (worst problem in the file wins).
- Hotkeys **Shift+Alt+E** (next error) and **Shift+Alt+W** (next warning) jump to the
  next problem of that severity and flash it. The shortcuts are configured in
  **Settings → Editor → Pulsing Highlights** and can be changed or cleared there.
- **Alt+Enter → "Pulsing Highlights: Ignore this problem"** stops pulsing the exact
  problem; the ignore list is shown and can be cleared in the plugin settings.
- Flash-on-new-problem mode (~1.5 s), then a calm breathing pulse.
- Configurable maximum opacity and pulse period.
- Warnings and weak warnings can be enabled independently.
- Works with any language: the plugin uses editor APIs only and does not depend on
  a specific language plugin.
- Only the focused editor is animated and rescanned. Background tabs, unfocused
  splits and the IDE while another app is active are paused; their last problems
  stay as a calm static tint and animation resumes on activation.

Settings: **Settings → Editor → Pulsing Highlights**.

## Ignoring problems

Put the caret on a pulsing problem, press **Alt+Enter** and choose
**«Pulsing Highlights: Ignore this problem»**. The problem fades out, stops pulsing,
and is skipped by the **Next Error** / **Next Warning** actions.

A problem is matched by severity + inspection id + message text, so the same message
in other files is ignored too (the ignore list is application-wide). The list is shown
in **Settings → Editor → Pulsing Highlights**, where it can be cleared.

## Installation

1. `Settings → Plugins → ⚙ → Install Plugin from Disk…`
2. Select `build/local/pulsing-highlights-0.3.0.zip`.
3. Restart the IDE.

> Plugin id: `dev.anton.pulsing`.

The plugin is built and compile-checked against **GoLand 2026.1** (build 261).
It should work on 2024.1+ (build 241+).

### "Failed to load plugin descriptor"

The ZIP must contain a top-level plugin directory:

```
pulsing-highlights-0.3.0.zip
└── pulsing-highlights/
    └── lib/
        └── pulsing-highlights.jar   (contains META-INF/plugin.xml)
```

`build-local.ps1` produces exactly this layout. As a fallback you can install the
JAR directly: `build/local/pulsing-highlights.jar`.

## Building

### Option 1: no Gradle, no SDK download

Compiles against the JBR and `lib/*.jar` of an already installed IDE.

```powershell
.\build-local.ps1
# or:
.\build-local.ps1 -Ide "C:\Program Files\JetBrains\GoLand 2024.1.4"
```

Output:

- `build/local/pulsing-highlights.jar`
- `build/local/pulsing-highlights-0.3.0.zip`

### Option 2: Gradle

Requires JDK 17+. The Gradle wrapper is included, so a separate Gradle installation is not needed.

```powershell
.\gradlew.bat buildPlugin
# macOS/Linux: ./gradlew buildPlugin
# output: build/distributions/pulsing-highlights-0.3.0.zip
```

## How it works

| File                       | Purpose                                                                                                                             |
|----------------------------|-------------------------------------------------------------------------------------------------------------------------------------|
| `EditorPulse.java`         | 16 ms timer for the focused editor; plain translucent background fill; event-driven rescans (document markup changes + daemon finished + debounced document changes); eased flash and fade-out; paints the editor frame |
| `PulsingService.java`      | editor-to-pulse registry, attach/detach, settings changes                                                                           |
| `PulsingInstaller.java`    | `editorFactoryListener` for created/released editors                                                                                |
| `PulsingNext*Action.java`  | "next error" / "next warning" actions; shortcuts are bound per editor from the plugin settings                                      |
| `PulsingIgnoreProblemAction.java` | Alt+Enter intention that adds the current problem to the ignore list                                                          |
| `ShortcutField.java`       | settings field that captures a key combination                                                                                      |
| `PulsingSettings.java`     | `PersistentStateComponent`, `config/options/pulsing-highlights.xml`                                                                 |
| `PulsingConfigurable.java` | Settings → Editor → Pulsing Highlights                                                                                              |

Key APIs:

- `DaemonCodeAnalyzer.DAEMON_EVENT_TOPIC` — rescan trigger once the daemon has applied new highlights;
- `EditorEx.getFilteredDocumentMarkupModel()` + `MarkupModelListener` — triggers a rescan the moment highlighters are added to the document, so the very first analysis after project load is not missed;
- `DocumentListener` — tracks range shifts after edits and schedules one debounced rescan when typing stops;
- `DaemonCodeAnalyzerEx.processHighlights(document, ...)` — reads problems from the document markup model;
- `HighlightInfo.fromRangeHighlighter(...)` — severity and range of a problem;
- `RangeHighlighterEx.setTextAttributes(...)` — updates the background alpha every frame;
- `HighlighterLayer.LAST - 1` — keeps the pulse above other highlights;
- `JScrollPane.setBorder(...)` — editor frame;
- `AnAction.registerCustomShortcutSet(...)` — per-editor shortcuts from the plugin settings.

## Limitations

- Internal platform classes are used. They have been stable for years, but may change
  in future IDE versions.
- The frame adds a 1–8 px inset inside the editor; it can be disabled.
- When installed without restarting, already open editors may not be attached — restart the IDE.
- The ignore list is application-wide and matches severity + inspection id + message text;
  identical messages in other files are silenced as well.

## License

MIT. Copyright (c) 2026 Anton Shubin — https://github.com/AnthonyFVKT
