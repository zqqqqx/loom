package loom.test;

import static loom.test.Steps.check;

import com.mojang.blaze3d.platform.InputConstants;
import loom.client.Options;
import loom.client.Servers;
import loom.client.ui.WarnScreen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;

/** What happens outside of a world. Nothing here reaches another computer. */
final class TitleTest {
	private final Steps s;

	TitleTest(Steps s) {
		this.s = s;
	}
	private boolean button(String text) {
		return s.ask(mc -> mc.gui.screen() != null && mc.gui.screen().children().stream().anyMatch(w -> w instanceof Button b && b.getMessage().getString().startsWith(text)));
	}
	private void go(String address) {
		s.run(mc -> ConnectScreen.startConnecting(new TitleScreen(), mc, ServerAddress.parseString(address), new ServerData("My server", address, ServerData.Type.OTHER), false, null));
		s.test.waitTicks(10);
	}

	void run() {
		s.run(mc -> Options.get("texts").set(1));
		go("play.hypixel.net");
		check(s.ask(mc -> mc.gui.screen() instanceof WarnScreen), "a forbidden feature is asked about before joining");
		s.shot("warn");
		s.in.pressKey(InputConstants.KEY_ESCAPE);
		s.test.waitTicks(5);
		check(s.ask(mc -> mc.gui.screen() instanceof TitleScreen), "and the player can turn back");
		s.run(mc -> {
			Servers.decide("play.hypixel.net", Servers.asks("play.hypixel.net"), true);
			check(Servers.asks("play.hypixel.net").isEmpty(), "the answer is remembered");
			Servers.joining(new ServerData("Hypixel", "play.hypixel.net", ServerData.Type.OTHER), "play.hypixel.net");
			check(!Options.get("texts").active() && !Options.get("texts.1").active() && Options.get("texts").get() == 1, "it is off there, but stays switched on elsewhere");
			Servers.decide("play.hypixel.net", java.util.List.of(Options.get("texts")), false);
			Servers.joining(new ServerData("Hypixel", "play.hypixel.net", ServerData.Type.OTHER), "play.hypixel.net");
			Options.get("reach").set(1);
			check(Options.get("texts").active() && !Options.get("reach").active(), "a yes to one feature does not count for another one");
			Servers.joining(new ServerData("Hub", "hub.example.net", ServerData.Type.OTHER), "mc.hypixel.net");
			check(!Options.get("reach").active(), "a server that hands the player on counts as the new one");
			Options.get("again").set(1);
			Options.get("again.wait").set(1);
			Options.get("again.tries").set(2);
		});
		// Nobody listens there, so every try fails at once.
		go("localhost:1");
		check(s.ask(mc -> Options.get("texts").active()), "and on again on other servers");
		s.test.waitFor(mc -> mc.gui.screen() instanceof DisconnectedScreen, 200);
		s.test.waitTicks(3);
		check(button("Connecting again in"), "a lost connection counts down");
		s.shot("again");
		s.test.waitFor(mc -> mc.gui.screen() instanceof DisconnectedScreen d && d.children().stream().anyMatch(w -> w instanceof Button b && b.getMessage().getString().endsWith("(2 of 2)")), 400);
		s.test.waitFor(mc -> mc.gui.screen() instanceof DisconnectedScreen d && d.children().stream().noneMatch(w -> w instanceof Button b && b.getMessage().getString().startsWith("Connect")), 400);
		check(true, "and gives up after the last try");
		s.run(mc -> mc.gui.setScreen(new DisconnectedScreen(new TitleScreen(), Component.literal("x"), Component.literal("You are banned"))));
		s.test.waitTicks(3);
		check(!button("Connect"), "nobody goes back after being sent away");
		s.run(mc -> mc.gui.setScreen(new DisconnectedScreen(new TitleScreen(), Component.literal("x"), Component.translatable("disconnect.timeout"))));
		s.test.waitTicks(3);
		check(!button("Connect"), "a lost friend's world or Realm does not lead to the last server");
		s.run(mc -> mc.gui.setScreen(new loom.client.ui.PointsScreen(new TitleScreen(), null)));
		s.test.waitTicks(5);
		s.click(1400, 240);
		s.test.waitTicks(3);
		check(s.ask(mc -> mc.gui.screen() instanceof loom.client.ui.PointsScreen), "the list of waypoints also opens without a world");
		s.run(mc -> {
			Options.get("again").set(0);
			mc.gui.setScreen(new TitleScreen());
		});
		s.test.waitTicks(40);
		check(button("Back to My server"), "the title screen knows the last server");
		s.shot("title");
		s.run(mc -> {
			Options.get("home.realms").set(1);
			mc.gui.setScreen(new TitleScreen());
		});
		s.test.waitTicks(40);
		s.shot("title-no-realms");
	}
}
