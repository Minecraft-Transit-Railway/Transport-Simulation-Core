package org.mtr.core.data;

import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaClass;
import org.mtr.core.generator.javadsl.JavaExtends;

@Generate
@JavaClass(SimpleAreaBase.class)
@JavaExtends(NameColorDataBase.class)
public abstract class AreaBaseSpec extends NameColorDataBaseSpec {

	Position position1;

	Position position2;
}
