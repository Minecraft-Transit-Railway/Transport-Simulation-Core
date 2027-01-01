package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectImmutableList;
import org.jspecify.annotations.Nullable;

/** The exact, ordered server path. Vehicle-specific length and braking data stay on VehicleExtraData. */
record VehiclePathLayout(ObjectImmutableList<PathData> path, int repeatStartIndex, int repeatEndIndex, double totalDistance) {

	@Nullable
	static VehiclePathLayout fromCompleteSegments(ObjectArrayList<PathData> departure, ObjectArrayList<PathData> mainRoute, ObjectArrayList<PathData> arrival, boolean repeatInfinitely) {
		if (departure.isEmpty() || mainRoute.isEmpty() || !repeatInfinitely && arrival.isEmpty()) {
			return null;
		}

		final ObjectArrayList<PathData> path = new ObjectArrayList<>();
		path.addAll(departure);
		path.addAll(mainRoute);
		final int repeatEndIndex = repeatInfinitely ? path.size() : 0;
		if (repeatInfinitely) {
			final PathData.Fields end = new PathData.Fields();
			end.startDistance = mainRoute.getLast().getEndDistance();
			end.endDistance = Double.MAX_VALUE;
			path.add(new PathData(end));
		} else {
			path.addAll(arrival);
		}

		return new VehiclePathLayout(new ObjectImmutableList<>(path), departure.size(), repeatEndIndex, (repeatInfinitely ? mainRoute : arrival).getLast().getEndDistance());
	}

	// A short turnback can put part of the train on another branch. TSC reverses
	// on the first rail and places the whole body along the outgoing path.
	boolean isSupportedTurnback(long firstReturnOrdinal) {
		// At the first rail of a lap the incoming rail can be either the feeder or the end of the circuit.
		return firstReturnOrdinal > 0 && (repeatEndIndex > 0 || firstReturnOrdinal < path.size()) &&
				path.get(pathIndex(firstReturnOrdinal - 1)).isOppositeRail(path.get(pathIndex(firstReturnOrdinal)));
	}

	int railsPerLap() {
		return repeatEndIndex == 0 ? 0 : repeatEndIndex - repeatStartIndex;
	}

	// The sentinel has no rail. Its ordinal is the first real rail of the next lap.
	int pathIndex(long ordinal) {
		return repeatEndIndex == 0 || ordinal < repeatEndIndex ? (int) ordinal :
				repeatStartIndex + (int) ((ordinal - repeatStartIndex) % railsPerLap());
	}

	double repeatStartDistance() {
		return path.get(repeatStartIndex).getStartDistance();
	}

	double repeatLength() {
		return repeatEndIndex == 0 ? 0 : totalDistance - repeatStartDistance();
	}

	// Project the original rail endpoint into the head's current lap, never via a cumulative double.
	double railEndDistance(long ordinal, long headLap) {
		if (repeatEndIndex == 0) return path.get((int) ordinal).getEndDistance();
		final long railLap = ordinal < repeatEndIndex ? 0 : (ordinal - repeatStartIndex) / railsPerLap();
		final int index = pathIndex(ordinal);
		// The seam has two valid coordinates. Keep the exact platform end while approaching it,
		// and the exact restart point for comparisons against rails in the following lap.
		if (index == repeatEndIndex - 1 && railLap != headLap) {
			return repeatStartDistance() + (railLap + 1 - headLap) * repeatLength();
		}
		return path.get(index).getEndDistance() + (railLap - headLap) * repeatLength();
	}

	// Exclusive end of a forward scan, including the feeder if applicable and at most one full lap.
	int endOfSinglePass(int fromIndex) {
		return repeatEndIndex == 0 ? path.size() : repeatEndIndex + Math.max(0, fromIndex - repeatStartIndex);
	}

	int physicalRailCount() {
		return repeatEndIndex == 0 ? path.size() : repeatEndIndex;
	}
}
