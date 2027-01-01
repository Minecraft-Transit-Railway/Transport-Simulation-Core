package org.mtr.core.data;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.Range;

@Generate
public class ClientSpec {

	@Final String clientId;

	Position position;

	@Range(min = 0) double updateRadius;
}
