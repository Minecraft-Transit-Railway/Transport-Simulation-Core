package org.mtr.core.oba;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateJsonCodec;
import org.mtr.core.generator.javadsl.Range;

@Generate
@GenerateJsonCodec(GenerateJsonCodec.Direction.WRITE)
public class TripDetailsSpec {

	@Final String tripId;

	@Final @Range(min = 0) long serviceDate;

	Frequency frequency;

	@Final TripStatus status;

	@Final Schedule schedule;

	ObjectArrayList<String> situationIds;
}
