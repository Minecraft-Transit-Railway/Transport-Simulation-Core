package org.mtr.core.operation;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class SetTimeSpec {

	@Final @Range(min = 0) long gameMillis;

	@Final @Range(min = 0) long millisPerDay;

	@Final boolean isTimeMoving;
}
