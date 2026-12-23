package dev.lyn1.mymod;

import dev.lyn1.mymod.bot.PvpBot;
import dev.lyn1.mymod.bot.fight.FightController;
import dev.lyn1.mymod.bot.jumpreset.JumpResetController;
import dev.lyn1.mymod.bot.target.BotTarget;
import dev.lyn1.mymod.bot.jumpreset.selftest.JumpResetSelfTest;
import dev.lyn1.mymod.bot.test.TestWalkKey;
import dev.lyn1.mymod.config.BotConfig;
import dev.lyn1.mymod.input.ExternalInput;
import dev.lyn1.mymod.input.VirtualKeyboard;
import dev.lyn1.mymod.input.selftest.KeyboardSelfTest;
import net.fabricmc.api.ClientModInitializer;

import net.minecraft.resources.Identifier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class MyModClient implements ClientModInitializer {
	public static final String MOD_ID = "mymod";

	// Use the mod id as the logger name so it's clear which mod wrote each line.
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitializeClient() {
		// Runs once on the client when Fabric loads the mod.
		BotConfig.load();
		ExternalInput.init(() -> BotConfig.get().externalKeystrokes);
		VirtualKeyboard.init();
		JumpResetController.init(() -> BotConfig.get().jumpReset());
		BotTarget.init(() -> BotConfig.get().teleportDistance);
		FightController.init(() -> BotConfig.get().fight());
		PvpBot.init();
		TestWalkKey.init();
		KeyboardSelfTest.init();
		JumpResetSelfTest.init();
		LOGGER.info("My Mod client initialized");
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
