package org.mtr.core.data;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;
import org.mtr.core.generator.javadsl.NoC2S;

@Generate
@JavaExtends(NameColorDataBase.class)
public abstract class SavedRailBaseSpec extends NameColorDataBaseSpec {

	@NoC2S @Final Position position1;

	@NoC2S @Final Position position2;
}
