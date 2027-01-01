package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.SidingPathInputTest.place;
import static org.mtr.core.data.TrainSimulationTestSupport.*;

final class ColorSharingTest {
	@TempDir Path temporaryDirectory;
	private int trial;
	private static final int A = 210, B = 450, C = 690;

	// Different approaches, the same ordered rails on AB, and optionally different exits at B.
	private final class Line {
		final Simulator simulator;
		Vehicle leader, follower;
		double followerOffset;
		int step;

		Line(int lastNodeBeforeB) throws Exception {
			simulator = new Simulator("line", new String[]{"line"}, temporaryDirectory.resolve("trial" + trial++), false);
			for (int z : new int[]{0, 20}) {
				approach(simulator, z);
				connect(simulator, node(130, z), node(A, 0));
			}
			int start = A;
			for (int end : new int[]{270, 330, lastNodeBeforeB, B, 530, C, 760}) {
				connect(simulator, node(start, 0), node(end, 0));
				start = end;
			}
			place(simulator, SidingPathInputTest.savedRail(760, 800, false));
			for (int x : new int[]{A, B, C}) {
				final SignalLocation signal = new SignalLocation(node(x, 0), Angle.E);
				simulator.railNodes.setSignal(signal, new PathSignalConfiguration(x != C));
			}
			color(9, C, 760);
			color(10, 530, C);
		}

		void addBranch() {
			connect(simulator, node(B, 0), node(530, 20));
			connect(simulator, node(530, 20), node(690, 20));
			connect(simulator, node(690, 20), node(810, 0));
			place(simulator, SidingPathInputTest.savedRail(810, 850, false));
			simulator.railNodes.setSignal(new SignalLocation(node(690, 20), Angle.E), PathSignalConfiguration.EXCLUSIVE);
		}

		void dummy(int from, int to) {
			place(simulator, Rail.newRail(node(from, 0), Angle.E, node(to, 0), Angle.W, Rail.Shape.QUADRATIC,
					0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(),
					1, 1, false, false, true, false, true, TransportMode.TRAIN));
			color(7, from, to);
		}

		void color(int color, int... nodes) {
			for (int i = 1; i < nodes.length; i++) color(color, node(nodes[i - 1], 0), node(nodes[i], 0));
		}

		void color(int color, Position from, Position to) {
			final SignalModification modification = new SignalModification(from, to, false);
			modification.putColorToAdd(color);
			Data.tryGet(simulator.positionsToRail, from, to).applyModification(modification);
		}

		Rail rail(int start, int end) { return Data.tryGet(simulator.positionsToRail, node(start, 0), node(end, 0)); }

		void start(int followerTerminal) throws Exception {
			((Data) simulator).setCurrentMillis(1000);
			leader = schedule(simulator, 0, 1050, 130, 800);
			follower = schedule(simulator, 20, 5050, 130, followerTerminal);
			for (Vehicle train : new Vehicle[]{leader, follower}) {
				train.simulate(50, trainPositionFrames(simulator), null);
				final var block = simulator.sidings.stream().filter(siding -> siding.getVehicleById(train.getId()) == train)
						.findFirst().orElseThrow().getSignalingPlan().routes().endingAt(3);
				assertEquals(4, block.rails().size()); // The slow dummy must not enter the path.
			}
			followerOffset = follower.getVehicleExtraData().immutablePath.stream().filter(section -> section.getRail() == rail(A, 270))
					.findFirst().orElseThrow().getStartDistance() - A;
		}

		double head(Vehicle train) { return readVehicleNumber(train, "railProgress") - (train == follower ? followerOffset : 0); }
		long grant(Vehicle train) { return simulator.trainSignaling.authorityFor(train).grantedThrough(); }

		void advanceTo(int target) throws Exception {
			while (step < target) {
				rail(C, 760).blockRail(LongArrayList.of(9));
				if (step < 600) rail(530, C).blockRail(LongArrayList.of(10));
				tickSimulator(simulator, 50);
				step++;
			}
		}
	}

	@Test void oneContinuousVisitCanBeSharedUntilTheLastTailClears() throws Exception {
		final Line line = new Line(390);
		line.color(7, A, 270, 330, 390);
		line.start(800);
		line.advanceTo(600);
		assertEquals(3, line.grant(line.follower));
		assertTrue(line.head(line.follower) > A);
		assertTrue(line.head(line.leader) - 40 < 390);
		final Rail first = line.rail(A, 270);
		while (line.step < 1200 && line.head(line.follower) - 40 < 390) {
			assertTrue(first.isPathProtected());
			assertTrue(line.head(line.leader) - line.head(line.follower) >= 48 - 1E-6);
			line.advanceTo(line.step + 1);
		}
		assertTrue(line.head(line.follower) - 40 >= 390);
		assertFalse(first.isPathProtected());
		assertTrue(line.rail(390, B).isPathProtected());
	}

	@Test void aDisconnectedColorIsNotASecondVisitButADummyCanJoinIt() throws Exception {
		for (boolean joined : new boolean[]{false, true}) for (boolean overlay : new boolean[]{false, true}) {
			final Line line = new Line(390);
			line.color(7, A, 270);
			line.color(7, 330, 390);
			if (joined) line.dummy(270, 390);
			if (overlay) line.color(12, A, 270, 330, 390);
			line.start(800);
			line.advanceTo(600);
			assertEquals(joined ? 2 : 3, line.grant(line.follower));
			if (joined) {
				line.advanceTo(710);
				assertFalse(line.rail(270, 390).isPathProtected());
				assertTrue(line.rail(390, B).isPathProtected());
				assertEquals(2, line.grant(line.follower));
				line.advanceTo(760);
				assertEquals(3, line.grant(line.follower));
			}
		}
	}

