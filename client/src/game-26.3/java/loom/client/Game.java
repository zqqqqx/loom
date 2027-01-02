package loom.client;

import com.mojang.authlib.services.MinecraftServicesDiscoveryService;
import java.net.Proxy;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.material.FogType;

/** What is different in Minecraft 26.3. The same class exists once per game version. */
public final class Game {
	private Game() { }

	public static void sprite(GuiGraphicsExtractor g, Identifier sprite, int x, int y, int size) {
		g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x, y, size, size);
	}

	public static MinecraftServicesDiscoveryService services(Proxy proxy) {
		return MinecraftServicesDiscoveryService.create(proxy, true);
	}
	/** Only newer games hold a live connection for friends. */
	public static void closeSignals(Minecraft mc) { }
	public static FogType fluid(Camera camera) {
		return camera.getFluidInCamera();
	}

	public abstract static class LoomScreen extends Screen {
		protected LoomScreen(String title) {
			super(Component.literal(title));
		}
		protected abstract void draw(GuiGraphicsExtractor g);
		@Override
		public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float d) {
			draw(g);
		}
		@Override
		public void extractBackground(GuiGraphicsExtractor g, int x, int y, float d) { }
	}
}
