package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.Object2ObjectAVLTreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mtr.core.data.TrainSignaling.MovementAuthority;
import org.mtr.core.operation.DeleteDataRequest;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;

import java.lang.reflect.Field;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mtr.core.data.SidingPathInputTest.place;
import static org.mtr.core.data.TrainSimulationTestSupport.*;

final class SharedRouteTest {
	@TempDir Path temporaryDirectory;
	private static final int A = 210, B = 450, C = 690;
	private static final double LENGTH = 40;

	private enum Layout { PLAIN, COLORED, THREE_TRAINS, DIVERGING, CHANGE_FOLLOWING }

	// The siding paths have different distances to A. Compare positions from A onwards only.
	private final class Line {
		final Simulator simulator;
		final Vehicle leader, follower, third;
		final double followerOffset;

		Line(boolean share, boolean reverseOrder) throws Exception {
			this(share, reverseOrder, Layout.PLAIN);
		}

		Line(boolean share, boolean reverseOrder, Layout layout) throws Exception {
			final boolean withThirdTrain = layout == Layout.THREE_TRAINS || layout == Layout.DIVERGING;
			simulator = new Simulator("line", new String[]{"line"}, temporaryDirectory.resolve(share + "-" + reverseOrder + "-" + layout), false);
			for (int z : reverseOrder ? new int[]{20, 0} : new int[]{0, 20}) {
				approach(simulator, z);
				connect(simulator, node(130, z), node(A, 0));
			}
			if (withThirdTrain) {
				approach(simulator, 40);
				connect(simulator, node(130, 40), node(A, 0));
			}
			int start = A;
			for (int end : new int[]{270, 330, B, 530, C, 760}) {
				connect(simulator, node(start, 0), node(end, 0));
				start = end;
			}
			place(simulator, SidingPathInputTest.savedRail(760, 800, false));
			if (layout == Layout.DIVERGING) {
				connect(simulator, node(B, 0), node(530, 20));
				connect(simulator, node(530, 20), node(690, 20));
				connect(simulator, node(690, 20), node(810, 0));
				place(simulator, SidingPathInputTest.savedRail(810, 850, false));
				simulator.railNodes.setSignal(new SignalLocation(node(690, 20), Angle.E), PathSignalConfiguration.EXCLUSIVE);
			}
			for (int x : new int[]{A, B, C}) {
				final SignalLocation signal = new SignalLocation(node(x, 0), Angle.E);
				simulator.railNodes.setSignal(signal, new PathSignalConfiguration(share && x != C));
			}
			// A separately blockable exit beyond the two sharing sections.
			final SignalModification exit = new SignalModification(node(C, 0), node(760, 0), false);
			exit.putColorToAdd(9);
			Data.tryGet(simulator.positionsToRail, node(C, 0), node(760, 0)).applyModification(exit);
			if (layout == Layout.COLORED) {
				final SignalModification color = new SignalModification(node(270, 0), node(330, 0), false);
				color.putColorToAdd(7);
				Data.tryGet(simulator.positionsToRail, node(270, 0), node(330, 0)).applyModification(color);
			}
			((Data) simulator).setCurrentMillis(1000);
			leader = schedule(simulator, 0, 1050, 130, 800);
			if (layout == Layout.CHANGE_FOLLOWING) simulator.railNodes.setSignal(new SignalLocation(node(A, 0), Angle.E), new PathSignalConfiguration(!share));
			follower = schedule(simulator, 20, 5050, 130, layout == Layout.DIVERGING ? 850 : 800);
			third = withThirdTrain ? schedule(simulator, 40, 9050, 130, 800) : null;
			if (third != null) third.simulate(50, trainPositionFrames(simulator), null);
			final Siding simulatedLast = simulator.sidings.stream().filter(siding -> siding.containsPos(node(0, reverseOrder ? 0 : 20))).findFirst().orElseThrow();
			simulator.sidings.remove(simulatedLast);
			simulator.sidings.add(simulatedLast);
			assertTrue(simulator.sidings.iterator().next().containsPos(node(0, reverseOrder ? 20 : 0)));
			for (Vehicle train : new Vehicle[]{leader, follower}) {
				train.simulate(50, trainPositionFrames(simulator), null);
				assertEquals(LENGTH, train.getVehicleExtraData().getTotalVehicleLength());
			}
			final Rail entry = Data.tryGet(simulator.positionsToRail, node(A, 0), node(270, 0));
			followerOffset = follower.getVehicleExtraData().immutablePath.stream().filter(section -> section.getRail() == entry)
					.findFirst().orElseThrow().getStartDistance() - A;
			assertTrue(followerOffset > 1);
		}

