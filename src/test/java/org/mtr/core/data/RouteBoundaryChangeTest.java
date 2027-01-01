package org.mtr.core.data;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mtr.core.data.TrainSignaling.MovementAuthority;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.nio.file.Path;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.SidingPathInputTest.*;
import static org.mtr.core.data.TrainSimulationTestSupport.*;

final class RouteBoundaryChangeTest {
	@TempDir Path directory;
	private int trial;
	private static final int A = 210, X = 330, B = 450, C = 1080, LENGTH = 40;

	final class Line {
		final Simulator simulator = new Simulator("line", new String[]{"line"}, directory.resolve("network" + trial++), false);
		final Vehicle first, second, third;
		final double secondOffset, thirdOffset;

		Line(boolean removeBoundary, boolean continuousColor, boolean reverseOrder) throws Exception {
			this(removeBoundary, continuousColor, reverseOrder, false);
		}

		Line(boolean removeBoundary, boolean continuousColor, boolean reverseOrder, boolean thirdUsesOriginalPlan) throws Exception {
			for (int z : reverseOrder ? new int[]{40, 20, 0} : new int[]{0, 20, 40}) {
				approach(simulator, z);
				connect(simulator, node(130, z), node(A, 0));
			}
			int start = A;
			for (int end : new int[]{270, X, 390, B, 530, C, 1160}) {
				placeOrdinaryRail(simulator, start, end);
				if (continuousColor && (start == 270 || start == X)) {
					final var color = new SignalModification(node(start, 0), node(end, 0), false);
					color.putColorToAdd(7);
					Data.tryGet(simulator.positionsToRail, node(start, 0), node(end, 0)).applyModification(color);
				}
				start = end;
			}
			place(simulator, savedRail(1160, 1200, false));
			((Data) simulator).setCurrentMillis(1000);
			for (int x : new int[]{A, B, C}) simulator.railNodes.setSignal(new SignalLocation(node(x, 0), Angle.E), new PathSignalConfiguration(x != C));
			final SignalLocation boundary = new SignalLocation(node(X, 0), Angle.E);
			if (removeBoundary) simulator.railNodes.setSignal(boundary, PathSignalConfiguration.MOVING_BLOCK);
			first = schedule(simulator, 0, 1050, 130, 1200);
			if (removeBoundary) simulator.railNodes.removeSignal(boundary);
			else simulator.railNodes.setSignal(boundary, PathSignalConfiguration.MOVING_BLOCK);
			second = schedule(simulator, 20, 5050, 130, 1200);
			if (thirdUsesOriginalPlan) {
				if (removeBoundary) simulator.railNodes.setSignal(boundary, PathSignalConfiguration.MOVING_BLOCK);
				else simulator.railNodes.removeSignal(boundary);
			}
			third = schedule(simulator, 40, 9050, 130, 1200);
			secondOffset = offset(second);
			thirdOffset = offset(third);
			for (Vehicle train : new Vehicle[]{first, second, third}) train.simulate(50, trainPositionFrames(simulator), null);
		}

		double offset(Vehicle train) {
			final Rail entry = Data.tryGet(simulator.positionsToRail, node(A, 0), node(270, 0));
			return train.getVehicleExtraData().immutablePath.stream().filter(section -> section.getRail() == entry)
					.findFirst().orElseThrow().getStartDistance() - A;
		}

		MovementAuthority upToA(Vehicle train) {
			final Siding siding = simulator.sidings.stream().filter(s -> s.getVehicleById(train.getId()) == train).findFirst().orElseThrow();
			final var authority = simulator.trainSignaling.beginRun(siding, train);
			assertTrue(authority.tryNextBlock());
			assertTrue(authority.tryNextBlock());
			return authority;
		}
	}

