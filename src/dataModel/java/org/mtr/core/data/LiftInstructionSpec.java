package org.mtr.core.data;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class LiftInstructionSpec {

	@Final @Range(min = 0) long floor;

	@Final LiftDirection direction;
}
