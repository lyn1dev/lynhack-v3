package dev.lyn1.mymod.config;

import dev.isxander.yacl3.config.v2.api.ConfigClassHandler;
import dev.isxander.yacl3.config.v2.api.SerialEntry;
import dev.isxander.yacl3.config.v2.api.serializer.GsonConfigSerializerBuilder;
import dev.lyn1.mymod.MyModClient;
import dev.lyn1.mymod.bot.fight.FightSettings;
import dev.lyn1.mymod.bot.jumpreset.JumpResetSettings;
import net.fabricmc.loader.api.FabricLoader;

/** The PvP bot's settings, saved to {@code config/mymod-bot.json5}. Read values with {@code BotConfig.get()}. */
public class BotConfig {
	public static final ConfigClassHandler<BotConfig> HANDLER = ConfigClassHandler.createBuilder(BotConfig.class)
			.id(MyModClient.id("bot"))
			.serializer(config -> GsonConfigSerializerBuilder.create(config)
					.setPath(FabricLoader.getInstance().getConfigDir().resolve(MyModClient.MOD_ID + "-bot.json5"))
					.setJson5(true)
					.build())
			.build();

	@SerialEntry(comment = "When the bot is sprint-hit while sprinting at the attacker, it may jump on the first tick after the knockback to take less knockback.")
	public boolean jumpResetEnabled = true;

	@SerialEntry(comment = "How often the bot tries to jump-reset a sprint hit that passed every check (0 to 1). 0.9 = 9 out of 10 such hits.")
	public double attemptChance = 0.9;

	@SerialEntry(comment = "How often an attempt is on time (0 to 1). The other attempts press jump a little too late, so the jump reset fails. 0.6 = 6 out of 10 attempts work.")
	public double successChance = 0.6;

	@SerialEntry(comment = "How late a failed attempt presses jump, at least, in ms after the last millisecond the tick could still see (random from this to lateMaxMs; swapped if higher than lateMaxMs).")
	public int lateMinMs = 1;

	@SerialEntry(comment = "How late a failed attempt presses jump, at most, in ms after the last millisecond the tick could still see (random from lateMinMs to this; swapped if lower than lateMinMs). Up to 50 lands on the next tick, when the bot is already in the air.")
	public int lateMaxMs = 50;

	@SerialEntry(comment = "Scale success chance and late-press delay dynamically based on how predictable the attacker's left-to-right movement is inside the bot's FOV (steady straight-on vs neutral vs erratic A-D strafing / surprised pop-in). Base successChance and lateMinMs..lateMaxMs act as the neutral (0.5) anchor.")
	public boolean predictiveEnabled = true;

	@SerialEntry(comment = "Success-chance anchor (0 to 1) when an attacker moves steadily straight-on in the bot's FOV (predictability = 1.0). Never drops below base successChance.")
	public double beelineSuccessChance = 0.92;

	@SerialEntry(comment = "Success-chance anchor (0 to 1) when an attacker moves erratically left-to-right in the FOV or surprises the bot (predictability = 0.0). Never exceeds base successChance.")
	public double surprisedSuccessChance = 0.20;

	@SerialEntry(comment = "Minimum lateness (ms) for a missed jump reset on a steady straight-on hit (predictability = 1.0; swapped if higher than beelineLateMaxMs).")
	public int beelineLateMinMs = 1;

	@SerialEntry(comment = "Maximum lateness (ms) for a missed jump reset on a steady straight-on hit (predictability = 1.0; swapped if lower than beelineLateMinMs).")
	public int beelineLateMaxMs = 35;

	@SerialEntry(comment = "Minimum lateness (ms) when surprised or hit by erratic left-to-right movement (predictability = 0.0; swapped if higher than surprisedLateMaxMs).")
	public int surprisedLateMinMs = 80;

	@SerialEntry(comment = "Maximum lateness (ms) when surprised or hit by erratic left-to-right movement (predictability = 0.0; swapped if lower than surprisedLateMinMs).")
	public int surprisedLateMaxMs = 120;

