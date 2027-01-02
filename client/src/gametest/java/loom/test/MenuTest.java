package loom.test;

import static loom.test.Steps.check;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import loom.client.Options;
import loom.client.Setups;
import loom.client.hud.Hud;
import loom.client.ui.HudScreen;
import loom.client.ui.MenuScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

/** The menu with its pictures, setups and the screen editor. */
final class MenuTest {
	/** The upper left corner of the menu, and where its lines begin. */
	private static final int X = 260, Y = 110, LINES = Y + 116;
	private final Steps s;
	private final TestSingleplayerContext world;

	MenuTest(Steps s, TestSingleplayerContext world) {
		this.s = s;
		this.world = world;
	}
	private void category(int i) {
		s.click(X + 150, LINES + 64 * i + 32);
		s.test.waitTicks(4);
	}
	private void line(int i) {
		s.click(X + 420, LINES + 64 * i + 32);
		s.test.waitTicks(12);
	}
	private void open() {
		s.test.setScreen(() -> new MenuScreen(null));
		s.test.waitTicks(8);
	}
	private void keys(int... codes) {
		for (int c : codes) s.in.pressKey(c);
	}
	/** The test's keyboard knows no letters, only places of keys, so the shortcut goes to the screen directly. */
	private void control(char letter) {
		s.run(mc -> mc.gui.screen().keyPressed(loom.client.Game.key(letter - 'a' + InputConstants.KEY_A, letter, 64)));
		s.test.waitTick();
	}
	private String search() {
		return s.ask(mc -> ((MenuScreen) mc.gui.screen()).searched());
	}

	/** Every picture once, in and out of a world. */
	void pictures(boolean shots) {
		open();
		for (int m = 0; m < 6; m++) {
			int module = m;
			category(m);
			if (shots) s.shot("cat-" + m);
			var options = Options.MODULES.get(m).options();
			for (int i = 0; i < options.size(); i++) {
				var o = options.get(i);
				if (o.options.isEmpty() && !MenuScreen.pictured(o)) continue;
				int at = i;
				s.run(mc -> ((MenuScreen) mc.gui.screen()).go(module, at));
				s.test.waitTicks(10);
				if (shots) s.shot("open-" + o.id);
			}
		}
		check(s.ask(mc -> mc.gui.screen() instanceof MenuScreen), "every feature opens" + (world == null ? " without a world" : ""));
	}
	/** Loom opens in the menus before a world, by key and by button, and leads back there. */
	void title() {
		for (var screen : List.<java.util.function.Supplier<net.minecraft.client.gui.screens.Screen>>of(TitleScreen::new, () -> new JoinMultiplayerScreen(new TitleScreen()))) {
			s.test.setScreen(screen);
			s.test.waitTicks(40);
			var there = s.ask(mc -> mc.gui.screen());
			String name = there.getClass().getSimpleName();
			s.shot("button-" + name);
			s.in.pressKey(InputConstants.KEY_RSHIFT);
			s.test.waitTicks(12);
			check(s.ask(mc -> mc.gui.screen() instanceof MenuScreen), "the key opens Loom over " + name);
			s.in.pressKey(InputConstants.KEY_RSHIFT);
			s.test.waitTicks(20);
			check(s.ask(mc -> mc.gui.screen()) == there, "and it leads back");
			float scale = s.ask(mc -> (float) mc.getWindow().getGuiScale());
			var button = s.ask(mc -> there.children().stream().filter(w -> w instanceof loom.client.ui.Chip b && b.getMessage().getString().equals("Loom")).map(w -> (loom.client.ui.Chip) w).findFirst().orElseThrow());
			s.in.setCursorPos((button.getX() + 10) * scale, 16 * scale);
			s.test.waitTicks(14);
			s.shot("weaving-" + name);
			s.test.waitTicks(10);
			s.shot("turning-" + name);
			s.click((button.getX() + 10) * scale, 16 * scale);
			s.test.waitTicks(12);
			s.shot("over-" + name);
			check(s.ask(mc -> mc.gui.screen() instanceof MenuScreen), "the button opens it, too");
			check(s.ask(mc -> there.children().stream().filter(w -> w instanceof loom.client.ui.Chip).map(w -> (loom.client.ui.Chip) w).allMatch(a -> there.children().stream().noneMatch(w -> w != a && w instanceof net.minecraft.client.gui.components.AbstractButton b && b.getX() < a.getRight() && a.getX() < b.getRight() && b.getY() < a.getBottom() && a.getY() < b.getBottom()))), "no button covers another one");
			s.click(X + 1250, Y + 58);
			s.test.waitTicks(4);
			s.shot("accounts-" + name);
			s.click(X + 700, Y + 700);
			s.test.waitTicks(2);
		}
		s.test.setScreen(() -> new HudScreen(null));
		s.test.waitTicks(10);
		s.shot("editor-title");
		pictures(false);
		s.test.setScreen(TitleScreen::new);
		s.test.waitTicks(5);
	}

