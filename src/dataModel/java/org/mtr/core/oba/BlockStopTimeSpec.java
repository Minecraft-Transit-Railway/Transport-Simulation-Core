package org.mtr.core.oba;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class BlockStopTimeSpec {

	@Final @Range(min = 0) long blockSequence;

	@Final @Range(min = 0) double distanceAlongBlock;

	@Final @Range(min = 0) long accumulatedSlackTime;

	@Final StopTime stopTime;
}
