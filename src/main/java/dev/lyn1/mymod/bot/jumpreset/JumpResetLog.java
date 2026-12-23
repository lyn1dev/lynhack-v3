package dev.lyn1.mymod.bot.jumpreset;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.jspecify.annotations.Nullable;

/**
 * The jump-reset log: formats {@link JumpResetAttempt}s and writes them to the console, a readable log file and a CSV
 * file. Only ASCII characters, '.' as the decimal point ({@code Locale.ROOT}).
 * <p>
 * <b>Relative times.</b> t0 = {@code velocityMs}. {@code rel(x)} = x - t0 formatted {@code "%+.3f"}; the {@code long}
 * times (window, press, down, up) are converted to double first. A NaN/NONE time prints as {@code "-"}.
 * <p>
 * <b>Block</b> ({@link #formatBlock}), for every attempt that made a press (result OK, LATE, MISS, WRONG_TICK, NOT_LATE,
 * ABORTED):
 *
 * <pre>
 * [JumpReset #12] OK - jumped on tick 4568, the first tick after the knockback (press 16.650 ms before the boundary)
 *   packets  sound -0.061 | damage -0.040 | hurt -0.022 | velocity +0.000 ms  (t0 = 1234567.890 ms game clock)
 *   arrival  12.350 ms into its tick; tick 4568 is due at +37.650 ms
 *   applied  +7.412 ms at frame start (last tick 4567, 0 ticks due this frame, 50.0 ms/tick)
 *   checks   ground yes | vy 0.400 | sprinting yes | attacker Steve #57, 2.41 blocks from the sound | FOV yes, 8.3 deg off centre (fov 80.5, aspect 1.78) | LOS off | attempt roll 0.4132 &lt; 0.90 | success roll 0.2210 &lt; 0.60 (on time)
 *   plan     window [-0.890, +36.110] ms -&gt; press at +20.110 ms (RANDOM), hold 66 ms, must be seen by tick 4568
 *   press    down at +20.110 ms, delivered +22.105 ms (frame start), first seen by tick 4568
 *   jump     tick 4568 at +33.180 ms: vy 0.400 -&gt; 0.420, boost 0.200 b/t (ground yes, sprinting yes, noJumpDelay 0)
 *   release  up at +86.110 ms, delivered +88.431 ms, first seen by tick 4570 (held 66 ms, 2 ticks)
 *   totals   12 eligible sprint hits, 11 attempted (91.7%): 7 on time (63.6%), 4 late, 0 other
 * </pre>
 *
 * First line by result:
 * <ul>
 * <li>OK: {@code OK - jumped on tick T, the first tick after the knockback (press M ms before the boundary)} with M =
 * {@link JumpResetAttempt#marginBeforeBoundaryMs()} {@code "%.3f"}; if {@code downForced} instead
 * {@code (press forced into the tick: the packet came A ms after the boundary)} with A = -msLeftAtArrival
 * {@code "%.3f"}</li>
 * <li>MISS: {@code MISS - no jump on tick T: <reason>}</li>
 * <li>LATE (a planned late press, as intended): {@code LATE - planned late press: L ms after the boundary, so tick T
 * missed it and tick U saw it (no jump)} with L = -marginBeforeBoundaryMs, U = downTick, and {@code (jumped on tick J)}
 * instead of {@code (no jump)} if the bot jumped later</li>
 * <li>NOT_LATE: {@code NOT LATE - <reason>}</li>
 * <li>WRONG_TICK: {@code WRONG TICK - jumped on tick J instead of tick T}</li>
 * <li>ABORTED / PENDING: {@code ABORTED - <reason>} / {@code PENDING}</li>
 * </ul>
 * Line details: "packets" prints {@code -} for a packet not seen. "applied" says {@code (frame start ...)}. The checks
 * line prints "FOV off" if not fovChecked, "LOS off" if not losChecked, otherwise "LOS clear"/"LOS blocked"; FOV
 * failure prints {@code FOV no (plane right, 63.2 deg off centre ...)}. The success roll is printed only when it was
 * made. When reachChecked, a reach line follows the checks line:
 * {@code reach    hitbox D blocks from the eye (stun hit from R) -> reachable, aim at the nearest point (A blocks, N rays)}, or for a stun hit {@code -> out of range: STUN HIT, attempted anyway (Skip stun hits is off)} (verdict text from
 * {@link ReachCheck.Verdict#description()}). When predictChecked, a predict line follows (showing lateral FOV
 * erraticness, visual warning ticks, and the effective success chance / late window). A LATE plan prints {@code plan     late window [lo, hi] ms (1 to M ms after the last ms tick T can see) -> press
 * at +P ms (LATE, L ms after the boundary), hold H ms, tick T must not see it}. In "press", {@code (frame start)} or
 * {@code (tick start)} from downAtTickStart, plus {@code , forced} when downForced and {@code , LATE} when downLate.
 * Missing jump: {@code jump     none (target tick: ground yes, sprinting yes, noJumpDelay 0, vy 0.400, input.jump no, keyJump no)}
 * using the snap fields and inputJumpAtTarget/keyJumpDownAtTarget. Missing release: {@code release  -}. Ticks held =
 * upTick - downTick. The totals line (running totals since joining the world, from the attempt's total* fields) is
 * printed when totalAttempts &gt;= 0.
 * <p>
 * <b>Skip</b> ({@link #formatSkip}), one line for SKIPPED attempts:
 * {@code [JumpReset #13] SKIP - <reason> (t0 = 1234567.890, attacker Steve #57)}; the attacker part is omitted when
 * attackerId &lt; 0.
 * <p>
 * <b>Chat</b> ({@link #chatLine}): {@code JR #12 OK tick 4568, press 16.7 ms before the boundary, hold 66 ms},
 * {@code JR #12 LATE (planned): press 23.4 ms after the boundary, tick 4569 saw it, no jump},
 * {@code JR #12 MISS: <reason>}, {@code JR #12 NOT LATE: <reason>}, {@code JR #12 WRONG TICK: jumped on tick J, wanted T},
 * {@code JR #13 skip: <reason>}, {@code JR #12 aborted: <reason>}; a stun hit that was attempted anyway adds
 * {@code  (stun hit)}; attempts add
 * {@code  [11/12 attempted, 7/11 on time]} when the totals are filled in.
 * <p>
 * <b>CSV</b>: comma separated, one row per attempt (skips too), columns in this order, decimals with 3 places, booleans
 * true/false, NaN/NONE as empty, the reason quoted with any '"' doubled: id, result, reason, hitReason, attackerId,
 * t0Ms, soundRel, damageRel, hurtRel, appliedRel, tickAtApply, pendingTicksAtApply, msPerTick, targetTick, boundaryRel,
 * msIntoTick, msLeft, onGround, vy, sprinting, soundToAttacker, fovVisible, fovAngleDeg, fovDeg, aspect, losClear,
 * reachVerdict, reachDistance, reach, reachAimDistance, reachRays, stunHit, stunSkipped,
 * attemptRoll, attemptChance, successRoll, successChance, plannedLate, lateMinMs, lateMaxMs, windowLoRel, windowHiRel, pressAtRel,
 * mode, holdMs, downRel, downDeliveredRel, downTick,
 * downForced, downLate, upRel, upDeliveredRel, upTick, targetTickStartRel, jumpTick, jumpRel, jumpVyBefore,
 * jumpVyAfter, jumpBoost, marginBeforeBoundaryMs (negative for a late press: how late it was), predictEnabled,
 * predictScore, predictLabel, predictLatDegPerTick, predictOscDegPerTick, predictReversals, predictVisTicks,
 * predictYawOffsetDeg, baseSuccessChance, rhythmLabel, rhythmIntervalMs, rhythmExpectedMs, rhythmHesitationMs,
 * rhythmBaitSeverity.
 * <p>
 * <b>Writing.</b> The constructor does no I/O. {@link #attempt}/{@link #skip} format on the calling thread, pass the
 * text to the console sink right away, and (when {@code toFile}) queue the block (or skip line) for the log file and
 * the CSV row for the CSV file. One daemon thread named "mymod-jumpreset-log", started on first use, appends to the
 * files (UTF-8, parent directories created, CSV header written first when missing or empty, and an existing CSV with a
 * mismatched header is rotated to {@code <stem>-old-<millis>.csv} before writing a fresh header) and flushes after each
 * entry. An I/O error is reported once to the console sink, then that entry is dropped; it never throws to the caller.
 * {@link #close()} drains the queue (waits at most 2 s) and stops the thread.
 */
