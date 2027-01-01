package org.mtr.core.map;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class DeparturesByDeviationSpec {

	@Final long deviation;

	LongArrayList departures;
}