	void menu() {
		s.run(mc -> Setups.ready().getFirst().use());
		open();
		category(2);
		line(1);
		s.shot("hitbox");
		category(0);

		s.click(X + 900, Y + 58);
		s.in.typeChars("fulltext");
		check(search().equals("fulltext"), "a click on the field and typing searches");
		control('a');
		control('c');
		s.in.typeChars("x");
		check(search().equals("x"), "Ctrl+A selects, so typing replaces everything");
		control('v');
		check(search().equals("xfulltext"), "Ctrl+C and Ctrl+V copy and paste");
		keys(InputConstants.KEY_HOME, InputConstants.KEY_DELETE, InputConstants.KEY_RIGHT, InputConstants.KEY_BACKSPACE);
		check(search().equals("ulltext"), "Home, Delete, arrows and Backspace move and delete");
		control('a');
		control('x');
		check(search().isEmpty(), "Ctrl+X cuts");
		s.in.typeChars("reach");
		control('a');
		s.test.waitTicks(4);
		s.shot("search-selected");
		keys(InputConstants.KEY_ESCAPE);

		s.click(X + 150, Y + 860 - 36 - 92);
		s.test.waitTicks(15);
		s.shot("setups");
		// The second of the ready ones is the small one.
		s.click(X + 1100, LINES + 150);
		s.test.waitTicks(10);
		check(s.ask(mc -> Setups.now().name().equals("Minimal") && !Options.get("fps").active() && Options.get("crosshair").active()), "a setup switches everything at once");
		s.run(mc -> Options.get("combo").set(1));
		check(s.ask(mc -> Setups.now() == null), "a change makes it something of its own");
		s.run(mc -> Setups.ready().get(2).use());
		check(s.ask(mc -> Setups.own().stream().anyMatch(o -> o.name().equals("Before PvP") && o.places().containsKey("armor"))), "what was not saved is kept before changing");
		s.run(mc -> {
			Options.get("words").set(1);
			Setups.ready().getFirst().use();
			check(Options.get("words").get() == 1 && Options.PLACES.isEmpty(), "a setup leaves the chat alone and puts places back");
			Setups.save("Mine");
			List.copyOf(Setups.own()).forEach(Setups::remove);
			check(Setups.now() == Setups.ready().getFirst(), "own ones can be removed");
			Options.get("words").set(0);
		});
		editor();
	}

	/** What a module costs while it is off, and that it can be switched in the game. */
	void modules() {
		var all = Options.MODULES.subList(0, Options.MODULES.size() - 1);
		s.run(mc -> all.forEach(m -> m.options().forEach(o -> o.set(1))));
		s.test.waitTicks(20);
		double on = cost("on");
		s.test.setScreen(() -> new MenuScreen(null));
		s.run(mc -> ((MenuScreen) mc.gui.screen()).go(Options.MODULES.size() - 1, 0));
		s.test.waitTicks(20);
		s.shot("modules");
		// Every switch of the list, from top to bottom.
		for (int i = 0; i < all.size(); i++) s.click(X + 360 + 984 - 22, Y + 116 + 44 + 72 * i + 36);
		s.test.waitTicks(3);
		s.shot("modules-off");
		check(s.ask(mc -> all.stream().allMatch(m -> m.option().get() == 0 && m.options().stream().noneMatch(loom.client.Option::active))), "the game's settings switch every module off, with everything in it");
		s.test.setScreen(() -> null);
		double off = cost("off");
		check(off < 5_000 && off < on / 3, "switched off they cost next to nothing");
		s.run(mc -> {
			var text = net.minecraft.network.chat.Component.literal("Hello " + mc.getUser().getName());
			check(loom.client.chat.Chat.arrived(text, c -> { }) == text, "a message goes through untouched");
			all.forEach(m -> {
				m.option().set(1);
				m.options().forEach(o -> o.set(o.usual));
			});
		});
		check(s.ask(mc -> Options.get("zoom").active()), "and they come back without a restart");
	}
	private double cost(String what) {
		s.test.waitTicks(5);
		s.run(mc -> Hud.cost = 0);
		s.test.waitTicks(40);
		double ns = s.ask(mc -> Hud.cost);
		System.out.printf("LOOM cost modules %s: %.1f microseconds per picture%n", what, ns / 1000);
		return ns;
	}

