package loom.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import loom.client.ui.MenuScreen;
import loom.client.ui.PointsScreen;
import net.fabricmc.api.ClientModInitializer;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Loom implements ClientModInitializer {
	public static final Logger LOG = LoggerFactory.getLogger("Loom");
	public static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	@Override
	public void onInitializeClient() {
		Servers.start();
		Bridge.start();
		Options.get("points.list").run = () -> Minecraft.getInstance().gui.setScreen(new PointsScreen(Minecraft.getInstance().gui.screen(), null));
	}

	/** The menu opens over the game and the title screen, but never over something the player is typing in. */
	static void toggleMenu() {
		var mc = Minecraft.getInstance();
		var screen = mc.gui.screen();
		if (screen instanceof MenuScreen menu) menu.keyAgain();
		else if (mc.gui.overlay() == null && (screen == null || screen instanceof net.minecraft.client.gui.screens.TitleScreen || screen instanceof net.minecraft.client.gui.screens.PauseScreen)) mc.gui.setScreen(new MenuScreen(screen));
	}
}
