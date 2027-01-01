package org.mtr.core.data;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.SidingPathInputTest.place;
import static org.mtr.core.data.TrainSimulationTestSupport.*;

final class TerminalApproachTest {
	@TempDir Path temporaryDirectory;
	private int trial;

	// Both PBS trains return over A...510. A simple service joins at X and leaves at Y.
	private final class Line {
		final Simulator simulator;
		Vehicle leader, follower, simple;
		double followerOffset, simpleOffset;
		int step;

		Line(int merge, int secondNode, int... eastboundSignals) throws Exception {
			simulator = new Simulator("line", new String[]{"line"}, temporaryDirectory.resolve("trial" + trial++), false);
			for (int z : new int[]{0, 8, 24}) {
				approach(simulator, z);
				connect(simulator, node(130, z), node(z == 24 ? 220 : merge, 0));
			}
			simulator.railNodes.removeSignal(new SignalLocation(node(130, 24), Angle.E));
			int start = merge;
			for (int end : new int[]{secondNode, 220, 300, 330, 470}) {
				connect(simulator, node(start, 0), node(end, 0));
				start = end;
			}
			connect(simulator, node(300, 0), node(400, 24));
			connect(simulator, node(400, 24), node(540, 0));
			place(simulator, SidingPathInputTest.savedRail(470, 510, false));
			place(simulator, SidingPathInputTest.savedRail(540, 580, false));
			for (int x : eastboundSignals) {
				final SignalLocation signal = new SignalLocation(node(x, 0), Angle.E);
				simulator.railNodes.setSignal(signal, new PathSignalConfiguration(x == merge || x == secondNode));
			}
			color(7, node(130, 24), node(220, 0));
			color(7, node(220, 0), node(300, 0));
			color(9, node(330, 0), node(470, 0));
		}

		void color(int color, Position from, Position to) {
			final SignalModification modification = new SignalModification(from, to, false);
			modification.putColorToAdd(color);
			Data.tryGet(simulator.positionsToRail, from, to).applyModification(modification);
		}

		void start(long simpleDeparture) throws Exception {
			((Data) simulator).setCurrentMillis(1000);
			leader = schedule(simulator, 0, 1050, 130, 510);
			follower = schedule(simulator, 8, 26050, 130, 510);
			simple = schedule(simulator, 24, simpleDeparture, 130, 580, SidingSignalingPlan.SignalingMode.SIMPLE);
			for (Vehicle train : new Vehicle[]{leader, follower, simple}) train.simulate(50, trainPositionFrames(simulator), null);
			followerOffset = offset(follower);
			simpleOffset = offset(simple);
		}

		double offset(Vehicle train) {
			final Rail common = Data.tryGet(simulator.positionsToRail, node(220, 0), node(300, 0));
			return train.getVehicleExtraData().immutablePath.stream().filter(section -> section.getRail() == common)
					.findFirst().orElseThrow().getStartDistance() - 220;
		}

		void advanceTo(int target) throws Exception {
			while (step < target) {
				tickSimulator(simulator, 50);
				step++;
			}
		}

		void assertBothReturned() throws Exception {
			advanceTo(1300);
			assertTrue(readVehicleNumber(leader, "railProgress") > 510);
			assertEquals(130, readVehicleNumber(follower, "railProgress"));
			advanceTo(1950);
			assertNull(simulator.trainSignaling.authorityFor(leader));
			assertTrue(readVehicleNumber(follower, "railProgress") > 130);
			advanceTo(3300);
			assertNull(simulator.trainSignaling.authorityFor(follower));
			assertEquals(60, readVehicleNumber(follower, "railProgress"));
		}
	}

	@Test void clearingTheJunctionDoesNotGuaranteeAReturnPath() throws Exception {
		for (boolean addPlatformSignal : new boolean[]{false, true}) {
			final Line line = addPlatformSignal ? new Line(180, 184, 180, 184, 330, 470) : new Line(180, 184, 180, 184, 330);
			line.start(26100);
			// Give the follower first choice among the two PBS trains.
			final Siding leaderSiding = line.simulator.sidings.stream().filter(siding -> siding.containsPos(node(0, 0))).findFirst().orElseThrow();
			assertTrue(line.simulator.sidings.remove(leaderSiding));
			line.simulator.sidings.add(leaderSiding);
			line.advanceTo(1750);
			assertEquals(addPlatformSignal, readVehicleNumber(line.simple, "railProgress") - line.simpleOffset > 340);
			assertEquals(addPlatformSignal ? 462 : 322, readVehicleNumber(line.follower, "railProgress") - line.followerOffset, 1E-6);
			assertEquals(510, readVehicleNumber(line.leader, "railProgress"));
			assertTrue(line.leader.getVehicleExtraData().getDoorMultiplier() > 0);
			line.simulator.sidings.stream().filter(siding -> siding.containsPos(node(0, 8))).findFirst().orElseThrow().clearVehicles();
			line.advanceTo(2200);
			assertTrue(readVehicleNumber(line.leader, "railProgress") > 510);
		}
	}

