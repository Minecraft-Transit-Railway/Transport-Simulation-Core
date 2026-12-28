package org.mtr.core.generator.javadsl;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Assign this field once, during construction. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.FIELD)
public @interface Final {
}
