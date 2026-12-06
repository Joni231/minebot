package de.minebot;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import org.lwjgl.sdl.SDLScancode;

/** Einstiegspunkt: Taste M (Start/Stopp), Tick und Statusanzeige. */
public class MineBotClient implements ClientModInitializer {
	public static final String MOD_ID = "minebot";
	private static KeyMapping key;

	@Override
	public void onInitializeClient() {
		MineConfig.load();
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
		key = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.minebot.toggle", SDLScancode.SDL_SCANCODE_M, category));
		ClientTickEvents.END_CLIENT_TICK.register(MineBotClient::onEndTick);
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(MOD_ID, "status"),
			(graphics, deltaTracker) -> Miner.INSTANCE.drawHud(graphics));
	}

	private static void onEndTick(Minecraft mc) {
		while (key.consumeClick()) {
			if (Miner.INSTANCE.isActive()) {
				Miner.INSTANCE.stop("Gestoppt – du hast wieder die Kontrolle. Mit M kannst du später fortsetzen.");
			} else if (mc.player != null && mc.gui.screen() == null) {
				mc.gui.setScreen(new MineScreen());
			}
		}
		Miner.INSTANCE.tick(mc);
	}
}