public final class JumpResetLog implements AutoCloseable {
	private static final String[] CSV_COLUMNS = {"id", "result", "reason", "hitReason", "attackerId", "t0Ms", "soundRel",
			"damageRel", "hurtRel", "appliedRel", "tickAtApply", "pendingTicksAtApply", "msPerTick", "targetTick",
			"boundaryRel", "msIntoTick", "msLeft", "onGround", "vy", "sprinting", "soundToAttacker", "fovVisible",
			"fovAngleDeg", "fovDeg", "aspect", "losClear", "reachVerdict", "reachDistance", "reach", "reachAimDistance",
			"reachRays", "stunHit", "stunSkipped", "attemptRoll", "attemptChance", "successRoll",
			"successChance",
			"plannedLate", "lateMinMs", "lateMaxMs", "windowLoRel", "windowHiRel",
			"pressAtRel", "mode", "holdMs", "downRel", "downDeliveredRel", "downTick", "downForced", "downLate", "upRel",
			"upDeliveredRel", "upTick", "targetTickStartRel", "jumpTick", "jumpRel", "jumpVyBefore", "jumpVyAfter",
			"jumpBoost", "marginBeforeBoundaryMs", "predictEnabled", "predictScore", "predictLabel",
			"predictLatDegPerTick", "predictOscDegPerTick", "predictReversals", "predictVisTicks", "predictYawOffsetDeg",
			"baseSuccessChance", "rhythmLabel", "rhythmIntervalMs", "rhythmExpectedMs", "rhythmHesitationMs",
			"rhythmBaitSeverity"};

