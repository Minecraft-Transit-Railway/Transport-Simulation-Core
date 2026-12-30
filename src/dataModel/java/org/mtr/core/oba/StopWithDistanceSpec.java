package org.mtr.core.oba;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class StopWithDistanceSpec {

	@Final String stopId;

	@Final double distanceFromQuery;
}
