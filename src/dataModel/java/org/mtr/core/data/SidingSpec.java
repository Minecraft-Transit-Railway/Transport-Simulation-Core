package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.CustomEncode;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;
import org.mtr.core.generator.javadsl.Save;
import org.mtr.core.generator.javadsl.SavePolicy;
import org.mtr.core.generator.javadsl.SavedEntity;
import org.mtr.core.generator.javadsl.UseFields;

@Generate
@SavedEntity
@JavaExtends("org.mtr.core.data.SidingCommon")
public class SidingSpec extends SidingCommonSpec {

	@Save(SavePolicy.TRACKED_DEFERRED) ObjectArrayList<PathData> pathSidingToMainRoute;

	@Save(SavePolicy.TRACKED_DEFERRED) ObjectArrayList<PathData> pathMainRouteToSiding;

	@Save(SavePolicy.ALWAYS_DEFERRED) @CustomEncode
	ObjectArrayList<@UseFields Vehicle> vehicles;
}
