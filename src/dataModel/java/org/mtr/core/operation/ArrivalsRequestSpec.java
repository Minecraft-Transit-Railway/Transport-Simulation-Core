package org.mtr.core.operation;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateJsonCodec;
import org.mtr.core.generator.javadsl.Range;

@Generate
@GenerateJsonCodec(GenerateJsonCodec.Direction.READ)
public class ArrivalsRequestSpec {

	LongArrayList platformIds;

	ObjectArrayList<String> platformIdsHex;

	LongArrayList stationIds;

	ObjectArrayList<String> stationIdsHex;

	@Final @Range(min = 1) long maxCountPerPlatform;

	@Final @Range(min = 0) long maxCountTotal;
}
