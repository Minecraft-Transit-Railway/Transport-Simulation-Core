package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.jspecify.annotations.Nullable;
import org.mtr.core.data.TrainSignaling.RouteLockUse;
import org.mtr.core.tool.Utilities;

import java.util.List;
import java.util.function.Consumer;

public class VehiclePosition {

	private final ObjectArrayList<BlockedSegment> blockedSegments = new ObjectArrayList<>();

	public void addSegment(double startDistance, double endDistance, long id) {
		addSegment(startDistance, endDistance, id, null);
	}

	void addSegment(double startDistance, double endDistance, long id, @Nullable RouteLockUse use) {
		blockedSegments.add(new BlockedSegment(startDistance, endDistance, id, use));
	}

	// Only route admission may disregard the exact occurrences ahead of the applicant.
	// The distance query below must always see their actual bodies.
	@Nullable
	BlockedSegment admissionBlocker(double length, long vehicleId, List<RouteLockUse> predecessors) {
		for (final BlockedSegment segment : blockedSegments) {
			if (segment.id == vehicleId || !Utilities.isIntersecting(0, length, segment.startDistance, segment.endDistance)) continue;
			if (segment.use == null || !predecessors.contains(segment.use)) return segment;
		}
		return null;
	}

	public double getClosestOverlap(double startDistance, double endDistance, boolean reversePositions, long id) {
		double closestOverlap = Double.MAX_VALUE;
		boolean valueSet = false;

		for (final BlockedSegment blockedSegment : blockedSegments) {
			if (id != blockedSegment.id && Utilities.isIntersecting(startDistance, endDistance, blockedSegment.startDistance, blockedSegment.endDistance)) {
				if (reversePositions) {
					closestOverlap = Utilities.clampSafe(endDistance - blockedSegment.endDistance, 0, closestOverlap);
				} else {
					closestOverlap = Utilities.clampSafe(blockedSegment.startDistance - startDistance, 0, closestOverlap);
				}
				valueSet = true;
			}
		}

		return valueSet ? closestOverlap : -1;
	}

	void forEachSegment(Consumer<BlockedSegment> consumer) {
		blockedSegments.forEach(consumer);
	}

	record BlockedSegment(double startDistance, double endDistance, long id, @Nullable RouteLockUse use) {
	}
}
