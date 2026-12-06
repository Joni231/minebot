package de.minebot.meteor;

import meteordevelopment.meteorclient.addons.GithubRepo;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.world.item.Items;

/** Meteor-Addon: der Bot als Modul "mining-bot" in der Kategorie "Mining-Bot". */
public class Addon extends MeteorAddon {
	public static final Category CATEGORY = new Category("Mining-Bot", Items.DIAMOND_PICKAXE::getDefaultInstance);
	public static MiningBotModule MODULE;

	@Override
	public void onInitialize() {
		MineBotClient.init();
		MODULE = new MiningBotModule();
		Modules.get().add(MODULE);
	}

	@Override
	public void onRegisterCategories() {
		Modules.registerCategory(CATEGORY);
	}

	@Override
	public String getPackage() {
		return "de.minebot.meteor";
	}

	@Override
	public GithubRepo getRepo() {
		return new GithubRepo("Joni231", "minebot");
	}
}
