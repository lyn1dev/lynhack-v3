package dev.lyn1.mymod.bot.jumpreset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FrustumCheckTest {
	private static final double FOV = 70;
	private static final double ASPECT = 16.0 / 9.0;

	private static FrustumCheck.Result box(double yaw, double pitch, double cx, double cy, double cz, double w, double h) {
		return FrustumCheck.test(0, 0, 0, yaw, pitch, FOV, ASPECT, cx - w / 2, cy - h / 2, cz - w / 2, cx + w / 2, cy + h / 2,
				cz + w / 2);
	}

	private static FrustumCheck.Result point(double yaw, double pitch, double x, double y, double z) {
		return box(yaw, pitch, x, y, z, 0.02, 0.02);
	}

	private static FrustumCheck.Result horizontal(double deg) {
		double t = Math.toRadians(deg);
		return point(0, 0, -3 * Math.sin(t), 0, 3 * Math.cos(t));
	}

	@Test
	void boxAhead() {
		FrustumCheck.Result r = box(0, 0, 0, 0, 3, 0.6, 1.8);
		assertTrue(r.visible());
		assertEquals("", r.failedPlane());
		assertEquals(0, r.angleToCenterDeg(), 1e-6);
	}

	@Test
	void boxBehind() {
		FrustumCheck.Result r = box(0, 0, 0, 0, -3, 0.6, 1.8);
		assertFalse(r.visible());
		assertEquals("behind", r.failedPlane());
		assertEquals(180, r.angleToCenterDeg(), 1e-6);
	}

	@Test
	void horizontalEdges() {
		FrustumCheck.Result in = horizontal(45);
		assertTrue(in.visible());
		assertEquals(45, in.yawOffsetDeg(), 1e-6);
		FrustumCheck.Result right = horizontal(60);
		assertFalse(right.visible());
		assertEquals("right", right.failedPlane());
		FrustumCheck.Result left = horizontal(-60);
		assertFalse(left.visible());
		assertEquals("left", left.failedPlane());
		assertEquals(-60, left.yawOffsetDeg(), 1e-6);
	}

	@Test
	void vertical() {
		FrustumCheck.Result up30 = point(0, 0, 0, 3 * Math.tan(Math.toRadians(30)), 3);
		assertTrue(up30.visible());
		assertEquals(30, up30.pitchOffsetDeg(), 1e-6);
		FrustumCheck.Result up40 = point(0, 0, 0, 3 * Math.tan(Math.toRadians(40)), 3);
		assertFalse(up40.visible());
		assertEquals("above", up40.failedPlane());
		FrustumCheck.Result down40 = point(0, 0, 0, -3 * Math.tan(Math.toRadians(40)), 3);
		assertFalse(down40.visible());
		assertEquals("below", down40.failedPlane());
	}

	@Test
	void yawNinetyLooksMinusX() {
		assertTrue(box(90, 0, -3, 0, 0, 0.6, 1.8).visible());
		FrustumCheck.Result r = box(90, 0, 3, 0, 0, 0.6, 1.8);
		assertFalse(r.visible());
		assertEquals("behind", r.failedPlane());
	}

	@Test
	void pitchNinetyLooksDown() {
		assertTrue(box(0, 90, 0, -3, 0, 0.6, 1.8).visible());
		assertFalse(point(0, 90, 0, 0, 3).visible());
	}

	@Test
	void eyeInsideBox() {
		assertTrue(FrustumCheck.test(0, 0, 0, 0, 0, FOV, ASPECT, -1, -1, -1, 1, 1, 1).visible());
	}

	@Test
	void wideBoxSpanningView() {
		assertTrue(FrustumCheck.test(0, 0, 0, 0, 0, FOV, ASPECT, -10, -1, 2.9, 10, 1, 3.1).visible());
	}
}
