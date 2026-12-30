package org.mtr.core.operation;

import org.mtr.core.data.LiftDirection;
import org.mtr.core.data.Position;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class PressLiftInstructionSpec {

	@Final Position position;

	@Final LiftDirection direction;
}
