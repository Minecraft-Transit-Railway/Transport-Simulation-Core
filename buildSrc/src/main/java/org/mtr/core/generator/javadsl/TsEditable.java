package org.mtr.core.generator.javadsl;

import java.lang.annotation.*;

/** Allow edits to required non-array DTO properties. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
public @interface TsEditable {
}
