package io.github.josuam.highresmap.feature;

import io.github.josuam.highresmap.SidePanel;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Ein Reiter des Kartenschirms: ein Symbol in der Leiste oben und der Inhalt seines Seitenfelds. Jeder Kartenschirm hat seine
 * eigenen Exemplare, was sich ein Reiter merkt, gilt also bis zum Schließen der Karte.
 */
public abstract class PanelTab {
    private final String id, titleKey, symbol;

    /** {@code symbol}: ein Name aus {@code tools/karte/symbole.mjs}. */
    protected PanelTab(String id, String titleKey, String symbol) {
        this.id = id;
        this.titleKey = titleKey;
        this.symbol = symbol;
    }

    public final String id() { return id; }

    public final String titleKey() { return titleKey; }

    public final String symbol() { return symbol; }

    /** Ob es den Reiter gibt. Wer ein Recht nicht hat, sieht ihn gar nicht (nie ausgegraut). */
    public boolean available() { return true; }

    /** Ob der Reiter fast den ganzen Schirm braucht (die Post); sonst ist sein Fenster schmal. */
    public boolean wide() { return false; }

    /** Baut den Inhalt mit den Bausteinen von {@link SidePanel}; bei jeder Änderung neu. */
    public abstract void build(SidePanel panel);

    public void tick(SidePanel panel) {}

    /** Der Reiter wird verlassen oder die Karte geschlossen. */
    public void leave(SidePanel panel) {}

    /** Ein Regler wurde losgelassen. */
    public void released(SidePanel panel) {}

    /** Zusätzliches auf dem Symbol in der Leiste (ein Punkt für den Zustand etwa). {@code x}, {@code y}: linke obere Ecke. */
    public void decorate(GuiGraphicsExtractor g, int x, int y) {}
}
