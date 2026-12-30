package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.jspecify.annotations.Nullable;
import org.mtr.core.data.RouteSequence.EndpointPair;
import org.mtr.core.data.RouteSequence.RouteBlock;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Utilities;

import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** One writer on the simulator thread. Only explicitly enabled, eligible entrances allow same-direction following. */
public final class TrainSignaling {
	private static final double SIGNAL_SETBACK_METERS = 8;
	private static final double FOLLOWING_GAP_METERS = TransportMode.TRAIN.stoppingSpace;
	private final Map<Vehicle, MovementAuthority> runs = new IdentityHashMap<>();
	private final ActiveRouteLocks activeRouteLocks = new ActiveRouteLocks();
	private final Simulator simulator;
	private final Set<ConflictResource> simpleTrainProtection = new HashSet<>();
	private final ObjectArrayList<Siding> simpleSidings = new ObjectArrayList<>();
	private final ObjectArrayList<Siding> pathBasedSidings = new ObjectArrayList<>();
	private boolean collectingSimpleTrains;
	private boolean simulatingPathBasedTrains;

	public TrainSignaling(Simulator simulator) {
		this.simulator = simulator;
	}

	// Run each siding exactly once. Existing route locks remain active through the simple-train phase.
	public void forEachSidingInSimulationOrder(Consumer<Siding> simulate) {
		simpleTrainProtection.clear();
		simpleSidings.clear();
		pathBasedSidings.clear();
		for (final Siding siding : simulator.sidings) {
			final SidingSignalingPlan plan = siding.getSignalingPlan();
			if (plan != null && plan.routes() != null) pathBasedSidings.add(siding);
			else simpleSidings.add(siding);
		}
		collectingSimpleTrains = true;
		try {
			simpleSidings.forEach(simulate);
		} finally {
			collectingSimpleTrains = false;
		}
		simulatingPathBasedTrains = true;
		try {
			pathBasedSidings.forEach(simulate);
		} finally {
			simulatingPathBasedTrains = false;
		}
		// A later train in this step must not take rails just traversed by an earlier one.
		for (final MovementAuthority authority : runs.values()) authority.releaseClearedSections();
	}

	// Normal forward motion only. Never turn a swept interval into a legacy reservation.
	void protectSimpleTrain(Vehicle vehicle, double previousHead, double head, double brakingDistance) {
		if (!collectingSimpleTrains || pathBasedSidings.isEmpty() && runs.isEmpty()) return;
		final VehicleExtraData data = vehicle.getVehicleExtraData();
		double start = Math.max(0, previousHead - data.getTotalVehicleLength());
		final double end = Math.max(head, Math.min(head + brakingDistance, data.getStoppingPoint()));
		if (vehicle.completedLaps() > 0) {
			final double restart = data.immutablePath.get(data.getRepeatIndex1()).getStartDistance();
			final double lap = data.getTotalDistance() - restart;
			// Express the previous tail in the head's current lap, never on the siding approach.
			if (head < previousHead) start -= lap;
			if (start < restart) {
				protectSimpleTrainInterval(data, Math.max(restart, start + lap), data.getTotalDistance());
				start = restart;
			}
		}
		protectSimpleTrainInterval(data, start, end);
	}

	private void protectSimpleTrainInterval(VehicleExtraData data, double start, double end) {
		final int size = data.getRepeatIndex2() > 0 ? data.getRepeatIndex2() : data.immutablePath.size();
		final int first = Math.max(0, Utilities.getIndexFromConditionalList(data.immutablePath, start));
		for (int i = first; i < size; i++) {
			final PathData section = data.immutablePath.get(i);
			if (section.getStartDistance() >= end) break;
			if (section.getEndDistance() > start) section.getRail().addSimpleTrainProtection(simpleTrainProtection);
		}
	}

	boolean hasActiveRuns() {
		return !runs.isEmpty();
	}

	static final class ConflictResource {
		// A released prefix can be reassigned while the old route is still active.
		private @Nullable RouteLockUse lastUse;
		boolean manualBlockRequested;

