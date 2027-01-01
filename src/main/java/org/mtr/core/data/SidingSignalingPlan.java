package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectImmutableList;
import org.mtr.core.simulation.Simulator;

import java.util.LinkedHashMap;
import java.util.Map;

/** A read-only snapshot of real signals before selecting special route endpoints. */
record SidingSignalingPlan(VehiclePathLayout vehiclePath, Status status, ObjectImmutableList<SignalPassage> signalPassages, RouteSequence routes,
                           PathSignalConfiguration.Snapshot publishedSignals) {

	enum Status {SIMPLE, PATH_BASED, INVALID_RAIL, NO_MAIN_ROUTE_SIGNAL, NO_REPEAT_BOUNDARY}

	record SignalPassage(int incomingPathIndex, SignalLocation signalLocation) {
	}

	boolean canDispatch() {
		return status == Status.SIMPLE || status == Status.PATH_BASED;
	}

	static SidingSignalingPlan compile(Simulator simulator, VehiclePathLayout vehiclePath, PathSignalConfiguration.Snapshot pathSignals,
	                                  int firstMainRailIndex, int mainRouteEndIndex) {
		final ObjectArrayList<SignalPassage> passages = new ObjectArrayList<>();
		// Save the raw entrance switches, including a real signal at the depot or after reversal.
		// A later edit can change the global map without changing this published path.
		final Map<SignalLocation, Boolean> encountered = new LinkedHashMap<>();
		boolean hasMainRouteSignal = false;
		boolean hasRepeatBoundary = false;
		for (int i = 0; i < vehiclePath.physicalRailCount(); i++) {
			final PathData incoming = vehiclePath.path().get(i);
			final Position start = incoming.reversePositions ? incoming.getOrderedPosition2() : incoming.getOrderedPosition1();
			final Position end = incoming.reversePositions ? incoming.getOrderedPosition1() : incoming.getOrderedPosition2();
			final Rail rail = Data.tryGet(simulator.positionsToRail, start, end);
			final int nextIndex = vehiclePath.pathIndex(i + 1);
			final PathData outgoing = nextIndex < vehiclePath.physicalRailCount() ? vehiclePath.path().get(nextIndex) : null;
			if (rail == null || rail.getTransportMode() != TransportMode.TRAIN || rail.getSpeedLimitMetersPerMillisecond(start) <= 0 ||
					!rail.railMath.isValid() || incoming.getEndDistance() <= incoming.getStartDistance() ||
					outgoing != null && !end.equals(outgoing.reversePositions ? outgoing.getOrderedPosition2() : outgoing.getOrderedPosition1())) {
				return new SidingSignalingPlan(vehiclePath, Status.INVALID_RAIL, ObjectImmutableList.of(), null, PathSignalConfiguration.Snapshot.SIMPLE);
			}

			if (!pathSignals.usePathBasedSignaling()) continue;
			if (i == 0 || incoming.isOppositeRail(vehiclePath.path().get(i - 1)) ||
					i == vehiclePath.repeatStartIndex() && vehiclePath.repeatEndIndex() > 0 && incoming.isOppositeRail(vehiclePath.path().get(vehiclePath.repeatEndIndex() - 1))) {
				final SignalLocation entrance = new SignalLocation(start, rail.getStartAngle(start));
				final Boolean follows = pathSignals.followingBySignal().get(entrance);
				if (follows != null) encountered.put(entrance, follows);
			}
			final SignalLocation signal = new SignalLocation(end, rail.getStartAngle(end).getOpposite());
			final boolean hasSignal = pathSignals.followingBySignal().containsKey(signal);
			if (hasSignal) {
				encountered.put(signal, pathSignals.followingBySignal().get(signal));
				passages.add(new SignalPassage(i, signal));
				if (i >= firstMainRailIndex && i < mainRouteEndIndex) hasMainRouteSignal = true;
			}
			if (i >= vehiclePath.repeatStartIndex() && (hasSignal || outgoing != null && incoming.isOppositeRail(outgoing))) {
				hasRepeatBoundary = true;
			}
		}
		final Status status;
		if (!pathSignals.usePathBasedSignaling()) status = Status.SIMPLE;
		else if (vehiclePath.repeatEndIndex() > 0 && !hasRepeatBoundary) status = Status.NO_REPEAT_BOUNDARY;
		else if (!hasMainRouteSignal) status = Status.NO_MAIN_ROUTE_SIGNAL;
		else status = Status.PATH_BASED;
		return new SidingSignalingPlan(vehiclePath, status, new ObjectImmutableList<>(passages),
				status == Status.PATH_BASED ? RouteSequence.compile(simulator, vehiclePath, pathSignals.followingBySignal()) : null,
				new PathSignalConfiguration.Snapshot(pathSignals.usePathBasedSignaling(), java.util.Collections.unmodifiableMap(encountered)));
	}
}
