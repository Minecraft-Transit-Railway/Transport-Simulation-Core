package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.jspecify.annotations.Nullable;
import org.mtr.core.data.RouteSequence.EndpointPair;
import org.mtr.core.data.RouteSequence.RouteBlock;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Utilities;

import java.util.Collections;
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
	private @Nullable Observer observer;

	enum Request { NEXT_BLOCK, DEPARTURE, TURNBACK }
	enum Denial {
		CLOSED, SIMPLE_PHASE, FOLLOWING_LIMIT, INVALID_DEPARTURE, INVALID_TURNBACK, FORCED_STOP,
		NO_BLOCK, DUPLICATE_PAIR, TURNBACK_QUEUE, EXCLUSIVE, DIFFERENT_PATH, ALREADY_IN_QUEUE,
		TAIL_GAP, QUEUE_ORDER, SIMPLE_PROTECTION, CROSSING_COLOR, HELD
	}

	/** Optional, synchronous diagnostics. Callbacks must not mutate or re-enter the simulator. */
	interface Observer {
		void denied(MovementAuthority authority, Request request, long lastExit, Denial reason, @Nullable ConflictResource resource, @Nullable RouteLockUse other);
		void occupied(RouteLockUse candidate, Request request, Rail rail, VehiclePosition frame, VehiclePosition.BlockedSegment segment);
		void reserved(RouteLockUse candidate, Request request, Rail rail);
		void granted(MovementAuthority authority, Request request, long firstExit);
		void released(RouteLockUse use, int fromSection, int toSection, boolean cancelled);
		void protectedRail(Vehicle vehicle, Rail rail);
		void waitingDeparture(Vehicle vehicle, boolean expired);
	}

	void setObserver(@Nullable Observer observer) {
		if (observer != null && this.observer != null) throw new IllegalStateException("Train signaling is already being observed");
		this.observer = observer;
	}

	void reportWaitingDeparture(Vehicle vehicle, boolean expired) {
		if (observer != null) observer.waitingDeparture(vehicle, expired);
	}

	void forEachActiveRun(Consumer<MovementAuthority> consumer) {
		runs.values().forEach(consumer);
	}

	void forEachQueue(Consumer<List<RouteLockUse>> consumer) {
		activeRouteLocks.movingBlockSequences.values().forEach(queue -> consumer.accept(List.copyOf(queue)));
	}

	public TrainSignaling(Simulator simulator) {
		this.simulator = simulator;
	}

	// Run each siding exactly once. Existing route locks remain active through the simple-train phase.
	public void forEachSidingInSimulationOrder(Consumer<Siding> simulate) {
		forEachSidingInSimulationOrder(simulator.sidings, simulate);
	}

	// A subset must be closed under signaling conflicts and retain the simulator's siding order.
	public void forEachSidingInSimulationOrder(Iterable<Siding> sidings, Consumer<Siding> simulate) {
		simpleTrainProtection.clear();
		simpleSidings.clear();
		pathBasedSidings.clear();
		for (final Siding siding : sidings) {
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
	void protectSimpleTrain(Vehicle vehicle, double previousHead) {
		if (!collectingSimpleTrains || pathBasedSidings.isEmpty() && runs.isEmpty()) return;
		vehicle.forEachSimpleTrainRail(previousHead, vehicle.simpleTrainBrakingLimit(), rail -> {
			rail.addSimpleTrainProtection(simpleTrainProtection);
			if (observer != null) observer.protectedRail(vehicle, rail);
		});
	}

	boolean canChangeColors(Set<Rail> affected) {
		// A live block may refer to a previous instance of the same physical rail, even on its released prefix.
		final Set<String> affectedIds = new HashSet<>();
		for (final Rail rail : affected) affectedIds.add(rail.getHexId());
		for (final MovementAuthority authority : runs.values()) {
			for (final RouteLockUse use : authority.activeUses) {
				for (final Rail rail : use.block.rails()) if (affectedIds.contains(rail.getHexId())) return false;
			}
		}
		for (final Rail rail : affected) {
			if (rail.hasSimpleReservation() || rail.hasManualBlockRequest() ||
					simulator.anyTrainPositionMatches(rail.getPosition1(), rail.getPosition2(), positions -> true)) return false;
		}

		// A newly colored simple-only rail may have no PBS index. The position frame may
		// also lag the head by a step. Reuse the actual path and braking interval here.
		final Set<Rail> protectedRails = new HashSet<>();
		for (final Siding siding : simulator.sidings) {
			if (siding.getTransportMode() == TransportMode.TRAIN) {
				siding.iterateVehicles(vehicle -> {
					if (vehicle.getIsOnRoute() && !runs.containsKey(vehicle)) vehicle.collectSimpleTrainRailsForEdit(protectedRails);
				});
			}
		}
		for (final Rail rail : protectedRails) if (affectedIds.contains(rail.getHexId())) return false;
		return true;
	}

	boolean hasActiveRuns() {
		return !runs.isEmpty();
	}

	static final class ConflictResource {
		// A released prefix can be reassigned while the old route is still active.
		private @Nullable RouteLockUse lastUse;

		boolean isHeld() {
			return lastUse != null && lastUse.firstUnreleasedSection <= lastUse.block.lastSectionByResource().get(this);
		}

		@Nullable RouteLockUse holder() {
			return isHeld() ? lastUse : null;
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

		int firstUnreleasedSection() { return firstUnreleasedSection; }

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

		private double reservedRouteLimit(double previousLimit) {
			double limit = previousLimit;
			for (int i = 0; i < block.rails().size(); i++) {
				if (block.rails().get(i).isPlatform()) limit = Math.max(limit, endDistance(i));
			}
			return Math.max(limit, endDistance(block.rails().size() - 1) - (block.forcedStop() ? 0 : SIGNAL_SETBACK_METERS));
		}

		// Check this actual visit, including its own approach and next exit.
		boolean colorCrossesBoundary(ConflictResource resource) {
			final long number = exitBoundarySequenceNumber;
			return (number > 1 && owner.routes.endingAt(number - 1).continuesColorTo(block, resource)) ||
					block.continuesColorTo(owner.routes.endingAt(number + 1), resource);
		}

		// Comparable only on identical directed paths, including blocks straddling a loop seam.
		double headFromEntrance() {
			final long first = firstRailOrdinal();
			return owner.reportedHeadPosition - (first == 0 ? owner.layout.path().getFirst().getStartDistance() :
					owner.layout.railEndDistance(first - 1, owner.vehicle.completedLaps()));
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
				if (owner.layout.isSupportedTurnback(ahead) || joining.owner.layout.isSupportedTurnback(behind)) return false;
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

	int sharedPosition(RouteLockUse use) {
		final List<RouteLockUse> sequence = activeRouteLocks.sequenceFor(use);
		return sequence.size() > 1 ? sequence.indexOf(use) : -1;
	}

	// Recreate a private candidate without making an admission request or touching any live locks.
	MovementAuthority restoreAuthority(SidingSignalingPlan plan, Vehicle vehicle, long through) {
		final MovementAuthority authority = new MovementAuthority(plan, vehicle);
		if (through < 1 || through > Math.multiplyExact(vehicle.completedLaps() + 2, authority.routes.blocks().size()) ||
				authority.routes.endingAt(through) == null || !(authority.trainLength > 0)) {
			throw new IllegalArgumentException("Invalid grant for vehicle " + vehicle.getId());
		}
		authority.grantedThrough = through;
		authority.reportedHeadPosition = vehicle.headPosition();
		authority.committedTailPosition = vehicle.headPosition() - authority.trainLength;
		double limit = Double.NEGATIVE_INFINITY;
		for (long exit = through; exit > 0; exit--) {
			final RouteLockUse use = new RouteLockUse(authority, exit, authority.routes.endingAt(exit));
			if (use.releaseThrough(authority.committedTailPosition)) break;
			authority.activeUses.add(use);
			limit = use.reservedRouteLimit(limit);
			if (authority.activeUses.size() > authority.routes.blocks().size()) {
				throw new IllegalArgumentException("Grant extends beyond one circuit for vehicle " + vehicle.getId());
			}
		}
		if (!(limit >= vehicle.headPosition() - 1E-7)) throw new IllegalArgumentException("Head beyond grant for vehicle " + vehicle.getId());
		authority.reservedRouteLimit = Math.max(limit, vehicle.headPosition());
		Collections.reverse(authority.activeUses);
		return authority;
	}

	// Registering new uses would reclaim released prefixes. Publish the checked suffix holders only.
	void restoreRuns(List<MovementAuthority> authorities, Map<EndpointPair, List<RouteLockUse>> queues, Map<ConflictResource, RouteLockUse> holders) {
		if (!runs.isEmpty() || !activeRouteLocks.movingBlockSequences.isEmpty()) throw new IllegalStateException("Interlocking already active");
		for (final MovementAuthority authority : authorities) runs.put(authority.vehicle, authority);
		activeRouteLocks.movingBlockSequences.putAll(queues);
		holders.forEach((resource, owner) -> resource.lastUse = owner);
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
		private final RouteSequence routes;
		private final VehiclePathLayout layout;
		private final Vehicle vehicle;
		private final double trainLength;
		private final ObjectArrayList<RouteLockUse> activeUses = new ObjectArrayList<>();
		private long grantedThrough;
		// Includes signal setbacks and platform exceptions. Occupancy and scheduled stops can limit movement further.
		private double reservedRouteLimit;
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
			reservedRouteLimit = reportedHeadPosition = data.getDefaultPosition();
			committedTailPosition = reportedHeadPosition - trainLength;
		}

		void beginNextLap() {
			// Change coordinates only. The admission snapshot still refers to the previous simulation step.
			reportedHeadPosition -= layout.repeatLength();
			committedTailPosition -= layout.repeatLength();
			reservedRouteLimit = reportedHeadPosition;
			for (final RouteLockUse use : activeUses) reservedRouteLimit = use.reservedRouteLimit(reservedRouteLimit);
		}

		long grantedThrough() { return grantedThrough; }
		double reservedRouteLimit() { return reservedRouteLimit; }
		int activeUseCount() { return activeUses.size(); }
		Vehicle vehicle() { return vehicle; }
		@Nullable RouteBlock blockAt(long exit) { return routes.endingAt(exit); }
		void forEachUse(Consumer<RouteLockUse> consumer) { activeUses.forEach(consumer); }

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
			while (reservedRouteLimit < target) {
				if (!tryNextBlock()) return;
			}
		}

		double requiredDeparturePosition(double platformExit) {
			return platformExit + trainLength + FOLLOWING_GAP_METERS;
		}

		// The caller supplies the actual stop and external constraints, never a list of locks.
		boolean tryDeparture(double platformExit, double nextStop, double followingLimit) {
			final double required = requiredDeparturePosition(platformExit);
			if (reportedHeadPosition != platformExit || !Double.isFinite(required) || !(nextStop >= required)) {
				return deny(Request.DEPARTURE, grantedThrough, Denial.INVALID_DEPARTURE, null, null);
			}
			return extend(Request.DEPARTURE, required, followingLimit);
		}

		double requiredTurnbackPosition(int firstReturnIndex) {
			// The head still belongs to the arriving lap until startUp actually changes ends.
			final PathData firstReturn = layout.path().get(layout.pathIndex(firstReturnIndex));
			// A technical reversal has no platform to clear. Cover the first actual movement.
			return firstReturn.getRail().isPlatform() ? requiredDeparturePosition(layout.railEndDistance(firstReturnIndex, 0)) :
					layout.railEndDistance(firstReturnIndex - 1, 0) + trainLength + SidingCommon.ACCELERATION_DEFAULT;
		}

		boolean tryTurnback(int firstReturnIndex, double nextStop, double followingLimit) {
			if (!(trainLength > 0) || !layout.isSupportedTurnback(firstReturnIndex) ||
					layout.railEndDistance(firstReturnIndex - 1, 0) != reportedHeadPosition) {
				return deny(Request.TURNBACK, grantedThrough, Denial.INVALID_TURNBACK, null, null);
			}
			final double required = requiredTurnbackPosition(firstReturnIndex);
			if (!Double.isFinite(required) || !(nextStop >= required)) return deny(Request.TURNBACK, grantedThrough, Denial.INVALID_TURNBACK, null, null);
			return extend(Request.TURNBACK, required, followingLimit);
		}

		private boolean deny(Request request, long lastExit, Denial reason, @Nullable ConflictResource resource, @Nullable RouteLockUse other) {
			if (observer != null) observer.denied(this, request, lastExit, reason, resource, other);
			return false;
		}

		private boolean extend(Request request, double required, double followingLimit) {
			if (closed) return deny(request, grantedThrough, Denial.CLOSED, null, null);
			if (collectingSimpleTrains) return deny(request, grantedThrough, Denial.SIMPLE_PHASE, null, null);
			if (!(followingLimit >= required)) return deny(request, grantedThrough, Denial.FOLLOWING_LIMIT, null, null);
			final boolean singleBlock = request == Request.NEXT_BLOCK;
			// Rechecking a grant after the doors close must not acquire a second return route.
			if (!singleBlock && reservedRouteLimit >= required) return true;
			final boolean turnback = request == Request.TURNBACK;
			if (turnback && (grantedThrough == 0 || !routes.endingAt(grantedThrough).forcedStop() || reservedRouteLimit != reportedHeadPosition)) {
				return deny(request, grantedThrough, Denial.INVALID_TURNBACK, null, null);
			}
			final ObjectArrayList<RouteLockUse> pending = new ObjectArrayList<>();
			final Set<EndpointPair> pendingPairs = new HashSet<>();
			final Map<ConflictResource, RouteLockUse> pendingResources = new HashMap<>();
			RouteLockUse previous = activeUses.isEmpty() ? null : activeUses.getLast();
			long number = grantedThrough;
			double candidateLimit = reservedRouteLimit;
			while (singleBlock || candidateLimit < required) {
				if (number > 0 && routes.endingAt(number).forcedStop()) {
					if (!turnback || number != grantedThrough) return deny(request, number, Denial.FORCED_STOP, null, null);
				}
				final RouteBlock block = routes.endingAt(++number);
				if (block == null) return deny(request, number, Denial.NO_BLOCK, null, null);
				final RouteLockUse use = new RouteLockUse(this, number, block);
				final EndpointPair pair = block.ordinaryPair();
				if (pair != null && !pendingPairs.add(pair)) return deny(request, number, Denial.DUPLICATE_PAIR, null, null);
				final List<RouteLockUse> predecessors = activeRouteLocks.sequenceFor(use);
				if (turnback && !predecessors.isEmpty()) return deny(request, number, Denial.TURNBACK_QUEUE, null, predecessors.getLast());
				if (!activeRouteLocks.canAppend(previous, use, predecessors, request)) return false;
				for (final Rail rail : block.rails()) {
					if (rail.hasSimpleReservation()) {
						if (observer != null) observer.reserved(use, request, rail);
						return false;
					}
					if (simulator.anyTrainPositionMatches(rail.getPosition1(), rail.getPosition2(), positions -> {
						final var blocker = positions.admissionBlocker(rail.railMath.getLength(), vehicle.getId(), predecessors);
						if (blocker == null) return false;
						if (observer != null) observer.occupied(use, request, rail, positions, blocker);
						return true;
					})) return false;
				}
				for (final ConflictResource resource : block.lastSectionByResource().keySet()) {
					if (simpleTrainProtection.contains(resource)) return deny(request, number, Denial.SIMPLE_PROTECTION, resource, null);
					RouteLockUse holder = pendingResources.put(resource, use);
					if (holder == null) holder = resource.holder();
					if (holder == null) continue;
					if (predecessors.contains(holder)) {
						if (holder.colorCrossesBoundary(resource) || use.colorCrossesBoundary(resource)) {
							return deny(request, number, Denial.CROSSING_COLOR, resource, holder);
						}
						continue;
					}
					if (turnback && heldUnderTrain(holder, resource)) continue;
					if (holder != previous || !holder.block.continuesColorTo(block, resource)) return deny(request, number, Denial.HELD, resource, holder);
				}
				pending.add(use);
				previous = use;
				candidateLimit = use.reservedRouteLimit(candidateLimit);
				if (singleBlock) break;
			}

			// No callbacks, legacy writes or fallible business checks during the commit.
			for (final RouteLockUse use : pending) activeRouteLocks.register(use);
			activeUses.addAll(pending);
			grantedThrough = number;
			reservedRouteLimit = candidateLimit;
			if (observer != null) observer.granted(this, request, pending.getFirst().exitBoundarySequenceNumber);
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
			if (closed || !Double.isFinite(head) || head < reportedHeadPosition || head > reservedRouteLimit) {
				throw new IllegalArgumentException("Outside the granted forward interval");
			}
			reportedHeadPosition = head;
			if (!simulatingPathBasedTrains) releaseClearedSections();
		}

		private void releaseClearedSections() {
			committedTailPosition = reportedHeadPosition - trainLength;
			while (!activeUses.isEmpty()) {
				final RouteLockUse use = activeUses.getFirst();
				final int from = use.firstUnreleasedSection;
				final boolean cleared = use.releaseThrough(committedTailPosition);
				if (observer != null && from != use.firstUnreleasedSection) observer.released(use, from, use.firstUnreleasedSection, false);
				if (!cleared) return;
				releaseFirstUse();
			}
		}

		private void releaseFirstUse() {
			final RouteLockUse use = activeUses.removeFirst();
			activeRouteLocks.release(use);
			if (observer != null && closed) observer.released(use, use.firstUnreleasedSection, use.block.rails().size(), true);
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

		private boolean canAppend(@Nullable RouteLockUse previous, RouteLockUse candidate, List<RouteLockUse> target, Request request) {
			final long number = candidate.exitBoundarySequenceNumber;
			if (!target.isEmpty()) {
				final RouteBlock existing = target.getLast().block;
				if (!candidate.block.allowsFollowing() || !existing.allowsFollowing()) return candidate.owner.deny(request, number, Denial.EXCLUSIVE, null, target.getLast());
				if (!candidate.block.hasSameRailsAndResources(existing)) return candidate.owner.deny(request, number, Denial.DIFFERENT_PATH, null, target.getLast());
				for (final RouteLockUse ahead : target) {
					if (ahead.owner == candidate.owner) return candidate.owner.deny(request, number, Denial.ALREADY_IN_QUEUE, null, ahead);
				}
			}

			final List<RouteLockUse> approach = previous == null ? List.of() : sequenceFor(previous);
			// A use staged in this same batch would join at the end of its approach.
			final int position = approach.isEmpty() ? 0 : approach.indexOf(previous);
			final int aheadCount = position < 0 ? approach.size() : position;
			if (aheadCount == 0) {
				if (target.isEmpty() || target.getLast().tailClearsEntryFor(candidate)) return true;
				return candidate.owner.deny(request, number, Denial.TAIL_GAP, null, target.getLast());
			}

			// While those trains still cover AB, nobody from another approach can join behind them on BC.
			// Example: AB = [2, 3], BC = [1, 2]. Train 3 can follow train 2 across B.
			final int offset = target.size() - aheadCount;
			if (offset < 0) return candidate.owner.deny(request, number, Denial.QUEUE_ORDER, null, null);
			for (int i = 0; i < aheadCount; i++) {
				if (!target.get(offset + i).directlyFollows(approach.get(i))) return candidate.owner.deny(request, number, Denial.QUEUE_ORDER, null, approach.get(i));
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