		boolean isHeld() {
			return lastUse != null && lastUse.firstUnreleasedSection <= lastUse.block.lastSectionByResource().get(this);
		}
	}

	static final class RouteLockUse {
		final MovementAuthority owner;
		final long exitBoundarySequenceNumber;
		final RouteBlock block;
		private int firstUnreleasedSection;

		RouteLockUse(MovementAuthority owner, long number, RouteBlock block) {
			this.owner = owner;
			exitBoundarySequenceNumber = number;
			this.block = block;
		}

		boolean directlyFollows(RouteLockUse previous) {
			return owner == previous.owner && exitBoundarySequenceNumber == previous.exitBoundarySequenceNumber + 1;
		}

		// The compiled block can straddle the seam. Its end index already includes that crossing.
		private long lastRailOrdinal() {
			return block.lastTemplateRailOrdinal() + owner.routes.extraLapsAt(exitBoundarySequenceNumber) * owner.layout.railsPerLap();
		}

		private long firstRailOrdinal() {
			return lastRailOrdinal() + 1 - block.rails().size();
		}

		private double endDistance(int sectionIndex) {
			return owner.layout.railEndDistance(firstRailOrdinal() + sectionIndex, owner.vehicle.completedLaps());
		}

		private double waitingPosition(double previousLimit) {
			double limit = previousLimit;
			for (int i = 0; i < block.rails().size(); i++) {
				if (block.rails().get(i).isPlatform()) limit = Math.max(limit, endDistance(i));
			}
			return Math.max(limit, endDistance(block.rails().size() - 1) - (block.forcedStop() ? 0 : SIGNAL_SETBACK_METERS));
		}

		// Check this actual visit, including its own approach and next exit.
		private boolean colorCrossesBoundary(ConflictResource resource) {
			final long number = exitBoundarySequenceNumber;
			return (number > 1 && owner.routes.endingAt(number - 1).continuesColorTo(block, resource)) ||
					block.continuesColorTo(owner.routes.endingAt(number + 1), resource);
		}

		boolean tailClearsEntryFor(RouteLockUse joining) {
			final long first = firstRailOrdinal();
			final double entrance = first == 0 ? owner.layout.path().getFirst().getStartDistance() : owner.layout.railEndDistance(first - 1, owner.vehicle.completedLaps());
			final double tail = owner.committedTailPosition;
			if (tail >= entrance + FOLLOWING_GAP_METERS) return true;
			if (tail < entrance) return false;

			long ahead = first, behind = joining.firstRailOrdinal();
			double commonStart = entrance;
			while (ahead > 0 && behind > 0) {
				if (owner.layout.isSupportedTurnback(owner.layout.pathIndex(ahead)) ||
						joining.owner.layout.isSupportedTurnback(joining.owner.layout.pathIndex(behind))) return false;
				final PathData preceding = owner.layout.path().get(owner.layout.pathIndex(--ahead));
				if (!preceding.isSameRail(joining.owner.layout.path().get(joining.owner.layout.pathIndex(--behind)))) return false;
				commonStart -= preceding.getEndDistance() - preceding.getStartDistance();
				if (tail >= commonStart + FOLLOWING_GAP_METERS) return true;
			}
			return false;
		}

		boolean releaseThrough(double tail) {
			while (firstUnreleasedSection < block.rails().size()) {
				if (tail < endDistance(firstUnreleasedSection)) return false;
				firstUnreleasedSection++;
			}
			return true;
		}
	}

	@Nullable
	MovementAuthority authorityFor(Vehicle vehicle) {
		return runs.get(vehicle);
	}

