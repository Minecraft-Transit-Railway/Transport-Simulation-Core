package org.mtr.core.data;

import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateRequestDto;
import org.mtr.core.generator.javadsl.JavaExtends;
import org.mtr.core.generator.javadsl.SavedEntity;

@Generate
@SavedEntity
@GenerateRequestDto
@JavaExtends("org.mtr.core.data.SavedRailBase")
public class PlatformSpec extends SavedRailBaseSpec {

	long dwellTime = 10000;
}
