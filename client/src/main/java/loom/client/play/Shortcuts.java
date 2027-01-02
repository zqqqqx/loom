package loom.client.play;

import java.util.ArrayList;
import java.util.List;
import loom.client.Option;
import loom.client.Options;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;

/** One key, one message. No sequences and no repeating, servers forbid those. */
public final class Shortcuts {
	private static final Option ON = Options.get("texts"), SEND = Options.get("texts.send");
	private static final List<Option> TEXTS = new ArrayList<>(ON.options.stream().filter(o -> o.type == Option.Type.MACRO).toList());

	private Shortcuts() { }

	public static boolean press(int code) {
		var mc = Minecraft.getInstance();
		if (!ON.active() || mc.player == null) return false;
		for (Option o : TEXTS) {
			if ((int) o.get() != code || o.text().isBlank()) continue;
			String text = o.text().strip();
			if (!SEND.active()) mc.gui.setScreen(new ChatScreen(text, false));
			else if (text.startsWith("/")) mc.player.connection.sendCommand(text.substring(1));
			else mc.player.connection.sendChat(text);
			return true;
		}
		return false;
	}
}