	MovementAuthority beginRun(Siding siding, Vehicle vehicle) {
		final SidingSignalingPlan plan = siding.getSignalingPlan();
		final VehicleExtraData data = vehicle.getVehicleExtraData();
		if (plan == null || plan.routes() == null || data.immutablePath != plan.vehiclePath().path() ||
				siding.getVehicleById(vehicle.getId()) != vehicle || runs.containsKey(vehicle)) {
			throw new IllegalStateException("Vehicle needs a fresh run on its published PBS path");
		}
		final MovementAuthority authority = new MovementAuthority(plan, vehicle);
		runs.put(vehicle, authority);
		return authority;
	}

	void endRun(Vehicle vehicle) {
		final MovementAuthority authority = runs.remove(vehicle);
		if (authority != null) {
			authority.closed = true;
			while (!authority.activeUses.isEmpty()) authority.releaseFirstUse();
		}
	}

	final class MovementAuthority {
		private enum Request { NEXT_BLOCK, DEPARTURE, TURNBACK }

		private final RouteSequence routes;
		private final VehiclePathLayout layout;
		private final Vehicle vehicle;
		private final double trainLength;
		private final ObjectArrayList<RouteLockUse> activeUses = new ObjectArrayList<>();
		private long grantedThrough;
		private double waitingPosition;
		private double reportedHeadPosition;
		// Admission sees one tail snapshot for the whole PBS phase, even for trains already simulated.
		private double committedTailPosition;
		private boolean closed;

		private MovementAuthority(SidingSignalingPlan plan, Vehicle vehicle) {
			this.vehicle = vehicle;
			final VehicleExtraData data = vehicle.getVehicleExtraData();
			routes = plan.routes();
			layout = plan.vehiclePath();
			trainLength = data.getTotalVehicleLength();
			waitingPosition = reportedHeadPosition = data.getDefaultPosition();
			committedTailPosition = reportedHeadPosition - trainLength;
		}

		void beginNextLap() {
			// Change coordinates only. The admission snapshot still refers to the previous simulation step.
			reportedHeadPosition -= layout.repeatLength();
			committedTailPosition -= layout.repeatLength();
			waitingPosition = reportedHeadPosition;
			for (final RouteLockUse use : activeUses) waitingPosition = use.waitingPosition(waitingPosition);
		}

		long grantedThrough() { return grantedThrough; }
		double waitingPosition() { return waitingPosition; }
		int activeUseCount() { return activeUses.size(); }

		// Occupancy is published before the release pass, while even a just-cleared use is still present.
		@Nullable
		RouteLockUse sharedUseAt(long ordinal) {
			for (final RouteLockUse use : activeUses) {
				if (ordinal <= use.lastRailOrdinal()) {
					return use.block.allowsFollowing() ? use : null;
				}
			}
			return null;
		}

		boolean tryNextBlock() {
			return extend(Request.NEXT_BLOCK, 0, Double.POSITIVE_INFINITY);
		}

		// Each ordinary extension is independent. The first block reaching the stop ends this request,
		// even if several earlier boundaries have the same usable waiting position.
		void requestApproach(double lookAhead, double nextStop) {
			final double target = Math.min(lookAhead, nextStop);
			while (waitingPosition < target) {
				if (!tryNextBlock()) return;
			}
		}

		double requiredDeparturePosition(double platformExit) {
			return platformExit + trainLength + FOLLOWING_GAP_METERS;
		}

		// The caller supplies the actual stop and external constraints, never a list of locks.
		boolean tryDeparture(double platformExit, double nextStop, double followingLimit) {
			final double required = requiredDeparturePosition(platformExit);
			if (reportedHeadPosition != platformExit || !Double.isFinite(required) || !(nextStop >= required)) return false;
			return extend(Request.DEPARTURE, required, followingLimit);
		}

		double requiredTurnbackPosition(int firstReturnIndex) {
			final PathData firstReturn = layout.path().get(firstReturnIndex);
			// A technical reversal has no platform to clear. Cover the first actual movement.
			return firstReturn.getRail().isPlatform() ? requiredDeparturePosition(firstReturn.getEndDistance()) :
					firstReturn.getStartDistance() + trainLength + SidingCommon.ACCELERATION_DEFAULT;
		}

