package org.mtr.core.integration;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateJsonCodec;
import org.mtr.core.generator.javadsl.Range;

@Generate
@GenerateJsonCodec(GenerateJsonCodec.Direction.WRITE)
public class ResponseSpec {

	@Final @Range(min = 0) long code;

	@Final @Range(min = 0) long currentTime;

	@Final String text;

	@Final @Range(min = 0) long version;
}
