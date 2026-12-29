package org.mtr.core.map;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateJsonCodec;
import org.mtr.core.generator.javadsl.Range;

@Generate
@GenerateJsonCodec(GenerateJsonCodec.Direction.WRITE)
public class DeparturesSpec {

	@Final @Range(min = 0) long cachedResponseTime;

	ObjectArrayList<DeparturesByRoute> departures;
}
