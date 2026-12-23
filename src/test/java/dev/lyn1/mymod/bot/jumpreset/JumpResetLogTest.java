package dev.lyn1.mymod.bot.jumpreset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JumpResetLogTest {
	private static final double T0 = 1_234_567.890;

	private static JumpResetAttempt ok() {
		JumpResetAttempt a = new JumpResetAttempt(12);
		a.result = JumpResetAttempt.Result.OK;
		a.hitReason = HitStamp.Reason.SPRINT_HIT;
		a.attackerId = 57;
		a.attackerName = "Steve";
		a.velocityMs = T0;
		a.soundMs = T0 - 0.061;
		a.damageMs = T0 - 0.040;
		a.hurtMs = T0 - 0.022;
		a.appliedMs = T0 + 7.412;
		a.tickAtApply = 4567;
		a.pendingTicksAtApply = 0;
		a.msPerTick = 50;
		a.onGround = true;
		a.vy = 0.4;
		a.sprinting = true;
		a.soundToAttacker = 2.41;
		a.fovChecked = true;
		a.fovVisible = true;
		a.fovAngleDeg = 8.3;
		a.fovDeg = 80.5;
		a.aspect = 1.78;
		a.attemptRoll = 0.4132;
		a.attemptChance = 0.8;
		a.lateMinMs = 1;
		a.lateMaxMs = 50;
		a.targetTick = 4568;
		a.boundaryMs = T0 + 37.650;
		a.msIntoTickAtArrival = 12.350;
		a.msLeftAtArrival = 37.650;
		a.windowLoMs = (long) (T0 - 0.890 - 0.11);
		a.windowHiMs = (long) (T0 + 36.110 - 0.11 + 0.11);
		a.pressAtMs = Math.round(T0 + 20.110);
		a.holdMs = 66;
		a.mode = JumpPlanner.Mode.RANDOM;
		a.downMs = (long) (T0 + 21);
		a.downDeliveredMs = T0 + 22.105;
		a.downTick = 4568;
		a.downAtTickStart = false;
		a.upMs = a.downMs + 66;
		a.upDeliveredMs = T0 + 88.431;
		a.upTick = 4570;
		a.jumpTick = 4568;
		a.jumpMs = T0 + 33.180;
		a.jumpVyBefore = 0.4;
		a.jumpVyAfter = 0.42;
		a.jumpBoost = 0.2;
		a.jumpOnGround = true;
		a.jumpSprinting = true;
		a.jumpNoJumpDelay = 0;
		return a;
	}

	private static int csvFields(String row) {
		int n = 1;
		boolean quoted = false;

		for (char c : row.toCharArray()) {
			if (c == '"') {
				quoted = !quoted;
			} else if (c == ',' && !quoted) {
				n++;
			}
		}

		return n;
	}

	private static void assertAscii(String s) {
		for (char c : s.toCharArray()) {
			assertTrue(c == '\n' || (c >= 32 && c < 127), "non-ASCII char " + (int) c);
		}
	}

	@Test
	void okBlock() {
		JumpResetAttempt a = ok();
		a.downMs = (long) Math.floor(a.boundaryMs - 16.65);
		a.boundaryMs = a.downMs + 16.650;
		String block = JumpResetLog.formatBlock(a);
		String[] lines = block.split("\n");
		assertEquals("[JumpReset #12] OK - jumped on tick 4568, the first tick after the knockback (press 16.650 ms before the boundary)",
				lines[0]);
		String[] prefixes = {"  packets ", "  arrival ", "  applied ", "  checks ", "  plan ", "  press ", "  jump ", "  release "};
		assertEquals(prefixes.length + 1, lines.length);

		for (int i = 0; i < prefixes.length; i++) {
			assertTrue(lines[i + 1].startsWith(prefixes[i]), lines[i + 1]);
		}

		assertTrue(lines[1].contains("sound -0.061 | damage -0.040 | hurt -0.022 | velocity +0.000 ms"), lines[1]);
		assertTrue(lines[1].contains("(t0 = 1234567.890 ms game clock)"), lines[1]);
		assertTrue(lines[2].contains("12.350 ms into its tick; tick 4568 is due at"), lines[2]);
		assertTrue(lines[3].contains("+7.412 ms at frame start (last tick 4567, 0 ticks due this frame, 50.0 ms/tick)"), lines[3]);
		assertTrue(lines[4].contains("attacker Steve #57, 2.41 blocks from the sound | FOV yes, 8.3 deg off centre (fov 80.5, aspect 1.78) | LOS off | attempt roll 0.4132 < 0.80"),
				lines[4]);
		assertTrue(lines[5].contains("hold 66 ms, must be seen by tick 4568"), lines[5]);
		assertTrue(lines[6].contains("delivered +22.105 ms (frame start), first seen by tick 4568"), lines[6]);
		assertTrue(lines[7].contains("tick 4568 at +33.180 ms: vy 0.400 -> 0.420, boost 0.200 b/t (ground yes, sprinting yes, noJumpDelay 0)"),
				lines[7]);
		assertTrue(lines[8].contains("delivered +88.431 ms, first seen by tick 4570 (held 66 ms, 2 ticks)"), lines[8]);
		assertAscii(block);
	}

	@Test
	void missBlock() {
		JumpResetAttempt a = ok();
		a.result = JumpResetAttempt.Result.MISS;
		a.reason = "jump key not read";
		a.jumpTick = -1;
		a.snapOnGround = true;
		a.snapSprinting = true;
		a.snapNoJumpDelay = 0;
		a.snapVy = 0.4;
		a.upMs = JumpResetAttempt.NONE;
		String block = JumpResetLog.formatBlock(a);
		String[] lines = block.split("\n");
		assertEquals("[JumpReset #12] MISS - no jump on tick 4568: jump key not read", lines[0]);
		assertEquals("  jump     none (target tick: ground yes, sprinting yes, noJumpDelay 0, vy 0.400, input.jump no, keyJump no)",
				lines[7]);
		assertEquals("  release  -", lines[8]);
	}

	@Test
	void skipLines() {
		JumpResetAttempt a = ok();
		a.result = JumpResetAttempt.Result.SKIPPED;
		a.reason = "not on screen";
		assertEquals("[JumpReset #12] SKIP - not on screen (t0 = 1234567.890, attacker Steve #57)", JumpResetLog.formatSkip(a));
		a.attackerId = -1;
		assertEquals("[JumpReset #12] SKIP - not on screen (t0 = 1234567.890)", JumpResetLog.formatSkip(a));
		assertEquals("JR #12 skip: not on screen", JumpResetLog.chatLine(a));
	}

	@Test
	void csv() {
		String[] cols = JumpResetLog.csvHeader().split(",", -1);
		assertEquals(74, cols.length);
		assertEquals("id", cols[0]);
		assertEquals("marginBeforeBoundaryMs", cols[59]);
		assertEquals("baseSuccessChance", cols[68]);
		assertEquals("rhythmBaitSeverity", cols[73]);
		JumpResetAttempt a = ok();
		assertEquals(74, csvFields(JumpResetLog.csvRow(a)));
		a.result = JumpResetAttempt.Result.MISS;
		a.reason = "said \"no\", twice";
		String row = JumpResetLog.csvRow(a);
		assertEquals(74, csvFields(row));
		assertTrue(row.contains(",\"said \"\"no\"\", twice\","), row);
		JumpResetAttempt blank = new JumpResetAttempt(1);
		String empty = JumpResetLog.csvRow(blank);
		assertEquals(74, csvFields(empty));
		assertFalse(empty.contains("NaN"));
		assertAscii(empty);
	}

	private static JumpResetAttempt late() {
		JumpResetAttempt a = ok();
		a.result = JumpResetAttempt.Result.LATE;
		a.successRoll = 0.8123;
		a.successChance = 0.6;
		a.plannedLate = true;
		a.lateMinMs = 10;
		a.lateMaxMs = 50;
		a.mode = JumpPlanner.Mode.LATE;
		a.boundaryMs = T0 + 37.650;
		long floorB = (long) Math.floor(a.boundaryMs);
		a.windowLoMs = floorB + 1;
		a.windowHiMs = floorB + 50;
		a.pressAtMs = floorB + 24;
		a.downMs = a.pressAtMs;
		a.downTick = 4569;
		a.jumpTick = -1;
		a.snapOnGround = false;
		a.snapSprinting = true;
		a.snapNoJumpDelay = 0;
		a.snapVy = 0.4;
		a.totalEligible = 12;
		a.totalAttempts = 11;
		a.totalOk = 7;
		a.totalLate = 4;
		a.totalOther = 0;
		return a;
	}

	@Test
	void lateBlock() {
		JumpResetAttempt a = late();
		String block = JumpResetLog.formatBlock(a);
		String[] lines = block.split("\n");
		double after = a.downMs - a.boundaryMs;
		assertEquals(String.format(java.util.Locale.ROOT,
				"[JumpReset #12] LATE - planned late press: %.3f ms after the boundary, so tick 4568 missed it and tick 4569 saw it (no jump)",
				after), lines[0]);
		assertEquals(10, lines.length);
		assertTrue(lines[4].contains("attempt roll 0.4132 < 0.80 | success roll 0.8123 >= 0.60 (late)"), lines[4]);
		assertTrue(lines[5].startsWith("  plan     late window ["), lines[5]);
		assertTrue(lines[5].contains("] ms (10 to 50 ms after the last ms tick 4568 can see) -> press at "), lines[5]);
		assertTrue(lines[5].contains("ms (LATE, " + String.format(java.util.Locale.ROOT, "%.3f", after)
				+ " ms after the boundary), hold 66 ms, tick 4568 must not see it"), lines[5]);
		assertTrue(lines[7].startsWith("  jump     none (target tick: ground no, sprinting yes, noJumpDelay 0, vy 0.400, input.jump no, keyJump no)"),
				lines[7]);
		assertEquals("  totals   12 eligible sprint hits, 11 attempted (91.7%): 7 on time (63.6%), 4 late, 0 other", lines[9]);
		assertAscii(block);
		a.jumpTick = 4570;
		assertTrue(JumpResetLog.formatBlock(a).split("\n")[0].endsWith("tick 4569 saw it (jumped on tick 4570)"));
	}

	@Test
	void okBlockHasResumingMarkerWithoutChangingCsvColumns() {
		JumpResetAttempt a = ok();
		a.sprintingResuming = true;
		String[] lines = JumpResetLog.formatBlock(a).split("\n");
		assertTrue(lines[4].contains("| sprinting yes (resuming) |"), lines[4]);
		assertEquals(74, csvFields(JumpResetLog.csvRow(a)));
		assertAscii(JumpResetLog.formatBlock(a));
	}

	@Test
	void okBlockHasSuccessRollAndTotals() {
		JumpResetAttempt a = ok();
		a.successRoll = 0.2210;
		a.successChance = 0.6;
		a.totalEligible = 12;
		a.totalAttempts = 11;
		a.totalOk = 7;
		a.totalLate = 4;
		a.totalOther = 0;
		String[] lines = JumpResetLog.formatBlock(a).split("\n");
		assertTrue(lines[4].endsWith("attempt roll 0.4132 < 0.80 | success roll 0.2210 < 0.60 (on time)"), lines[4]);
		assertTrue(lines[lines.length - 1].startsWith("  totals   12 eligible"), lines[lines.length - 1]);
	}

	@Test
	void lateChatLine() {
		JumpResetAttempt a = late();
		String expected = String.format(java.util.Locale.ROOT,
				"JR #12 LATE (planned): press %.1f ms after the boundary, tick 4569 saw it, no jump [11/12 attempted, 7/11 on time]",
				a.downMs - a.boundaryMs);
		assertEquals(expected, JumpResetLog.chatLine(a));
		a.totalAttempts = -1;
		assertFalse(JumpResetLog.chatLine(a).contains("attempted"));
	}

	@Test
	void notLateAndWrongTickFirstLines() {
		JumpResetAttempt a = late();
		a.result = JumpResetAttempt.Result.NOT_LATE;
		a.reason = "target tick saw the jump key";
		assertEquals("[JumpReset #12] NOT LATE - target tick saw the jump key", JumpResetLog.formatBlock(a).split("\n")[0]);
		assertTrue(JumpResetLog.chatLine(a).startsWith("JR #12 NOT LATE: target tick saw the jump key"));
		a = ok();
		a.result = JumpResetAttempt.Result.WRONG_TICK;
		a.jumpTick = 4569;
		assertEquals("[JumpReset #12] WRONG TICK - jumped on tick 4569 instead of tick 4568",
				JumpResetLog.formatBlock(a).split("\n")[0]);
		assertEquals("JR #12 WRONG TICK: jumped on tick 4569, wanted 4568", JumpResetLog.chatLine(a));
	}

	@Test
	void csvLateColumns() {
		String[] cols = JumpResetLog.csvHeader().split(",", -1);
		int i = java.util.Arrays.asList(cols).indexOf("attemptRoll");
		assertEquals(33, i);
		assertEquals("attemptChance", cols[i + 1]);
		assertEquals("successRoll", cols[i + 2]);
		assertEquals("successChance", cols[i + 3]);
		assertEquals("plannedLate", cols[i + 4]);
		assertEquals("lateMinMs", cols[i + 5]);
		assertEquals("lateMaxMs", cols[i + 6]);
		assertEquals("windowLoRel", cols[i + 7]);
		JumpResetAttempt a = late();
		String[] row = JumpResetLog.csvRow(a).split(",", -1);
		assertEquals(74, row.length);
		assertEquals("0.4132", row[i]);
		assertEquals("0.800", row[i + 1]);
		assertEquals("0.8123", row[i + 2]);
		assertEquals("0.600", row[i + 3]);
		assertEquals("true", row[i + 4]);
		assertEquals("10", row[i + 5]);
		assertEquals("50", row[i + 6]);
		assertEquals("LATE", row[1]);
		assertEquals("LATE", row[i + 10]);
		JumpResetAttempt blank = new JumpResetAttempt(1);
		String[] b = JumpResetLog.csvRow(blank).split(",", -1);
		assertEquals("false", b[i + 4]);
		assertEquals("", b[i + 5]);
		assertEquals("", b[i + 6]);
	}

	private static JumpResetAttempt withReach(ReachCheck.Verdict v, double distance, double reach, double aim, int rays) {
		JumpResetAttempt a = ok();
		a.reachChecked = true;
		a.reachVerdict = v;
		a.reachDistance = distance;
		a.reach = reach;
		a.reachAimDistance = aim;
		a.reachRays = rays;
		return a;
	}

	private static String reachLine(JumpResetAttempt a) {
		for (String line : JumpResetLog.formatBlock(a).split("\n")) {
			if (line.startsWith("  reach ")) {
				return line;
			}
		}

		return null;
	}

	@Test
	void reachLineReachable() {
		JumpResetAttempt a = withReach(ReachCheck.Verdict.NEAREST_POINT, 2.2, 2.85, 2.2, 1);
		String block = JumpResetLog.formatBlock(a);
		String[] lines = block.split("\n");
		assertTrue(lines[5].startsWith("  reach    "), lines[5]);
		assertTrue(lines[4].startsWith("  checks "), lines[4]);
		assertEquals("  reach    hitbox 2.20 blocks from the eye (stun hit from 2.85) -> reachable, aim at the nearest point (2.20 blocks, 1 ray)",
				lines[5]);
		a.reachVerdict = ReachCheck.Verdict.AROUND_BLOCK;
		a.reachAimDistance = 2.71;
		a.reachRays = 12;
		assertTrue(reachLine(a).endsWith("-> reachable, aim around a block (2.71 blocks, 12 rays)"), reachLine(a));
		assertFalse(a.stunHit());
		assertAscii(block);
	}

	@Test
	void reachLineStunHitSkipped() {
		JumpResetAttempt a = withReach(ReachCheck.Verdict.OUT_OF_RANGE, 3.4, 2.85, Double.NaN, 0);
		a.stunSkipped = true;
		assertTrue(a.stunHit());
		assertEquals("  reach    hitbox 3.40 blocks from the eye (stun hit from 2.85) -> out of range: STUN HIT, skipped",
				reachLine(a));
	}

	@Test
	void reachLineStunHitAttemptedAnyway() {
		JumpResetAttempt a = withReach(ReachCheck.Verdict.BLOCKED, 2.5, 2.85, Double.NaN, 65);
		a.stunSkipped = false;
		assertEquals("  reach    hitbox 2.50 blocks from the eye (stun hit from 2.85) -> blocked by blocks: STUN HIT, attempted anyway (Skip stun hits is off)",
				reachLine(a));
		assertAscii(JumpResetLog.formatBlock(a));
	}

	@Test
	void reachLineAbsentWhenNotChecked() {
		JumpResetAttempt a = ok();
		a.reachVerdict = ReachCheck.Verdict.OUT_OF_RANGE;
		assertFalse(a.reachChecked);
		assertEquals(null, reachLine(a));
		assertFalse(a.stunHit());
		assertEquals(9, JumpResetLog.formatBlock(a).split("\n").length);
	}

	@Test
	void chatLineStunHitSuffix() {
		JumpResetAttempt a = withReach(ReachCheck.Verdict.OUT_OF_RANGE, 3.4, 2.85, Double.NaN, 0);
		assertTrue(JumpResetLog.chatLine(a).startsWith("JR #12 OK tick "), JumpResetLog.chatLine(a));
		assertTrue(JumpResetLog.chatLine(a).endsWith(" (stun hit)"), JumpResetLog.chatLine(a));
		a.totalEligible = 12;
		a.totalAttempts = 11;
		a.totalOk = 7;
		String line = JumpResetLog.chatLine(a);
		assertTrue(line.contains(" ms (stun hit) [11/12 attempted"), line);
		JumpResetAttempt reachable = withReach(ReachCheck.Verdict.NEAREST_POINT, 2.2, 2.85, 2.2, 1);
		assertFalse(JumpResetLog.chatLine(reachable).contains("stun hit"));
		JumpResetAttempt skipped = withReach(ReachCheck.Verdict.OUT_OF_RANGE, 3.4, 2.85, Double.NaN, 0);
		skipped.result = JumpResetAttempt.Result.SKIPPED;
		skipped.reason = "stun hit: attacker's hitbox 3.40 blocks away, beyond the stun-hit distance 2.85";
		assertEquals("JR #12 skip: " + skipped.reason, JumpResetLog.chatLine(skipped));
	}

	@Test
	void csvReachColumns() {
		java.util.List<String> cols = java.util.Arrays.asList(JumpResetLog.csvHeader().split(",", -1));
		int i = cols.indexOf("losClear");
		assertEquals("reachVerdict", cols.get(i + 1));
		assertEquals("reachDistance", cols.get(i + 2));
		assertEquals("reach", cols.get(i + 3));
		assertEquals("reachAimDistance", cols.get(i + 4));
		assertEquals("reachRays", cols.get(i + 5));
		assertEquals("stunHit", cols.get(i + 6));
		assertEquals("stunSkipped", cols.get(i + 7));
		assertEquals("attemptRoll", cols.get(i + 8));

		JumpResetAttempt a = withReach(ReachCheck.Verdict.OUT_OF_RANGE, 3.4, 2.85, Double.NaN, 0);
		a.stunSkipped = true;
		String[] row = JumpResetLog.csvRow(a).split(",", -1);
		assertEquals(74, row.length);
		assertEquals("OUT_OF_RANGE", row[i + 1]);
		assertEquals("3.400", row[i + 2]);
		assertEquals("2.850", row[i + 3]);
		assertEquals("", row[i + 4]);
		assertEquals("0", row[i + 5]);
		assertEquals("true", row[i + 6]);
		assertEquals("true", row[i + 7]);

		a = withReach(ReachCheck.Verdict.AROUND_BLOCK, 2.5, 2.85, 2.71, 12);
		row = JumpResetLog.csvRow(a).split(",", -1);
		assertEquals("AROUND_BLOCK", row[i + 1]);
		assertEquals("2.710", row[i + 4]);
		assertEquals("12", row[i + 5]);
		assertEquals("false", row[i + 6]);
		assertEquals("false", row[i + 7]);

		String[] blank = JumpResetLog.csvRow(new JumpResetAttempt(1)).split(",", -1);
		assertEquals("", blank[i + 1]);
		assertEquals("", blank[i + 5]);
		assertEquals("false", blank[i + 6]);
	}

	@Test
	void writesFiles(@TempDir Path dir) throws IOException {
		Path log = dir.resolve("logs/x.log");
		Path csv = dir.resolve("logs/x.csv");
		List<String> console = new ArrayList<>();
		JumpResetAttempt a = ok();
		JumpResetAttempt s = ok();
		s.result = JumpResetAttempt.Result.SKIPPED;
		s.reason = "roll";
		JumpResetLog l = new JumpResetLog(log, csv, console::add);
		l.attempt(a, true);
		l.skip(s, true);
		l.close();
		String text = Files.readString(log);
		assertTrue(text.contains(JumpResetLog.formatBlock(a)));
		assertTrue(text.contains(JumpResetLog.formatSkip(s)));
		List<String> rows = Files.readAllLines(csv);
		assertEquals(3, rows.size());
		assertEquals(JumpResetLog.csvHeader(), rows.get(0));
		assertEquals(List.of(JumpResetLog.formatBlock(a), JumpResetLog.formatSkip(s)), console);
	}

	@Test
	void noFilesWhenDisabled(@TempDir Path dir) {
		List<String> console = new ArrayList<>();
		JumpResetLog l = new JumpResetLog(dir.resolve("a/x.log"), dir.resolve("a/x.csv"), console::add);
		l.attempt(ok(), false);
		l.skip(ok(), false);
		l.close();
		assertEquals(2, console.size());
		assertFalse(Files.exists(dir.resolve("a")));
	}

	private static JumpResetAttempt withPredict(boolean applied, String label, double score, double lat, double osc,
			int rev, double yaw, int vis, double base, double eff, int lateLo, int lateHi) {
		JumpResetAttempt a = ok();
		a.predictChecked = true;
		a.predictiveApplied = applied;
		a.predictLabel = label;
		a.predictability = score;
		a.predictLatDegPerTick = lat;
		a.predictOscDegPerTick = osc;
		a.predictReversals = rev;
		a.fovYawOffsetDeg = yaw;
		a.predictVisibleTicks = vis;
		a.baseSuccessChance = base;
		a.successChance = eff;
		a.lateMinMs = lateLo;
		a.lateMaxMs = lateHi;
		return a;
	}

	private static String predictLine(JumpResetAttempt a) {
		for (String line : JumpResetLog.formatBlock(a).split("\n")) {
			if (line.startsWith("  predict ")) {
				return line;
			}
		}

		return null;
	}

	@Test
	void predictLinesAndAbsenceWhenNotChecked() {
		JumpResetAttempt plain = ok();
		assertEquals(null, predictLine(plain));

		JumpResetAttempt applied = withPredict(true, "beeline", 0.96, 0.2, 0.0, 0, -3.5, 10, 0.60, 0.89, 1, 36);
		assertEquals(
				"  predict  beeline 0.96 (lat 0.2 deg/t, osc 0.0 deg/t, rev 0, yaw -3.5 deg, vis 10t) -> success 0.60->0.89, late 1..36 ms",
				predictLine(applied));
		assertAscii(JumpResetLog.formatBlock(applied));

		JumpResetAttempt disabled = withPredict(false, "erratic", 0.12, 6.4, 5.1, 3, 8.0, 9, 0.60, 0.60, 1, 50);
		assertEquals(
				"  predict  erratic 0.12 (lat 6.4 deg/t, osc 5.1 deg/t, rev 3, yaw 8.0 deg, vis 9t) -> off (base success 0.60, late 1..50 ms)",
				predictLine(disabled));
	}

	@Test
	void csvPredictColumns() {
		List<String> cols = java.util.Arrays.asList(JumpResetLog.csvHeader().split(",", -1));
		int i = cols.indexOf("marginBeforeBoundaryMs");
		assertEquals(59, i);
		assertEquals("predictEnabled", cols.get(i + 1));
		assertEquals("predictScore", cols.get(i + 2));
		assertEquals("predictLabel", cols.get(i + 3));
		assertEquals("predictLatDegPerTick", cols.get(i + 4));
		assertEquals("predictOscDegPerTick", cols.get(i + 5));
		assertEquals("predictReversals", cols.get(i + 6));
		assertEquals("predictVisTicks", cols.get(i + 7));
		assertEquals("predictYawOffsetDeg", cols.get(i + 8));
		assertEquals("baseSuccessChance", cols.get(i + 9));

		JumpResetAttempt a = withPredict(true, "erratic", 0.125, 6.4, 5.1, 3, -7.25, 9, 0.6, 0.3, 60, 102);
		a.rhythmChecked = true;
		a.rhythmLabel = "delay-bait";
		a.rhythmIntervalMs = 1150.0;
		a.rhythmExpectedMs = 700.0;
		a.rhythmHesitationMs = 500.0;
		a.rhythmBaitSeverity = 1.0;
		String[] row = JumpResetLog.csvRow(a).split(",", -1);
		assertEquals(74, row.length);
		assertEquals("true", row[i + 1]);
		assertEquals("0.125", row[i + 2]);
		assertEquals("erratic", row[i + 3]);
		assertEquals("6.400", row[i + 4]);
		assertEquals("5.100", row[i + 5]);
		assertEquals("3", row[i + 6]);
		assertEquals("9", row[i + 7]);
		assertEquals("-7.250", row[i + 8]);
		assertEquals("0.600", row[i + 9]);
		assertEquals("rhythmLabel", cols.get(i + 10));
		assertEquals("delay-bait", row[i + 10]);
		assertEquals("1150.0", row[i + 11]);
		assertEquals("700.0", row[i + 12]);
		assertEquals("500.0", row[i + 13]);
		assertEquals("1.000", row[i + 14]);
		assertTrue(predictLine(a).contains("; rhythm delay-bait (int 1150/700 ms, hes 500 ms, bait 1.00) ->"),
				predictLine(a));

		String[] blank = JumpResetLog.csvRow(new JumpResetAttempt(1)).split(",", -1);
		for (int k = 1; k <= 14; k++) {
			assertEquals("", blank[i + k]);
		}
	}

	@Test
	void csvRotatesOnHeaderMismatch(@TempDir Path dir) throws IOException {
		Path log = dir.resolve("logs/mymod-jumpreset.log");
		Path csv = dir.resolve("logs/mymod-jumpreset.csv");
		Files.createDirectories(csv.getParent());
		String oldHeader = "id,result,reason,oldCol";
		String oldRow = "1,OK,\"\",foo";
		Files.writeString(csv, oldHeader + "\n" + oldRow + "\n");

		List<String> console = new ArrayList<>();
		JumpResetLog l = new JumpResetLog(log, csv, console::add);
		l.attempt(ok(), true);
		l.close();

		List<String> activeRows = Files.readAllLines(csv);
		assertEquals(2, activeRows.size());
		assertEquals(JumpResetLog.csvHeader(), activeRows.get(0));
		assertEquals(74, csvFields(activeRows.get(1)));

		List<Path> backups;
		try (var stream = Files.list(csv.getParent())) {
			backups = stream.filter(p -> p.getFileName().toString().startsWith("mymod-jumpreset-old-")
					&& p.getFileName().toString().endsWith(".csv")).toList();
		}

		assertEquals(1, backups.size());
		assertEquals(List.of(oldHeader, oldRow), Files.readAllLines(backups.get(0)));
		assertTrue(console.stream().anyMatch(s -> s.contains("rotated old CSV")));
	}
}