		MovementAuthority authority(Vehicle train) { return simulator.trainSignaling.authorityFor(train); }
		double head(Vehicle train) { return readVehicleNumber(train, "railProgress") - (train == follower ? followerOffset : 0); }
		void tick() throws Exception { tickSimulator(simulator, 50); }

		void advance(int steps) throws Exception {
			for (int i = 0; i < steps; i++) tick();
		}

		// Move a train that already has the authority. Let TSC publish the actual occupied segments.
		void putLeaderTailAt(double tail) throws Exception {
			trainPositionFrames(simulator).forEach(frame -> frame.clear());
			publishTail(leader, tail);
		}

		void publishTail(Vehicle train, double tail) throws Exception {
			final Field field = railProgressField();
			field.setAccessible(true);
			final double head = tail + LENGTH + (train == follower ? followerOffset : 0);
			authority(train).reportHeadPosition(head);
			field.setDouble(train, head);
			train.initVehiclePositions(trainPositionFrames(simulator).getLast());
		}
	}

	private static Field railProgressField() throws NoSuchFieldException {
		for (Class<?> type = Vehicle.class; type != null; type = type.getSuperclass()) {
			try { return type.getDeclaredField("railProgress"); } catch (NoSuchFieldException ignored) {}
		}
		throw new NoSuchFieldException("railProgress");
	}

	@Test void automaticTrainsShareBeforeEntryAndKeepTheirOrderAcrossTheSignal() throws Exception {
		for (boolean share : new boolean[]{false, true}) for (boolean reverse : new boolean[]{false, true}) {
			final Line line = new Line(share, reverse);
			boolean gotAB = false, gotBC = false, stoppedBeforeA = false, passedB = false;
			for (int i = 0; i < 1250; i++) {
				final double previousTail = line.head(line.leader) - LENGTH;
				line.tick();
				final var first = line.authority(line.leader);
				final var second = line.authority(line.follower);
				if (first == null || second == null) continue;
				final double head = line.head(line.follower);
				if (head >= A) assertTrue(previousTail - head >= 8 - 1E-6);
				if (Math.abs(head - (A - 8)) < 1E-6 && !line.follower.isMoving()) stoppedBeforeA = true;
				if (!gotAB && second.grantedThrough() >= 3) {
					assertTrue(previousTail >= (share ? A + 8 : B));
					if (share) assertTrue(head < A && previousTail < B);
					gotAB = true;
				}
				if (!gotBC && second.grantedThrough() >= 4) {
					if (share) {
						assertTrue(head < B && previousTail < B);
						assertTrue(first.grantedThrough() >= 4);
					} else assertTrue(previousTail >= C);
					gotBC = true;
				}
				if (head > B) passedB = true;
			}
			assertTrue(gotAB && gotBC && passedB);
			assertEquals(!share, stoppedBeforeA);
			assertEquals(C - 8, line.head(line.follower), 1E-5);
		}
	}

	@Test void removingEitherSidingWhileSharingKeepsTheOtherTrainsTrackAndColor() throws Exception {
		for (boolean removeLeader : new boolean[]{true, false}) {
			final Line line = new Line(true, removeLeader, Layout.COLORED);
			final Simulator simulator = line.simulator;
			// The delete request rebuilds depot ownership from geometry.
			for (final Siding siding : simulator.sidings) {
				final int z = siding.containsPos(node(0, 0)) ? 0 : 20;
				final Depot depot = siding.getArea();
				depot.setCorners(new Position(-5, -5, z - 5), new Position(85, 5, z + 5));
				simulator.depots.add(depot);
			}
			simulator.sync();
			for (int i = 0; i < 1000 && (line.authority(line.follower) == null || line.authority(line.follower).grantedThrough() < 3); i++) line.tick();
			assertTrue(line.authority(line.follower).grantedThrough() >= 3);
			assertTrue(line.head(line.leader) - LENGTH < 330);
			final Rail shared = Data.tryGet(simulator.positionsToRail, node(270, 0), node(330, 0));
			assertTrue(shared.hasSignalColors());
			shared.forEachPathResource((resource, color) -> assertSame(line.follower, resource.holder().owner.vehicle()));
			final Vehicle removed = removeLeader ? line.leader : line.follower;
			final Vehicle survivor = removeLeader ? line.follower : line.leader;
			final MovementAuthority original = line.authority(survivor);
			new DeleteDataRequest().addSidingId(removed.getVehicleExtraData().getSidingId()).delete(simulator);

			assertNull(line.authority(removed));
			assertSame(original, line.authority(survivor));
			shared.forEachPathResource((resource, color) -> assertSame(survivor, resource.holder().owner.vehicle()));
			simulator.trainSignaling.forEachQueue(queue -> queue.forEach(use -> assertSame(original, use.owner)));
			for (int i = 0; i < 700 && line.head(survivor) <= B; i++) line.tick();
			assertTrue(line.head(survivor) > B);
			assertFalse(shared.isPathProtected());
		}
	}

