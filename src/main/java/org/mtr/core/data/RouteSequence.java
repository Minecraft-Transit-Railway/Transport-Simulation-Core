package org.mtr.core.data;

import org.jspecify.annotations.Nullable;
import org.mtr.core.simulation.Simulator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The first trip through the first cyclic boundary, then exactly one complete cycle. */
record RouteSequence(List<RouteBlock> blocks, int firstRepeatedBlockIndex, double repeatLength) {
	record EndpointPair(SignalLocation entrance, boolean virtualEntrance, SignalLocation exit) {}
	record Section(Rail rail, double endDistance) {}
	record RouteBlock(SignalLocation entrance, boolean virtualEntrance, SignalLocation exit, boolean forcedStop,
			List<Section> sections, Map<TrainSignaling.ConflictResource, Integer> lastSectionByResource) {

		// Arrival at a turnback or depot is unique to this run and exit number.
		// Such an arrival never competes for the ordinary AB name.
		@Nullable EndpointPair ordinaryPair() {
			return forcedStop ? null : new EndpointPair(entrance, virtualEntrance, exit);
		}

		double waitingPosition(double previousLimit, double offset, double signalSetback) {
			double limit = previousLimit;
			for (final Section section : sections) {
				if (section.rail.isPlatform()) limit = Math.max(limit, section.endDistance + offset);
			}
			return Math.max(limit, sections.getLast().endDistance + offset - (forcedStop ? 0 : signalSetback));
		}
	}

	@Nullable RouteBlock endingAt(long exitNumber) {
		if (exitNumber < 1) throw new IllegalArgumentException();
		if (exitNumber <= blocks.size()) return blocks.get((int) exitNumber - 1);
		if (firstRepeatedBlockIndex < 0) return null;
		return blocks.get(firstRepeatedBlockIndex + (int) ((exitNumber - 1 - firstRepeatedBlockIndex) % (blocks.size() - firstRepeatedBlockIndex)));
	}

	double offsetAt(long exitNumber) {
		if (exitNumber <= blocks.size()) return 0;
		return ((exitNumber - 1 - firstRepeatedBlockIndex) / (blocks.size() - firstRepeatedBlockIndex)) * repeatLength;
	}

	static RouteSequence compile(Simulator simulator, VehiclePathLayout layout) {
		final List<RouteBlock> blocks = new ArrayList<>();
		final List<Section> sections = new ArrayList<>();
		final Map<TrainSignaling.ConflictResource, Integer> lastSections = new HashMap<>();
		final int count = layout.physicalRailCount();
		final int restart = layout.repeatStartIndex();
		final boolean repeats = layout.repeatEndIndex() > 0;
		final double repeatLength = repeats ? layout.totalDistance() - layout.path().get(restart).getStartDistance() : 0;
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
			rail.indexRouteResources(lastSections, sections.size());
			sections.add(new Section(rail, path.getEndDistance() + (step < count ? 0 : repeatLength)));
			if (!forcedStop && !simulator.pathSignals.contains(exit)) continue;
			blocks.add(new RouteBlock(entrance, !simulator.pathSignals.contains(entrance), exit, forcedStop,
					List.copyOf(sections), Map.copyOf(lastSections)));
			if (step >= count) break;
			if (repeats && index >= restart && firstRepeatedBlock < 0) firstRepeatedBlock = blocks.size();
			sections.clear();
			lastSections.clear();
			entrance = forcedStop ? null : exit;
		}
		if (blocks.isEmpty() || repeats && (firstRepeatedBlock < 0 || firstRepeatedBlock == blocks.size() || !(repeatLength > 0))) {
			throw new IllegalStateException("Path has no usable next boundary");
		}
		return new RouteSequence(List.copyOf(blocks), firstRepeatedBlock, repeatLength);
	}
}
