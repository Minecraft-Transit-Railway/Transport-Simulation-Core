package org.mtr.core.data;

import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateRequestDto;
import org.mtr.core.generator.javadsl.JavaExtends;

@Generate
@GenerateRequestDto
@JavaExtends(SimpleAreaBase.class)
public class HomeCommonSpec extends AreaBaseSpec {

	long population;
}