	@SerialEntry(comment = "Success-chance floor (0 to 1) when caught by a deliberate delay bait after a consistent rhythm. Shares the surprisedLateMinMs..surprisedLateMaxMs window.")
	public double delayBaitSuccessChance = 0.08;

	@SerialEntry(comment = "Chance (0 to 1) that the bot pre-jumps early when the opponent had at least 4 consistent hits in a row and then deliberately delays the next hit while in reach. 0 disables early bait-jumps.")
	public double baitJumpChance = 0.25;

	@SerialEntry(comment = "Do not jump-reset a stun hit: a hit from an attacker the bot could not hit back right now, even with perfect aim (the attacker's hitbox, where the bot sees it, is at least the stun hit distance away or hidden behind blocks). A jump reset there only keeps the bot in place for the next stun hit.")
	public boolean skipStunHits = false;

	@SerialEntry(comment = "How far away the attacker's hitbox must be (from the bot's eye, with the best possible aim) for a hit to count as a stun hit, 2.5 to 3.0 blocks. 3.0 is the full reach; lower also counts hits the bot could only just answer.")
	public double stunHitDistance = 2.85;

	@SerialEntry(comment = "Shortest time the jump key is held, in ms. Each press holds it for a random time between the minimum and maximum hold (they are swapped if the minimum is higher).")
	public int holdMinMs = 60;

	@SerialEntry(comment = "Longest time the jump key is held, in ms. Each press holds it for a random time between the minimum and maximum hold.")
	public int holdMaxMs = 70;

	@SerialEntry(comment = "Milliseconds taken off the end of the random press window. 0 lets the press land as late as the last millisecond the tick can still see.")
	public int extraMarginMs = 0;

	@SerialEntry(comment = "Longest time from the knockback sound to the knockback itself that still counts as one hit. The server sends the four hit packets together, so they normally arrive within 1 ms.")
	public int burstWindowMs = 20;

	@SerialEntry(comment = "The knockback sound plays at the attacker's position. If it is further than this from the attacker the bot sees, the hit is ignored (it came from another fight).")
	public double soundMaxDistance = 3.0;

	@SerialEntry(comment = "Yes: use the game's own eased field of view (exactly what is drawn). No: work it out from the player's speed effects directly.")
	public boolean useExactFov = true;

	@SerialEntry(comment = "Screen width divided by height, used for the field-of-view check only when the game window has no size (headless). 16:9 is 1.78.")
	public double aspectRatio = 16.0 / 9.0;

	@SerialEntry(comment = "Also require a clear line of sight to the attacker (no blocks in between).")
	public boolean useLineOfSight = false;

	@SerialEntry(comment = "Write every jump reset to logs/mymod-jumpreset.log and logs/mymod-jumpreset.csv in the game folder.")
	public boolean logToFile = true;

	@SerialEntry(comment = "Show a one-line result for every jump reset in the bot's chat.")
	public boolean logToChat = false;

	@SerialEntry(comment = "Also log sprint hits the bot did not jump-reset, with the reason (a failed check or the attempt roll).")
	public boolean logRejections = true;

	@SerialEntry(comment = "Targeting: moving further than this many blocks in one tick counts as a teleport. A teleported target (or a teleported bot) is no longer the target.")
	public double teleportDistance = 10.0;

	@SerialEntry(comment = "Input (Windows): also mirror virtual key and mouse presses through Windows SendInput with zero delay while the game window is focused, so external overlays (such as Medal) and GLFW-level keystroke mods see the bot's inputs. Never sends OS input while unfocused, and releases held OS keys immediately if focus is lost.")
	public boolean externalKeystrokes = true;

	@SerialEntry(comment = "Fight back: the bot attacks its target with sprint hits and crits. With no target, it attacks the first player under its crosshair, and that player becomes the target.")
	public boolean fightEnabled = true;

	@SerialEntry(comment = "Fight back: throw sprint hits (the server sees the bot sprinting, attack charged past 90%, not falling, target under the crosshair).")
	public boolean sprintHitsEnabled = true;

