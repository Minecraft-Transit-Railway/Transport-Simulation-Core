package org.mtr.core.data;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;

@Generate
@JavaExtends("org.mtr.core.data.NameColorDataBase")
public class SavedRailBaseSpec extends NameColorDataBaseSpec {

	@Final Position position1;

	@Final Position position2;
}
