package org.mtr.core.generator.javadsl;

import java.lang.annotation.*;

/** Caller-provided constructor argument, excluded from serialized data. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.FIELD)
public @interface ConstructorContext {
}
