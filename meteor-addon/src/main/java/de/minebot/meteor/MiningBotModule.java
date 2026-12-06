package de.minebot.meteor;

import meteordevelopment.meteorclient.systems.modules.Module;
import net.minecraft.client.gui.screens.Screen;

/**
 * Meteor-Modul: Einschalten oeffnet das Menue des Bots, Ausschalten stoppt ihn.
 * Bricht der Bot von selbst ab (oder du schliesst das Menue ohne Start), schaltet sich das Modul aus.
 */
public class MiningBotModule extends Module {
	private int grace = 0;

	public MiningBotModule() {
		super(Addon.CATEGORY, "mining-bot", "Strip-Mining-Bot. Einschalten: Menue oeffnet sich (Start/Fortsetzen). Ausschalten: Bot stoppt.");
	}

	@Override
	public void onActivate() {
		grace = 5;
		if (mc.player != null && !Miner.INSTANCE.isActive() && mc.gui.screen() == null) mc.gui.setScreen(new MineScreen());
	}

	@Override
	public void onDeactivate() {
		if (Miner.INSTANCE.isActive()) Miner.INSTANCE.stop("Gestoppt – du hast wieder die Kontrolle. Über das Meteor-Modul kannst du später fortsetzen.");
	}

	/** Jeden Tick: Modul aus, wenn weder der Bot laeuft noch sein Menue offen ist. */
	public void sync() {
		if (!isActive()) return;
		if (grace > 0) {
			grace--;
			return;
		}
		if (Miner.INSTANCE.isActive()) return;
		Screen s = mc.gui.screen();
		if (s instanceof MineScreen) return;
		toggle();
	}
}
