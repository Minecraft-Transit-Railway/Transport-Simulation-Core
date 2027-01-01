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

final class MixedSharedRouteTest {
	@TempDir Path temporaryDirectory;
	private int trial;

	enum Colors { NONE, CONNECTED_APPROACHES, SHARED_RAIL_NO_FOLLOWING, CONTINUOUS }

	// P, P' -> A 180 -> B 184 -> X 220 -> Y 300 -> C 400 (closed). The simple service uses only XY.
	final class Line {
		final Simulator simulator;
		final Vehicle leader, follower, simple;
		final Rail prefix, common, suffix, exit, followerApproach, simpleApproach;
		final double followerOffset, simpleOffset;
		int step;

		Line(long simpleDeparture, Colors colors) throws Exception {
			simulator = new Simulator("line", new String[]{"line"}, temporaryDirectory.resolve("trial" + trial++), false);
			for (int z : new int[]{0, 8, 24}) {
				approach(simulator, z);
				connect(simulator, node(130, z), node(z == 24 ? 220 : 180, 0));
			}
			simulator.railNodes.removeSignal(new SignalLocation(node(130, 24), Angle.E));
			int start = 180;
			for (int end : new int[]{184, 220, 300, 400, 470}) {
				connect(simulator, node(start, 0), node(end, 0));
				start = end;
			}
			connect(simulator, node(300, 0), node(400, 24));
			connect(simulator, node(400, 24), node(540, 0));
			place(simulator, SidingPathInputTest.savedRail(470, 510, false));
			place(simulator, SidingPathInputTest.savedRail(540, 580, false));
			for (int x : new int[]{180, 184, 400}) {
				final SignalLocation signal = new SignalLocation(node(x, 0), Angle.E);
				simulator.railNodes.setSignal(signal, new PathSignalConfiguration(x != 400));
			}
			prefix = rail(184, 220);
			common = rail(220, 300);
			suffix = rail(300, 400);
			exit = rail(400, 470);
			final SignalModification modification = new SignalModification(node(400, 0), node(470, 0), false);
			modification.putColorToAdd(9);
			exit.applyModification(modification);

			if (colors == Colors.CONNECTED_APPROACHES) {
				// A slow dummy joins the two approach colors without taking either service over it.
				place(simulator, Rail.newRail(node(130, 8), Angle.E, node(220, 0), Angle.W, Rail.Shape.QUADRATIC,
						0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new ObjectArrayList<>(),
						1, 1, false, false, true, false, true, TransportMode.TRAIN));
				color(node(130, 8), node(180, 0));
				color(node(130, 8), node(220, 0));
				color(node(130, 24), node(220, 0));
			} else if (colors == Colors.CONTINUOUS) {
				color(node(184, 0), node(220, 0));
				color(node(220, 0), node(300, 0));
				color(node(130, 24), node(220, 0));
			} else if (colors == Colors.SHARED_RAIL_NO_FOLLOWING) {
				simulator.railNodes.setSignal(new SignalLocation(node(184, 0), Angle.E), PathSignalConfiguration.EXCLUSIVE);
				color(node(220, 0), node(300, 0));
			}
			followerApproach = Data.tryGet(simulator.positionsToRail, node(130, 8), node(180, 0));
			simpleApproach = Data.tryGet(simulator.positionsToRail, node(130, 24), node(220, 0));
			((Data) simulator).setCurrentMillis(1000);
			leader = schedule(simulator, 0, 1050, 130, 510);
			follower = schedule(simulator, 8, 26050, 130, 510);
			simple = schedule(simulator, 24, simpleDeparture, 130, 580, SidingSignalingPlan.SignalingMode.SIMPLE);
			for (Vehicle train : new Vehicle[]{leader, follower, simple}) train.simulate(50, trainPositionFrames(simulator), null);
			simpleOffset = offset(simple);
			followerOffset = offset(follower);
			assertTrue(follower.getVehicleExtraData().immutablePath.stream().anyMatch(section -> section.getRail() == prefix));
			assertEquals(colors == Colors.SHARED_RAIL_NO_FOLLOWING || colors == Colors.CONTINUOUS, common.hasSignalColors());
		}