	@Test void aGroupFromThePreviousApproachCanBeAcquiredAfterItClears() throws Exception {
		final Line line = new Line(390);
		line.color(7, 130, A, 270);
		line.start(800);
		line.advanceTo(550);
		assertTrue(line.head(line.leader) - 40 > A + 8);
		assertEquals(2, line.grant(line.follower));
		line.advanceTo(600);
		assertTrue(line.head(line.leader) - 40 > 270);
		assertTrue(line.head(line.leader) < B);
		assertEquals(3, line.grant(line.follower));
		assertTrue(line.rail(130, A).isPathProtected());
	}

	@Test void eitherExitCanContinueTheGroupPastB() throws Exception {
		for (boolean straight : new boolean[]{false, true}) for (boolean branch : new boolean[]{false, true}) {
			final Line line = new Line(390);
			line.addBranch();
			line.color(7, 390, B);
			line.color(straight ? 7 : 8, B, 530);
			if (branch) line.color(7, node(B, 0), node(530, 20));
			line.start(850);
			line.advanceTo(600); // The leader cannot reserve BC yet.
			assertEquals(3, line.grant(line.leader));
			assertEquals(straight || branch ? 2 : 3, line.grant(line.follower));
			line.advanceTo(700);
			assertEquals(4, line.grant(line.leader));
			line.advanceTo(760);
			// If neither exit continues 7, the follower was already on AB and can take the branch immediately.
			if (straight) assertEquals(2, line.grant(line.follower));
			else assertEquals(branch ? 3 : 4, line.grant(line.follower));
			line.advanceTo(820);
			assertTrue(line.head(line.leader) - 40 >= 530);
			assertTrue(line.grant(line.follower) >= 3);
			line.advanceTo(970);
			assertTrue(line.grant(line.follower) >= 4);
		}
	}

	@Test void separatedVisitsAcrossBNeedRoomForEveryTrainAdmittedToAB() throws Exception {
		for (int end : new int[]{355, 354}) for (boolean share : new boolean[]{false, true}) {
			final Line line = new Line(end);
			line.color(7, 330, end);
			line.dummy(330, B);
			line.color(7, B, 530);
			if (!share) line.simulator.railNodes.setSignal(new SignalLocation(node(A, 0), Angle.E), PathSignalConfiguration.EXCLUSIVE);
			line.start(800);
			line.advanceTo(1300);
			if (share && end == 355) {
				assertEquals(442, line.head(line.leader), 1E-6);
				assertEquals(394, line.head(line.follower), 1E-6);
				assertTrue(line.rail(330, B).isPathProtected());
				assertEquals(3, line.grant(line.leader));
			} else {
				assertEquals(4, line.grant(line.leader));
				assertEquals(4, line.grant(line.follower));
			}
		}
	}

	@Test void editSharedPrefixAndAdjacentBlock() throws Exception {
		final Line line = new Line(390);
		line.addBranch();
		line.color(7, A, 270, 330, 390);
		line.color(11, 390, B);
		line.start(850);
		final var sim = line.simulator;
		line.advanceTo(600);
		assertEquals(3, line.grant(line.follower));
		final var branch = Data.tryGet(sim.positionsToRail, node(B, 0), node(530, 20));
		final var extend = colorEdit(branch, 11, true);
		assertFalse(branch.isPathProtected());
		assertFalse(canEditColors(sim, extend));
		assertTrue(canEditColors(sim, colorEdit(branch, 12, true)));
		final var lead = sim.trainSignaling.authorityFor(line.leader);
		final var follow = sim.trainSignaling.authorityFor(line.follower);
		final var current = follow.blockAt(3);
		final var future = follow.blockAt(4);
		assertFalse(applyColors(sim, colorEdit(branch, 12, true), extend));
		assertFalse(branch.hasSignalColors());
		assertTrue(applyColors(sim, colorEdit(branch, 12, true)));
		assertSame(current, follow.blockAt(3));
		assertNotSame(future, follow.blockAt(4));
		line.advanceTo(700);
		assertEquals(4, lead.grantedThrough());
		while (line.step < 900 && line.head(line.follower) - 40 < 390) line.advanceTo(line.step + 1);
		assertFalse(line.rail(A, 270).isPathProtected());
		assertTrue(line.rail(390, B).isPathProtected());
		final var remove = colorEdit(line.rail(A, 270), 7, false);
		assertFalse(canEditColors(sim, remove));
		line.advanceTo(970);
		assertTrue(follow.grantedThrough() >= 4);
		assertTrue(applyColors(sim, remove));
		assertSame(follow, sim.trainSignaling.authorityFor(line.follower));
	}

	@Test void editDummyReevaluatesSharingWithoutPublishingOtherSignalChanges() throws Exception {
		final Line line = new Line(390);
		line.color(7, A, 270);
		line.color(7, 330, 390);
		line.dummy(270, 390);
		line.start(800);
		final var sim = line.simulator;
		final var dummy = line.rail(270, 390);
		final var routes = sim.sidings.iterator().next().getSignalingPlan().routes();
		assertFalse(routes.endingAt(3).allowsFollowing());
		sim.railNodes.setSignal(new SignalLocation(node(A, 0), Angle.E), PathSignalConfiguration.EXCLUSIVE);
		assertTrue(applyColors(sim, colorEdit(dummy, 7, false)));
		assertTrue(routes.endingAt(3).allowsFollowing());
		line.advanceTo(600);
		assertEquals(3, line.grant(line.follower));
		assertFalse(applyColors(sim, colorEdit(dummy, 7, true)));
		line.advanceTo(970);
		assertTrue(applyColors(sim, colorEdit(dummy, 7, true)));
		assertFalse(routes.endingAt(3).allowsFollowing());
	}
}
