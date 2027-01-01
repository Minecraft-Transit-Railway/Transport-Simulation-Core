package org.mtr.core.data;

import org.jspecify.annotations.Nullable;
import org.mtr.core.simulation.Simulator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The first trip through the first cyclic boundary, then exactly one complete cycle. */
final class RouteSequence {
	private final List<RouteBlock> blocks;
	private final int firstRepeatedBlockIndex;

	private RouteSequence(List<RouteBlock> blocks, int firstRepeatedBlockIndex) {
		this.blocks = blocks;
		this.firstRepeatedBlockIndex = firstRepeatedBlockIndex;
	}

	List<RouteBlock> blocks() {
		return Collections.unmodifiableList(blocks);
	}

	// Live authorities retain this sequence. The caller has excluded every active use of a touched block.
	void refreshColorGroups(Simulator simulator, Set<Rail> affected) {
		for (int i = 0; i < blocks.size(); i++) {
			final RouteBlock block = blocks.get(i);
			if (block.canRefreshColorGroups(simulator, affected)) {
				blocks.set(i, RouteBlock.index(block.endpoints, block.lastTemplateRailOrdinal, block.forcedStop, block.followingAtEntrance, block.rails));
			}
		}
	}

	record EndpointPair(SignalLocation entrance, boolean virtualEntrance, SignalLocation exit) {}
	record RouteBlock(EndpointPair endpoints, int lastTemplateRailOrdinal, boolean forcedStop, boolean followingAtEntrance, boolean allowsFollowing,
			List<Rail> rails, Map<TrainSignaling.ConflictResource, Integer> lastSectionByResource) {

		// Keep the published entrance setting. Removing a separated visit can restore following.
		private static RouteBlock index(EndpointPair endpoints, int ordinal, boolean forcedStop, boolean followingAtEntrance, List<Rail> rails) {
			final Map<TrainSignaling.ConflictResource, Integer> lastSections = new HashMap<>();
			boolean allowsFollowing = followingAtEntrance && !forcedStop;
			for (int i = 0; i < rails.size(); i++) {
				if (!rails.get(i).indexRouteResources(lastSections, i)) allowsFollowing = false;
			}
			return new RouteBlock(endpoints, ordinal, forcedStop, followingAtEntrance, allowsFollowing, rails, Map.copyOf(lastSections));
		}

		private boolean canRefreshColorGroups(Simulator simulator, Set<Rail> affected) {
			if (Collections.disjoint(rails, affected)) return false;
			// Reindexing through a removed rail would join current components via its old neighbors.
			// Leave a stale block alone until its depot regenerates the path.
			for (final Rail rail : rails) if (simulator.railIdMap.get(rail.getHexId()) != rail) return false;
			return true;
		}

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
		boolean hasSameRailsAndResources(RouteBlock other) {
			if (this == other) return true;
			if (rails.size() != other.rails.size()) return false;
			for (int i = 0; i < rails.size(); i++) {
				if (rails.get(i) != other.rails.get(i)) return false;
			}
			// A removed connector can split a color without changing any rail along this path.
			return lastSectionByResource.equals(other.lastSectionByResource);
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

	static RouteSequence compile(Simulator simulator, VehiclePathLayout layout, Map<SignalLocation, PathSignalConfiguration> pathSignals) {
		final List<RouteBlock> blocks = new ArrayList<>();
		final List<Rail> rails = new ArrayList<>();
		final int count = layout.physicalRailCount();
		final int restart = layout.repeatStartIndex();
		final boolean repeats = layout.repeatEndIndex() > 0;
		final double repeatLength = layout.repeatLength();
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
			rails.add(rail);
			if (!forcedStop && !pathSignals.containsKey(exit)) continue;
			final PathSignalConfiguration entranceSignal = pathSignals.get(entrance);
			final EndpointPair endpoints = new EndpointPair(entrance, entranceSignal == null, exit);
			blocks.add(RouteBlock.index(endpoints, step, forcedStop, entranceSignal != null && entranceSignal.enableMovingBlock(), List.copyOf(rails)));
			if (step >= count) break;
			if (repeats && index >= restart && firstRepeatedBlock < 0) firstRepeatedBlock = blocks.size();
			rails.clear();
			entrance = forcedStop ? null : exit;
		}
		if (blocks.isEmpty() || repeats && (firstRepeatedBlock < 0 || firstRepeatedBlock == blocks.size() || !(repeatLength > 0))) {
			throw new IllegalStateException("Path has no usable next boundary");
		}
		return new RouteSequence(blocks, firstRepeatedBlock);
	}
}
