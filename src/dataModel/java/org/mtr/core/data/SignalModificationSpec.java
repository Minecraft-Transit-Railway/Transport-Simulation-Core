package org.mtr.core.data;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.JavaExtends;

@Generate
@JavaExtends("org.mtr.core.data.TwoPositionsBase")
public class SignalModificationSpec {

	@Final Position position1;

	@Final Position position2;

	LongArrayList signalColorsAdd;

	LongArrayList signalColorsRemove;

	@Final boolean clearAll;
}
