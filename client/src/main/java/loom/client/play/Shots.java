package loom.client.play;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import loom.client.Bridge;
import loom.client.Game;
import loom.client.Loom;
import loom.client.Option;
import loom.client.Options;
import loom.client.ui.Ui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;

/** The screenshot just taken, small in the corner. A click while the chat is open copies it. */
public final class Shots {
	private static final Option ON = Options.get("shots"), TIME = Options.get("shots.time"), COPY = Options.get("shots.copy");
	private static final Identifier PICTURE = Identifier.fromNamespaceAndPath("loom", "screenshot");
	private static final float W = 320, EDGE = 24;
	private static Runnable remove;
	private static Path file;
	private static float height;
	private static long until;
	private static boolean copied;

	private Shots() { }

	/** Takes the message about a saved picture. Everything else, like an error, goes to the chat as usual. */
	public static Consumer<Component> message(Consumer<Component> chat) {
		return text -> {
			var mc = Minecraft.getInstance();
			// Without the HUD nobody would see the picture.
			Path saved = ON.active() && mc.player != null && !mc.gui.hud.isHidden() ? saved(text) : null;
			if (saved == null || !load(saved)) chat.accept(text);
		};
	}
	private static Path saved(Component text) {
		if (!(text.getContents() instanceof TranslatableContents t) || t.getArgs().length == 0) return null;
		return t.getArgs()[0] instanceof Component name && name.getStyle().getClickEvent() instanceof ClickEvent.OpenFile open ? Path.of(open.path()) : null;
	}
	/** Runs beside the game, a big picture takes a moment to read. */
	private static boolean load(Path path) {
		try (var in = Files.newInputStream(path); var full = NativeImage.read(in)) {
			int w = 640, h = Math.max(1, w * full.getHeight() / full.getWidth());
			var small = new NativeImage(w, h, false);
			full.resizeSubRectTo(0, 0, full.getWidth(), full.getHeight(), small);
			Minecraft.getInstance().execute(() -> {
				clear();
				remove = Game.picture(PICTURE, small);
				file = path;
				height = W * h / w;
				until = System.nanoTime() + (long) (TIME.get() * 1e9);
				copied = COPY.active() && copy();
				Ui.jump("shot", 0);
			});
			return true;
		} catch (IOException | RuntimeException e) {
			Loom.LOG.warn("No preview of the screenshot: {}", e.toString());
			return false;
		}
	}
	private static boolean copy() {
		return Bridge.send("copy", file.toAbsolutePath());
	}
	private static void clear() {
		if (remove != null) remove.run();
		remove = null;
	}

	public static void draw(Ui ui) {
		if (remove == null) return;
		float x = ui.w - W - EDGE, y = ui.h - height - EDGE;
		boolean over = Minecraft.getInstance().gui.screen() instanceof ChatScreen && ui.over(x, y, W, height);
		// Stays while the mouse is on it.
		if (over) until = Math.max(until, System.nanoTime() + 1_000_000_000L);
		float shown = ui.move("shot", System.nanoTime() < until ? 1 : 0, 0.18f);
		if (shown == 0 && System.nanoTime() > until) {
			clear();
			return;
		}
		x += (W + EDGE) * (1 - shown);
		ui.fill(x - 3, y - 3, W + 6, height + 6, Ui.WHITE);
		ui.picture(PICTURE, x, y, W, height);
		String text = copied ? "Copied" : over ? "Click to copy" : "";
		if (text.isEmpty()) return;
		ui.fill(x, y + height - 44, W, 44, 0xC0090A0C);
		ui.middle(text, x + W / 2, y + height - 22, 3, Ui.WHITE);
	}
	/** A click while the chat is open. */
	public static boolean click(Ui ui) {
		if (remove == null || !ui.over(ui.w - W - EDGE, ui.h - height - EDGE, W, height)) return false;
		copied = copy();
		// Without the launcher the picture opens instead, from there it can be copied.
		if (!copied) com.mojang.blaze3d.Blaze3D.openPath(file);
		return true;
	}
}
