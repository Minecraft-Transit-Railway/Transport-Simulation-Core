package org.mtr.core.oba;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateJsonCodec;
import org.mtr.core.generator.javadsl.Range;

@Generate
@GenerateJsonCodec(GenerateJsonCodec.Direction.WRITE)
public class StopSpec {

	@Final String id;

	@Final String code;

	@Final String name;

	@Final String description;

	@Final double lat;

	@Final double lon;

	@Final String url;

	@Final @Range(min = 0) long locationType;

	@Final WheelchairBoarding wheelchairBoarding;

	@Final StopDirection direction;

	ObjectArrayList<String> routeIds;
}
