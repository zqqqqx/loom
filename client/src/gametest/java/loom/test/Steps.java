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
	void shot(String name) {
		System.out.println("LOOM shot " + test.takeScreenshot("loom-" + name));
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
