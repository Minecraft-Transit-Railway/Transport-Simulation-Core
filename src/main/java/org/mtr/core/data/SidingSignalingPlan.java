package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectImmutableList;
import org.mtr.core.simulation.Simulator;

/** A read-only snapshot of real signals before selecting special route endpoints. */
record SidingSignalingPlan(VehiclePathLayout vehiclePath, Status status, ObjectImmutableList<SignalPassage> signalPassages, RouteSequence routes) {

	enum Status {SIMPLE, PATH_BASED, INVALID_RAIL, NO_REPEAT_BOUNDARY}

	record SignalPassage(int incomingPathIndex, SignalLocation signalLocation) {
	}

	static SidingSignalingPlan compile(Simulator simulator, VehiclePathLayout vehiclePath) {
		final ObjectArrayList<SignalPassage> passages = new ObjectArrayList<>();
		boolean hasRepeatBoundary = false;
		for (int i = 0; i < vehiclePath.physicalRailCount(); i++) {
			final PathData incoming = vehiclePath.path().get(i);
			final Position start = incoming.reversePositions ? incoming.getOrderedPosition2() : incoming.getOrderedPosition1();
			final Position end = incoming.reversePositions ? incoming.getOrderedPosition1() : incoming.getOrderedPosition2();
			final Rail rail = Data.tryGet(simulator.positionsToRail, start, end);
			final int nextIndex = i + 1 == vehiclePath.repeatEndIndex() ? vehiclePath.repeatStartIndex() : i + 1;
			final PathData outgoing = nextIndex < vehiclePath.physicalRailCount() ? vehiclePath.path().get(nextIndex) : null;
			if (rail == null || rail.getTransportMode() != TransportMode.TRAIN || rail.getSpeedLimitMetersPerMillisecond(start) <= 0 ||
					!rail.railMath.isValid() || incoming.getEndDistance() <= incoming.getStartDistance() ||
					outgoing != null && !end.equals(outgoing.reversePositions ? outgoing.getOrderedPosition2() : outgoing.getOrderedPosition1())) {
				return new SidingSignalingPlan(vehiclePath, Status.INVALID_RAIL, ObjectImmutableList.of(), null);
			}

			final SignalLocation signal = new SignalLocation(end, rail.getStartAngle(end).getOpposite());
			final boolean hasSignal = simulator.pathSignals.contains(signal);
			if (hasSignal) {
				passages.add(new SignalPassage(i, signal));
			}
			if (i >= vehiclePath.repeatStartIndex() && (hasSignal || outgoing != null && incoming.isOppositeRail(outgoing))) {
				hasRepeatBoundary = true;
			}
		}
		final Status status = passages.isEmpty() ? Status.SIMPLE :
				vehiclePath.repeatEndIndex() > 0 && !hasRepeatBoundary ? Status.NO_REPEAT_BOUNDARY : Status.PATH_BASED;
		return new SidingSignalingPlan(vehiclePath, status, new ObjectImmutableList<>(passages),
				status == Status.PATH_BASED ? RouteSequence.compile(simulator, vehiclePath) : null);
	}
}