	@Test void physicalTailStillLimitsTheFollowerAfterReleaseOfAB() throws Exception {
		final Line line = new Line(true, false);
		line.advance(640);
		final var first = line.authority(line.leader);
		final var second = line.authority(line.follower);
		assertEquals(4, second.grantedThrough());
		assertTrue(line.head(line.follower) < B - 28 && line.follower.isMoving());
		final int before = first.activeUseCount();
		for (double offset : new double[]{-20, -1, -0.009, -0.001, 0, 0.001, 1, 8, 30}) {
			line.putLeaderTailAt(B + offset);
			assertEquals(offset < 0 ? before : before - 1, first.activeUseCount());
			line.follower.simulate(1, trainPositionFrames(line.simulator), null);
			assertEquals(C - 8, second.reservedRouteLimit() - line.followerOffset, 1E-6);
			assertEquals(B + offset - 8, line.follower.getVehicleExtraData().getStoppingPoint() - line.followerOffset, 1E-6);
		}
	}

	@Test void joiningFromAnotherApproachRequiresEightMetersAndOnlyExemptsTheActualUse() throws Exception {
		for (boolean reverse : new boolean[]{false, true}) {
			final Line line = new Line(true, reverse);
			line.advance(500);
			final var second = line.authority(line.follower);
			assertEquals(2, second.grantedThrough());
			line.putLeaderTailAt(A + 7.999);
			assertFalse(second.tryNextBlock());
			line.putLeaderTailAt(A + 8);
			final var frames = trainPositionFrames(line.simulator);
			final var frame = reverse ? frames.getFirst() : frames.getLast();
			// An unrelated segment alongside the real leader, even if tagged with its vehicle ID.
			Data.put(frame, node(A, 0), node(270, 0), positions -> {
				final var occupied = positions == null ? new VehiclePosition() : positions;
				occupied.addSegment(52, 58, reverse ? Long.MAX_VALUE : line.leader.getId());
				return occupied;
			}, Object2ObjectAVLTreeMap::new);
			assertFalse(second.tryNextBlock());
			assertEquals(2, second.grantedThrough());
			line.putLeaderTailAt(A + 8);
			assertTrue(second.tryNextBlock());
			assertEquals(3, second.grantedThrough());
		}
	}

	@Test void theFollowerCannotOpenAnEmptyContinuationAheadOfItsLeader() throws Exception {
		final Line line = new Line(true, false);
		line.advance(470);
		final var first = line.authority(line.leader);
		final var second = line.authority(line.follower);
		assertEquals(3, first.grantedThrough());
		assertEquals(2, second.grantedThrough());
		line.putLeaderTailAt(A + 8);
		assertTrue(second.tryNextBlock());
		assertFalse(second.tryNextBlock());
		assertEquals(3, second.grantedThrough());
		assertTrue(first.tryNextBlock());
		assertTrue(second.tryNextBlock());
		assertTrue(line.head(line.leader) < B && line.head(line.follower) < B);
		assertEquals(4, second.grantedThrough());
	}

	@Test void aLaterTrainMayEnterAnOccupiedBCButCannotExemptAnOutsider() throws Exception {
		// The same request must work before, exactly at and after release of AB.
		for (double offset : new double[]{-12, -0.001, 0, 0.001, 7.999, 8}) {
			final Line line = new Line(true, false);
			line.advance(570);
			final var first = line.authority(line.leader);
			final var second = line.authority(line.follower);
			assertEquals(4, first.grantedThrough());
			assertEquals(3, second.grantedThrough());
			line.putLeaderTailAt(B + offset);
			final var frame = trainPositionFrames(line.simulator).getLast();
			final var bodies = Data.tryGet(frame, node(B, 0), node(530, 0));
			assertNotNull(bodies);
			bodies.addSegment(60, 72, Long.MAX_VALUE);
			assertFalse(second.tryNextBlock());
			assertEquals(3, second.grantedThrough());
			line.putLeaderTailAt(B + offset);
			assertTrue(second.tryNextBlock());
			assertEquals(4, second.grantedThrough());
			line.follower.simulate(1, trainPositionFrames(line.simulator), null);
			assertEquals(B + offset - 8, line.follower.getVehicleExtraData().getStoppingPoint() - line.followerOffset, 1E-6);
		}
	}

