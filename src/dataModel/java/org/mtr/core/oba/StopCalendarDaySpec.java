package org.mtr.core.oba;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class StopCalendarDaySpec {

	@Final @Range(min = 0) long date;

	@Final @Range(min = 0) long group;
}