	@Test void aFollowerCanReserveTheReturnPathBeforeItMoves() throws Exception {
		for (boolean share : new boolean[]{false, true}) {
			final Line line = new Line(180, 184, 180, 184, 470);
			if (!share) line.simulator.railNodes.setSignal(new SignalLocation(node(184, 0), Angle.E), PathSignalConfiguration.EXCLUSIVE);
			line.start(600050); // Keep the simple service out of the experiment.
			// D is a real signal. The terminal platform after D is still exclusive.
			line.advanceTo(share ? 783 : 812);
			assertEquals(1, line.simulator.trainSignaling.authorityFor(line.follower).grantedThrough());
			line.advanceTo(share ? 784 : 813);
			assertEquals(share, readVehicleNumber(line.leader, "railProgress") < 510);
			assertEquals(130, readVehicleNumber(line.follower, "railProgress"));
			assertEquals(462, line.simulator.trainSignaling.authorityFor(line.follower).reservedRouteLimit() - line.followerOffset, 1E-6);
			line.advanceTo(1800);
			assertEquals(510, readVehicleNumber(line.leader, "railProgress"));
			assertEquals(462, readVehicleNumber(line.follower, "railProgress") - line.followerOffset, 1E-6);
		}
	}

	@Test void anIntermediateStopCanClearTheMergeAndStillPreventTurnback() throws Exception {
		final Line split = new Line(160, 210, 160, 210);
		split.start(26100);
		split.advanceTo(1800);
		assertEquals(202, readVehicleNumber(split.follower, "railProgress") - split.followerOffset, 1E-6);
		assertEquals(510, readVehicleNumber(split.leader, "railProgress"));

		final Line uninterrupted = new Line(160, 210, 160);
		uninterrupted.start(26100);
		uninterrupted.assertBothReturned();

		// Only P and P' guard the two approaches. Neither train can wait on the single track.
		final Line guardedAtPlatforms = new Line(180, 184);
		guardedAtPlatforms.start(26100);
		guardedAtPlatforms.assertBothReturned();
	}

	@Test void aShortAdvanceRequiresTheWholeApproachBeforeDeparture() throws Exception {
		final Line line = new Line(180, 184, 180, 184);
		line.start(26100);
		line.assertBothReturned();
	}

	@Test void movingTheSecondSignalCanCommitTrackBeyondTheWaitingPosition() throws Exception {
		final Line shorter = new Line(180, 185, 180, 185);
		shorter.start(600050);
		shorter.advanceTo(784);
		assertEquals(1, shorter.simulator.trainSignaling.authorityFor(shorter.follower).grantedThrough());
		shorter.assertBothReturned();

		final Line longer = new Line(180, 186, 180, 186);
		longer.start(600050);
		longer.advanceTo(784);
		final var authority = longer.simulator.trainSignaling.authorityFor(longer.follower);
		assertEquals(3, authority.grantedThrough());
		assertTrue(authority.reservedRouteLimit() >= 130 + 40 + 8);
		final Rail beyondMerge = Data.tryGet(longer.simulator.positionsToRail, node(180, 0), node(186, 0));
		longer.advanceTo(1800);
		// Even at a standstill two metres before A, the follower holds AB.
		assertEquals(178, readVehicleNumber(longer.follower, "railProgress") - longer.followerOffset, 1E-6);
		assertTrue(beyondMerge.isPathProtected());
		assertEquals(510, readVehicleNumber(longer.leader, "railProgress"));
	}

	@Test void aContinuousColorMustAccountForTheSimpleApproach() throws Exception {
		for (int color : new int[]{11, 7}) {
			final Line line = new Line(180, 184, 180, 184, 330, 470);
			int start = 180;
			for (int end : new int[]{184, 220, 300, 330, 470, 510}) {
				line.color(color, node(start, 0), node(end, 0));
				start = end;
			}
			line.start(26100);
			if (color == 7) {
				line.assertBothReturned();
			} else {
				// The simple train holds 7 on its approach while the turnback holds 11 on XY.
				line.advanceTo(1800);
				assertEquals(510, readVehicleNumber(line.leader, "railProgress"));
				assertEquals(130, readVehicleNumber(line.follower, "railProgress"));
				assertEquals(220, readVehicleNumber(line.simple, "railProgress") - line.simpleOffset, 1E-6);
				final Rail common = Data.tryGet(line.simulator.positionsToRail, node(220, 0), node(300, 0));
				assertTrue(common.hasSimpleReservation());
				assertTrue(common.isPathProtected());
			}
		}
	}
}
