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
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** One writer on the simulator thread. This first integration stage only grants exclusive routes. */
public final class TrainSignaling {
	private static final double SIGNAL_SETBACK_METERS = 8;
	private static final double FOLLOWING_GAP_METERS = TransportMode.TRAIN.stoppingSpace;
	private final Map<Vehicle, MovementAuthority> runs = new IdentityHashMap<>();
	private final Set<EndpointPair> activePairs = new HashSet<>();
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
	void protectSimpleTrain(VehicleExtraData data, double previousHead, double head, double brakingDistance) {
		if (!collectingSimpleTrains || pathBasedSidings.isEmpty() && runs.isEmpty()) return;
		final double start = Math.max(0, previousHead - data.getTotalVehicleLength());
		final double end = Math.max(head, Math.min(head + brakingDistance, data.getStoppingPoint()));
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
		// Only one exclusive chain can hold this resource. Its uses are released in route order.
		private @Nullable RouteLockUse lastUse;

		boolean isHeld() {
			return lastUse != null && lastUse.firstUnreleasedSection <= lastUse.block.lastSectionByResource().get(this);
		}
	}

	private static final class RouteLockUse {
		final long exitBoundarySequenceNumber;
		final RouteBlock block;
		int firstUnreleasedSection;

		RouteLockUse(long number, RouteBlock block) {
			exitBoundarySequenceNumber = number;
			this.block = block;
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
		final MovementAuthority authority = new MovementAuthority(plan.routes(), vehicle.getId(), data.getTotalVehicleLength(), data.getDefaultPosition());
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
		private final long vehicleId;
		private final double trainLength;
		private final ObjectArrayList<RouteLockUse> activeUses = new ObjectArrayList<>();
		private long grantedThrough;
		private double waitingPosition;
		private double lastHeadPosition;
		private boolean closed;

		private MovementAuthority(RouteSequence routes, long vehicleId, double trainLength, double initialPosition) {
			this.vehicleId = vehicleId;
			this.routes = routes;
			this.trainLength = trainLength;
			waitingPosition = lastHeadPosition = initialPosition;
		}

		long grantedThrough() { return grantedThrough; }
		double waitingPosition() { return waitingPosition; }
		int activeUseCount() { return activeUses.size(); }

		boolean tryNextBlock() {
			return extend(true, 0, Double.POSITIVE_INFINITY);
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
			if (lastHeadPosition != platformExit || !Double.isFinite(required) || !(nextStop >= required)) return false;
			return extend(false, required, followingLimit);
		}

		private boolean extend(boolean singleBlock, double required, double followingLimit) {
			if (closed || collectingSimpleTrains || !(followingLimit >= required)) return false;
			if (!singleBlock && waitingPosition >= required) return true;
			final ObjectArrayList<RouteLockUse> pending = new ObjectArrayList<>();
			final Set<EndpointPair> pendingPairs = new HashSet<>();
			final Map<ConflictResource, RouteLockUse> pendingResources = new HashMap<>();
			RouteLockUse previous = activeUses.isEmpty() ? null : activeUses.getLast();
			long number = grantedThrough;
			double candidateLimit = waitingPosition;
			while (singleBlock || candidateLimit < required) {
				if (number > 0 && routes.endingAt(number).forcedStop()) return false;
				final RouteBlock block = routes.endingAt(++number);
				if (block == null) return false;
				final EndpointPair pair = block.ordinaryPair();
				if (pair != null && (activePairs.contains(pair) || !pendingPairs.add(pair))) return false;
				final RouteLockUse use = new RouteLockUse(number, block);
				for (final RouteSequence.Section section : block.sections()) {
					final Rail rail = section.rail();
					if (rail.hasSimpleReservation() || simulator.hasOtherTrainOnRail(rail.getPosition1(), rail.getPosition2(),
							rail.railMath.getLength(), vehicleId)) return false;
				}
				for (final ConflictResource resource : block.lastSectionByResource().keySet()) {
					if (simpleTrainProtection.contains(resource)) return false;
					RouteLockUse holder = pendingResources.put(resource, use);
					if (holder == null && resource.isHeld()) holder = resource.lastUse;
					if (holder == null) continue;
					if (holder != previous || !continuesColorGroup(holder.block, block, resource)) return false;
				}
				pending.add(use);
				previous = use;
				candidateLimit = block.waitingPosition(candidateLimit, routes.offsetAt(number), SIGNAL_SETBACK_METERS);
				if (singleBlock) break;
			}

			// No callbacks, legacy writes or fallible business checks after this point.
			activePairs.addAll(pendingPairs);
			pendingResources.forEach((resource, use) -> resource.lastUse = use);
			activeUses.addAll(pending);
			grantedThrough = number;
			waitingPosition = candidateLimit;
			return true;
		}

		// A continuous color reservation crosses the signal without a second acquisition.
		private boolean continuesColorGroup(RouteBlock previous, RouteBlock next, ConflictResource resource) {
			return previous.sections().getLast().rail().hasPathColorGroup(resource) &&
					next.sections().getFirst().rail().hasPathColorGroup(resource);
		}

		// Unfolded forward coordinates only. Turnback needs an explicit handover.
		void reportHeadPosition(double head) {
			if (closed || !Double.isFinite(head) || head < lastHeadPosition || head > waitingPosition) {
				throw new IllegalArgumentException("Outside the granted forward interval");
			}
			lastHeadPosition = head;
			if (!simulatingPathBasedTrains) releaseClearedSections();
		}

		private void releaseClearedSections() {
			final double tail = lastHeadPosition - trainLength;
			while (!activeUses.isEmpty()) {
				final RouteLockUse use = activeUses.getFirst();
				final double offset = routes.offsetAt(use.exitBoundarySequenceNumber);
				while (use.firstUnreleasedSection < use.block.sections().size()) {
					if (tail < use.block.sections().get(use.firstUnreleasedSection).endDistance() + offset) return;
					use.firstUnreleasedSection++;
				}
				releaseFirstUse();
			}
		}

		private void releaseFirstUse() {
			final RouteLockUse use = activeUses.removeFirst();
			final EndpointPair pair = use.block.ordinaryPair();
			if (pair != null) activePairs.remove(pair);
			for (final ConflictResource resource : use.block.lastSectionByResource().keySet()) {
				if (resource.lastUse == use) resource.lastUse = null;
			}
		}
	}
}
