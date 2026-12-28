package org.mtr.core.oba;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class FrequencySpec {

	@Final @Range(min = 0) long startTime;

	@Final @Range(min = 0) long endTime;

	@Final @Range(min = 0) long headway;
}
