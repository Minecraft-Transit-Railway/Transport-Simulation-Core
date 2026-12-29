package org.mtr.core.oba;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateJsonCodec;
import org.mtr.core.generator.javadsl.JavaExtends;

@Generate
@GenerateJsonCodec(GenerateJsonCodec.Direction.WRITE)
@JavaExtends("org.mtr.core.oba.ReferencesBase")
public class ListElementSpec extends ReferencesBaseSpec {

	boolean limitedExceeded;

	@Final boolean outOfRange;
}
