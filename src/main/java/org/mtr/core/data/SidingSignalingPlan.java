package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectImmutableList;
import org.jspecify.annotations.Nullable;
import org.mtr.core.simulation.Simulator;

import java.util.LinkedHashMap;
import java.util.Map;

/** A read-only snapshot of real signals before selecting special route endpoints. */
record SidingSignalingPlan(VehiclePathLayout vehiclePath, @Nullable String errorKey, ObjectImmutableList<SignalPassage> signalPassages, @Nullable RouteSequence routes,
                           PathSignalSnapshot publishedSignals) {

	enum SignalingMode {SIMPLE, PATH_BASED}

	SignalingMode mode() {
		return publishedSignals.usePathBasedSignaling() ? SignalingMode.PATH_BASED : SignalingMode.SIMPLE;
	}

	record SignalPassage(int incomingPathIndex, SignalLocation signalLocation) {
	}

	boolean canDispatch() {
		return errorKey == null;
	}

	static SidingSignalingPlan compile(Simulator simulator, VehiclePathLayout vehiclePath, PathSignalSnapshot pathSignals,
	                                  int firstMainRailIndex, int mainRouteEndIndex) {
		final ObjectArrayList<SignalPassage> passages = new ObjectArrayList<>();
		// Save the actual signal settings, including a real signal at the depot or after reversal.
		// A later edit can change the global map without changing this published path.
		final Map<SignalLocation, PathSignalConfiguration> encountered = new LinkedHashMap<>();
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
				return new SidingSignalingPlan(vehiclePath, "invalid_rail", ObjectImmutableList.of(), null,
						new PathSignalSnapshot(pathSignals.usePathBasedSignaling(), Map.of()));
			}

			if (!pathSignals.usePathBasedSignaling()) continue;
			if (i == 0 || incoming.isOppositeRail(vehiclePath.path().get(i - 1)) ||
					i == vehiclePath.repeatStartIndex() && vehiclePath.repeatEndIndex() > 0 && incoming.isOppositeRail(vehiclePath.path().get(vehiclePath.repeatEndIndex() - 1))) {
				final SignalLocation entrance = new SignalLocation(start, rail.getStartAngle(start));
				final PathSignalConfiguration entranceSignal = pathSignals.signals().get(entrance);
				if (entranceSignal != null) encountered.put(entrance, entranceSignal);
			}
			final SignalLocation signal = new SignalLocation(end, rail.getStartAngle(end).getOpposite());
			final PathSignalConfiguration exitSignal = pathSignals.signals().get(signal);
			if (exitSignal != null) {
				encountered.put(signal, exitSignal);
				passages.add(new SignalPassage(i, signal));
				if (i >= firstMainRailIndex && i < mainRouteEndIndex) hasMainRouteSignal = true;
			}
			if (i >= vehiclePath.repeatStartIndex() && (exitSignal != null || outgoing != null && incoming.isOppositeRail(outgoing))) {
				hasRepeatBoundary = true;
			}
		}
		String errorKey = null;
		if (pathSignals.usePathBasedSignaling()) {
			if (vehiclePath.repeatEndIndex() > 0 && !hasRepeatBoundary) errorKey = "no_repeat_boundary";
			else if (!hasMainRouteSignal) errorKey = "no_main_route_signal";
		}
		return new SidingSignalingPlan(vehiclePath, errorKey, new ObjectImmutableList<>(passages),
				pathSignals.usePathBasedSignaling() && errorKey == null ? RouteSequence.compile(simulator, vehiclePath, pathSignals.signals()) : null,
				new PathSignalSnapshot(pathSignals.usePathBasedSignaling(), encountered));
	}
}
