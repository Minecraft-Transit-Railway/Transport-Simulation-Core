package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mtr.core.operation.UpdateDataRequest;
import org.mtr.core.path.SidingPathFinder;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.TransportMode.TRAIN;

/** Run on the unmodified checkout and again with the production-source candidate. */
final class SidingPathInputTest {
	@TempDir Path temporaryDirectory;

	@Test void consecutiveUpdatesKeepBothSavedRailsAtTheSharedNode() {
		for (boolean leftIsSiding : new boolean[]{false, true}) {
			for (boolean rightIsSiding : new boolean[]{false, true}) {
				for (boolean leftFirst : new boolean[]{false, true}) {
					final Simulator simulator = new Simulator("line", new String[]{"line"},
							temporaryDirectory.resolve(leftIsSiding + "-" + rightIsSiding + "-" + leftFirst), false);
					final Rail left = savedRail(0, 100, leftIsSiding);
					final Rail right = savedRail(100, 130, rightIsSiding);
					place(simulator, leftFirst ? left : right);
					place(simulator, leftFirst ? right : left);
					assertEquals(2, simulator.rails.size());
					assertEquals(2, simulator.positionsToRail.get(node(100)).size());
					final int sidingCount = (leftIsSiding ? 1 : 0) + (rightIsSiding ? 1 : 0);
					assertEquals(sidingCount, simulator.sidingIdMap.size());
					assertEquals(2 - sidingCount, simulator.platformIdMap.size());
					simulator.sidings.forEach(siding -> assertFalse(siding.isInvalidSavedRail()));
					simulator.platforms.forEach(platform -> assertFalse(platform.isInvalidSavedRail()));
				}
			}
		}
	}

	@Test void compareAdjacentAndConnectedPlatform() {
		for (boolean reverseSiding : new boolean[]{false, true}) {
			for (boolean reversePlatform : new boolean[]{false, true}) {
				assertEquals(reversePlatform ? 2 : 0, findDeparture(100, reverseSiding, reversePlatform));
				assertEquals(3, findDeparture(80, reverseSiding, reversePlatform));
			}
		}
	}

	private int findDeparture(int sidingEnd, boolean reverseSiding, boolean reversePlatform) {
		final Simulator simulator = new Simulator("line", new String[]{"line"}, temporaryDirectory.resolve("end" + sidingEnd + reverseSiding + reversePlatform), false);
		place(simulator, reverseSiding ? savedRail(sidingEnd, 0, true) : savedRail(0, sidingEnd, true));
		if (sidingEnd != 100) {
			placeOrdinaryRail(simulator, sidingEnd, 100);
		}
		place(simulator, reversePlatform ? savedRail(130, 100, false) : savedRail(100, 130, false));
		assertEquals(1, simulator.sidings.size());
		assertEquals(1, simulator.platforms.size());
		final Siding siding = simulator.sidings.iterator().next();
		final Platform platform = simulator.platforms.iterator().next();
		final var search = new ObjectArrayList<SidingPathFinder<Siding, Platform>>();
		search.add(new SidingPathFinder<>(simulator, siding, platform, -1));
		final var path = new ObjectArrayList<PathData>();
		for (int i = 0; i < 100 && !search.isEmpty(); i++) {
			SidingPathFinder.findPathTick(path, search, 0, () -> {}, (from, to) -> assertTrue(sidingEnd == 100 && !reversePlatform));
		}
		assertTrue(search.isEmpty());
		System.out.println("Departure search, siding ends at " + sidingEnd + ", reversed siding/platform " + reverseSiding + " " + reversePlatform + " rails returned " + path.size());
		return path.size();
	}

	static void place(Simulator simulator, Rail rail) {
		assertTrue(rail.isValid());
		new UpdateDataRequest().addRail(rail).update(simulator);
	}

	private static Position node(int x) {
		return new Position(x, 0, 0);
	}

	static void placeOrdinaryRail(Simulator simulator, int from, int to) {
		place(simulator, Rail.newRail(node(from), Angle.E, node(to), Angle.W, Rail.Shape.QUADRATIC,
				0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(),
				80, 80, false, false, true, false, true, TRAIN));
	}

	static Rail savedRail(int from, int to, boolean siding) {
		final var angles = Rail.getAngles(node(from), 0, node(to), 0);
		return siding
				? Rail.newSidingRail(node(from), angles.left(), node(to), angles.right(), Rail.Shape.QUADRATIC,
						0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(), TRAIN)
				: Rail.newPlatformRail(node(from), angles.left(), node(to), angles.right(), Rail.Shape.QUADRATIC,
						0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(), TRAIN);
	}
}
