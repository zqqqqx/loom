package loom.test;

import com.mojang.blaze3d.platform.InputConstants;
import loom.client.Options;
import loom.client.Zoom;
import loom.client.hud.Hud;
import loom.client.ui.HudScreen;
import loom.client.ui.MenuScreen;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.TestInput;

public final class ClientTest implements FabricClientGameTest {
	private ClientGameTestContext test;
	private TestInput in;

	@Override
	public void runTest(ClientGameTestContext context) {
		test = context;
		in = context.getInput();
		in.resizeWindow(1920, 1080);
		// While working on one thing: LOOM_ONLY=life
		String part = System.getenv().getOrDefault("LOOM_ONLY", "");
		if (!part.isEmpty()) {
			try (var world = context.worldBuilder().create()) {
				test.waitTicks(40);
				more(part, world);
			}
			if (part.equals("menu") || part.equals("title")) new MenuTest(new Steps(test), null).title();
			if (part.equals("life") || part.equals("title")) new TitleTest(new Steps(test)).run();
			return;
		}
		try (var world = context.worldBuilder().create()) {
			test.runOnClient(mc -> Options.get("keys").set(1));
			world.getServer().runCommand("item replace entity @a armor.head with netherite_helmet[damage=30]");
			world.getServer().runCommand("item replace entity @a armor.chest with netherite_chestplate[damage=170]");
			world.getServer().runCommand("item replace entity @a armor.feet with netherite_boots[damage=450]");
			world.getServer().runCommand("item replace entity @a weapon.mainhand with mace");
			world.getServer().runCommand("effect give @a speed 200 1");
			world.getServer().runCommand("effect give @a strength 9");
			test.waitTicks(60);
			in.holdKey(o -> o.keyUp);
			test.waitTicks(4);
			shot("play");
			in.releaseKey(o -> o.keyUp);

			in.pressKey(InputConstants.KEY_RSHIFT);
			test.waitForScreen(MenuScreen.class);
			test.waitTicks(10);
			shot("menu");
			click(700, 258);
			test.waitTicks(10);
			shot("menu-open");
			in.typeChars("zoom");
			test.waitTicks(5);
			shot("search");
			in.pressKey(InputConstants.KEY_RETURN);
			check(!Options.get("zoom").active(), "Enter switches the first hit");
			in.pressKey(InputConstants.KEY_RETURN);
			in.pressKey(InputConstants.KEY_ESCAPE);
			in.typeChars("nebel");
			test.waitTicks(5);
			shot("search-german");
			in.pressKey(InputConstants.KEY_ESCAPE);
			in.typeChars("fov");
			test.waitTicks(5);
			shot("search-minecraft");
			in.pressKey(InputConstants.KEY_ESCAPE);
			in.pressKey(InputConstants.KEY_RETURN);
			in.pressKey(InputConstants.KEY_RIGHT);
			check(Options.get("visuals").active(), "Enter and arrows change nothing without a search");

			in.typeChars("render distance");
			int far = test.computeOnClient(mc -> mc.options.renderDistance().get());
			in.pressKey(InputConstants.KEY_DOWN);
			in.pressKey(InputConstants.KEY_RIGHT);
			check(test.computeOnClient(mc -> mc.options.renderDistance().get()) == far + 1, "an arrow moves Minecraft's sliders by one");
			in.pressKey(InputConstants.KEY_ESCAPE);

			in.typeChars("key for this menu");
			in.pressKey(InputConstants.KEY_RETURN);
			in.pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
			in.pressKey(InputConstants.KEY_RETURN);
			in.pressKey(InputConstants.KEY_ESCAPE);
			check(Options.get("menu.key").get() == InputConstants.KEY_RSHIFT, "the menu cannot lose its key");
			in.pressKey(InputConstants.KEY_ESCAPE);

			// Something else writes the file while this game has a change of its own.
			write("{\"values\":{\"fire.height\":70,\"unknown\":5},\"places\":{}}");
			test.runOnClient(mc -> Options.get("zoom.level").set(6));
			test.runOnClient(mc -> Options.load());
			check(Options.get("zoom.level").get() == 6 && Options.get("fire.height").get() == 70, "reading again keeps unsaved changes");
			in.pressKey(InputConstants.KEY_ESCAPE);
			test.waitFor(mc -> mc.gui.screen() == null);
			test.waitTicks(10);
			String file = read();
			check(file.contains("zoom.level") && file.contains("fire.height") && file.contains("unknown"), "saving keeps what others wrote");
			check(options().contains("renderDistance:" + (far + 1)), "Minecraft's own settings are saved");
			test.runOnClient(mc -> Options.get("zoom.level").set(4));

			in.holdKey(InputConstants.KEY_C);
			test.waitTicks(20);
			check(test.computeOnClient(mc -> Zoom.now()) == 4, "zooms four times");
			shot("zoom");
			in.releaseKey(InputConstants.KEY_C);
			test.waitTicks(20);
			check(test.computeOnClient(mc -> Zoom.now()) == 1, "goes back");

			test.setScreen(() -> new HudScreen(null));
			test.waitTicks(5);
			at(145, 165);
			in.holdMouse(InputConstants.MOUSE_BUTTON_LEFT);
			test.waitTicks(2);
			at(400, 500);
			test.waitTicks(2);
			at(900, 505);
			test.waitTicks(2);
			shot("hud-drag");
			in.releaseMouse(InputConstants.MOUSE_BUTTON_LEFT);
			test.waitTicks(2);
			check(Options.PLACES.containsKey("keys"), "the place is remembered");
			click(900, 505);
			test.waitTicks(5);
			shot("hud-settings");
			click(1100, 78);
			test.waitTicks(2);
			test.setScreen(() -> null);

			test.runOnClient(mc -> {
				Options.get("bright").set(1);
				Options.get("fire").set(1);
				Options.get("fog").set(1);
			});
			world.getServer().runCommand("time set midnight");
			world.getServer().runCommand("gamemode survival @a");
			world.getServer().runCommand("effect give @a fire_resistance 60");
			world.getServer().runCommand("execute at @a run setblock ~ ~ ~ fire");
			test.waitTicks(40);
			shot("fire");
			test.runOnClient(mc -> {
				mc.options.enableVsync().set(false);
				mc.options.framerateLimit().set(260);
			});
			for (String only : new String[] { "", "keys", "armor", "potions", "" }) {
				test.runOnClient(mc -> {
					for (String id : new String[] { "keys", "armor", "potions" }) Options.get(id).set(only.isEmpty() || only.equals(id) ? 1 : 0);
				});
				test.waitTicks(40);
				System.out.printf("LOOM cost of %s: %.1f microseconds, %d fps%n", only.isEmpty() ? "everything" : only, test.computeOnClient(mc -> Hud.cost) / 1000, test.computeOnClient(mc -> mc.getFps()));
			}
		}
		try (var world = context.worldBuilder().create()) {
			test.waitTicks(40);
		}
		accounts();
	}

