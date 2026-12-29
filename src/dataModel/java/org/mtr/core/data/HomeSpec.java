package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;
import org.mtr.core.generator.javadsl.SavedEntity;

@Generate
@SavedEntity
@JavaExtends("org.mtr.core.data.HomeCommon")
public class HomeSpec extends HomeCommonSpec {

	ObjectArrayList<Passenger> passengers;
}