	@Test void splittingAndJoiningRespectTheLastUseOfTheCommonTrackAndColor() throws Exception {
		for (boolean remove : new boolean[]{false, true}) for (boolean color : new boolean[]{false, true}) {
			final var line = new Line(remove, color, false);
			final var first = line.upToA(line.first);
			final var second = line.upToA(line.second);
			assertTrue(first.tryNextBlock());
			if (remove) assertTrue(first.tryNextBlock());
			assertTrue(first.tryNextBlock()); // BC
			final int release = remove ? B : color ? 390 : X;
			first.reportHeadPosition(release + LENGTH - 0.001);
			assertFalse(second.tryNextBlock());
			assertEquals(2, second.grantedThrough());
			first.reportHeadPosition(release + LENGTH);
			assertTrue(second.tryNextBlock());
			if (!remove) {
				assertFalse(second.tryNextBlock());
				first.reportHeadPosition(B + LENGTH);
				assertTrue(second.tryNextBlock());
			}
			assertTrue(second.tryNextBlock(), "Identical BC can be shared once the actual approach is clear");
			assertEquals(remove ? 4 : 5, second.grantedThrough());
		}
	}

	@Test void threeAutomaticTrainsRegainTheCommonRouteInTravelOrder() throws Exception {
		for (boolean remove : new boolean[]{false, true}) for (boolean color : new boolean[]{false, true}) for (boolean reverse : new boolean[]{false, true}) {
			final var line = new Line(remove, color, reverse);
			final Vehicle[] trains = {line.first, line.second, line.third};
			final double[] offset = {0, line.secondOffset, line.thirdOffset};
			final double[] head = new double[3];
			final var enteredA = new ArrayList<Integer>();
			final var enteredB = new ArrayList<Integer>();
			boolean sharedBC = false;
			for (int step = 0; step < 2200 && enteredB.size() < 3; step++) {
				tickSimulator(line.simulator, 50);
				for (int i = 0; i < trains.length; i++) {
					head[i] = readVehicleNumber(trains[i], "railProgress") - offset[i];
					if (head[i] >= A && !enteredA.contains(i)) enteredA.add(i);
					if (head[i] >= B && !enteredB.contains(i)) enteredB.add(i);
				}
				for (int i = 1; i < enteredA.size(); i++) {
					final double gap = head[enteredA.get(i - 1)] - LENGTH - head[enteredA.get(i)];
					assertTrue(gap >= 8 - 1E-5, "step=" + step + " order=" + enteredA + " gap=" + gap);
				}
				if (enteredB.size() >= 2 && head[0] - LENGTH < C) sharedBC = true;
			}
			// There is no FIFO between separate approaches. Once a train enters A its place must be preserved.
			assertEquals(3, enteredB.size());
			assertEquals(0, enteredA.getFirst());
			assertEquals(enteredA, enteredB);
			assertTrue(sharedBC);
		}
	}

	@Test void restoringTheOldPairCannotBypassTheNewUseOfItsReleasedPrefix() throws Exception {
		for (boolean color : new boolean[]{false, true}) {
			final var line = new Line(false, color, false, true);
			final var first = line.upToA(line.first);
			final var second = line.upToA(line.second);
			final var third = line.upToA(line.third);
			assertTrue(first.tryNextBlock());
			assertTrue(first.tryNextBlock());
			first.reportHeadPosition(390 + LENGTH);
			assertTrue(second.tryNextBlock()); // AX has been reused while AB still holds the suffix.
			assertFalse(third.tryNextBlock()); // AB has the same endpoints as the first train.
			first.reportHeadPosition(B + LENGTH);
			assertFalse(third.tryNextBlock());
			assertTrue(second.tryNextBlock());
			assertTrue(second.tryNextBlock());
			first.reportHeadPosition(B + LENGTH + 160);
			second.reportHeadPosition(B + LENGTH + line.secondOffset - 0.001);
			assertFalse(third.tryNextBlock());
			second.reportHeadPosition(B + LENGTH + line.secondOffset);
			assertTrue(third.tryNextBlock());
		}
	}
}