	@Test void aSingleColorVisitRequiresAnEnabledEntranceToFollow() throws Exception {
		for (boolean enabled : new boolean[]{false, true}) {
			final Line line = new Line(enabled, false, Layout.COLORED);
			line.advance(640);
			final var second = line.authority(line.follower);
			assertTrue(line.head(line.leader) - LENGTH > 330);
			assertEquals(enabled ? 4 : 2, second.grantedThrough());
			if (!enabled) assertFalse(second.tryNextBlock());
			line.advance(120);
			assertTrue(second.grantedThrough() >= 3);
		}
	}

	@Test void aReassignedPrefixBlocksReentryAndSuccessfulAdmissionRestoresIt() throws Exception {
		final Line line = new Line(true, false);
		line.advance(500);
		final var first = line.authority(line.leader);
		final var second = line.authority(line.follower);
		if (first.grantedThrough() < 4) assertTrue(first.tryNextBlock());
		line.putLeaderTailAt(340);
		final Rail released = Data.tryGet(line.simulator.positionsToRail, node(A, 0), node(270, 0));
		assertFalse(released.isPathProtected());
		final var frame = trainPositionFrames(line.simulator).getFirst();
		Data.put(frame, node(A, 0), node(270, 0), positions -> {
			final VehiclePosition other = new VehiclePosition();
			other.addSegment(10, 30, Long.MAX_VALUE);
			return other;
		}, Object2ObjectAVLTreeMap::new);
		assertFalse(second.tryNextBlock());
		assertFalse(released.isPathProtected());
		frame.clear();
		assertTrue(second.tryNextBlock());
		assertTrue(released.isPathProtected());
		line.simulator.trainSignaling.endRun(line.follower);
		assertFalse(released.isPathProtected());
		assertTrue(Data.tryGet(line.simulator.positionsToRail, node(330, 0), node(B, 0)).isPathProtected());
	}

	@Test void bothTrainsStopAtTheBlockedExitAndRestartWithTheRealGap() throws Exception {
		for (boolean reverse : new boolean[]{false, true}) {
			final Line line = new Line(true, reverse);
			final Rail exit = Data.tryGet(line.simulator.positionsToRail, node(C, 0), node(760, 0));
			for (int step = 0; step < 1450; step++) {
				exit.blockRail(LongArrayList.of(9));
				line.tick();
				if (line.head(line.follower) >= A) {
					assertTrue(line.head(line.leader) - LENGTH - line.head(line.follower) >= 8 - 1E-6);
				}
			}
			assertFalse(line.leader.isMoving());
			assertFalse(line.follower.isMoving());
			assertEquals(C - 8, line.head(line.leader), 1E-6);
			assertEquals(C - 8 - LENGTH - 8, line.head(line.follower), 1E-6);
			assertEquals(4, line.authority(line.leader).grantedThrough());
			assertEquals(4, line.authority(line.follower).grantedThrough());
			for (int i = 0; i < 350; i++) {
				final double previousTail = line.head(line.leader) - LENGTH;
				line.tick();
				assertTrue(previousTail - line.head(line.follower) >= 8 - 1E-6);
			}
			assertTrue(line.head(line.leader) > C);
			assertEquals(C - 8, line.head(line.follower), 1E-6);
			assertEquals(4, line.authority(line.follower).grantedThrough());
		}
	}

	@Test void anIndependentApproachUsesTheSameTailInEitherSimulationOrder() throws Exception {
		for (boolean reverse : new boolean[]{false, true}) {
			final Line line = new Line(true, reverse);
			line.advance(500);
			final var second = line.authority(line.follower);
			assertEquals(2, second.grantedThrough());
			assertTrue(line.head(line.leader) - LENGTH < A + 8);
			for (int i = 0; i < 100 && line.head(line.leader) - LENGTH < A + 8; i++) line.tick();
			assertTrue(line.head(line.leader) - LENGTH >= A + 8);
			// The leader crossed the threshold in this step. Its movement is usable in the next step.
			assertEquals(2, second.grantedThrough(), "Follower used the leader's in-step motion, reverse=" + reverse);
			line.tick();
			assertEquals(3, second.grantedThrough());
		}
	}

