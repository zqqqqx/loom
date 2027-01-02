package loom.client.chat;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.Locale;
import loom.client.Keys;
import loom.client.Option;
import loom.client.play.Shots;
import loom.client.Options;
import loom.client.mixin.ChatAccess;
import loom.client.ui.Ui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

/** The line above the open chat: tabs, the search, and what was just copied. */
public final class ChatBar {
	private static final Option TABS = Options.get("tabs"), SEARCH = Options.get("chatsearch");
	private static final String[] NAMES = { "All", "Players", "Server", "Mentions", "Hidden" };
	private static final Ui UI = new Ui();
	private static boolean searching;
	private static long copied;

	private ChatBar() { }

	public static boolean searching() {
		return searching;
	}
	private static ChatAccess chat() {
		return (ChatAccess) Minecraft.getInstance().gui.hud.getChat();
	}
	private static void refresh() {
		Minecraft.getInstance().gui.hud.getChat().resetChatScroll();
		chat().loom$refresh();
	}

	public static void draw(GuiGraphicsExtractor g) {
		UI.begin(g);
		if (!TABS.active() && !SEARCH.active()) {
			UI.end();
			return;
		}
		var mc = Minecraft.getInstance();
		// The chat itself follows the GUI scale, so the bar starts right above its highest line.
		float toUi = UI.h / mc.getWindow().getGuiScaledHeight();
		var chat = mc.gui.hud.getChat();
		float y = (float) (mc.getWindow().getGuiScaledHeight() - 40 - Math.min(chat.getLinesPerPage(), chat().loom$lines().size()) * chat().loom$lineHeight() * chat().loom$scale()) * toUi - 52, x = 8;
		if (searching) {
			float w = Math.max(260, UI.width(Chat.search, 3) + 76);
			UI.box(x, y, w, 44, Ui.PANEL);
			UI.lens(x + 14, y + 13, Ui.GREY);
			UI.text(Chat.search, x + 48, y + 22, 3, Ui.WHITE);
			if (System.nanoTime() / 530_000_000 % 2 == 0) UI.fill(x + 50 + UI.width(Chat.search, 3), y + 10, 3, 24, Ui.WHITE);
			x += w + 6;
		} else if (SEARCH.active()) {
			UI.box(x, y, 46, 44, Ui.alpha(0xFF090A0C, UI.over(x, y, 46, 44) ? 0.8f : 0.55f));
			UI.lens(x + 13, y + 12, Ui.WHITE);
			if (UI.hit(x, y, 46, 44)) searching = true;
			x += 52;
		}
		if (TABS.active()) for (Chat.Tab t : Chat.Tab.values()) {
			String name = NAMES[t.ordinal()];
			float w = UI.width(name, 2) + 28;
			boolean on = Chat.tab == t;
			float lit = UI.move("chat" + name, on ? 1 : UI.over(x, y, w, 44) ? 0.5f : 0, 0.1f);
			UI.box(x, y, w, 44, Ui.alpha(0xFF090A0C, 0.55f + 0.35f * lit));
			UI.text(name, x + 14, y + 22, 2, on ? Ui.WHITE : Ui.GREY);
			if (UI.hit(x, y, w, 44) && !on) {
				Chat.tab = t;
				refresh();
			}
			x += w + 6;
		}
		if (System.nanoTime() - copied < 1_500_000_000L) UI.text("Copied", x + 12, y + 22, 2, Ui.WHITE);
		UI.end();
	}

	public static boolean click(MouseButtonEvent event) {
		if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT && SEARCH.active()) return copy(event.x(), event.y());
		if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false;
		if (Shots.click(UI)) return true;
		// Used by the next picture. Clicks on messages still reach the game.
		UI.pressed = true;
		return false;
	}
	private static boolean copy(double x, double y) {
		var mc = Minecraft.getInstance();
		double scale = chat().loom$scale(), up = mc.getWindow().getGuiScaledHeight() - 40 - y;
		if (up < 0 || x > chat().loom$width() + 12) return false;
		int line = (int) (up / (chat().loom$lineHeight() * scale));
		int i = line + chat().loom$scroll();
		if (line >= mc.gui.hud.getChat().getLinesPerPage() || i >= chat().loom$lines().size()) return false;
		mc.keyboardHandler.setClipboard(Chat.plain(chat().loom$lines().get(i).parent()));
		copied = System.nanoTime();
		return true;
	}

	/** Ctrl+F opens the search, Esc closes it again. */
	public static boolean key(KeyEvent event) {
		if (!SEARCH.active()) return false;
		if (Keys.control() && event.key() == InputConstants.KEY_F) {
			searching = !searching;
			if (!searching) find("");
			return true;
		}
		if (!searching) return false;
		if (event.key() == InputConstants.KEY_ESCAPE || event.key() == InputConstants.KEY_RETURN) {
			searching = false;
			find("");
			return true;
		}
		if (event.key() == InputConstants.KEY_BACKSPACE) {
			String s = Chat.search;
			if (!s.isEmpty()) find(Keys.control() ? "" : s.substring(0, s.offsetByCodePoints(s.length(), -1)));
			return true;
		}
		return false;
	}
	public static boolean type(CharacterEvent event) {
		if (!searching) return false;
		if (Chat.search.length() < 40) find(Chat.search + event.codepointAsString().toLowerCase(Locale.ROOT));
		return true;
	}
	private static void find(String text) {
		if (Chat.search.equals(text)) return;
		Chat.search = text;
		refresh();
	}
	/** The closed chat always shows everything. */
	public static void closed() {
		searching = false;
		if (Chat.tab == Chat.Tab.ALL && Chat.search.isEmpty()) return;
		Chat.tab = Chat.Tab.ALL;
		Chat.search = "";
		refresh();
	}
}
