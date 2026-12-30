package org.mtr.core.operation;

import org.mtr.core.data.Position;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class NearbyAreasRequestSpec {

	@Final Position position;

	@Final @Range(min = 0) long radius;
}
