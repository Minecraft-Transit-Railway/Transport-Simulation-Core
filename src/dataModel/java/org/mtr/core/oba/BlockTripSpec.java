package org.mtr.core.oba;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class BlockTripSpec {

	@Final String tripId;

	ObjectArrayList<BlockStopTime> blockStopTimes;

	@Final @Range(min = 0) long accumulatedSlackTime;

	@Final @Range(min = 0) double distanceAlongBlock;
}