	@SerialEntry(comment = "Fight back: throw crits (the server does not see the bot sprinting, attack charged past 90%, in the air with a fall distance above 0 (vanilla's crit check, no velocity check), target under the crosshair).")
	public boolean critHitsEnabled = true;

	@SerialEntry(comment = "Sprint-hit reaction, in ms, when the target comes into reach from outside while moving steadily across the bot's view (minimum).")
	public int approachReactionMinMs = 0;

	@SerialEntry(comment = "Sprint-hit reaction, in ms, when the target comes into reach from outside while moving steadily across the bot's view (maximum).")
	public int approachReactionMaxMs = 5;

	@SerialEntry(comment = "Sprint-hit reaction, in ms, in every other case, when the target's left-to-right movement in the bot's view is steady. More erratic movement moves it toward the maximum.")
	public int sprintReactionMinMs = 15;

	@SerialEntry(comment = "Sprint-hit reaction, in ms, when the target's left-to-right movement in the bot's view is fully erratic.")
	public int sprintReactionMaxMs = 55;

	@SerialEntry(comment = "Crit reaction, in ms (minimum). Crits are timed to the first tick the bot has fallen, so this is tight.")
	public int critReactionMinMs = 1;

	@SerialEntry(comment = "Crit reaction, in ms (maximum).")
	public int critReactionMaxMs = 10;

	@SerialEntry(comment = "Reach sense: chance (0 to 1) that the bot clicks anyway when the target is just outside reach, as if it were hittable. Shared by sprint hits and crits. The click misses and resets the attack charge.")
	public double missChance = 0.08;

	@SerialEntry(comment = "Reach sense: how far past the bot's reach (in blocks) the target can be for a reach-sense miss.")
	public double missBand = 0.2;

	@SerialEntry(comment = "First hit on a target: sprint hits only from the ground, never mid-air (a sprint hit on the way up is a bad opener; land a crit instead). The first hit is armed with no target, a new target, or the target further than firstHitDistance.")
	public boolean firstHitGroundOnly = true;

	@SerialEntry(comment = "The first hit is armed again when the target is further than this many blocks (bot's eye to the target's hitbox).")
	public double firstHitDistance = 4.5;

	@SerialEntry(comment = "Write every fight click and attack to logs/mymod-fight.log.")
	public boolean fightLogToFile = true;

	@SerialEntry(comment = "Show every fight click and attack in the bot's chat.")
	public boolean fightLogToChat = false;

	public static BotConfig get() {
		return HANDLER.instance();
	}

	/** The jump-reset settings as the snapshot the bot reads every tick. */
	public JumpResetSettings jumpReset() {
		return new JumpResetSettings(jumpResetEnabled, attemptChance, successChance, lateMinMs, lateMaxMs, holdMinMs,
				holdMaxMs, extraMarginMs, burstWindowMs, soundMaxDistance, useExactFov, aspectRatio, useLineOfSight,
				skipStunHits, stunHitDistance, logToFile, logToChat, logRejections, predictiveEnabled,
				beelineSuccessChance, surprisedSuccessChance, beelineLateMinMs, beelineLateMaxMs, surprisedLateMinMs,
				surprisedLateMaxMs, delayBaitSuccessChance, baitJumpChance);
	}

	/** Reads the file, then writes it back so options added in an update appear in it with their defaults. */
	/** Attack-key holds reuse the jump key's hold settings. */
	public FightSettings fight() {
		return new FightSettings(fightEnabled, sprintHitsEnabled, critHitsEnabled, approachReactionMinMs,
				approachReactionMaxMs, sprintReactionMinMs, sprintReactionMaxMs, critReactionMinMs, critReactionMaxMs,
				missChance, missBand, holdMinMs, holdMaxMs, fightLogToFile, fightLogToChat, firstHitGroundOnly,
				firstHitDistance);
	}

	public static void load() {
		HANDLER.load();
		HANDLER.save();
	}

	public static void save() {
		HANDLER.save();
	}
}
