package org.mtr.core.oba;

import org.mtr.core.generator.javadsl.Final;
import org.mtr.core.generator.javadsl.Generate;
import org.mtr.core.generator.javadsl.GenerateJsonCodec;

@Generate
@GenerateJsonCodec(GenerateJsonCodec.Direction.DUMP)
public class RegisterAlarmForArrivalAndDepartureAtStopSpec {

	@Final String alarmId;
}
