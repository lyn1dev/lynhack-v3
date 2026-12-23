package dev.lyn1.mymod.bot.jumpreset;

/**
 * Is the attacker on the bot's screen? Tests the attacker's hitbox against the camera's view frustum, like the game's
 * own culling. Pure maths, Minecraft conventions:
 * <ul>
 * <li>yaw in degrees, {@code getYRot()}: 0 looks to +Z, 90 looks to -X</li>
 * <li>pitch in degrees, {@code getXRot()}: positive looks down</li>
 * <li>forward = (-sin(yaw)*cos(pitch), -sin(pitch), cos(yaw)*cos(pitch)) (same as {@code Entity.getViewVector})</li>
 * <li>right = (-cos(yaw), 0, -sin(yaw)); up = cross(right, forward)</li>
 * <li>tanV = tan(fovY / 2); tanH = tanV * aspect (fovY is the vertical FOV, as in the game's FOV setting)</li>
 * </ul>
 * For each of the box's 8 corners, d = corner - eye, depth = d&middot;forward, side = d&middot;right,
 * height = d&middot;up, and five "outside" tests: behind (depth &lt; {@link #NEAR}), right (side &gt; depth*tanH), left
 * (-side &gt; depth*tanH), above (height &gt; depth*tanV), below (-height &gt; depth*tanV). The box is visible unless all
 * 8 corners are outside the same plane; {@code failedPlane} names the first such plane in the order behind, left,
 * right, above, below.
 */
public final class FrustumCheck {
	/** The game's near plane distance. */
	public static final double NEAR = 0.05;

	/**
	 * @param visible          the box is (at least partly) inside the frustum
	 * @param failedPlane      "behind", "left", "right", "above" or "below" when not visible, else ""
	 * @param angleToCenterDeg angle between forward and the direction to the box centre, 0..180 (0 if the centre is at
	 *                         the eye)
	 * @param yawOffsetDeg     horizontal angle from forward to the box centre, -180..180, positive = to the right
	 * @param pitchOffsetDeg   vertical angle from forward to the box centre, positive = above
	 */
	public record Result(boolean visible, String failedPlane, double angleToCenterDeg, double yawOffsetDeg,
			double pitchOffsetDeg) {
	}

	private FrustumCheck() {
	}

	public static Result test(double eyeX, double eyeY, double eyeZ, double yawDeg, double pitchDeg, double fovYDeg,
			double aspect, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
		double yaw = Math.toRadians(yawDeg);
		double pitch = Math.toRadians(pitchDeg);
		double fx = -Math.sin(yaw) * Math.cos(pitch);
		double fy = -Math.sin(pitch);
		double fz = Math.cos(yaw) * Math.cos(pitch);
		double rx = -Math.cos(yaw);
		double ry = 0;
		double rz = -Math.sin(yaw);
		double ux = ry * fz - rz * fy;
		double uy = rz * fx - rx * fz;
		double uz = rx * fy - ry * fx;
		double tanV = Math.tan(Math.toRadians(fovYDeg) / 2);
		double tanH = tanV * aspect;
		// outside counts per plane: behind, left, right, above, below
		int[] outside = new int[5];

		for (int i = 0; i < 8; i++) {
			double dx = ((i & 1) == 0 ? minX : maxX) - eyeX;
			double dy = ((i & 2) == 0 ? minY : maxY) - eyeY;
			double dz = ((i & 4) == 0 ? minZ : maxZ) - eyeZ;
			double depth = dx * fx + dy * fy + dz * fz;
			double side = dx * rx + dy * ry + dz * rz;
			double height = dx * ux + dy * uy + dz * uz;

			if (depth < NEAR) {
				outs(outside, 0);
			}

			if (-side > depth * tanH) {
				outs(outside, 1);
			}

			if (side > depth * tanH) {
				outs(outside, 2);
			}

			if (height > depth * tanV) {
				outs(outside, 3);
			}

			if (-height > depth * tanV) {
				outs(outside, 4);
			}
		}

		String[] names = {"behind", "left", "right", "above", "below"};
		String failed = "";

		for (int p = 0; p < 5; p++) {
			if (outside[p] == 8) {
				failed = names[p];
				break;
			}
		}

		double cx = (minX + maxX) / 2 - eyeX;
		double cy = (minY + maxY) / 2 - eyeY;
		double cz = (minZ + maxZ) / 2 - eyeZ;
		double len = Math.sqrt(cx * cx + cy * cy + cz * cz);
		double angle = 0;

		if (len > 0) {
			angle = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, (cx * fx + cy * fy + cz * fz) / len))));
		}

		double yawOffset = Math.toDegrees(Math.atan2(cz, cx)) - 90 - yawDeg;
		yawOffset = ((yawOffset + 180) % 360 + 360) % 360 - 180;
		double pitchOffset = Math.toDegrees(Math.atan2(cy, Math.sqrt(cx * cx + cz * cz))) + pitchDeg;
		return new Result(failed.isEmpty(), failed, angle, yawOffset, pitchOffset);
	}

	private static void outs(int[] outside, int plane) {
		outside[plane]++;
	}
}