	/** One queued write: text for the log file (or null) and a CSV row (or null). */
	private record Entry(@Nullable String logText, @Nullable String csvRow) {
	}

	private static final Entry STOP = new Entry(null, null);

	private final Path logFile;
	private final Path csvFile;
	private Path activeCsvFile;
	private final Consumer<String> console;
	private final BlockingQueue<Entry> queue = new LinkedBlockingQueue<>();
	private final AtomicBoolean errorReported = new AtomicBoolean();
	private Thread writer;
	private boolean closed;
	private boolean csvHeaderChecked;

	/**
	 * @param logFile the readable log, e.g. {@code <gameDir>/logs/mymod-jumpreset.log}
	 * @param csvFile the CSV, e.g. {@code <gameDir>/logs/mymod-jumpreset.csv}
	 * @param console gets every block and skip line (multi-line text joined with '\n'), e.g. the mod's logger
	 */
	public JumpResetLog(Path logFile, Path csvFile, Consumer<String> console) {
		this.logFile = logFile;
		this.csvFile = csvFile;
		this.activeCsvFile = csvFile;
		this.console = console;
	}

	/** Logs a finished attempt that made a press. */
	public void attempt(JumpResetAttempt attempt, boolean toFile) {
		try {
			emit(formatBlock(attempt), csvRow(attempt), toFile);
		} catch (RuntimeException e) {
			// never throws to the caller
		}
	}

	/** Logs a skipped hit. */
	public void skip(JumpResetAttempt attempt, boolean toFile) {
		try {
			emit(formatSkip(attempt), csvRow(attempt), toFile);
		} catch (RuntimeException e) {
			// never throws to the caller
		}
	}

	/** Logs a plain line (target changes, the bot switched on or off): console, and the log file but not the CSV. */
	public void note(String text, boolean toFile) {
		try {
			emit(ascii(text), null, toFile);
		} catch (RuntimeException e) {
			// never throws to the caller
		}
	}

	private void emit(String text, @Nullable String csv, boolean toFile) {
		try {
			console.accept(text);
		} catch (RuntimeException e) {
			// a broken console sink must not stop the file output
		}

		if (toFile) {
			enqueue(new Entry(text, csv));
		}
	}

	private synchronized void enqueue(Entry entry) {
		if (closed) {
			return;
		}

		if (writer == null) {
			writer = new Thread(this::writeLoop, "mymod-jumpreset-log");
			writer.setDaemon(true);
			writer.start();
		}

		queue.add(entry);
	}