	private void more(String which, net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext world) {
		var steps = new Steps(test);
		var life = new LifeTest(steps, world);
		if (which.equals("life") || which.equals("chat")) life.chat();
		if (which.equals("life") || which.equals("items")) life.items();
		if (which.equals("life") || which.equals("play")) life.play();
		var fight = new FightTest(steps, world);
		if (which.equals("fight")) fight.fight();
		if (which.equals("fight") || which.equals("shield")) fight.shield();
		if (which.equals("fight") || which.equals("cape")) fight.cape();
		if (which.equals("fight") || which.equals("look")) fight.look();
		if (which.equals("lyrics")) new LyricsTest(steps, world).run();
		if (which.equals("live")) new LyricsTest(steps, world).live();
		var menu = new MenuTest(steps, world);
		if (which.equals("menu")) {
			menu.menu();
			menu.motion();
		}
		if (which.equals("menu") || which.equals("board")) menu.board();
		if (which.equals("menu") || which.equals("modules")) menu.modules();
		if (which.equals("motion")) menu.motion();
		if (which.equals("speed")) menu.speed();
		if (which.equals("menu") || which.equals("pictures")) menu.pictures(true);
	}

	private static java.nio.file.Path config() {
		return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("loom.json");
	}
	private static void write(String text) {
		try {
			java.nio.file.Files.writeString(config(), text);
		} catch (java.io.IOException e) {
			throw new AssertionError(e);
		}
	}
	private static String read() {
		try {
			return java.nio.file.Files.readString(config());
		} catch (java.io.IOException e) {
			throw new AssertionError(e);
		}
	}
	private static String options() {
		try {
			return java.nio.file.Files.readString(net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("options.txt"));
		} catch (java.io.IOException e) {
			throw new AssertionError(e);
		}
	}

