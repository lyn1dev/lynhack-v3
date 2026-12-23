package dev.lyn1.mymod.config;

import dev.isxander.yacl3.api.ConfigCategory;
import dev.isxander.yacl3.api.Option;
import dev.isxander.yacl3.api.OptionDescription;
import dev.isxander.yacl3.api.OptionGroup;
import dev.isxander.yacl3.api.YetAnotherConfigLib;
import dev.isxander.yacl3.api.controller.BooleanControllerBuilder;
import dev.isxander.yacl3.api.controller.DoubleSliderControllerBuilder;
import dev.isxander.yacl3.api.controller.IntegerSliderControllerBuilder;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/** Builds the PvP bot settings screen with YetAnotherConfigLib. Mod Menu opens it from the mod list. */
public final class BotConfigScreen {
	private BotConfigScreen() {
	}

	public static Screen create(Screen parent) {
		return YetAnotherConfigLib.create(BotConfig.HANDLER, (defaults, config, builder) -> builder
				.title(Component.translatable("config.mymod.title"))

				.category(ConfigCategory.createBuilder()
						.name(Component.translatable("config.mymod.category.jump_reset"))

						.group(OptionGroup.createBuilder()
								.name(Component.translatable("config.mymod.group.behaviour"))
								.option(Option.<Boolean>createBuilder()
										.name(name("jumpResetEnabled"))
										.description(description("jumpResetEnabled"))
										.binding(defaults.jumpResetEnabled, () -> config.jumpResetEnabled, v -> config.jumpResetEnabled = v)
										.controller(o -> BooleanControllerBuilder.create(o).onOffFormatter().coloured(true))
										.build())
								.option(Option.<Double>createBuilder()
										.name(name("attemptChance"))
										.description(description("attemptChance"))
										.binding(defaults.attemptChance, () -> config.attemptChance, v -> config.attemptChance = v)
										.controller(BotConfigScreen::percent)
										.build())
								.option(Option.<Double>createBuilder()
										.name(name("successChance"))
										.description(description("successChance"))
										.binding(defaults.successChance, () -> config.successChance, v -> config.successChance = v)
										.controller(BotConfigScreen::percent)
										.build())
								.option(Option.<Integer>createBuilder()
										.name(name("lateMinMs"))
										.description(description("lateMinMs"))
										.binding(defaults.lateMinMs, () -> config.lateMinMs, v -> config.lateMinMs = v)
										.controller(o -> ms(o, 1, 250))
										.build())
								.option(Option.<Integer>createBuilder()
										.name(name("lateMaxMs"))
										.description(description("lateMaxMs"))
										.binding(defaults.lateMaxMs, () -> config.lateMaxMs, v -> config.lateMaxMs = v)
										.controller(o -> ms(o, 1, 250))
										.build())
								.option(yesNo("skipStunHits", defaults.skipStunHits, () -> config.skipStunHits, v -> config.skipStunHits = v))
								.option(Option.<Double>createBuilder()
										.name(name("stunHitDistance"))
										.description(description("stunHitDistance"))
										.binding(defaults.stunHitDistance, () -> config.stunHitDistance, v -> config.stunHitDistance = v)
										.controller(o -> DoubleSliderControllerBuilder.create(o)
												.range(2.5, 3.0)
												.step(0.01)
												.formatValue(v -> Component.literal(String.format(Locale.ROOT, "%.2f blocks", v))))
										.build())
								.option(Option.<Integer>createBuilder()
										.name(name("holdMinMs"))
										.description(description("holdMinMs"))
										.binding(defaults.holdMinMs, () -> config.holdMinMs, v -> config.holdMinMs = v)
										.controller(o -> ms(o, 1, 200))
										.build())
								.option(Option.<Integer>createBuilder()
										.name(name("holdMaxMs"))
										.description(description("holdMaxMs"))
										.binding(defaults.holdMaxMs, () -> config.holdMaxMs, v -> config.holdMaxMs = v)
										.controller(o -> ms(o, 1, 200))
										.build())
								.build())

						.group(OptionGroup.createBuilder()
								.name(Component.translatable("config.mymod.group.predictive"))
								.option(Option.<Boolean>createBuilder()
										.name(name("predictiveEnabled"))
										.description(description("predictiveEnabled"))
										.binding(defaults.predictiveEnabled, () -> config.predictiveEnabled, v -> config.predictiveEnabled = v)
										.controller(o -> BooleanControllerBuilder.create(o).onOffFormatter().coloured(true))
										.build())
								.option(Option.<Double>createBuilder()
										.name(name("beelineSuccessChance"))
										.description(description("beelineSuccessChance"))
										.binding(defaults.beelineSuccessChance, () -> config.beelineSuccessChance,
												v -> config.beelineSuccessChance = v)
										.controller(BotConfigScreen::percent)
										.build())
								.option(Option.<Double>createBuilder()
										.name(name("surprisedSuccessChance"))
										.description(description("surprisedSuccessChance"))
										.binding(defaults.surprisedSuccessChance, () -> config.surprisedSuccessChance,
												v -> config.surprisedSuccessChance = v)
										.controller(BotConfigScreen::percent)
										.build())
								.option(Option.<Integer>createBuilder()
										.name(name("beelineLateMinMs"))
										.description(description("beelineLateMinMs"))
										.binding(defaults.beelineLateMinMs, () -> config.beelineLateMinMs,
												v -> config.beelineLateMinMs = v)
										.controller(o -> ms(o, 1, 250))
										.build())
								.option(Option.<Integer>createBuilder()
										.name(name("beelineLateMaxMs"))
										.description(description("beelineLateMaxMs"))
										.binding(defaults.beelineLateMaxMs, () -> config.beelineLateMaxMs,
												v -> config.beelineLateMaxMs = v)
										.controller(o -> ms(o, 1, 250))
										.build())
								.option(Option.<Integer>createBuilder()
										.name(name("surprisedLateMinMs"))
										.description(description("surprisedLateMinMs"))
										.binding(defaults.surprisedLateMinMs, () -> config.surprisedLateMinMs,
												v -> config.surprisedLateMinMs = v)
										.controller(o -> ms(o, 1, 250))
										.build())
								.option(Option.<Integer>createBuilder()
										.name(name("surprisedLateMaxMs"))
										.description(description("surprisedLateMaxMs"))
										.binding(defaults.surprisedLateMaxMs, () -> config.surprisedLateMaxMs,
												v -> config.surprisedLateMaxMs = v)
										.controller(o -> ms(o, 1, 250))
										.build())
								.option(Option.<Double>createBuilder()
										.name(name("delayBaitSuccessChance"))
										.description(description("delayBaitSuccessChance"))
										.binding(defaults.delayBaitSuccessChance, () -> config.delayBaitSuccessChance,
												v -> config.delayBaitSuccessChance = v)
										.controller(BotConfigScreen::percent)
										.build())
								.option(Option.<Double>createBuilder()
										.name(name("baitJumpChance"))
										.description(description("baitJumpChance"))
										.binding(defaults.baitJumpChance, () -> config.baitJumpChance,
												v -> config.baitJumpChance = v)
										.controller(BotConfigScreen::percent)
										.build())
								.build())

						.group(OptionGroup.createBuilder()
								.name(Component.translatable("config.mymod.group.timing"))
								.option(Option.<Integer>createBuilder()
										.name(name("extraMarginMs"))
										.description(description("extraMarginMs"))
										.binding(defaults.extraMarginMs, () -> config.extraMarginMs, v -> config.extraMarginMs = v)
										.controller(o -> ms(o, 0, 20))
										.build())
								.option(Option.<Integer>createBuilder()
										.name(name("burstWindowMs"))
										.description(description("burstWindowMs"))
										.binding(defaults.burstWindowMs, () -> config.burstWindowMs, v -> config.burstWindowMs = v)
										.controller(o -> ms(o, 1, 100))
										.build())
								.option(Option.<Double>createBuilder()
										.name(name("soundMaxDistance"))
										.description(description("soundMaxDistance"))
										.binding(defaults.soundMaxDistance, () -> config.soundMaxDistance, v -> config.soundMaxDistance = v)
										.controller(o -> DoubleSliderControllerBuilder.create(o)
												.range(0.5, 8.0)
												.step(0.1)
												.formatValue(v -> Component.literal(String.format(Locale.ROOT, "%.1f blocks", v))))
										.build())
								.build())

						.group(OptionGroup.createBuilder()
								.name(Component.translatable("config.mymod.group.fov"))
								.option(yesNo("useExactFov", defaults.useExactFov, () -> config.useExactFov, v -> config.useExactFov = v))
								.option(Option.<Double>createBuilder()
										.name(name("aspectRatio"))
										.description(description("aspectRatio"))
										.binding(defaults.aspectRatio, () -> config.aspectRatio, v -> config.aspectRatio = v)
										.controller(o -> DoubleSliderControllerBuilder.create(o)
												.range(1.0, 3.0)
												.step(0.01)
												.formatValue(v -> Component.literal(String.format(Locale.ROOT, "%.2f", v))))
										.build())
								.option(yesNo("useLineOfSight", defaults.useLineOfSight, () -> config.useLineOfSight, v -> config.useLineOfSight = v))
								.build())

						.group(OptionGroup.createBuilder()
								.name(Component.translatable("config.mymod.group.targeting"))
								.option(Option.<Double>createBuilder()
										.name(name("teleportDistance"))
										.description(description("teleportDistance"))
										.binding(defaults.teleportDistance, () -> config.teleportDistance, v -> config.teleportDistance = v)
										.controller(o -> DoubleSliderControllerBuilder.create(o)
												.range(4.0, 64.0)
												.step(1.0)
												.formatValue(v -> Component.literal(String.format(Locale.ROOT, "%.0f blocks", v))))
										.build())
								.build())

						.group(OptionGroup.createBuilder()
								.name(Component.translatable("config.mymod.group.fight"))
								.option(yesNo("fightEnabled", defaults.fightEnabled, () -> config.fightEnabled, v -> config.fightEnabled = v))
								.option(yesNo("sprintHitsEnabled", defaults.sprintHitsEnabled, () -> config.sprintHitsEnabled,
										v -> config.sprintHitsEnabled = v))
								.option(yesNo("critHitsEnabled", defaults.critHitsEnabled, () -> config.critHitsEnabled,
										v -> config.critHitsEnabled = v))
								.option(Option.<Integer>createBuilder()
										.name(name("approachReactionMinMs"))
										.description(description("approachReactionMinMs"))
										.binding(defaults.approachReactionMinMs, () -> config.approachReactionMinMs,
												v -> config.approachReactionMinMs = v)
										.controller(o -> ms(o, 0, 200))
										.build())
								.option(Option.<Integer>createBuilder()
										.name(name("approachReactionMaxMs"))
										.description(description("approachReactionMaxMs"))
										.binding(defaults.approachReactionMaxMs, () -> config.approachReactionMaxMs,
												v -> config.approachReactionMaxMs = v)
										.controller(o -> ms(o, 0, 200))
										.build())
								.option(Option.<Integer>createBuilder()
										.name(name("sprintReactionMinMs"))
										.description(description("sprintReactionMinMs"))
										.binding(defaults.sprintReactionMinMs, () -> config.sprintReactionMinMs,
												v -> config.sprintReactionMinMs = v)
										.controller(o -> ms(o, 0, 200))
										.build())
								.option(Option.<Integer>createBuilder()
										.name(name("sprintReactionMaxMs"))
										.description(description("sprintReactionMaxMs"))
										.binding(defaults.sprintReactionMaxMs, () -> config.sprintReactionMaxMs,
												v -> config.sprintReactionMaxMs = v)
										.controller(o -> ms(o, 0, 200))
										.build())
								.option(Option.<Integer>createBuilder()
										.name(name("critReactionMinMs"))
										.description(description("critReactionMinMs"))
										.binding(defaults.critReactionMinMs, () -> config.critReactionMinMs,
												v -> config.critReactionMinMs = v)
										.controller(o -> ms(o, 0, 200))
										.build())
								.option(Option.<Integer>createBuilder()
										.name(name("critReactionMaxMs"))
										.description(description("critReactionMaxMs"))
										.binding(defaults.critReactionMaxMs, () -> config.critReactionMaxMs,
												v -> config.critReactionMaxMs = v)
										.controller(o -> ms(o, 0, 200))
										.build())
								.option(Option.<Double>createBuilder()
										.name(name("missChance"))
										.description(description("missChance"))
										.binding(defaults.missChance, () -> config.missChance, v -> config.missChance = v)
										.controller(BotConfigScreen::percent)
										.build())
								.option(Option.<Double>createBuilder()
										.name(name("missBand"))
										.description(description("missBand"))
										.binding(defaults.missBand, () -> config.missBand, v -> config.missBand = v)
										.controller(o -> DoubleSliderControllerBuilder.create(o)
												.range(0.0, 1.0)
												.step(0.05)
												.formatValue(v -> Component.literal(String.format(Locale.ROOT, "%.2f blocks", v))))
										.build())
								.option(yesNo("firstHitGroundOnly", defaults.firstHitGroundOnly, () -> config.firstHitGroundOnly,
										v -> config.firstHitGroundOnly = v))
								.option(Option.<Double>createBuilder()
										.name(name("firstHitDistance"))
										.description(description("firstHitDistance"))
										.binding(defaults.firstHitDistance, () -> config.firstHitDistance, v -> config.firstHitDistance = v)
										.controller(o -> DoubleSliderControllerBuilder.create(o)
												.range(3.0, 10.0)
												.step(0.1)
												.formatValue(v -> Component.literal(String.format(Locale.ROOT, "%.1f blocks", v))))
										.build())
								.option(yesNo("fightLogToFile", defaults.fightLogToFile, () -> config.fightLogToFile,
										v -> config.fightLogToFile = v))
								.option(yesNo("fightLogToChat", defaults.fightLogToChat, () -> config.fightLogToChat,
										v -> config.fightLogToChat = v))
								.build())

						.group(OptionGroup.createBuilder()
								.name(Component.translatable("config.mymod.group.input"))
								.option(yesNo("externalKeystrokes", defaults.externalKeystrokes, () -> config.externalKeystrokes,
										v -> config.externalKeystrokes = v))
								.build())

						.group(OptionGroup.createBuilder()
								.name(Component.translatable("config.mymod.group.logging"))
								.option(yesNo("logToFile", defaults.logToFile, () -> config.logToFile, v -> config.logToFile = v))
								.option(yesNo("logToChat", defaults.logToChat, () -> config.logToChat, v -> config.logToChat = v))
								.option(yesNo("logRejections", defaults.logRejections, () -> config.logRejections, v -> config.logRejections = v))
								.build())
						.build())
		).generateScreen(parent);
	}

	private static DoubleSliderControllerBuilder percent(Option<Double> option) {
		return DoubleSliderControllerBuilder.create(option)
				.range(0.0, 1.0)
				.step(0.01)
				.formatValue(v -> Component.literal(Math.round(v * 100) + "%"));
	}

	private static IntegerSliderControllerBuilder ms(Option<Integer> option, int min, int max) {
		return IntegerSliderControllerBuilder.create(option)
				.range(min, max)
				.step(1)
				.formatValue(v -> Component.literal(v + " ms"));
	}

	private static Option<Boolean> yesNo(String key, boolean def, java.util.function.Supplier<Boolean> getter,
			java.util.function.Consumer<Boolean> setter) {
		return Option.<Boolean>createBuilder()
				.name(name(key))
				.description(description(key))
				.binding(def, getter, setter)
				.controller(o -> BooleanControllerBuilder.create(o).yesNoFormatter().coloured(true))
				.build();
	}

	private static Component name(String key) {
		return Component.translatable("config.mymod." + key);
	}

	private static OptionDescription description(String key) {
		return OptionDescription.of(Component.translatable("config.mymod." + key + ".desc"));
	}
}