	private void writeLoop() {
		while (true) {
			Entry entry;

			try {
				entry = queue.take();
			} catch (InterruptedException e) {
				return;
			}

			if (entry == STOP) {
				return;
			}

			write(logFile, entry.logText() + "\n", false);
			if (entry.csvRow() != null) {
				write(activeCsvFile, entry.csvRow() + "\n", true);
			}
		}
	}

	private void write(Path file, String text, boolean csv) {
		try {
			Path parent = file.toAbsolutePath().getParent();

			if (parent != null) {
				Files.createDirectories(parent);
			}

			if (csv) {
				boolean needsHeader = false;

				if (!Files.exists(file) || Files.size(file) == 0) {
					needsHeader = true;
				} else if (!csvHeaderChecked) {
					try {
						String firstLine;

						try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
							firstLine = reader.readLine();
						}

						if (firstLine == null || firstLine.isBlank()) {
							needsHeader = true;
						} else if (!csvHeader().equals(firstLine)) {
							Path rotated = rotateCsvPath(file);
							Files.move(file, rotated);
							safeConsole("[JumpReset] rotated old CSV with mismatched header to " + rotated.getFileName());
							needsHeader = true;
						}
					} catch (IOException | RuntimeException e) {
						Path fallback = rotateCsvPath(csvFile);
						activeCsvFile = fallback;
						file = fallback;
						safeConsole("[JumpReset] could not rotate existing CSV (" + e + "); writing to "
								+ fallback.getFileName());
						needsHeader = true;
					}
				}

				csvHeaderChecked = true;

				if (needsHeader) {
					text = csvHeader() + "\n" + text;
				}
			}

			Files.writeString(file, text, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException | RuntimeException e) {
			if (errorReported.compareAndSet(false, true)) {
				safeConsole("[JumpReset] could not write " + file + ": " + e);
			}
		}
	}

	private void safeConsole(String message) {
		try {
			console.accept(message);
		} catch (RuntimeException ignored) {
			// nothing more to do
		}
	}

	private static Path rotateCsvPath(Path file) {
		Path parent = file.toAbsolutePath().getParent();
		String name = file.getFileName().toString();
		int dot = name.lastIndexOf('.');
		String stem = dot >= 0 ? name.substring(0, dot) : name;
		String ext = dot >= 0 ? name.substring(dot) : "";
		long millis = System.currentTimeMillis();
		Path candidate = parent.resolve(stem + "-old-" + millis + ext);
		int n = 1;

		while (Files.exists(candidate)) {
			candidate = parent.resolve(stem + "-old-" + millis + "-" + n + ext);
			n++;
		}

		return candidate;
	}

	@Override
	public void close() {
		Thread thread;

		synchronized (this) {
			if (closed) {
				return;
			}

			closed = true;
			thread = writer;

			if (thread != null) {
				queue.add(STOP);
			}
		}

		if (thread != null) {
			try {
				thread.join(2000);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
	}

	// ---- formatting helpers

	private static String f(String fmt, double v) {
		return Double.isNaN(v) || Double.isInfinite(v) ? "-" : String.format(Locale.ROOT, fmt, v);
	}

	private static String rel(double t, double t0) {
		return Double.isNaN(t) || Double.isNaN(t0) ? "-" : f("%+.3f", t - t0);
	}

	private static String relL(long t, double t0) {
		return t == JumpResetAttempt.NONE ? "-" : rel((double) t, t0);
	}

	private static String pct(int part, int whole) {
		return whole > 0 ? String.format(Locale.ROOT, "%.1f%%", 100.0 * part / whole) : "-";
	}

	private static String yn(boolean b) {
		return b ? "yes" : "no";
	}

	private static String ascii(String s) {
		StringBuilder sb = null;

		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);

			if ((c < 32 && c != '\n') || c > 126) {
				if (sb == null) {
					sb = new StringBuilder(s);
				}

				sb.setCharAt(i, '?');
			}
		}

		return sb == null ? s : sb.toString();
	}