		boolean tryTurnback(int firstReturnIndex, double nextStop, double followingLimit) {
			if (!(trainLength > 0) || !layout.isSupportedTurnback(firstReturnIndex) ||
					layout.path().get(firstReturnIndex).getStartDistance() != reportedHeadPosition) return false;
			final double required = requiredTurnbackPosition(firstReturnIndex);
			if (!Double.isFinite(required) || !(nextStop >= required)) return false;
			return extend(Request.TURNBACK, required, followingLimit);
		}

		private boolean extend(Request request, double required, double followingLimit) {
			if (closed || collectingSimpleTrains || !(followingLimit >= required)) return false;
			final boolean singleBlock = request == Request.NEXT_BLOCK;
			// Rechecking a grant after the doors close must not acquire a second return route.
			if (!singleBlock && waitingPosition >= required) return true;
			final boolean turnback = request == Request.TURNBACK;
			if (turnback && (grantedThrough == 0 || !routes.endingAt(grantedThrough).forcedStop() || waitingPosition != reportedHeadPosition)) return false;
			final ObjectArrayList<RouteLockUse> pending = new ObjectArrayList<>();
			final Set<EndpointPair> pendingPairs = new HashSet<>();
			final Map<ConflictResource, RouteLockUse> pendingResources = new HashMap<>();
			RouteLockUse previous = activeUses.isEmpty() ? null : activeUses.getLast();
			long number = grantedThrough;
			double candidateLimit = waitingPosition;
			while (singleBlock || candidateLimit < required) {
				if (number > 0 && routes.endingAt(number).forcedStop()) {
					if (!turnback || number != grantedThrough) return false;
				}
				final RouteBlock block = routes.endingAt(++number);
				if (block == null) return false;
				final RouteLockUse use = new RouteLockUse(this, number, block);
				final EndpointPair pair = block.ordinaryPair();
				if (pair != null && !pendingPairs.add(pair)) return false;
				final List<RouteLockUse> predecessors = activeRouteLocks.sequenceFor(use);
				if (turnback && !predecessors.isEmpty()) return false;
				if (!activeRouteLocks.canAppend(previous, use, predecessors)) return false;
				for (final Rail rail : block.rails()) {
					if (rail.hasSimpleReservation() || simulator.anyTrainPositionMatches(rail.getPosition1(), rail.getPosition2(),
							positions -> positions.blocksAdmission(rail.railMath.getLength(), vehicle.getId(), predecessors))) return false;
				}
				for (final ConflictResource resource : block.lastSectionByResource().keySet()) {
					if (simpleTrainProtection.contains(resource)) return false;
					RouteLockUse holder = pendingResources.put(resource, use);
					if (holder == null && resource.isHeld()) holder = resource.lastUse;
					if (holder == null || predecessors.contains(holder)) {
						// Do not admit another train while a manual block is waiting for the current users to clear.
						if (resource.manualBlockRequested) return false;
						if (holder != null && (holder.colorCrossesBoundary(resource) || use.colorCrossesBoundary(resource))) return false;
						continue;
					}
					if (turnback && heldUnderTrain(holder, resource)) continue;
					if (holder != previous || !holder.block.continuesColorTo(block, resource)) return false;
				}
				pending.add(use);
				previous = use;
				candidateLimit = use.waitingPosition(candidateLimit);
				if (singleBlock) break;
			}

			// No callbacks, legacy writes or fallible business checks after this point.
			for (final RouteLockUse use : pending) activeRouteLocks.register(use);
			activeUses.addAll(pending);
			grantedThrough = number;
			waitingPosition = candidateLimit;
			return true;
		}

		// The arrival ends at the old head. On reversal the entire old footprint is
		// replaced at once. Only this train's old uses may carry over. The outgoing
		// batch must still acquire every new rail and color, including under the body.
		private boolean heldUnderTrain(RouteLockUse holder, ConflictResource resource) {
			if (!activeUses.contains(holder)) return false;
			if (activeRouteLocks.sequenceFor(holder).size() > 1) return false;
			final int index = holder.block.lastSectionByResource().get(resource);
			return holder.endDistance(index) > reportedHeadPosition - trainLength;
		}

