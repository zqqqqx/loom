package loom.client.play;

import loom.client.Option;
import loom.client.Options;
import loom.client.Servers;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.multiplayer.resolver.ServerAddress;

/** The title screen's way back to the server the player was on last. */
public final class Home {
	private static final Option LAST = Options.get("home.last"), REALMS = Options.get("home.realms");

	private Home() { }

	/** What stands on the button, or null for none. */
	public static String last() {
		var last = LAST.active() ? Servers.last() : null;
		if (last == null) return null;
		// A server somebody typed in by hand has no name of its own.
		return last.name().isBlank() || last.name().equals("Minecraft Server") ? last.address() : last.name();
	}
	public static boolean hidesRealms() {
		return REALMS.active();
	}
	public static void join(Screen from) {
		var last = Servers.last();
		if (last == null) return;
		var mc = Minecraft.getInstance();
		var known = new ServerList(mc);
		known.load();
		// The one from the list knows whether the player took its resource pack.
		ServerData server = known.get(last.address());
		if (server == null) server = new ServerData(last.name(), last.address(), ServerData.Type.OTHER);
		ConnectScreen.startConnecting(from, mc, ServerAddress.parseString(last.address()), server, false, null);
	}
}
