package de.minebot;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

/** Einstiegspunkt: Taste M (Start/Stopp), Tick und Statusanzeige. */
public class MineBotClient implements ClientModInitializer {
	public static final String MOD_ID = "minebot";
	private static KeyMapping key;

	@Override
	public void onInitializeClient() {
		MineConfig.load();
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
		key = V.key("key.minebot.toggle", 'M', category);
		ClientTickEvents.END_CLIENT_TICK.register(MineBotClient::onEndTick);
		V.hud(Identifier.fromNamespaceAndPath(MOD_ID, "status"),
			graphics -> Miner.INSTANCE.drawHud(graphics));
	}

	private static void onEndTick(Minecraft mc) {
		Updater.tick();
		while (key.consumeClick()) {
			if (Miner.INSTANCE.isActive()) {
				Miner.INSTANCE.stop("Gestoppt – du hast wieder die Kontrolle. Mit M kannst du später fortsetzen.");
			} else if (mc.player != null && V.screen() == null) {
				V.setScreen(new MineScreen());
			}
		}
		Miner.INSTANCE.tick(mc);
	}
}