		// The head advances by one train length when a granted turnback takes effect.
		void reportHeadPosition(double head) {
			if (closed || !Double.isFinite(head) || head < reportedHeadPosition || head > waitingPosition) {
				throw new IllegalArgumentException("Outside the granted forward interval");
			}
			reportedHeadPosition = head;
			if (!simulatingPathBasedTrains) releaseClearedSections();
		}

		private void releaseClearedSections() {
			committedTailPosition = reportedHeadPosition - trainLength;
			while (!activeUses.isEmpty()) {
				final RouteLockUse use = activeUses.getFirst();
				if (!use.releaseThrough(committedTailPosition)) return;
				releaseFirstUse();
			}
		}

		private void releaseFirstUse() {
			activeRouteLocks.release(activeUses.removeFirst());
		}
	}

	// Consult the committed order during validation. Only a successful batch changes these queues.
	static final class ActiveRouteLocks {
		private final Map<EndpointPair, List<RouteLockUse>> movingBlockSequences = new HashMap<>();

		boolean contains(EndpointPair pair) {
			return movingBlockSequences.containsKey(pair);
		}

		private List<RouteLockUse> sequenceFor(RouteLockUse use) {
			final EndpointPair pair = use.block.ordinaryPair();
			return pair == null ? List.of() : movingBlockSequences.getOrDefault(pair, List.of());
		}

		private boolean canAppend(@Nullable RouteLockUse previous, RouteLockUse candidate, List<RouteLockUse> target) {
			if (!target.isEmpty()) {
				final RouteBlock existing = target.getLast().block;
				if (!candidate.block.allowsFollowing() || !existing.allowsFollowing() || !candidate.block.sameRails(existing)) return false;
				for (final RouteLockUse ahead : target) if (ahead.owner == candidate.owner) return false;
			}

			final List<RouteLockUse> approach = previous == null ? List.of() : sequenceFor(previous);
			// A use staged in this same batch would join at the end of its approach.
			final int position = approach.isEmpty() ? 0 : approach.indexOf(previous);
			final int aheadCount = position < 0 ? approach.size() : position;
			if (aheadCount == 0) return target.isEmpty() || target.getLast().tailClearsEntryFor(candidate);

			// While those trains still cover AB, nobody from another approach can join behind them on BC.
			// Example: AB = [2, 3], BC = [1, 2]. Train 3 can follow train 2 across B.
			final int offset = target.size() - aheadCount;
			if (offset < 0) return false;
			for (int i = 0; i < aheadCount; i++) {
				if (!target.get(offset + i).directlyFollows(approach.get(i))) return false;
			}
			return true;
		}

		void register(RouteLockUse use) {
			final EndpointPair pair = use.block.ordinaryPair();
			if (pair != null) movingBlockSequences.computeIfAbsent(pair, ignored -> new ObjectArrayList<>(1)).add(use);
			for (final ConflictResource resource : use.block.lastSectionByResource().keySet()) resource.lastUse = use;
		}

		void release(RouteLockUse use) {
			RouteLockUse remaining = null;
			final EndpointPair pair = use.block.ordinaryPair();
			if (pair != null) {
				final List<RouteLockUse> sequence = movingBlockSequences.get(pair);
				final boolean wasLast = sequence.getLast() == use;
				if (!sequence.remove(use)) throw new IllegalStateException("Route use was not registered");
				if (!wasLast) return;
				if (sequence.isEmpty()) movingBlockSequences.remove(pair);
				else remaining = sequence.getLast();
			}
			// On an identical ordered path the last train needs the longest suffix.
			// Never overwrite a later acquisition of an already released prefix.
			for (final ConflictResource resource : use.block.lastSectionByResource().keySet()) {
				if (resource.lastUse == use) resource.lastUse = remaining;
			}
		}
	}
}
