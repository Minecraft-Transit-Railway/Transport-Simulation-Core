package org.mtr.core.data;

import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;

@Generate
@JavaExtends("org.mtr.core.data.NameColorDataBase")
public class AreaBaseSpec extends NameColorDataBaseSpec {

	Position position1;

	Position position2;
}
