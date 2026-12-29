package org.mtr.core.generator.javadsl;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Decode independent Fields and let the caller construct the business instance. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
public @interface ManualDecodeConstruction {
}
