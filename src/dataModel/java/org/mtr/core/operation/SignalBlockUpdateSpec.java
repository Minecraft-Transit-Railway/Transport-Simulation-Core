package org.mtr.core.operation;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;

@Generate
public class SignalBlockUpdateSpec {

	@Final String railId;

	LongArrayList preBlockedSignalColors;

	LongArrayList currentlyBlockedSignalColors;
}