	/** A scoreboard like those of big servers: a logo, and a frame of one strip per line that lies left of the text's place. */
	void board() {
		String font = ",font:\"loom-client-test:board\"}";
		for (String c : List.of("objectives add smp dummy {text:\"<@\"" + font, "objectives modify smp numberformat blank", "objectives setdisplay sidebar smp")) world.getServer().runCommand("scoreboard " + c);
		for (int i = 1; i < 6; i++) {
			world.getServer().runCommand("scoreboard players set L" + i + " smp " + (9 - i));
			world.getServer().runCommand("scoreboard players display name L" + i + " smp [{text:\"<#>\"" + font + ",{text:\"Kills " + i + "\"},{text:\"=\"" + font + "]");
		}
		s.test.waitTicks(10);
		var board = Hud.PARTS.get(3);
		float[] size = s.ask(mc -> new float[] { board.width(false), board.high() });
		// 23 pixels of the logo above the first line, then the title's line and five more.
		check(size[0] >= 121 * 3 && size[0] < 150 * 3 && size[1] == (23 + 6 * 9) * 3, "logo and frame belong to the scoreboard: " + size[0] + " x " + size[1]);
		for (int percent : new int[] { 100, 115, 130 }) {
			s.run(mc -> Options.get("board.size").set(percent));
			s.test.waitTicks(3);
			int rows = 0, gaps = 0, high = Math.round(5 * 27 * percent / 100f);
			try {
				var picture = javax.imageio.ImageIO.read(s.shot("board-" + percent).toFile());
				// Through the frame's left border.
				int x = Math.round(1920 - 12 - size[0] * percent / 100) + 3, first = -1, last = 0;
				for (int y = 0; y < 1080; y++) if ((picture.getRGB(x, y) & 0xFFFFFF) == 0x8C50DC) {
					if (first < 0) first = y;
					last = y;
					rows++;
				}
				gaps = last - first + 1 - rows;
			} catch (java.io.IOException e) {
				throw new AssertionError(e);
			}
			check(gaps == 0 && Math.abs(rows - high) <= 1, "the frame has no gaps at " + percent + " %: " + rows + " of " + high + ", " + gaps + " missing");
		}
		s.run(mc -> Options.get("board.size").set(100));
		s.test.setScreen(() -> new HudScreen(null));
		s.test.waitTicks(20);
		s.shot("board-editor");
		s.test.setScreen(() -> null);
		world.getServer().runCommand("scoreboard objectives remove smp");
	}

	private void editor() {
		world.getServer().runCommand("scoreboard objectives add money dummy \"SkyWorld\"");
		world.getServer().runCommand("scoreboard players set Legend money 12");
		world.getServer().runCommand("scoreboard objectives setdisplay sidebar money");
		s.test.waitTicks(10);
		s.test.setScreen(() -> new HudScreen(null));
		s.test.waitTicks(20);
		s.shot("editor");
		var board = Hud.PARTS.get(3);
		check(s.ask(mc -> board.width(false) > 0 && board.wide() == board.width(false)), "the editor shows the real scoreboard");
		// The combo is not there yet.
		s.click(790, 76);
		s.test.waitTicks(4);
		s.shot("editor-add");
		s.in.typeChars("combo");
		s.test.waitTicks(3);
		keys(InputConstants.KEY_RETURN);
		s.test.waitTicks(15);
		check(Options.get("combo").active(), "a part is found and added");
		s.shot("editor-panel");
		keys(InputConstants.KEY_DELETE);
		check(!Options.get("combo").active(), "and removed again");
		control('z');
		check(Options.get("combo").active(), "Undo brings it back");
		control('z');
		// Pull the scoreboard's corner. It holds on to the right edge, so it grows to the left.
		float[] box = s.ask(mc -> new float[] { 1920 - 12 - board.wide(), 540 - board.high() / 2, board.high() });
		s.in.setCursorPos(box[0] + 40, box[1] + 30);
		s.test.waitTicks(4);
		s.in.setCursorPos(box[0] - 14, box[1] + box[2] + 14);
		s.test.waitTicks(4);
		s.shot("editor-corners");
		s.in.holdMouse(InputConstants.MOUSE_BUTTON_LEFT);
		s.test.waitTicks(2);
		s.in.setCursorPos(box[0] - 150, box[1] + box[2] + 60);
		s.test.waitTicks(3);
		s.in.releaseMouse(InputConstants.MOUSE_BUTTON_LEFT);
		s.test.waitTicks(3);
		check(Options.get("board.size").get() > 120, "the corner changes the size: " + Options.get("board.size").get());
		control('z');
		check(Options.get("board.size").get() == 100, "Undo also knows the size");
		s.test.setScreen(() -> null);
		world.getServer().runCommand("scoreboard objectives remove money");
	}

