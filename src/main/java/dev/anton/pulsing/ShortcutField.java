package dev.anton.pulsing;

import com.intellij.openapi.keymap.KeymapUtil;
import org.jetbrains.annotations.Nullable;

import javax.swing.JTextField;
import javax.swing.KeyStroke;
import java.awt.event.KeyEvent;

/**
 * A non-editable text field that captures a single key combination.
 * {@code Esc} clears the value; {@code Tab} keeps normal focus traversal.
 */
final class ShortcutField extends JTextField {

    private static final long serialVersionUID = 1L;

    @Nullable
    private KeyStroke keyStroke;

    ShortcutField() {
        setEditable(false);
        setColumns(16);
        setToolTipText("Click the field and press a key combination. Esc clears it.");
    }

    @Override
    protected void processKeyEvent(KeyEvent event) {
        if (event.getID() != KeyEvent.KEY_PRESSED) {
            super.processKeyEvent(event);
            return;
        }

        int keyCode = event.getKeyCode();
        if (keyCode == KeyEvent.VK_TAB) {
            // Keep standard focus traversal.
            super.processKeyEvent(event);
            return;
        }
        if (keyCode == KeyEvent.VK_SHIFT
                || keyCode == KeyEvent.VK_CONTROL
                || keyCode == KeyEvent.VK_ALT
                || keyCode == KeyEvent.VK_META
                || keyCode == KeyEvent.VK_ALT_GRAPH) {
            return;
        }

        if (keyCode == KeyEvent.VK_ESCAPE) {
            setKeyStroke(null);
        }
        else {
            setKeyStroke(KeyStroke.getKeyStrokeForEvent(event));
        }
        event.consume();
    }

    @Nullable
    KeyStroke getKeyStroke() {
        return keyStroke;
    }

    void setKeyStroke(@Nullable KeyStroke keyStroke) {
        this.keyStroke = keyStroke;
        setText(keyStroke == null ? "" : KeymapUtil.getKeystrokeText(keyStroke));
    }
}
