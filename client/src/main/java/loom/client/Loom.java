package loom.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import loom.client.lyrics.Lyrics;
import loom.client.ui.MenuScreen;
import loom.client.ui.PointsScreen;
import net.fabricmc.api.ClientModInitializer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Loom implements ClientModInitializer {
	public static final Logger LOG = LoggerFactory.getLogger("Loom");
	public static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	@Override
	public void onInitializeClient() {
		Servers.start();
		Bridge.start();
		Options.get("lyrics.try").run = () -> {
			var mc = Minecraft.getInstance();
			if (mc.level == null) return;
			mc.gui.setScreen(null);
			Lyrics.tryOut();
		};
		Options.get("points.list").run = () -> Minecraft.getInstance().gui.setScreen(new PointsScreen(Minecraft.getInstance().gui.screen(), null));
	}

	/** The menu opens over the game and the menus before it, but never over something the player is typing in. */
	static void toggleMenu() {
		var mc = Minecraft.getInstance();
		var screen = mc.gui.screen();
		if (screen instanceof MenuScreen menu) menu.keyAgain();
		else if (mc.gui.overlay() == null && (screen == null || opensOver(screen))) mc.gui.setScreen(new MenuScreen(screen));
	}
	private static boolean opensOver(Screen screen) {
		return !(screen.getFocused() instanceof EditBox) && (screen instanceof TitleScreen || screen instanceof PauseScreen || screen instanceof JoinMultiplayerScreen || screen instanceof SelectWorldScreen || screen instanceof OptionsScreen);
	}
}