	/** What the menu and the blur cost. Printed, because it depends on the PC. */
	void speed() {
		s.run(mc -> {
			mc.options.enableVsync().set(false);
			mc.options.framerateLimit().set(260);
			mc.options.inactivityFpsLimit();
		});
		rate("the game alone");
		for (int kind = 0; kind < 5; kind++) {
			int k = kind;
			s.run(mc -> {
				Options.get("motion").set(1);
				Options.get("motion.type").set(k);
			});
			rate("blur " + Options.get("motion.type").choices.get(k));
		}
		s.run(mc -> Options.get("motion").set(0));
		open();
		rate("the menu as a list");
		for (int[] at : new int[][] { { 2, 1 }, { 0, 1 }, { 1, 1 } }) {
			s.run(mc -> ((MenuScreen) mc.gui.screen()).go(at[0], at[1]));
			rate("the menu with " + Options.MODULES.get(at[0]).options().get(at[1]).name);
		}
		s.click(X + 150, Y + 860 - 36 - 92);
		rate("the setups");
	}
	private void rate(String what) {
		s.test.waitTicks(50);
		int fps = s.ask(mc -> mc.getFps());
		System.out.printf("LOOM cost %s: %d fps, %.2f ms%n", what, fps, 1000.0 / fps);
	}

	/** Turns a little in every picture, not only in every tick, and keeps what was seen. */
	private static void spin(net.minecraft.client.Minecraft mc, int left, String name) {
		if (left == 0) {
			net.minecraft.client.Screenshot.grab(mc.gameDirectory, name, mc.gameRenderer.mainRenderTarget(), 1, m -> { });
			return;
		}
		mc.player.turn(22, 5);
		mc.schedule(() -> spin(mc, left - 1, name));
	}
	void motion() {
		world.getServer().runCommand("time set noon");
		world.getServer().runCommand("execute at @a run fill ~-20 ~ ~8 ~20 ~4 ~8 minecraft:bookshelf");
		world.getServer().runCommand("execute as @a at @s run tp @s ~ ~ ~ 0 0");
		world.getServer().runCommand("item replace entity @a weapon.mainhand with diamond_sword");
		s.run(mc -> {
			Options.get("motion").set(1);
			Options.get("motion.type").set(3);
			Options.get("motion.strength").set(100);
			float fast = (float) Math.pow(loom.client.look.Motion.kept(1 / 240f), 240 / 60f), slow = loom.client.look.Motion.kept(1 / 60f);
			check(Math.abs(fast - slow) < 0.01, "the blur is the same at 60 and 240 frames");
			float[] shares = loom.client.look.Motion.shares(new float[] { 0.01f, 0.01f, 0.01f, 0.01f, 0.01f, 0.01f }), slowly = loom.client.look.Motion.shares(new float[] { 0.2f, 0.2f, 0.2f, 0.2f, 0.2f, 0.2f });
			check(Math.abs(shares[0] - shares[6]) < 0.001 && slowly[0] > 0.7 && slowly[2] == 0, "pictures count evenly, old ones do not");
			// A quarter turn to the side: what is in the middle now was at the edge before.
			var p = new org.joml.Matrix4f().setPerspective((float) Math.toRadians(90), 1, 100, 0.05f, true);
			var now = p.mul(new org.joml.Matrix4f().rotationY((float) Math.toRadians(45)), new org.joml.Matrix4f());
			var was = loom.client.look.Motion.back(now, net.minecraft.world.phys.Vec3.ZERO, p, net.minecraft.world.phys.Vec3.ZERO).transformProject(new org.joml.Vector3f(0, 0, 0.01f));
			check(Math.abs(Math.abs(was.x) - 1) < 0.01 && Math.abs(was.y) < 0.01, "the way of the camera is found: " + was);
		});
		for (int kind = 0; kind < 5; kind++) {
			int k = kind;
			s.run(mc -> {
				Options.get("motion.type").set(k);
				mc.player.setYRot(0);
				mc.player.setXRot(0);
			});
			s.test.waitTicks(10);
			String name = Options.get("motion.type").choices.get(k).toLowerCase(java.util.Locale.ROOT);
			check(s.ask(mc -> mc.gameRenderer.getAppliedPostEffects().stream().anyMatch(e -> e.getPath().equals("motion_" + name))), "the game runs " + name);
			if (k == 0) s.real("motion-still");
			s.run(mc -> spin(mc, 14, "loom-motion-" + name + ".png"));
			s.test.waitTicks(10);
		}
		s.run(mc -> Options.get("motion").set(0));
		s.test.waitTicks(3);
		check(s.ask(mc -> mc.gameRenderer.getAppliedPostEffects().stream().noneMatch(e -> e.getPath().startsWith("motion"))), "and stops when it is off");
		s.run(mc -> List.of("motion.type", "motion.strength").forEach(id -> Options.get(id).set(Options.get(id).usual)));
	}
}
