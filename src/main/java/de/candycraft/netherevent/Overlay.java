package de.candycraft.netherevent;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/** Baut den Vollbild-Overlay-Titel aus uebereinander gelegten Glyphen (Vignette, Korn, Blitze, Weiss/Schwarz). */
final class Overlay {
    private Overlay() {}

    static final Key FONT = Key.key("nether", "overlay");
    static final String BACK = "\uE2FF";
    static final String PAD = "\uE2FE";

    static String white(int i) { return String.valueOf((char) (0xE210 + i)); }
    static String black(int i) { return String.valueOf((char) (0xE220 + i)); }

    static Component of(String s) {
        return Component.text(s).font(FONT).color(NamedTextColor.WHITE);
    }

    static Component build(boolean vignette, int grain, boolean chroma, boolean flare, boolean bloom, boolean rays,
                           int white, int black) {
        StringBuilder sb = new StringBuilder();
        java.util.function.Consumer<String> add = g -> {
            if (sb.length() > 0) sb.append(BACK);
            sb.append(g);
        };
        if (vignette) add.accept("\uE200");
        if (grain >= 0) add.accept(String.valueOf((char) (0xE201 + (grain & 3))));
        if (bloom) add.accept("\uE232");
        if (rays) add.accept("\uE233");
        if (flare) add.accept("\uE231");
        if (chroma) add.accept("\uE230");
        if (white >= 0) add.accept(white(white));
        if (black >= 0) add.accept(black(black));
        if (sb.length() == 0) return Component.empty();
        return of(sb.toString());
    }

    /** Endtitel: schwarzer Hintergrund + Vignette + "SEE YOU IN THE END." */
    static Component finalTitle() {
        String s = black(7) + BACK + "\uE200" + BACK + PAD + "\uE300" + PAD;
        return of(s);
    }
}