	private static String firstLine(JumpResetAttempt a) {
		String prefix = "[JumpReset #" + a.id + "] ";

		return prefix + switch (a.result) {
			case OK -> {
				String detail = a.downForced
						? String.format(Locale.ROOT, "(press forced into the tick: the packet came %s ms after the boundary)",
								f("%.3f", -a.msLeftAtArrival))
						: String.format(Locale.ROOT, "(press %s ms before the boundary)", f("%.3f", a.marginBeforeBoundaryMs()));
				yield "OK - jumped on tick " + a.targetTick + ", the first tick after the knockback " + detail;
			}
			case LATE -> "LATE - planned late press: " + f("%.3f", -a.marginBeforeBoundaryMs())
					+ " ms after the boundary, so tick " + a.targetTick + " missed it and "
					+ (a.downTick >= 0 ? "tick " + a.downTick + " saw it" : "no tick saw it")
					+ (a.jumpTick >= 0 ? " (jumped on tick " + a.jumpTick + ")" : " (no jump)");
			case MISS -> "MISS - no jump on tick " + a.targetTick + ": " + a.reason;
			case WRONG_TICK -> "WRONG TICK - jumped on tick " + a.jumpTick + " instead of tick " + a.targetTick;
			case NOT_LATE -> "NOT LATE - " + a.reason;
			case ABORTED -> "ABORTED - " + a.reason;
			case PENDING -> "PENDING";
			case SKIPPED -> "SKIP - " + a.reason;
		};
	}

