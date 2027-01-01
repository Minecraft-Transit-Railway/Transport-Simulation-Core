package org.mtr.core.data;

import it.unimi.dsi.fastutil.objects.Object2ObjectArrayMap;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class ParamMessageSpec {

	@Final String key;

	Object2ObjectArrayMap<String, String> parameters;
}
