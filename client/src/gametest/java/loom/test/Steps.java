package loom.test;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.function.Consumer;
import java.util.function.Function;
import net.fabricmc.fabric.api.client.gametest.v1.TestInput;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;

/** What every test needs. */
final class Steps {
	final ClientGameTestContext test;
	final TestInput in;

	Steps(ClientGameTestContext test) {
		this.test = test;
		in = test.getInput();
	}
	java.nio.file.Path shot(String name) {
		var file = test.takeScreenshot("loom-" + name);
		System.out.println("LOOM shot " + file);
		return file;
	}
	/** The picture as it was on the screen. The other way leaves out shapes like hitboxes, also Minecraft's own. */
	void real(String name) {
		run(mc -> net.minecraft.client.Screenshot.grab(mc.gameDirectory, "loom-" + name + ".png", mc.gameRenderer.mainRenderTarget(), 1, m -> { }));
		test.waitTicks(15);
	}
	/** In pixels of a 1920x1080 window. */
	void click(double x, double y, int button) {
		in.setCursorPos(x, y);
		test.waitTick();
		in.pressMouse(button);
		test.waitTick();
	}
	void click(double x, double y) {
		click(x, y, InputConstants.MOUSE_BUTTON_LEFT);
	}
	void run(Consumer<Minecraft> what) {
		test.runOnClient(what::accept);
	}
	<T> T ask(Function<Minecraft, T> what) {
		return test.computeOnClient(what::apply);
	}
	static void check(boolean ok, String what) {
		if (!ok) throw new AssertionError(what);
		System.out.println("LOOM ok " + what);
	}
}