	public static String formatBlock(JumpResetAttempt a) {
		double t0 = a.velocityMs;
		StringBuilder sb = new StringBuilder(firstLine(a));

		sb.append("\n  packets  sound ").append(rel(a.soundMs, t0))
				.append(" | damage ").append(rel(a.damageMs, t0))
				.append(" | hurt ").append(rel(a.hurtMs, t0))
				.append(" | velocity ").append(rel(a.velocityMs, t0))
				.append(" ms  (t0 = ").append(f("%.3f", t0)).append(" ms game clock)");
		sb.append("\n  arrival  ").append(f("%.3f", a.msIntoTickAtArrival)).append(" ms into its tick; tick ")
				.append(a.targetTick).append(" is due at ").append(rel(a.boundaryMs, t0)).append(" ms");
		sb.append("\n  applied  ").append(rel(a.appliedMs, t0)).append(" ms at frame start (last tick ")
				.append(a.tickAtApply).append(", ").append(a.pendingTicksAtApply).append(" ticks due this frame, ")
				.append(f("%.1f", a.msPerTick)).append(" ms/tick)");

		sb.append("\n  checks   ground ").append(yn(a.onGround))
				.append(" | vy ").append(f("%.3f", a.vy))
				.append(" | sprinting ").append(yn(a.sprinting));

		if (a.sprintingResuming) {
			sb.append(" (resuming)");
		}

		sb.append(" | attacker ").append(a.attackerId < 0 ? "-" : a.attackerName + " #" + a.attackerId)
				.append(", ").append(f("%.2f", a.soundToAttacker)).append(" blocks from the sound | ");

		if (!a.fovChecked) {
			sb.append("FOV off");
		} else if (a.fovVisible) {
			sb.append("FOV yes, ").append(f("%.1f", a.fovAngleDeg)).append(" deg off centre (fov ")
					.append(f("%.1f", a.fovDeg)).append(", aspect ").append(f("%.2f", a.aspect)).append(")");
		} else {
			sb.append("FOV no (plane ").append(a.fovPlane).append(", ").append(f("%.1f", a.fovAngleDeg))
					.append(" deg off centre, fov ").append(f("%.1f", a.fovDeg)).append(", aspect ")
					.append(f("%.2f", a.aspect)).append(")");
		}

		sb.append(" | ").append(!a.losChecked ? "LOS off" : a.losClear ? "LOS clear" : "LOS blocked");
		sb.append(" | attempt roll ").append(f("%.4f", a.attemptRoll))
				.append(a.attemptRoll >= a.attemptChance ? " >= " : " < ").append(f("%.2f", a.attemptChance));

		if (!Double.isNaN(a.successRoll)) {
			sb.append(" | success roll ").append(f("%.4f", a.successRoll)).append(a.plannedLate ? " >= " : " < ")
					.append(f("%.2f", a.successChance)).append(a.plannedLate ? " (late)" : " (on time)");
		}

		if (a.reachChecked && a.reachVerdict != null) {
			sb.append("\n  reach    hitbox ").append(f("%.2f", a.reachDistance)).append(" blocks from the eye (stun hit from ")
					.append(f("%.2f", a.reach)).append(") -> ");

			if (a.reachVerdict.reachable()) {
				sb.append("reachable, ").append(a.reachVerdict.description()).append(" (")
						.append(f("%.2f", a.reachAimDistance)).append(" blocks, ").append(a.reachRays)
						.append(a.reachRays == 1 ? " ray)" : " rays)");
			} else {
				sb.append(a.reachVerdict.description()).append(": STUN HIT, ")
						.append(a.stunSkipped ? "skipped" : "attempted anyway (Skip stun hits is off)");
			}
		}

		if (a.predictChecked) {
			sb.append("\n  predict  ").append(a.predictLabel.isEmpty() ? "-" : a.predictLabel)
					.append(" ").append(f("%.2f", a.predictability))
					.append(" (lat ").append(f("%.1f", a.predictLatDegPerTick))
					.append(" deg/t, osc ").append(f("%.1f", a.predictOscDegPerTick))
					.append(" deg/t, rev ").append(a.predictReversals < 0 ? "-" : a.predictReversals)
					.append(", yaw ").append(f("%.1f", a.fovYawOffsetDeg))
					.append(" deg, vis ").append(a.predictVisibleTicks < 0 ? "-" : a.predictVisibleTicks).append("t)");

			if (a.rhythmChecked) {
				sb.append("; rhythm ").append(a.rhythmLabel.isEmpty() ? "-" : a.rhythmLabel)
						.append(" (int ").append(f("%.0f", a.rhythmIntervalMs))
						.append("/").append(f("%.0f", a.rhythmExpectedMs))
						.append(" ms, hes ").append(f("%.0f", a.rhythmHesitationMs)).append(" ms");

				if (a.rhythmBaitSeverity > 0.0) {
					sb.append(", bait ").append(f("%.2f", a.rhythmBaitSeverity));
				}

				sb.append(")");
			}

			if (a.predictiveApplied) {
				sb.append(" -> success ").append(f("%.2f", a.baseSuccessChance)).append("->")
						.append(f("%.2f", a.successChance)).append(", late ").append(a.lateMinMs).append("..")
						.append(a.lateMaxMs).append(" ms");
			} else {
				sb.append(" -> off (base success ").append(f("%.2f", a.baseSuccessChance)).append(", late ")
						.append(a.lateMinMs).append("..").append(a.lateMaxMs).append(" ms)");
			}
		}

		if (a.mode == JumpPlanner.Mode.LATE) {
			sb.append("\n  plan     late window [").append(relL(a.windowLoMs, t0)).append(", ")
					.append(relL(a.windowHiMs, t0)).append("] ms (").append(a.lateMinMs).append(" to ").append(a.lateMaxMs)
					.append(" ms after the last ms tick ").append(a.targetTick).append(" can see) -> press at ")
					.append(relL(a.pressAtMs, t0)).append(" ms (LATE, ")
					.append(a.pressAtMs == JumpResetAttempt.NONE ? "-" : f("%.3f", a.pressAtMs - a.boundaryMs))
					.append(" ms after the boundary), hold ").append(a.holdMs).append(" ms, tick ").append(a.targetTick)
					.append(" must not see it");
		} else {
			sb.append("\n  plan     window [").append(relL(a.windowLoMs, t0)).append(", ").append(relL(a.windowHiMs, t0))
					.append("] ms -> press at ").append(relL(a.pressAtMs, t0)).append(" ms (")
					.append(a.mode == null ? "-" : a.mode.name()).append("), hold ").append(a.holdMs)
					.append(" ms, must be seen by tick ").append(a.targetTick);
		}

		if (a.downMs == JumpResetAttempt.NONE) {
			sb.append("\n  press    -");
		} else {
			sb.append("\n  press    down at ").append(relL(a.downMs, t0)).append(" ms, delivered ")
					.append(rel(a.downDeliveredMs, t0)).append(" ms (").append(a.downAtTickStart ? "tick start" : "frame start");

			if (a.downForced) {
				sb.append(", forced");
			}

			if (a.downLate) {
				sb.append(", LATE");
			}

			sb.append("), first seen by tick ").append(a.downTick);
		}

		if (a.jumpTick >= 0) {
			sb.append("\n  jump     tick ").append(a.jumpTick).append(" at ").append(rel(a.jumpMs, t0))
					.append(" ms: vy ").append(f("%.3f", a.jumpVyBefore)).append(" -> ").append(f("%.3f", a.jumpVyAfter))
					.append(", boost ").append(f("%.3f", a.jumpBoost)).append(" b/t (ground ").append(yn(a.jumpOnGround))
					.append(", sprinting ").append(yn(a.jumpSprinting)).append(", noJumpDelay ").append(a.jumpNoJumpDelay)
					.append(")");
		} else {
			sb.append("\n  jump     none (target tick: ground ").append(yn(a.snapOnGround)).append(", sprinting ")
					.append(yn(a.snapSprinting)).append(", noJumpDelay ").append(a.snapNoJumpDelay).append(", vy ")
					.append(f("%.3f", a.snapVy)).append(", input.jump ").append(yn(a.inputJumpAtTarget))
					.append(", keyJump ").append(yn(a.keyJumpDownAtTarget)).append(")");
		}

		if (a.upMs == JumpResetAttempt.NONE) {
			sb.append("\n  release  -");
		} else {
			long held = a.downMs == JumpResetAttempt.NONE ? 0 : a.upMs - a.downMs;
			long ticks = a.upTick - a.downTick;
			sb.append("\n  release  up at ").append(relL(a.upMs, t0)).append(" ms, delivered ")
					.append(rel(a.upDeliveredMs, t0)).append(" ms, first seen by tick ").append(a.upTick)
					.append(" (held ").append(held).append(" ms, ").append(ticks).append(" ticks)");
		}

		if (a.totalAttempts >= 0) {
			sb.append("\n  totals   ").append(a.totalEligible).append(" eligible sprint hits, ").append(a.totalAttempts)
					.append(" attempted (").append(pct(a.totalAttempts, a.totalEligible)).append("): ").append(a.totalOk)
					.append(" on time (").append(pct(a.totalOk, a.totalAttempts)).append("), ").append(a.totalLate)
					.append(" late, ").append(a.totalOther).append(" other");
		}

		return ascii(sb.toString());
	}

