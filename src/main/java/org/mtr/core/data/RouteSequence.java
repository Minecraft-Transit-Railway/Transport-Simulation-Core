package org.mtr.core.data;

import org.jspecify.annotations.Nullable;
import org.mtr.core.simulation.Simulator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The first trip through the first cyclic boundary, then exactly one complete cycle. */
record RouteSequence(List<RouteBlock> blocks, int firstRepeatedBlockIndex) {
	record EndpointPair(SignalLocation entrance, boolean virtualEntrance, SignalLocation exit) {}
	record RouteBlock(EndpointPair endpoints, int lastTemplateRailOrdinal, boolean forcedStop, boolean allowsFollowing,
			List<Rail> rails, Map<TrainSignaling.ConflictResource, Integer> lastSectionByResource) {

		// Arrival at a turnback or depot is unique to this run and exit number.
		// Such an arrival never competes for the ordinary AB name.
		@Nullable EndpointPair ordinaryPair() {
			return forcedStop ? null : endpoints;
		}

		boolean continuesColorTo(@Nullable RouteBlock next, TrainSignaling.ConflictResource group) {
			return next != null && rails.getLast().hasPathColorGroup(group) && next.rails.getFirst().hasPathColorGroup(group);
		}

		// The same directed entrance fixes the direction of every successive rail.
		// Distances along the two siding paths can differ by an arbitrary offset.
		boolean sameRails(RouteBlock other) {
			if (rails.size() != other.rails.size()) return false;
			for (int i = 0; i < rails.size(); i++) {
				if (rails.get(i) != other.rails.get(i)) return false;
			}
			return true;
		}
	}

	@Nullable RouteBlock endingAt(long exitNumber) {
		if (exitNumber < 1) throw new IllegalArgumentException();
		if (exitNumber <= blocks.size()) return blocks.get((int) exitNumber - 1);
		if (firstRepeatedBlockIndex < 0) return null;
		return blocks.get(firstRepeatedBlockIndex + (int) ((exitNumber - 1 - firstRepeatedBlockIndex) % (blocks.size() - firstRepeatedBlockIndex)));
	}

	long extraLapsAt(long exitNumber) {
		if (exitNumber <= blocks.size()) return 0;
		return (exitNumber - 1 - firstRepeatedBlockIndex) / (blocks.size() - firstRepeatedBlockIndex);
	}

	static RouteSequence compile(Simulator simulator, VehiclePathLayout layout, Map<SignalLocation, Boolean> pathSignals) {
		final List<RouteBlock> blocks = new ArrayList<>();
		final List<Rail> rails = new ArrayList<>();
		final Map<TrainSignaling.ConflictResource, Integer> lastSections = new HashMap<>();
		final int count = layout.physicalRailCount();
		final int restart = layout.repeatStartIndex();
		final boolean repeats = layout.repeatEndIndex() > 0;
		final double repeatLength = layout.repeatLength();
		boolean singleVisitPerResource = true;
		int firstRepeatedBlock = -1;
		SignalLocation entrance = null;
		for (int step = 0; step < (repeats ? count + count - restart : count); step++) {
			final int index = step < count ? step : restart + step - count;
			final PathData path = layout.path().get(index);
			final Position from = path.reversePositions ? path.getOrderedPosition2() : path.getOrderedPosition1();
			final Position to = path.reversePositions ? path.getOrderedPosition1() : path.getOrderedPosition2();
			final Rail rail = Data.tryGet(simulator.positionsToRail, from, to);
			if (entrance == null) entrance = new SignalLocation(from, rail.getStartAngle(from));
			final SignalLocation exit = new SignalLocation(to, rail.getStartAngle(to).getOpposite());
			final int next = index + 1 == count && repeats ? restart : index + 1;
			final boolean forcedStop = next == count || path.isOppositeRail(layout.path().get(next));
			if (!rail.indexRouteResources(lastSections, rails.size())) singleVisitPerResource = false;
			rails.add(rail);
			if (!forcedStop && !pathSignals.containsKey(exit)) continue;
			final Boolean allowFollowingAtEntrance = pathSignals.get(entrance);
			// A repeated rail or a separated second visit to the same group excludes the entire block.
			final boolean allowsFollowing = Boolean.TRUE.equals(allowFollowingAtEntrance) && !forcedStop && singleVisitPerResource;
			blocks.add(new RouteBlock(new EndpointPair(entrance, allowFollowingAtEntrance == null, exit), step, forcedStop, allowsFollowing, List.copyOf(rails), Map.copyOf(lastSections)));
			if (step >= count) break;
			if (repeats && index >= restart && firstRepeatedBlock < 0) firstRepeatedBlock = blocks.size();
			rails.clear();
			lastSections.clear();
			singleVisitPerResource = true;
			entrance = forcedStop ? null : exit;
		}
		if (blocks.isEmpty() || repeats && (firstRepeatedBlock < 0 || firstRepeatedBlock == blocks.size() || !(repeatLength > 0))) {
			throw new IllegalStateException("Path has no usable next boundary");
		}
		return new RouteSequence(List.copyOf(blocks), firstRepeatedBlock);
	}
}