		void color(Position from, Position to) {
			final SignalModification modification = new SignalModification(from, to, false);
			modification.putColorToAdd(7);
			Data.tryGet(simulator.positionsToRail, from, to).applyModification(modification);
		}

		Rail rail(int start, int end) { return Data.tryGet(simulator.positionsToRail, node(start, 0), node(end, 0)); }

		double offset(Vehicle train) {
			return train.getVehicleExtraData().immutablePath.stream().filter(section -> section.getRail() == common)
					.findFirst().orElseThrow().getStartDistance() - 220;
		}

		double head(Vehicle train) {
			return readVehicleNumber(train, "railProgress") - (train == simple ? simpleOffset : train == follower ? followerOffset : 0);
		}

		TrainSignaling.MovementAuthority authority() { return simulator.trainSignaling.authorityFor(follower); }

		void tick() throws Exception {
			step++;
			exit.blockRail(LongArrayList.of(9));
			tickSimulator(simulator, 50);
		}

		Siding siding(int z) {
			return simulator.sidings.stream().filter(siding -> siding.containsPos(node(0, z))).findFirst().orElseThrow();
		}

		void orderSidings(boolean simpleFirst) {
			// Rotate the simulator's input collection. Its signaling phase determines the actual order.
			for (int z : simpleFirst ? new int[]{24, 8, 0} : new int[]{0, 8, 24}) {
				final Siding siding = siding(z);
				assertTrue(simulator.sidings.remove(siding));
				simulator.sidings.add(siding);
			}
			assertSame(siding(simpleFirst ? 24 : 0), simulator.sidings.iterator().next());
		}

		void advanceTo(int target) throws Exception {
			while (step < target) tick();
		}

		double simpleBrakingEnd() {
			final double speed = readVehicleNumber(simple, "speed");
			return head(simple) + speed * speed * 0.5 / simple.getVehicleExtraData().getDeceleration();
		}

		void assertWaiting() {
			assertEquals(1, authority().grantedThrough());
			assertEquals(130, authority().reservedRouteLimit());
			assertTrue(follower.getVehicleExtraData().getDoorMultiplier() > 0);
			assertFalse(followerApproach.isPathProtected());
			assertFalse(rail(180, 184).isPathProtected());
			assertFalse(prefix.isPathProtected());
			assertFalse(common.isPathProtected());
			assertTrue(suffix.isPathProtected());
		}

		void assertClosing() {
			assertEquals(4, authority().grantedThrough());
			assertTrue(follower.getVehicleExtraData().getDoorMultiplier() < 0);
			assertEquals(130, readVehicleNumber(follower, "railProgress"));
			assertTrue(followerApproach.isPathProtected());
			assertTrue(rail(180, 184).isPathProtected());
			assertTrue(prefix.isPathProtected());
			assertTrue(common.isPathProtected());
			assertTrue(suffix.isPathProtected());
		}

		void clear(Vehicle train) {
			final Siding siding = siding(train == leader ? 0 : 8);
			assertSame(train, siding.getVehicleById(train.getId()));
			siding.clearVehicles();
			assertNull(simulator.trainSignaling.authorityFor(train));
		}
	}