	public static String formatSkip(JumpResetAttempt a) {
		StringBuilder sb = new StringBuilder("[JumpReset #").append(a.id).append("] SKIP - ").append(a.reason)
				.append(" (t0 = ").append(f("%.3f", a.velocityMs));

		if (a.attackerId >= 0) {
			sb.append(", attacker ").append(a.attackerName).append(" #").append(a.attackerId);
		}

		return ascii(sb.append(")").toString());
	}

	public static String chatLine(JumpResetAttempt a) {
		String text = "JR #" + a.id + " " + switch (a.result) {
			case OK -> "OK tick " + a.targetTick + ", press " + f("%.1f", a.marginBeforeBoundaryMs())
					+ " ms before the boundary, hold " + a.holdMs + " ms";
			case LATE -> "LATE (planned): press " + f("%.1f", -a.marginBeforeBoundaryMs()) + " ms after the boundary, "
					+ (a.downTick >= 0 ? "tick " + a.downTick + " saw it" : "no tick saw it")
					+ (a.jumpTick >= 0 ? ", jumped on tick " + a.jumpTick : ", no jump");
			case MISS -> "MISS: " + a.reason;
			case WRONG_TICK -> "WRONG TICK: jumped on tick " + a.jumpTick + ", wanted " + a.targetTick;
			case NOT_LATE -> "NOT LATE: " + a.reason;
			case SKIPPED -> "skip: " + a.reason;
			case ABORTED -> "aborted: " + a.reason;
			case PENDING -> "pending";
		};

		if (a.result != JumpResetAttempt.Result.SKIPPED && a.stunHit()) {
			text += " (stun hit)";
		}

		if (a.result != JumpResetAttempt.Result.SKIPPED && a.totalAttempts >= 0) {
			text += " [" + a.totalAttempts + "/" + a.totalEligible + " attempted, " + a.totalOk + "/" + a.totalAttempts
					+ " on time]";
		}

		return ascii(text);
	}

	public static String csvHeader() {
		return String.join(",", CSV_COLUMNS);
	}

	private static String c(String fmt, double v) {
		return Double.isNaN(v) || Double.isInfinite(v) ? "" : String.format(Locale.ROOT, fmt, v);
	}

	private static String cRel(double t, double t0) {
		return Double.isNaN(t) || Double.isNaN(t0) ? "" : c("%.3f", t - t0);
	}

