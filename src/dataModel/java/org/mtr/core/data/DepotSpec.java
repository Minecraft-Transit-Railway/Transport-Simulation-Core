package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;
import org.mtr.core.generator.javadsl.Save;
import org.mtr.core.generator.javadsl.SavePolicy;
import org.mtr.core.generator.javadsl.SavedEntity;

@Generate
@SavedEntity
@JavaExtends("org.mtr.core.data.DepotCommon")
public class DepotSpec extends DepotCommonSpec {

	@Save(SavePolicy.TRACKED_DEFERRED) ObjectArrayList<PathData> path;
}