	/** Plays the launcher: hands out two accounts and watches the game join the same server as the other one. */
	private void accounts() {
		String first = "00000000000040008000000000000001", second = "00000000000040008000000000000002";
		var asked = new java.util.concurrent.LinkedBlockingQueue<String>();
		try (var launcher = new java.net.ServerSocket(Integer.parseInt(System.getenv("LOOM_BRIDGE").split(" ")[0]), 1, java.net.InetAddress.getLoopbackAddress())) {
			loom.client.BridgeTest.start();
			var game = launcher.accept();
			var in = new java.io.BufferedReader(new java.io.InputStreamReader(game.getInputStream()));
			Thread.ofVirtual().start(() -> in.lines().forEach(asked::add));
			check(asked.take().equals("{\"key\":\"testkey\"}"), "shows its key first");
			var out = new java.io.PrintStream(game.getOutputStream(), true);
			out.println("{\"accounts\":[{\"name\":\"First\",\"uuid\":\"" + first + "\",\"expired\":false},{\"name\":\"Second\",\"uuid\":\"" + second + "\",\"expired\":false}]}");
			try (var server = test.worldBuilder().createServer(); var joined = server.connect()) {
				server.runCommand("whitelist off");
				test.waitTicks(20);
				this.in.pressKey(InputConstants.KEY_RSHIFT);
				test.waitTicks(10);
				check(!loom.client.Accounts.list.isEmpty(), "knows the accounts");
				click(1500, 168);
				test.waitTicks(4);
				shot("accounts");
				click(1300, 312);
				String line = next(asked);
				check(line.contains("switch") && line.contains(second), "asks for the second account");
				out.println("{\"session\":{\"name\":\"Second\",\"uuid\":\"" + second + "\",\"token\":\"none\"}}");
				test.waitFor(mc -> mc.getUser().getName().equals("Second"), 400);
				test.waitFor(mc -> mc.player != null && mc.player.getGameProfile().name().equals("Second"), 600);
				check(true, "joined the same server as the second player");
				check(next(asked).contains("playing"), "tells the launcher");
				test.waitTicks(20);
				shot("switched");
			}
		} catch (java.io.IOException | InterruptedException e) {
			throw new AssertionError(e);
		}
	}

	/** The game has to go on while waiting. */
	private String next(java.util.Queue<String> asked) {
		// The settings are saved in between whenever the menu closes.
		test.waitFor(mc -> {
			asked.removeIf(line -> line.contains("saved"));
			return !asked.isEmpty();
		}, 200);
		return asked.remove();
	}

	private void shot(String name) {
		System.out.println("LOOM shot " + test.takeScreenshot("loom-" + name));
	}
	/** In pixels of a 1920x1080 window. */
	private void at(double x, double y) {
		in.setCursorPos(x, y);
	}
	private void click(double x, double y) {
		at(x, y);
		test.waitTick();
		in.pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		test.waitTick();
	}
	private static void check(boolean ok, String what) {
		if (!ok) throw new AssertionError(what);
		System.out.println("LOOM ok " + what);
	}
}