	private static String cRelL(long t, double t0) {
		return t == JumpResetAttempt.NONE ? "" : cRel((double) t, t0);
	}

	private static String cLong(long v) {
		return v < 0 ? "" : Long.toString(v);
	}

	public static String csvRow(JumpResetAttempt a) {
		double t0 = a.velocityMs;
		String reason = ascii(a.reason).replace('\n', ' ');
		String[] v = {
				Long.toString(a.id),
				a.result.name(),
				"\"" + reason.replace("\"", "\"\"") + "\"",
				a.hitReason == null ? "" : a.hitReason.name(),
				a.attackerId < 0 ? "" : Integer.toString(a.attackerId),
				c("%.3f", t0),
				cRel(a.soundMs, t0),
				cRel(a.damageMs, t0),
				cRel(a.hurtMs, t0),
				cRel(a.appliedMs, t0),
				cLong(a.tickAtApply),
				cLong(a.pendingTicksAtApply),
				c("%.3f", a.msPerTick),
				cLong(a.targetTick),
				cRel(a.boundaryMs, t0),
				c("%.3f", a.msIntoTickAtArrival),
				c("%.3f", a.msLeftAtArrival),
				Boolean.toString(a.onGround),
				c("%.3f", a.vy),
				Boolean.toString(a.sprinting),
				c("%.3f", a.soundToAttacker),
				a.fovChecked ? Boolean.toString(a.fovVisible) : "",
				c("%.3f", a.fovAngleDeg),
				c("%.3f", a.fovDeg),
				c("%.3f", a.aspect),
				a.losChecked ? Boolean.toString(a.losClear) : "",
				a.reachVerdict == null ? "" : a.reachVerdict.name(),
				c("%.3f", a.reachDistance),
				c("%.3f", a.reach),
				c("%.3f", a.reachAimDistance),
				a.reachRays < 0 ? "" : Integer.toString(a.reachRays),
				Boolean.toString(a.stunHit()),
				Boolean.toString(a.stunSkipped),
				c("%.4f", a.attemptRoll),
				c("%.3f", a.attemptChance),
				c("%.4f", a.successRoll),
				c("%.3f", a.successChance),
				Boolean.toString(a.plannedLate),
				a.lateMinMs < 0 ? "" : Integer.toString(a.lateMinMs),
				a.lateMaxMs < 0 ? "" : Integer.toString(a.lateMaxMs),
				cRelL(a.windowLoMs, t0),
				cRelL(a.windowHiMs, t0),
				cRelL(a.pressAtMs, t0),
				a.mode == null ? "" : a.mode.name(),
				cLong(a.holdMs),
				cRelL(a.downMs, t0),
				cRel(a.downDeliveredMs, t0),
				cLong(a.downTick),
				Boolean.toString(a.downForced),
				Boolean.toString(a.downLate),
				cRelL(a.upMs, t0),
				cRel(a.upDeliveredMs, t0),
				cLong(a.upTick),
				cRel(a.targetTickStartMs, t0),
				cLong(a.jumpTick),
				cRel(a.jumpMs, t0),
				c("%.3f", a.jumpVyBefore),
				c("%.3f", a.jumpVyAfter),
				c("%.3f", a.jumpBoost),
				c("%.3f", a.marginBeforeBoundaryMs()),
				a.predictChecked ? Boolean.toString(a.predictiveApplied) : "",
				c("%.3f", a.predictability),
				a.predictChecked ? ascii(a.predictLabel) : "",
				c("%.3f", a.predictLatDegPerTick),
				c("%.3f", a.predictOscDegPerTick),
				a.predictReversals < 0 ? "" : Integer.toString(a.predictReversals),
				a.predictVisibleTicks < 0 ? "" : Integer.toString(a.predictVisibleTicks),
				a.predictChecked ? c("%.3f", a.fovYawOffsetDeg) : "",
				c("%.3f", a.baseSuccessChance),
				a.rhythmChecked ? ascii(a.rhythmLabel) : "",
				c("%.1f", a.rhythmIntervalMs),
				c("%.1f", a.rhythmExpectedMs),
				c("%.1f", a.rhythmHesitationMs),
				c("%.3f", a.rhythmBaitSeverity)
		};
		return String.join(",", v);
	}
}