	@Test void changingEntranceSettingsDoesNotRewritePublishedRoutes() throws Exception {
		for (boolean enabled : new boolean[]{true, false}) {
			final Line line = new Line(enabled, false);
			line.advance(500);
			final var second = line.authority(line.follower);
			final SignalLocation entrance = new SignalLocation(node(A, 0), Angle.E);
			line.simulator.railNodes.setSignal(entrance, new PathSignalConfiguration(!enabled));
			line.putLeaderTailAt(A + 8);
			assertEquals(enabled, second.tryNextBlock());
		}
	}

	@Test void bothPublishedPlansMustPermitFollowingEvenAfterAnotherEdit() throws Exception {
		for (boolean leaderAllows : new boolean[]{true, false}) {
			final Line line = new Line(leaderAllows, false, Layout.CHANGE_FOLLOWING);
			line.simulator.railNodes.setSignal(new SignalLocation(node(A, 0), Angle.E), PathSignalConfiguration.MOVING_BLOCK);
			line.advance(500);
			line.putLeaderTailAt(A + 8);
			assertFalse(line.authority(line.follower).tryNextBlock());
			for (int i = 0; i < 800 && line.head(line.follower) < A; i++) line.tick();
			assertTrue(line.head(line.follower) >= A);
		}
	}

	private enum QueueChange { NONE, FIRST_TAIL_CLEARS_B, REMOVE_MIDDLE }

	@Test void aThirdTrainCannotSkipTheMiddleTrainOrLoseItsContinuation() throws Exception {
		for (QueueChange change : QueueChange.values()) {
			final Line line = new Line(true, false, Layout.THREE_TRAINS);
			line.advance(500);
			final var first = line.authority(line.leader);
			final var middle = line.authority(line.follower);
			final var third = line.authority(line.third);
			if (first.grantedThrough() < 4) assertTrue(first.tryNextBlock());
			assertEquals(4, first.grantedThrough());
			assertEquals(2, middle.grantedThrough());
			assertEquals(2, third.grantedThrough());
			line.putLeaderTailAt(A + 72);
			assertTrue(middle.tryNextBlock());
			line.publishTail(line.follower, A + 8);
			assertTrue(third.tryNextBlock());
			// AB = [first, middle, third], BC = [first]. A request from third cannot jump the queue.
			assertFalse(third.tryNextBlock());
			assertEquals(3, third.grantedThrough());
			if (change == QueueChange.REMOVE_MIDDLE) {
				line.simulator.trainSignaling.endRun(line.follower);
			} else {
				assertTrue(middle.tryNextBlock());
				if (change == QueueChange.FIRST_TAIL_CLEARS_B) {
					line.putLeaderTailAt(B + 1);
					line.publishTail(line.follower, A + 8);
					// AB = [middle, third], BC = [first, middle]. Compare the overlapping part only.
				}
			}
			assertTrue(third.tryNextBlock());
			assertEquals(4, third.grantedThrough());
		}
	}

	@Test void aTrainForDDelaysTheNextTrainForCUntilItsTailClearsB() throws Exception {
		for (boolean reverse : new boolean[]{false, true}) {
			final Line line = new Line(true, reverse, Layout.DIVERGING);
			final Rail exit = Data.tryGet(line.simulator.positionsToRail, node(C, 0), node(760, 0));
			final Rail branch = Data.tryGet(line.simulator.positionsToRail, node(B, 0), node(530, 20));
			assertTrue(line.follower.getVehicleExtraData().immutablePath.stream().anyMatch(section -> section.getRail() == branch));
			boolean allOnAB = false, waitingForMiddleTail = false, rejoined = false;
			for (int i = 0; i < 1250; i++) {
				final double firstTail = line.head(line.leader) - LENGTH;
				final double middleTail = line.head(line.follower) - LENGTH;
				exit.blockRail(LongArrayList.of(9));
				line.tick();
				final var first = line.authority(line.leader);
				final var middle = line.authority(line.follower);
				final var third = line.authority(line.third);
				if (first == null || middle == null || third == null) continue;
				if (third.grantedThrough() == 3 && firstTail < B) allOnAB = true;
				if (firstTail < B) assertTrue(middle.grantedThrough() < 4);
				if (middleTail < B) {
					assertTrue(third.grantedThrough() < 4);
					if (middle.grantedThrough() >= 4) waitingForMiddleTail = true;
				} else if (third.grantedThrough() >= 4 && !rejoined) {
					assertEquals(4, first.grantedThrough());
					assertTrue(firstTail < C);
					assertTrue(branch.isPathProtected());
					rejoined = true;
				}
			}
			assertTrue(allOnAB && waitingForMiddleTail && rejoined);
		}
	}
}
