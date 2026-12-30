package org.mtr.core.data;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class PassengerDirectionSpec {

	@Final long routeId;

	@Final long startPlatformId;

	@Final long endPlatformId;

	@Final long startTime;

	@Final long endTime;
}