	@Test void aSingleStepChangesWhoCanUseTheReleasedTrack() throws Exception {
		for (boolean simpleFirst : new boolean[]{true, false}) {
			final Line earlier = new Line(17000, Colors.NONE);
			final Line later = new Line(17050, Colors.NONE);
			earlier.orderSidings(simpleFirst);
			later.orderSidings(simpleFirst);
			// Stop at the first step where the simple train's braking distance reaches inside XY.
			while (earlier.step < 900 && earlier.simpleBrakingEnd() <= 220) {
				earlier.tick();
				later.tick();
			}
			assertTrue(earlier.simpleBrakingEnd() > 220);
			assertTrue(later.simpleBrakingEnd() < 220);
			assertTrue(earlier.head(earlier.simple) < 220);
			assertFalse(earlier.common.hasSimpleReservation());
			assertNull(earlier.simulator.trainSignaling.authorityFor(earlier.simple));
			earlier.assertWaiting();
			later.assertClosing();

			// The step that clears Y is still protected. The next step can grant the entire departure.
			while (earlier.step < 1050 && earlier.head(earlier.simple) < 340) {
				earlier.tick();
				earlier.assertWaiting();
			}
			assertTrue(earlier.head(earlier.simple) >= 340);
			earlier.tick();
			earlier.assertClosing();
			assertEquals(392, earlier.head(earlier.leader), 1E-6);

			// In the other order the simple train stops at X until the follower clears Y.
			boolean waitedAtX = false;
			while (later.step < 1250 && later.common.isPathProtected()) {
				later.tick();
				assertTrue(later.head(later.simple) <= 220);
				if (later.head(later.simple) == 220 && !later.simple.isMoving()) waitedAtX = true;
			}
			assertTrue(waitedAtX);
			assertFalse(later.common.isPathProtected());
			assertTrue(later.head(later.follower) >= 340);
			assertTrue(later.suffix.isPathProtected());
			later.tick();
			assertTrue(later.head(later.simple) > 220);
		}
	}

	@Test void clearingEitherRunWhileClosingRestoresOnlyOutstandingClaims() throws Exception {
		for (boolean removeLeader : new boolean[]{true, false}) {
			final Line line = new Line(17050, Colors.NONE);
			line.advanceTo(784);
			line.assertClosing();
			line.clear(removeLeader ? line.leader : line.follower);
			assertEquals(removeLeader, line.common.isPathProtected());
			assertEquals(removeLeader, line.prefix.isPathProtected());
			assertEquals(removeLeader, line.followerApproach.isPathProtected());
			assertTrue(line.suffix.isPathProtected());
			line.advanceTo(900);
			assertEquals(removeLeader, line.common.isPathProtected());
			assertTrue(line.suffix.isPathProtected());
			if (removeLeader) {
				assertEquals(220, line.head(line.simple), 1E-6);
				assertFalse(line.simple.isMoving());
			} else {
				assertTrue(line.head(line.simple) > 220 && line.head(line.simple) < 340);
			}
		}
	}

	@Test void clearingTheLastUserDuringSimpleTransitCannotReclaimTheReleasedTrack() throws Exception {
		final Line line = new Line(17050, Colors.NONE);
		line.advanceTo(1200);
		assertTrue(line.head(line.follower) >= 340);
		assertTrue(line.head(line.simple) > 220 && line.head(line.simple) < 300);
		assertFalse(line.common.isPathProtected());
		line.clear(line.follower);
		assertFalse(line.common.isPathProtected());
		assertTrue(line.suffix.isPathProtected());
		line.advanceTo(1400);
		assertTrue(line.head(line.simple) >= 340);
		assertTrue(line.suffix.isPathProtected());
	}

