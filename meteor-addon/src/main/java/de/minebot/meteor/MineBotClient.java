package de.minebot.meteor;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

/** Meteor-Version: Tick und Statusanzeige. */
public class MineBotClient {
	public static final String MOD_ID = "minebot";

	public static void init() {
		MineConfig.load();
		ClientTickEvents.END_CLIENT_TICK.register(MineBotClient::onEndTick);
		V.hud(Identifier.fromNamespaceAndPath(MOD_ID, "status"),
			graphics -> Miner.INSTANCE.drawHud(graphics));
	}

	private static void onEndTick(Minecraft mc) {
		Updater.tick();
		Miner.INSTANCE.tick(mc);
		if (Addon.MODULE != null) Addon.MODULE.sync();
	}
}
