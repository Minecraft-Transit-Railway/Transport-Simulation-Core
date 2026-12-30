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
	boolean isSupportedTurnback(int firstReturnIndex) {
		return repeatEndIndex == 0 && firstReturnIndex > 0 && firstReturnIndex < path.size() &&
				path.get(firstReturnIndex - 1).isOppositeRail(path.get(firstReturnIndex));
	}

	int physicalRailCount() {
		return repeatEndIndex == 0 ? path.size() : repeatEndIndex;
	}
}