	@Test void legacyColorReservationOnAnotherApproachCompetesBeforeEitherTrainMoves() throws Exception {
		for (boolean simpleFirst : new boolean[]{true, false}) {
			final Line simultaneous = new Line(26050, Colors.CONNECTED_APPROACHES);
			simultaneous.orderSidings(simpleFirst);
			simultaneous.advanceTo(783);
			assertFalse(simultaneous.followerApproach.hasSimpleReservation());
			simultaneous.tick();
			assertEquals(130, readVehicleNumber(simultaneous.simple, "railProgress"));
			assertTrue(simultaneous.followerApproach.hasSimpleReservation());
			assertFalse(simultaneous.common.hasSimpleReservation());
			simultaneous.assertWaiting();

			// The color clears while the body still occupies XY.
			simultaneous.advanceTo(1060);
			assertFalse(simultaneous.followerApproach.hasSimpleReservation());
			assertTrue(simultaneous.head(simultaneous.simple) > 260 && simultaneous.head(simultaneous.simple) < 300);
			simultaneous.assertWaiting();
			while (simultaneous.step < 1200 && simultaneous.head(simultaneous.simple) < 340) {
				simultaneous.tick();
				simultaneous.assertWaiting();
			}
			simultaneous.tick();
			simultaneous.assertClosing();
			assertTrue(simultaneous.simpleApproach.isPathProtected());

			final Line later = new Line(26100, Colors.CONNECTED_APPROACHES);
			later.orderSidings(simpleFirst);
			later.advanceTo(784);
			later.assertClosing();
			assertTrue(later.simpleApproach.isPathProtected());
			later.advanceTo(900);
			assertFalse(later.followerApproach.hasSimpleReservation());
			assertTrue(later.simple.getVehicleExtraData().getDoorMultiplier() > 0);
			later.advanceTo(1060);
			// The approach itself has cleared, but its exit is still protected by the PBS train.
			assertFalse(later.simpleApproach.isPathProtected());
			assertTrue(later.common.isPathProtected());
			assertFalse(later.followerApproach.hasSimpleReservation());
			assertEquals(130, readVehicleNumber(later.simple, "railProgress"));
			assertTrue(later.simple.getVehicleExtraData().getDoorMultiplier() > 0);
			while (later.step < 1600 && later.common.isPathProtected()) {
				assertFalse(later.followerApproach.hasSimpleReservation());
				later.tick();
			}
			assertFalse(later.common.isPathProtected());
			final int cleared = later.step;
			while (later.step < 1600 && !later.followerApproach.hasSimpleReservation()) later.tick();
			assertTrue(later.followerApproach.hasSimpleReservation());
			assertEquals(cleared + 1, later.step);
			later.advanceTo(1700);
			assertTrue(later.head(later.simple) > 300);
		}
	}

	@Test void aDisabledEntranceKeepsTheRouteExclusiveEvenAfterTheGroupClears() throws Exception {
		final Line line = new Line(18050, Colors.SHARED_RAIL_NO_FOLLOWING);
		line.advanceTo(784);
		assertTrue(line.simpleBrakingEnd() < 220);
		assertFalse(line.common.hasSimpleReservation());
		line.assertWaiting();
		while (line.step < 840 && !line.common.hasSimpleReservation()) line.tick();
		assertTrue(line.simpleBrakingEnd() < 220); // The simple color scan includes the extra 8 m.
		assertTrue(line.common.hasSimpleReservation());
		line.assertWaiting();
		line.advanceTo(980);
		assertTrue(line.head(line.simple) >= 340);
		assertFalse(line.common.hasSimpleReservation());
		line.assertWaiting();

		// The stopped leader holds YC. Clearing it ends BC, with one old position frame left.
		line.clear(line.leader);
		assertFalse(line.suffix.isPathProtected());
		line.tick();
		assertEquals(1, line.authority().grantedThrough());
		line.tick();
		line.assertClosing();
	}
	@Test void reacquiringAContinuousGroupProtectsTheOtherApproachUntilTheLastTailClears() throws Exception {
		for (boolean simpleFirst : new boolean[]{false, true}) {
			final Line line = new Line(26100, Colors.CONTINUOUS);
			line.orderSidings(simpleFirst);
			line.advanceTo(783);
			assertTrue(line.head(line.leader) - 40 > 300);
			assertFalse(line.simpleApproach.isPathProtected());
			line.tick();
			line.assertClosing();
			while (line.step < 1200 && line.head(line.follower) < 340) {
				assertTrue(line.simpleApproach.isPathProtected());
				assertFalse(line.common.hasSimpleReservation());
				line.tick();
			}
			assertTrue(line.head(line.follower) >= 340);
			assertFalse(line.simpleApproach.isPathProtected());
			line.tick();
			assertTrue(line.simpleApproach.hasSimpleReservation());
		}
	}
}
