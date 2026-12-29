package org.mtr.core.generator.javadsl;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Exclude this field from saved maps, JSON and root columns. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.FIELD)
public @interface NoSave {
}
